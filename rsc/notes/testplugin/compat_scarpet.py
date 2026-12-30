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
        chat('script unload rsc_events', 'Removed rsc_events app')
        issue('item replace entity @s weapon.mainhand with air')
        send(ids['SERVERBOUND_SET_CARRIED_ITEM'], struct.pack('>h', 0))
        for y in range(219, 222):
            issue('setblock 8 ' + str(y) + ' 8 air')
        teleport('8.5 -60 8.5')  # The disposable flat world's surface, not suspended above it.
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


def entity_id(tag):
    import re
    message = chat("script run query(entity_selector('@e[tag=" + tag + ",limit=1]'):0,'id')", ' = ')
    matches = re.findall(b'\x08\x00\x04text..([0-9]+)\x00', message)
    assert matches, message[-470:]
    return int(matches[-1])


def interact(entity):
    # The low-precision encoding of Vec3.ZERO takes one byte.
    send(ids['SERVERBOUND_INTERACT'], vi(entity) + vi(0) + bytes([0, 0]))


def interactions():
    require('if block 8 219 10 air unless entity @e[tag=rsc_sc_cow]')
    try:
        issue('setblock 8 219 10 stone')
        issue('gamemode survival')
        issue('item replace entity @s weapon.mainhand with glass 2')
        time.sleep(.25)
        for seq, expected, count, events in [(14, 'air', 2, '[1, 1, 0]'), (15, 'glass', 1, '[2, 2, 1]')]:
            place(219, seq)
            time.sleep(.55)
            require(f'if block 8 220 8 {expected} if items entity @s weapon.mainhand glass[count={count}]')
            value('[global_right, global_attempt, global_post]', events)
        value('global_hand', 'mainhand')
        value('global_pos', '[8, 220, 8]')
        issue('setblock 8 220 8 air')
        time.sleep(.22)
        place(219, 16)
        issue('item replace entity @s weapon.mainhand with bucket')
        time.sleep(.75)
        value('[global_right, global_attempt, global_post]', '[3, 3, 1]')
        require('if block 8 220 8 air if items entity @s weapon.mainhand bucket')
        print('PASS placement cancel/allow, survival consumption, post-event count and stale hand rejection')
        issue('summon cow 8.5 220 8.5 {NoAI:1b,Silent:1b,Tags:["rsc_sc_cow"]}')
        time.sleep(.4)
        require('if entity @e[tag=rsc_sc_cow]')
        target = entity_id('rsc_sc_cow')
        for count, expected in [(1, 'bucket'), (2, 'milk_bucket')]:
            interact(target)
            time.sleep(.5)
            value('global_interactions', str(count))
            value('global_interact_hand', 'mainhand')
            require('if items entity @s weapon.mainhand ' + expected)
        print('PASS player_interacts_with_entity cancel/allow and cow milking without duplicate interaction')
    finally:
        issue('kill @e[type=cow,tag=rsc_sc_cow]')
        issue('gamemode creative')
        issue('setblock 8 219 10 air')


if mode == 'interactions':
    fixture("""
global_right = 0; global_attempt = 0; global_post = 0; global_hand = null; global_pos = null;
global_interactions = 0; global_interact_hand = null;
__on_player_right_clicks_block(p, it, hand, block, face, hit) -> global_right += 1;
__on_player_placing_block(p, item, hand, block) -> (
    global_attempt += 1; global_hand = hand; global_pos = pos(block);
    if(global_attempt == 1, 'cancel', global_attempt == 3, sleep(500))
);
__on_player_places_block(p, item, hand, block) -> global_post += 1;
__on_player_interacts_with_entity(p, target, hand) -> (
    global_interactions += 1; global_interact_hand = hand;
    if(global_interactions == 1, 'cancel')
);
""", interactions)


def respawn():
    issue('kill @s')
    deadline = time.monotonic() + 9
    killed = False
    while time.monotonic() < deadline:
        packet, data = recv()
        if packet == ids['CLIENTBOUND_KEEP_ALIVE']:
            send(ids['SERVERBOUND_KEEP_ALIVE'], data.read())
        if packet == ids['CLIENTBOUND_DISCONNECT']:
            raise AssertionError(data.read(250))
        if packet == ids['CLIENTBOUND_PLAYER_COMBAT_KILL']:
            killed = True
            time.sleep(.35)
            send(ids['SERVERBOUND_CLIENT_COMMAND'], vi(0))
        if packet == ids['CLIENTBOUND_PLAYER_POSITION'] and killed:
            tid = read(data)
            xyz = data.read(24)
            data.read(24)
            send(ids['SERVERBOUND_ACCEPT_TELEPORTATION'], vi(tid) + xyz + data.read(8))
            send(ids['SERVERBOUND_PLAYER_LOADED'])
            return
    raise AssertionError(('respawn timed out', killed))


