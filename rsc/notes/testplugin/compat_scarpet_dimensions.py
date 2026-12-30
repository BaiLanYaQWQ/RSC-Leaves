"""Verify a single Carpet handshake survives the Nether, End and Overworld round trip."""
from pathlib import Path
import runpy
import struct
import sys
import time

from carpet_wire import check_rules, read_tag


port = int(sys.argv[1])
fixture = Path('.verify')
properties = fixture / 'server.properties'
if (not 1024 < port <= 65535 or port == 25565 or fixture.is_symlink() or properties.is_symlink()
        or not properties.is_file() or not (fixture / 'world/scripts').is_dir()):
    raise SystemExit('use the disposable loopback test workspace')
settings = set(properties.read_text(encoding='utf8').splitlines())
if not {'server-ip=127.0.0.1', f'server-port={port}', 'white-list=true', 'level-name=world'} <= settings:
    raise SystemExit('port and world must match the isolated loopback fixture')

guest = 'CarpetOther'


def connect(name):
    sys.argv[1:] = [str(port), name, '_compat_helpers']
    return runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))


def disconnect(client):
    client['raw'].close()
    client['conn'].close()


def payload(client, data):
    def compound(fields):
        return b''.join((b'\x08' + utf(k) + utf(v) if isinstance(v, str)
                         else b'\x0a' + utf(k) + compound(v)) for k, v in fields.items()) + b'\x00'

    utf = client['utf']
    client['send'](client['ids']['SERVERBOUND_CUSTOM_PAYLOAD'],
                   client['string']('carpet:hello') + b'\x0a' + compound(data))


def packets(client):
    ids, send, read = client['ids'], client['send'], client['read']
    deadline = time.monotonic() + 10
    while time.monotonic() < deadline:
        key, data = client['recv']()
        if key == ids['CLIENTBOUND_DISCONNECT']:
            raise AssertionError(data.read(250))
        if key == ids['CLIENTBOUND_KEEP_ALIVE']:
            send(ids['SERVERBOUND_KEEP_ALIVE'], data.read())
        elif key == ids['CLIENTBOUND_PING']:
            send(ids['SERVERBOUND_PONG'], data.read())
        elif key == ids['CLIENTBOUND_CHUNK_BATCH_FINISHED']:
            send(ids['SERVERBOUND_CHUNK_BATCH_RECEIVED'], struct.pack('>f', 8))
        elif key == ids['CLIENTBOUND_PLAYER_POSITION']:
            tid = read(data)
            xyz = data.read(24)
            data.read(24)
            send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'], client['vi'](tid) + xyz + data.read(8))
            send(ids['SERVERBOUND_PLAYER_LOADED'])
            yield 'position', tid
        elif key == ids['CLIENTBOUND_RESPAWN']:
            read(data)  # Dimension type registry ID
            yield 'dimension', data.read(read(data)).decode()
        elif key == ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
            channel = data.read(read(data)).decode()
            if channel == 'carpet:hello':
                yield 'carpet', data.read()
            elif channel in ('minecraft:register', 'minecraft:unregister'):
                for name in data.read().decode().split('\0'):
                    if name.startswith('carpet:'):
                        yield channel, name
    raise AssertionError('timeout waiting for the dimension transition or Carpet reply')


