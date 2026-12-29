"""Use only on a fresh, disposable offline loopback flat world with CarpetTester OP4.
The test places blocks near (9,223,7) and removes its test area. Set
config/carpetorgaddition/carpet-org-addition.json to {"enableHiddenFunction":true}
and leave Paper allow-permanent-block-break-exploits false.
    python3 -B -u notes/testplugin/compat_fake_bedrock.py PORT
"""
import time
import compat_fake_shadow as wire


def exercise(name, mode, action):
    check = wire.check
    spawned = False
    try:
        check("fill 6 223 5 7 223 9 stone keep")
        check("setblock 9 223 7 bedrock keep")
        check("setblock 11 223 7 bedrock keep")
        check('execute if block 9 223 7 bedrock if block 11 223 7 bedrock run tellraw @s "bedrock-ready"', "bedrock-ready")
        check(f"player {name} spawn at 7 224 7 facing 0 0 in minecraft:overworld in {mode}", name)
        check("player list", name)
        spawned = True
        for slot, content in enumerate(("diamond_pickaxe", "piston 7", "lever 6")):
            check(f"item replace entity {name} hotbar.{slot} with {content}")
        check(f"playerAction {name} bedrock {action}", "bedrock")
        until = time.monotonic() + 10
        while time.monotonic() < until:
            reply = check('execute unless block 9 223 7 bedrock if block 11 223 7 bedrock run tellraw @s "target-only"')
            if b"target-only" in reply:
                print("PASS full bedrock cycle and neighboring column protection", mode)
                break
        else:
            raise AssertionError((mode, action))
    finally:
        if spawned:
            check(f"playerAction {name} stop")
            check(f"player {name} kill", name)
        check("fill 6 222 5 12 228 11 air")


wire.op = wire.login(wire.admin)
try:
    exercise("BedProbe", "creative", "cuboid 9 223 7 9 223 7")
    exercise("BedSurvProbe", "survival", "cylinder 9 223 7 1 1 true true")
finally:
    wire.close(wire.op)
