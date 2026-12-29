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


def decisions():
    issue('item replace entity @s weapon.mainhand with minecraft:glass 2')
    time.sleep(.2)
    for action, counter in [(7, 'global_swaps'), (5, 'global_drop'), (4, 'global_stack')]:
        act(action, 219, action)
        time.sleep(.35)
        require('if items entity @s weapon.mainhand glass[count=2]')
        value(counter, '1')
    place(219, 10)
    time.sleep(.3)
    require('if block 8 220 8 air')
    value('global_right', '1')
    place(219, 11)
    time.sleep(.35)
    require('if block 8 220 8 glass')
    value('global_right', '2')
    for sequence, counts, expected in [(12, '[1, 0]', 'glass'), (13, '[2, 1]', 'glass'), (14, '[3, 2]', 'air')]:
        act(0, 220, sequence)
        time.sleep(.5)
        require('if block 8 220 8 ' + expected)
        value('[global_click, global_break]', counts)
    chat('tellraw @s "rsc-command-probe"', 'rsc-command-probe')
    value('global_commands', '1')
    print('PASS cancellable swap, single/stack drop, right click, click, real break and command observer')


if mode == 'decisions':
    fixture("""
global_swaps = 0; global_drop = 0; global_stack = 0;
global_right = 0; global_click = 0; global_break = 0; global_commands = 0;
__on_player_swaps_hands(p) -> (global_swaps += 1; 'cancel');
__on_player_drops_item(p) -> (global_drop += 1; 'cancel');
__on_player_drops_stack(p) -> (global_stack += 1; 'cancel');
__on_player_right_clicks_block(p, it, hand, pos, face, hit) -> (global_right += 1; if(global_right == 1, 'cancel'));
__on_player_clicks_block(p, pos, face) -> (global_click += 1; if(global_click == 1, 'cancel'));
__on_player_breaks_block(p, pos) -> (global_break += 1; if(global_break == 1, 'cancel'));
__on_player_command(p, command) -> if(command ~ 'rsc-command-probe', (global_commands += 1; 'cancel'));
""", decisions)