def check(client, operator):
    def issue(command):
        time.sleep(.16)
        operator['send'](operator['ids']['SERVERBOUND_CHAT_COMMAND'], operator['string'](command))

    registered = []
    for kind, data in packets(client):
        if kind == 'minecraft:register':
            registered.append(data)
        elif kind == 'carpet':
            assert '69' in read_tag(data)
            break
    assert sorted(registered) == ['carpet:hello', 'carpet:rule'], registered
    payload(client, {'420': 'loopback-dimensions'})
    for kind, data in packets(client):
        if kind == 'carpet':
            check_rules(data)
            break

    start = ' '.join(map(str, struct.unpack('>ddd', client['xyz']) + struct.unpack('>ff', client['rot'])))
    home = f'execute in minecraft:overworld run teleport {guest} {start}'
    # A spectator stays safe over ungenerated terrain and the End void.
    operator['chat'](f'execute in minecraft:overworld if entity @a[name={guest},gamemode=survival,distance=0..] '
                     'run tellraw @s "travel-ready"',
                     'travel-ready')
    back = False
    try:
        issue(f'gamemode spectator {guest}')
        for world in ('the_nether', 'the_end', 'overworld'):
            destination = 'minecraft:' + world
            issue(home if world == 'overworld' else f'execute in {destination} run teleport {guest} 20 74 20')
            respawned = False
            for kind, data in packets(client):
                if kind == 'dimension':
                    assert data == destination, (data, destination)
                    respawned = True
                elif kind == 'position' and respawned:
                    break
                elif kind != 'position':
                    raise AssertionError((destination, 'unexpected channel change', kind, data[:110]))
            back = world == 'overworld'
            request_id = 'dimension-' + world
            payload(client, {'clientCommand': {'id': request_id, 'command': 'carpet list'}})
            for kind, data in packets(client):
                if kind == 'position':
                    continue
                assert kind == 'carpet', (world, kind, data)
                reply = read_tag(data)['clientCommand']
                assert reply['id'] == request_id and reply['return'] == 0, (destination, reply)
                assert 'Missing permission' in reply.get('error', ''), (destination, reply)
                break
    finally:
        if not back:
            issue(home)
        issue(f'gamemode survival {guest}')
        operator['chat'](f'execute in minecraft:overworld if entity @a[name={guest},gamemode=survival,distance=0..] '
                         'run tellraw @s "travel-home"', 'travel-home')
    print('PASS one Carpet session and three guest permission checks across Nether, End and Overworld')


def check_bot(operator):
    """A fake player has no physical client to finish the dimension change."""
    directory = fixture / 'world/scripts'
    assert directory.is_dir() and not directory.is_symlink()
    name = f'Dim{time.monotonic_ns() & 0xffffffff:08x}'
    app = 'rsc_travel_' + name.lower()
    file = directory / (app + '.sc')
    with file.open('x', encoding='utf8') as script:
        script.write(f"""__config() -> {{'scope' -> 'global', 'stay_loaded' -> false}};
global_moves = 0;
global_step = [];
__on_player_changes_dimension(p, origin, before, destination, after) -> (
    if(query(p,'name') == '{name}', (
        global_moves += 1;
        global_step = [global_moves, before, after, query(p,'dimension'), destination:1]
    ))
);
""")

    def issue(command):
        operator['send'](operator['ids']['SERVERBOUND_CHAT_COMMAND'], operator['string'](command))

    def value(expression, expected, pending=None):
        utf = operator['utf']
        deadline = time.monotonic() + 6
        while True:
            message = operator['chat'](expression, ' = ')
            if b'\x08' + utf('text') + utf(expected) in message:
                return
            # Scarpet callbacks can wait for the main thread during cold chunk generation.
            # Only the exact preceding state is allowed while waiting, never a wrong/duplicate event.
            assert (pending is not None and time.monotonic() < deadline
                    and b'\x08' + utf('text') + utf(pending) in message), (expression, expected, message[-360:])

    chat = operator['chat']
    try:
        value(f"script run player('{name}')", 'null')
        chat(f'script load {app}', app + ' app loaded')
        try:
            chat(f'player {name} spawn', name)
            value(f"script run query(player('{name}'),'dimension')", 'overworld')
            issue(f'gamemode spectator {name}')
            value(f"script run query(player('{name}'),'gamemode')", 'spectator')
            before = 'overworld'
            previous = '[]'
            for number, after in enumerate(('the_nether', 'the_end', 'overworld'), 1):
                issue(f'execute in minecraft:{after} run teleport {name} 20 74 20')
                issue(f'execute in minecraft:{after} run teleport {name} 21 74 20')
                step = f'[{number}, {before}, {after}, {after}, 74]'
                value(f'script in {app} run global_step', step, pending=previous)
                value(f"script run p=player('{name}'); [query(p,'x'),query(p,'gamemode')]", '[21.5, spectator]')
                value(f"script run length(filter(player('all'),query(_,'name')=='{name}'))", '1')
                previous, before = step, after
            issue(f'gamemode survival {name}')
            value(f"script run p=player('{name}'); [query(p,'gamemode'),query(p,'flying')]", '[survival, false]')
            value(f'script in {app} run global_step', previous)
        finally:
            issue(f'player {name} kill')
            chat(f'script unload {app}', app)
            value(f"script run game_tick(); player('{name}')", 'null')
    finally:
        file.unlink()
    print('PASS Carpet bot crossed Nether, End and Overworld with one Scarpet event per crossing and no duplicates')


op = connect('CarpetTester')
try:
    check_bot(op)
    player = connect(guest)
    try:
        check(player, op)
    finally:
        disconnect(player)
finally:
    disconnect(op)
