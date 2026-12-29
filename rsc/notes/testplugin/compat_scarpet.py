"""End-to-end Scarpet events against an isolated offline flat server on loopback.

Run python3 notes/testplugin/compat_scarpet.py PORT events using the disposable
CarpetTester OP. Only use the test world's empty fixture at 8 219 8.
"""
from pathlib import Path
import runpy
import struct
import sys
import time

port, mode = int(sys.argv[1]), sys.argv[2]
if port == 25565 or not 1024 <= port <= 65535 or not Path('.verify/carpet/general.yml').is_file():
    raise SystemExit('use the disposable loopback workspace')
name = 'CarpetTester'
sys.argv[1:] = [str(port), name, '_compat_helpers']
mc = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
ids, send, recv = mc['ids'], mc['send'], mc['recv']
utf, vi, string, read = mc['utf'], mc['vi'], mc['string'], mc['read']
chat = mc['chat']
directory = Path('.verify/world/scripts')
assert directory.is_dir() and not directory.is_symlink()
app = directory / 'rsc_events.sc'


def issue(command):
    time.sleep(.13)
    send(ids['SERVERBOUND_CHAT_COMMAND'], string(command))


def teleport(destination):
    issue('tp @s ' + destination)
    end = time.monotonic() + 6
    while time.monotonic() < end:
        i, data = recv()
        if i == ids['CLIENTBOUND_KEEP_ALIVE']:
            send(ids['SERVERBOUND_KEEP_ALIVE'], data.read())
        if i == ids['CLIENTBOUND_DISCONNECT']:
            raise AssertionError(data.read(250))
        if i == ids['CLIENTBOUND_PLAYER_POSITION']:
            tid = read(data)
            xyz = data.read(24)
            data.read(24)
            send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'], vi(tid) + xyz + data.read(8))
            return
    raise AssertionError('teleport timed out')


def value(expression, expected):
    result = chat('script in rsc_events run ' + expression, ' = ')
    assert b'\x08' + utf('text') + utf(expected) in result, (expression, result[-390:])


def require(terms):
    issue('execute ' + terms + ' run tellraw @s "rsc-fixture-ok"')
    chat('tellraw @s "rsc-barrier"', 'rsc-barrier', 'rsc-fixture-ok')


def block(y):
    return struct.pack('>Q', (8 << 38) | (8 << 12) | y)


def place(y, sequence):
    send(ids['SERVERBOUND_USE_ITEM_ON'], vi(0) + block(y) + vi(1)
         + struct.pack('>fff??', .5, 1, .5, False, False) + vi(sequence))


def act(action, y, sequence):
    send(ids['SERVERBOUND_PLAYER_ACTION'], vi(action) + block(y) + bytes([1]) + vi(sequence))


def fixture(handlers, exercise):
    require('if block 8 219 8 air if block 8 220 8 air if block 8 221 8 air')
    with app.open('x', encoding='utf8') as script:
        script.write("__config() -> {'scope' -> 'global', 'stay_loaded' -> false};\n" + handlers)
    try:
        chat('script load rsc_events', 'rsc_events app loaded', 'rsc_events app loaded')
        issue('gamemode creative')
        issue('setblock 8 219 8 stone')
        teleport('8.5 220 10.5')
        send(ids['SERVERBOUND_SET_CARRIED_ITEM'], struct.pack('>h', 8))
        time.sleep(.25)
        require('unless items entity @s weapon.mainhand *')
        exercise()
    finally:
        app.unlink()
        issue('script unload rsc_events')
        issue('item replace entity @s weapon.mainhand with air')
        send(ids['SERVERBOUND_SET_CARRIED_ITEM'], struct.pack('>h', 0))
        for y in range(219, 222):
            issue('setblock 8 ' + str(y) + ' 8 air')
        teleport('8 4 8')
        issue('gamemode survival')
        require('if block 8 219 8 air if block 8 220 8 air if block 8 221 8 air')


def events():
    send(ids['SERVERBOUND_PLAYER_INPUT'], b'\x20')
    time.sleep(.25)
    send(ids['SERVERBOUND_PLAYER_INPUT'], b'\0')
    time.sleep(.25)
    send(ids['SERVERBOUND_PUNCH'])
    time.sleep(.4)
    value('global_punch', '1')
    issue('item replace entity @s weapon.mainhand with minecraft:glass 2')
    time.sleep(.15)
    place(219, 1)
    time.sleep(.5)
    require('if block 8 220 8 glass')
    value('[global_slot,global_start,global_end,global_punch,global_blocks]', '[8, 1, 1, 2, 1]')
    mc['message']('rsc-chat-probe', 'rsc-chat-probe')
    time.sleep(.25)
    value('global_chat', 'rsc-chat-probe')
    print('PASS native item slot, sneak, swing, block placement and message events')


if mode == 'events':
    fixture("""
global_slot = -1; global_start = 0; global_end = 0; global_punch = 0; global_blocks = 0; global_chat = '';
__on_player_switches_slot(p, a, b) -> global_slot = b;
__on_player_starts_sneaking(p) -> global_start += 1;
__on_player_stops_sneaking(p) -> global_end += 1;
__on_player_swings_hand(p, hand) -> global_punch += 1;
__on_player_places_block(p, item, hand, block) -> global_blocks += 1;
__on_player_message(p, text) -> global_chat = text;
""", events)