def damage():
    require('if block 8 219 10 air unless entity @e[tag=rsc_sc_damage]')
    sel = '@e[type=cow,tag=rsc_sc_damage,limit=1]'
    try:
        issue('setblock 8 219 10 stone')
        issue('summon cow 8.5 220 8.5 {NoAI:1b,Silent:1b,Tags:["rsc_sc_damage"]}')
        issue('gamemode survival')
        value("modify(player(),'hunger',11);modify(player(),'health',20);1", '1')
        value(f"watch(entity_selector('{sel}'):0)", '1')
        for count, expected in [(1, '20'), (2, '17')]:
            issue('damage @s 3 generic')
            time.sleep(.73)
            value('global_taken', str(count))
            value("query(player(),'health')", expected)
        value('global_took_amount', '3')
        print('PASS player_takes_damage cancel/allow and real health update')
        for count, expected in [(1, '10'), (2, '8'), (3, '0')]:
            amount = 12 if count == 3 else 2
            issue(f'damage {sel} {amount} player_attack by @s')
            time.sleep(.73)
            value('[global_dealt, global_hits]', f'[{count}, {count}]')
            if count < 3:
                value(f"query(entity_selector('{sel}'):0,'health')", expected)
        value('[global_death, global_last]', '[1, 12]')
        time.sleep(.75)
        value('global_removed', '1')
        print('PASS player_deals_damage cancel/allow, entity on_damaged, on_death and on_removed')
        respawn()
        time.sleep(.55)
        value('[global_dies, global_respawns]', '[1, 1]')
        print('PASS accepted player death and client respawn')
    finally:
        issue('gamemode creative')
        issue('kill @e[type=cow,tag=rsc_sc_damage]')
        issue('setblock 8 219 10 air')
        issue("script run modify(player(),'hunger',20);modify(player(),'health',20)")


if mode == 'damage':
    fixture("""
global_taken = 0; global_took_amount = 0; global_dealt = 0; global_hits = 0; global_last = 0;
global_death = 0; global_removed = 0; global_dies = 0; global_respawns = 0;
__on_player_takes_damage(target, amount, source, attacker) -> (
    if(source == 'generic', (global_taken += 1; global_took_amount = amount; if(global_taken == 1, 'cancel')))
);
__on_player_deals_damage(p, amount, target) -> (global_dealt += 1; if(global_dealt == 1, 'cancel'));
__on_player_dies(p) -> global_dies += 1;
__on_player_respawns(p) -> global_respawns += 1;
_hit(e, amount, source, attacker) -> (global_hits += 1; global_last = amount);
_dead(e, cause) -> global_death += 1;
_removed(e) -> global_removed += 1;
watch(e) -> (
    entity_event(e, 'on_damaged', '_hit');
    entity_event(e, 'on_death', '_dead');
    entity_event(e, 'on_removed', '_removed');
    1
);
""", damage)


def explosions():
    require('unless entity @e[tag=rsc_sc_blast]')
    try:
        issue('setblock 8 220 8 glass')
        issue('summon cow 9.5 220 8.5 {NoGravity:1b,NoAI:1b,Silent:1b,Tags:["rsc_sc_blast"]}')
        for attempt in [1, 2]:
            issue('summon tnt 8.5 220.5 8.5 {fuse:4s,explosion_power:2.0f,NoGravity:1b,Tags:["rsc_sc_blast"]}')
            time.sleep(.86)
            value('[global_attempt, global_outcome]', f'[{attempt}, {attempt-1}]')
            if attempt == 1:
                require('if block 8 220 8 glass if entity @e[type=cow,tag=rsc_sc_blast]')
                value("query(entity_selector('@e[tag=rsc_sc_blast,type=cow,limit=1]'):0,'health')", '10')
            else:
                require('if block 8 220 8 air')
                value('[global_power, global_glass, global_targets > 0]', '[2, true, true]')
        print('PASS native TNT cancellation protects blocks and entities, accepted outcome includes both')
        issue('setblock 8 220 8 glass')
        # Direct command evaluation suppresses nested events. Independent tasks can publish events.
        value("create_explosion(8.5,220.5,8.5,2,'keep')", 'true')
        value('[global_attempt, global_outcome]', '[2, 1]')
        require('if block 8 220 8 glass')
        for attempt in [3, 4]:
            value("task_join(task(_() -> create_explosion(8.5,220.5,8.5,2,'destroy')))", 'true')
            value('[global_attempt, global_outcome]', f'[{attempt}, {1 if attempt == 3 else 2}]')
            require('if block 8 220 8 ' + ('glass' if attempt == 3 else 'air'))
        value('[global_power, global_glass, global_mode]', '[2, true, destroy]')
        issue('setblock 8 220 8 glass')
        value("task_join(task(_() -> create_explosion(8.5,220.5,8.5,2,'keep')))", 'true')
        value('[global_attempt, global_outcome, global_glass, global_mode]', '[5, 3, false, keep]')
        require('if block 8 220 8 glass')
        print('PASS script explosion cancellation, completed destroy/keep outcomes and preserved blocks')
    finally:
        issue('kill @e[tag=rsc_sc_blast]')


