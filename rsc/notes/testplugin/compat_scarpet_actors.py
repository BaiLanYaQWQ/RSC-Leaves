"""Check full Scarpet on a loopback-only 26.3 test world with OP CarpetTester."""
import os
import re
import runpy
import sys
import time
from pathlib import Path

port = int(sys.argv[1])
if port == 25565 or not 1024 <= port <= 65535:
    raise SystemExit("An isolated server port is required")
bot = os.environ.get("SCARPET_TEST_BOT")
if bot and not re.fullmatch(r"[A-Za-z0-9_]{1,16}", bot):
    raise SystemExit("SCARPET_TEST_BOT must name an existing Carpet fake player")
sys.argv[1:] = [str(port), "CarpetTester", "_compat_helpers"]
mc = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
chat, utf = mc["chat"], mc["utf"]


def check(expression, expected):
    message = chat("script run " + expression, " = ")
    assert b"\x08" + utf("text") + utf(expected) in message, (expression, expected, message[-320:])
    assert b"Thread failed" not in message and b"Error while evaluating" not in message, message[-320:]


def lookups(name):
    check(f"query(player('{name}'),'name')", name)
    check(f"length(filter(player('all'),query(_,'name')=='{name}'))", "1")
    check(f"query(entity_selector('@a[name={name}]'):0,'name')", name)


def inventory_snapshot():
    # Subscribe before creating the disposable actor. No client handshake is involved.
    name = f"SCInv{time.monotonic_ns() & 0xffffffff:08x}"
    directory = Path(".verify/world/scripts")
    assert directory.is_dir() and not directory.is_symlink()
    app = f"rsc_actor_{name.lower()}"
    file = directory / (app + ".sc")
    with file.open("x", encoding="utf8") as script:
        script.write(f"""__config() -> {{'scope' -> 'global', 'stay_loaded' -> false}};
global_joins = 0; global_jumps = 0; global_leaves = 0; global_reason = '';
global_liftoffs = 0;
__on_player_connects(p) -> if(query(p,'name') == '{name}', global_joins += 1);
__on_player_jumps(p) -> if(query(p,'name') == '{name}', global_liftoffs += 1);
__on_player_disconnects(p, reason) -> (
    if(query(p,'name') == '{name}', (global_leaves += 1; global_reason = reason))
);
__on_statistic(p, category, stat, amount) -> (
    if(stat == 'jump' && category == 'custom' && query(p,'name') == '{name}', global_jumps += amount)
);
""")
    try:
        chat("script load " + app, app + " app loaded")
        try:
            exercise_bot(name, app)
            message = chat(f"script in {app} run [global_joins,global_jumps,global_leaves,global_reason]", " = ")
            assert b"\x08" + utf("text") + utf("[1, 1, 1, command]") in message, message[-320:]
        finally:
            chat("script unload " + app, app)
    finally:
        file.unlink()
    print("PASS one Carpet bot login, jump statistic and logout with command reason; profile stats untouched")


def exercise_bot(name, app):
    check(f"player('{name}')", "null")
    try:
        # The previous client may have been flying. Stand on the fixture's flat grass layer.
        chat(f"player {name} spawn at 12.5 -60 12.5 facing 0 0 in minecraft:overworld in survival", name)
        check(f"p=player('{name}'); [query(p,'gamemode'),query(p,'flying')]", "[survival, false]")
        lookups(name)
        check(f"query(player('{name}'),'on_ground')", "true")
        # Script evaluation suppresses nested events. Schedule the jump on the bot's own tick.
        chat(f"player {name} jump once", name)
        check(f"game_tick(); game_tick(); statistic(player('{name}'),'custom','jump')", "0")
        message = chat(f"script in {app} run [global_joins,global_liftoffs,global_jumps,global_leaves]", " = ")
        assert b"\x08" + utf("text") + utf("[1, 1, 1, 0]") in message, message[-320:]
        check(f"query(entity_id(query(player('{name}'),'uuid')),'name')", name)
        check(f"inventory_get('{name}',0)", "null")
        try:
            check(f"inventory_set('{name}',0,4,'stone')", "null")
            check(f"i=inventory_get('{name}',0); inventory_remove('{name}','stone',1); "
                  f"[i:1,get(i:2,'count'),inventory_get('{name}',0):1]", "[4, 4, 3]")
        finally:
            chat(f"script run inventory_set('{name}',0,0)", " = ")
            check(f"inventory_get('{name}',0)", "null")
    finally:
        mc["send"](mc["ids"]["SERVERBOUND_CHAT_COMMAND"], mc["string"](f"player {name} kill"))
        check(f"game_tick(); player('{name}')", "null")
    print("PASS temporary Carpet player identity, item count and delayed NBT snapshots, cleanup")


