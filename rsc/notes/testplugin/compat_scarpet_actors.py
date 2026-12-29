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


def lookups(name):
    check(f"query(player('{name}'),'name')", name)
    check(f"length(filter(player('all'),query(_,'name')=='{name}'))", "1")
    check(f"query(entity_selector('@a[name={name}]'):0,'name')", name)


try:
    lookups("CarpetTester")
    if bot:
        lookups(bot)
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
finally:
    mc["raw"].close()
    mc["conn"].close()