if mode == 'explosions':
    fixture("""
global_attempt = 0; global_outcome = 0; global_glass = false;
global_power = 0; global_targets = 0; global_mode = '';
__on_explosion(pos, power, direct, attacker, mode, fire) -> (
    global_attempt += 1; if(global_attempt == 1 || global_attempt == 3, 'cancel')
);
__on_explosion_outcome(pos, power, direct, attacker, mode, fire, blocks, entities) -> (
    global_outcome += 1; global_mode = mode; global_power = power;
    global_glass = length(filter(blocks, _ == 'glass')) > 0; global_targets = length(entities)
);
""", explosions)


def vetoes():
    require('if block 8 219 10 air unless entity @e[tag=rsc_sc_guard]')
    operations = ['click', 'place', 'entity', 'damage', 'death']
    for key in operations:
        require(f'unless entity @s[tag=rsc_seen_{key}] unless entity @s[tag=rsc_probe_{key}]')
    try:
        issue('setblock 8 219 10 stone')
        issue('gamemode survival')
        value("modify(player(),'hunger',11);modify(player(),'health',20);1", '1')
        for key in operations[:-1]:
            issue('tag @s add rsc_probe_' + key)
        issue('item replace entity @s weapon.mainhand with glass 2')
        time.sleep(.24)
        place(219, 17)
        time.sleep(.6)
        require('if block 8 220 8 air if items entity @s weapon.mainhand glass[count=2]')
        value('[global_attempt, global_post]', '[1, 0]')
        issue('summon cow 8.5 220 8.5 {NoAI:1b,Silent:1b,Tags:["rsc_sc_guard"]}')
        issue('item replace entity @s weapon.mainhand with bucket')
        interact(entity_id('rsc_sc_guard'))
        time.sleep(.42)
        require('if items entity @s weapon.mainhand bucket')
        value('global_interactions', '0')
        issue('damage @s 3 generic')
        time.sleep(.55)
        value("[global_hits,query(player(),'health')]", '[0, 20]')
        issue('tag @s remove rsc_probe_damage')
        issue('tag @s add rsc_probe_death')
        issue('kill @s')
        time.sleep(.8)
        value("[global_deaths,query(player(),'health')]", '[0, 13]')
        for key in operations:
            require(f'if entity @s[tag=rsc_seen_{key}] unless entity @s[tag=rsc_duplicate_{key}]')
        print('PASS Bukkit vetoes, one event per action, no false placement or death callbacks')
    finally:
        for key in operations:
            for tag in ['probe', 'seen', 'duplicate']:
                issue(f'tag @s remove rsc_{tag}_{key}')
        issue('kill @e[type=cow,tag=rsc_sc_guard]')
        issue('gamemode creative')
        issue('setblock 8 219 10 air')
        issue("script run modify(player(),'hunger',20);modify(player(),'health',20)")


if mode == 'vetoes':
    fixture("""
global_attempt = 0; global_post = 0; global_interactions = 0; global_hits = 0; global_deaths = 0;
__on_player_placing_block(p, item, hand, block) -> global_attempt += 1;
__on_player_places_block(p, item, hand, block) -> global_post += 1;
__on_player_interacts_with_entity(p, target, hand) -> global_interactions += 1;
__on_player_takes_damage(target, amount, source, attacker) -> global_hits += 1;
__on_player_dies(target) -> global_deaths += 1;
""", vetoes)
