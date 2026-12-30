"""Exercise AMS using a disposable 26.3 flat server with default AMS settings.

Run python3 notes/testplugin/compat_ams.py PORT from the isolated workspace.
Whitelist the local OP CarpetTester and regular CarpetOther fixtures. Start with language=en_us.
"""
import hashlib
import io
import runpy
import struct
import sys
import time
import uuid
from contextlib import contextmanager
from pathlib import Path

port = int(sys.argv[1])
if not 1024 <= port < 65536 or port == 25565 or not Path('.verify/carpet/general.yml').is_file():
    raise SystemExit('use the isolated loopback test instance')
name = 'CarpetTester'
sys.argv[1:] = [str(port), name, '_compat_helpers']
mc = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
ids, send, recv = mc['ids'], mc['send'], mc['recv']
vi, string, read = mc['vi'], mc['string'], mc['read']
player_id = uuid.UUID(bytes=hashlib.md5(('OfflinePlayer:' + name).encode()).digest(), version=3).bytes
base = 'carpetamsaddition:network/v'
supported = {'handshake_s2c', 'sync_custom_block_hardness', 'update_player_pose_s2c', 'lazy_settings_s2c',
             'client_player_fps_s2c', 'request_client_mod_version_s2c', 'block_hardness_sync_protocol_s2c'}
settings = {'commandAmspDebug': 'ops', 'commandCustomBlockHardness': 'ops',
            'commandSetPlayerPose': 'ops', 'commandGetClientPlayerFps': 'ops',
            'blockHardnessSyncProtocol': 'true'}


def utf(buf):
    return buf.read(read(buf)).decode()


def issue(text):
    time.sleep(0.12)
    send(ids['SERVERBOUND_CHAT_COMMAND'], string(text))


def expect(wire, packet, *parts, reject=()):
    deadline = time.monotonic() + 6
    observed = []
    while time.monotonic() < deadline:
        key, buf = recv()
        if key == ids['CLIENTBOUND_KEEP_ALIVE']:
            send(ids['SERVERBOUND_KEEP_ALIVE'], buf.read())
        elif key == ids['CLIENTBOUND_DISCONNECT']:
            raise AssertionError(buf.read(256))
        elif key == ids['CLIENTBOUND_PLAYER_POSITION']:
            tid = read(buf)
            xyz = buf.read(24)
            buf.read(24)
            send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'], vi(tid) + xyz + buf.read(8))
        elif key in (ids['CLIENTBOUND_SYSTEM_CHAT'], ids['CLIENTBOUND_CUSTOM_PAYLOAD']):
            if key == ids['CLIENTBOUND_SYSTEM_CHAT']:
                channel, tag = 0, 'chat'
            else:
                channel_id = utf(buf)
                if not channel_id.startswith(base):
                    continue
                channel, tag = int(channel_id[-1]), utf(buf)
            data = buf.read()
            observed.append((channel, tag, data[:130]))
            assert tag not in reject, observed
            if channel == wire and tag == packet and all(part.encode() in data for part in parts):
                return io.BytesIO(data)
    raise AssertionError((wire, packet, parts, observed[-7:]))


def check(text, *parts):
    issue(text)
    return expect(0, 'chat', *parts).read()


def custom(wire, packet, body):
    send(ids['SERVERBOUND_CUSTOM_PAYLOAD'], string(base + str(wire)) + string(packet) + body)


def handshake(wire, identity=player_id):
    custom(wire, 'handshake_c2s', string('26.3') + (identity if wire == 1 else b'')
           + vi(len(supported)) + b''.join(map(string, sorted(supported))))


def barrier(*reject):
    mark = 'ack' + str(time.monotonic_ns())
    issue('tellraw @s "' + mark + '"')
    expect(0, 'chat', mark, reject=reject)