try:
    lookups("CarpetTester")
    if bot:
        lookups(bot)
    if os.environ.get("SCARPET_TEST_SPAWN") == "1":
        inventory_snapshot()
    check("query(entity_selector('@s'):0,'name')", "CarpetTester")
    check("query(entity_id(query(player(),'id')),'name')", "CarpetTester")
    check("task_join(task(_() -> query(entity_id(query(player(),'uuid')),'name')))", "CarpetTester")
    check("length(filter(entity_area('player',player(),[2,2,2]),query(_,'name')=='CarpetTester'))", "1")
    check("length(filter(entity_list('player'),query(_,'name')=='CarpetTester'))", "1")
    check("inventory_size('CarpetTester')==inventory_size(player())", "true")
    print("PASS player resolution, selectors, UUID and numeric lookups, spatial queries and inventory")

    bar = f"rsc:actors_{time.monotonic_ns():x}"
    check(f"bossbar('{bar}')", bar)
    try:
        check(f"bossbar('{bar}','visible',false)", "true")
        check(f"bossbar('{bar}','add_player',['CarpetTester'])", "true")
        check(f"query(bossbar('{bar}','players'):0,'name')", "CarpetTester")
        check(f"bossbar('{bar}','players',[])", "true")
        check(f"length(bossbar('{bar}','players'))", "0")
        check(f"task_join(task(_() -> bossbar('{bar}','players','CarpetTester')))", "true")
        check(f"bossbar('{bar}','add_player',player())", "true")
        check(f"length(bossbar('{bar}','players'))", "1")
    finally:
        check(f"bossbar('{bar}','remove')", "true")
    check(f"bossbar('{bar}','players')", "null")
    print("PASS bossbar membership by list, name and entity, background task and cleanup")

    check("task_join(task(_() -> block('stone')))", "stone")
    check("type(block(query(player(),'pos')))", "block")
    check("loaded(query(player(),'pos'))", "true")
    # Use a remote, as-yet ungenerated position in the test world. No explicit loading calls.
    pos = "[26393013,90,-25719631]"
    check(f"[loaded({pos}),loaded_status({pos}),generation_status({pos}),length(chunk_tickets({pos}))]",
          "[false, 0, null, 0]")
    check(f"task_join(task(_() -> is_chunk_generated({pos},true)))", "false")
    check(f"type(biome({pos}))", "string")
    check(f"length(entity_area('player',{pos},[1,1,1]))", "0")
    check(f"game_tick(); [loaded({pos}),loaded_status({pos}),generation_status({pos}),length(chunk_tickets({pos}))]",
          "[false, 0, null, 0]")
    print("PASS block and biome access, no generated chunks or residual tickets after observation")

    check("a=nbt('{n:1}'); put(a,'n',7); b=copy(a); put(a,'n',9); [get(a,'n'),get(b,'n')]", "[9, 7]")
    check("length(filter(map(range(24), task(_() -> get(nbt('{leaf:{v:9}}'),'leaf.v'))), task_join(_)==9))", "24")
    check("t0=time(); game_tick(160); time()-t0>=150", "true")
    check("length(filter(map(range(24), task(_() -> game_tick(180))), task_join(_)))", "24")
    print("PASS NBT copy isolation, parallel path queries and independent concurrent game_tick waits")

    # One task should dock during sleep while the other still needs the owner's named lock.
    check("r=synchronize('actor_sleep',(a=task(_() -> task_dock(41)); "
          "b=task(_() -> task_dock(synchronize('actor_sleep',42))); sleep(500); "
          "[task_completed(a),task_completed(b)])); [r,task_join(a),task_join(b)]", "[[true, false], 41, 42]")
    print("PASS sleep releases the interpreter and retains the script's named lock")

    check("task_join(task(_() -> length(system_info('server_last_tick_times'))))", "100")
    check("length(system_info('world_gamerules'))>0 && system_info('game_view_distance')>0", "true")
    check("task_join(task(_() -> in_dimension(player(),current_dimension())))==current_dimension()", "true")
    check("in_dimension('over_world',current_dimension())", "overworld")
    for bad_world in ("rsc:missing_actors_world", "bad dimension"):
        check(f"try(in_dimension('{bad_world}',0),'unknown_dimension',42)", "42")
    bounds = "~ ~ ~ ~ ~ ~ ~ ~ ~"
    chat(f"script scan {bounds} true", "Expression successful in 1 out of 1 blocks")
    chat(f"script fill {bounds} false minecraft:air", "Affected 0 blocks in 1 block volume")
    print("PASS live diagnostics, missing dimension handling, single-block scan and no-op fill")
finally:
    mc["raw"].close()
    mc["conn"].close()