def checked_wire(wire):
    prefix = player_id if wire == 1 else b''
    handshake(wire)
    data = expect(wire, 'handshake_s2c')
    assert utf(data) == '26.3' and data.read(1) == b'\0'
    capabilities = {utf(data) for _ in range(read(data))}
    assert 'client_player_fps_s2c' in capabilities and 'handshake_c2s' in capabilities
    assert ('block_hardness_sync_protocol_c2s' in capabilities) == (wire == 2)
    assert not data.read()
    assert expect(wire, 'sync_custom_block_hardness').read() == b'\0'
    assert expect(wire, 'update_player_pose_s2c').read() == b'\0' + player_id
    lazy = expect(wire, 'lazy_settings_s2c')
    if wire == 2:
        assert read(lazy) == 1 and utf(lazy) == 'experimentalMinecartEnabled' and utf(lazy) == 'false'
        handshake(1)
        barrier('handshake_s2c')
    else:
        assert read(lazy) == 0
    assert not lazy.read()
    check('amsp show supportClientList', name)
    issue('getClientPlayerFps ' + name)
    assert expect(wire, 'client_player_fps_s2c').read() == prefix
    custom(wire, 'client_player_fps_c2s', prefix + struct.pack('>i', 137))
    expect(0, 'chat', '137', name)
    issue('customBlockHardness set stone 6.5')
    hardness = expect(wire, 'sync_custom_block_hardness')
    assert read(hardness) == 1
    state = read(hardness)
    assert state > 0 and hardness.read() == struct.pack('>f', 6.5)
    if wire == 2:
        issue('gamemode creative')
        issue('tp @s 5.5 227 5.5')
        issue('setblock 5 226 5 stone')
        barrier()
        pos = (5 << 38) | (5 << 12) | 226
        custom(2, 'block_hardness_sync_protocol_c2s', struct.pack('>Qf', pos, 1.5))
        reply = expect(2, 'block_hardness_sync_protocol_s2c')
        assert read(reply) == state and reply.read() == struct.pack('>f', 6.5)
        custom(2, 'block_hardness_sync_protocol_c2s', struct.pack('>Qf', pos, 6.5))
        barrier('block_hardness_sync_protocol_s2c')
        issue('setblock 5 226 5 air')
    issue('customBlockHardness remove stone')
    assert expect(wire, 'sync_custom_block_hardness').read() == b'\0'
    issue('playerPose ' + name + ' set crouching')
    assert expect(wire, 'update_player_pose_s2c').read() == vi(1) + player_id + string('crouching') + player_id
    issue('playerPose ' + name + ' stop')
    assert expect(wire, 'update_player_pose_s2c').read() == b'\0' + player_id
    print('PASS AMS v' + str(wire), 'identity, capabilities, lazy settings, FPS, hardness and pose')


def rejoin_version():
    target = 'CarpetOther'

    @contextmanager
    def request():
        sys.argv[2] = target
        try:
            client = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
        finally:
            sys.argv[2] = name
        try:
            def payload(tag, body):
                client['send'](ids['SERVERBOUND_CUSTOM_PAYLOAD'], string(base + '2') + string(tag) + body)

            def wait(tag):
                until = time.monotonic() + 8
                while time.monotonic() < until:
                    key, data = client['recv']()
                    if key == ids['CLIENTBOUND_CUSTOM_PAYLOAD'] and utf(data) == base + '2' and utf(data) == tag:
                        return
                    if key == ids['CLIENTBOUND_KEEP_ALIVE']:
                        client['send'](ids['SERVERBOUND_KEEP_ALIVE'], data.read())
                    if key == ids['CLIENTBOUND_DISCONNECT']:
                        raise AssertionError(data.read(260))
                raise AssertionError(('missing AMS packet', tag))

            packet = 'request_client_mod_version_s2c'
            payload('handshake_c2s', string('26.3') + vi(2) + string('handshake_s2c') + string(packet))
            wait('handshake_s2c')
            issue('amsp show clientModVersion ' + target)
            wait(packet)
            expect(0, 'chat', 'awaiting response')
            yield payload
        finally:
            client['raw'].close()
            client['conn'].close()

    with request():
        pass
    time.sleep(.4)
    with request() as reply:
        reply('request_client_mod_version_c2s', string('ams-rejoin-response'))
        expect(0, 'chat', 'ams-rejoin-response', target)
    print('PASS a disconnected AMS version poll cannot consume the replacement session reply')


try:
    check('carpet commandAmspDebug ops', 'Enable amsNetworkProtocol')
    issue('carpet amsNetworkProtocol true')
    expect(2, 'request_handshake_s2c')
    expect(1, 'request_handshake_s2c')
    for rule, value in settings.items():
        check('carpet ' + rule + ' ' + value, rule, value)
    handshake(1, bytes(16))
    barrier('handshake_s2c')
    checked_wire(1)
    checked_wire(2)
    rejoin_version()
    for rule in settings:
        check('carpet ' + rule + ' false', rule, 'false')
    check('carpet amsNetworkProtocol false', 'amsNetworkProtocol', 'false')
    handshake(2)
    barrier('handshake_s2c')
    print('PASS AMS enable guard, v1 fallback, v2 downgrade protection and session reset')
finally:
    for command in ['setblock 5 226 5 air', 'customBlockHardness remove stone', 'playerPose ' + name + ' stop']:
        issue(command)
    for rule in [*settings, 'amsNetworkProtocol']:
        issue('carpet ' + rule + ' false')
    barrier()
