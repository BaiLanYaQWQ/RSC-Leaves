"""Exercise Org's player selectors and quoted commands on a disposable offline 26.3 loopback server.
Whitelist OP CarpetTester and regular CarpetGuest, use default command rules and en_us.
Enable Leaves fake players, hopper counters and Carpet support. No test plugin is needed.
For optional COMPAT_ORG_HIDDEN=1, start with config/carpetorgaddition/carpet-org-addition.json set to
{"enableHiddenFunction":true,"custom_command_name":{"playerAction":["playerAction","pa"],"playerManager":["playerManager","pmgr"],"orange":["orange","orgselect"]}}
Run from the checkout root with python3 -B -u notes/testplugin/compat_org_selectors.py PORT.
"""
import os
import struct
import time

import compat_fake_shadow as wire


def guest_command(guest, text, *expected):
    # The non-operator retains the stock command spam limit on these servers.
    time.sleep(max(0, guest.get("next_org_command", 0) - time.monotonic()))
    guest["next_org_command"] = time.monotonic() + 1.05
    wire.send_command(guest, text)
    marker = "org-end-" + str(time.monotonic_ns())
    wire.send_command(wire.op, f'tellraw {wire.account} "{marker}"')
    result = bytearray()
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        packet, data = wire.packet(guest)
        if packet == guest["ids"]["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError((text, data[:200]))
        if packet == guest["ids"]["CLIENTBOUND_SYSTEM_CHAT"]:
            if marker.encode() in data:
                break
            result += data
    else:
        raise AssertionError((text, result[:420]))
    for token in expected:
        assert token.encode() in result, (text, result[:420])
    print("PASS guest", text)
    return result


def navigation_packet(guest, action):
    channel = guest["string"]("carpet-org-addition:waypoint_" + action)
    end = time.monotonic() + 3
    while time.monotonic() < end:
        packet, data = wire.packet(guest)
        if packet == guest["ids"]["CLIENTBOUND_CUSTOM_PAYLOAD"] and data.startswith(channel):
            return
        if packet == guest["ids"]["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError(data[:200])
    raise AssertionError(("missing navigation packet", action))


def finder_request(guest, expected):
    string = guest["string"]
    channel = string("carpet-org-addition:object_search_task")
    request = struct.pack(">i", 1) + string("block") + string("OrgProbe") + string('{"range":1,"blocks":["minecraft:stone"]}')
    guest["send"](guest["ids"]["SERVERBOUND_CUSTOM_PAYLOAD"], channel + request)
    marker = "finder-end-" + str(time.monotonic_ns())
    wire.send_command(wire.op, f'tellraw {wire.account} "{marker}"')
    messages = bytearray()
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        packet, data = wire.packet(guest)
        if packet == guest["ids"]["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError(data[:200])
        if packet == guest["ids"]["CLIENTBOUND_SYSTEM_CHAT"]:
            if marker.encode() in data:
                break
            messages += data
    else:
        raise AssertionError(("missing Finder barrier", messages[:300]))
    assert (b"Finder OrgProbe" in messages) == (expected == "allowed"), messages[:380]
    assert (b"carpet-org-addition.operation.insufficient_permissions" in messages) == (expected == "denied"), messages[:380]


def live_permissions(guest):
    check = wire.check
    protocol = "leaves config protocol.leaves-carpet-support "
    try:
        check("carpet commandNavigate true", "commandNavigate")
        for level in ("ops", "false"):
            wire.send_command(guest, "navigate blockPos 1234 70 1234")
            navigation_packet(guest, "update")
            check("carpet commandNavigate " + level, "commandNavigate")
            navigation_packet(guest, "clear")
            navigation_packet(guest, "clear")
            guest_command(guest, "navigate stop", "command.")
            check("carpet commandNavigate true", "commandNavigate")
        check("carpet commandFinder true", "commandFinder")
        finder_request(guest, "allowed")
        for level in ("ops", "false"):
            check("carpet commandFinder " + level, "commandFinder")
            finder_request(guest, "denied")
        check(protocol + "false")
        finder_request(guest, "disabled")
        check(protocol + "true")
        finder_request(guest, "denied")
        check("carpet commandFinder true", "commandFinder")
        check("orange permission finder.block false", "finder.block = false")
        finder_request(guest, "denied")
        check("orange permission finder.block true", "finder.block = true")
        finder_request(guest, "allowed")
        print("PASS live navigation permission changes, Finder permission replies and Leaves protocol gate")
    finally:
        check(protocol + "true")
        check("carpet commandNavigate true", "commandNavigate")
        check("carpet commandFinder true", "commandFinder")
        check("orange permission finder.block true", "finder.block = true")


def run():
    check = wire.check
    bot = "OrgSelect"
    selector = f"@p[name={bot}]"
    other = f"@a[name={bot},limit=1]"
    guest = wire.login(wire.account)
    owner_bot = "OrgOwned"
    spawned = saved = owned = False
    try:
        live_permissions(guest)
        check("carpet commandPlayer true", "commandPlayer")
        check("carpet commandPlayerAction true", "commandPlayerAction")
        check("carpet commandPlayerManager true", "commandPlayerManager")
        check("carpet fakePlayerSpawnMemoryLeakFix true", "fakePlayerSpawnMemoryLeakFix")
        check(f"player {bot} spawn", f"{bot} spawned")
        spawned = True
        check(f"playerAction {selector} craft one oak_log", f"{bot} craft_inventory")
        check(f"playerAction {other} info", "is crafting")
        check(f"playerAction @p[name={bot},distance=..128] info", "is crafting")
        check(f"playerAction {bot} info", "is crafting")
        check(f"playerAction @a[name={bot}] stop", "argument.player.toomany")
        check("playerAction @s stop", "argument.entity.notfound.player")
        check(f"playerAction @p[name={wire.account}] stop", "argument.entity.notfound.player")
        check("playerAction @p stop", "argument.entity.notfound.player")

        pref = "itemPickupRangeExpand"
        guest_command(guest, f"orange ruleself {wire.account} {pref}", f"{wire.account} {pref} = ")
        guest_command(guest, f"orange ruleself {wire.admin} {pref} false", "You can only")
        guest_command(guest, f"orange ruleself {bot} {pref} false", "You can only")
        guest_command(guest, "orange permission navigate.death false", "command.")
        guest_command(guest, f"playerAction {selector} stop", "argument.entity.selector.not_allowed")
        guest_command(guest, f"playerAction {bot} stop", "argument.entity.notfound.player")
        guest_command(guest, f"playerManager kill {selector}", "argument.entity.selector.not_allowed")
        guest_command(guest, f"playerManager kill {bot}", "playerManager:")
        check(f"playerAction {bot} info", "is crafting")

        guest_command(guest, f"player {owner_bot} spawn", f"{owner_bot} spawned")
        owned = True
        guest_command(guest, f"playerAction {owner_bot} stop", f"{owner_bot} stop")
        guest_command(guest, f"playerManager safeafk set {owner_bot} 6", "playerManager 1")
        guest_command(guest, f"playerManager safeafk query {owner_bot}", f"SafeAFK {owner_bot} 6.0")
        guest_command(guest, f"orange ruleself {owner_bot} {pref}", f"{owner_bot} {pref} = ")
        check(f"playerAction {other} stop", f"{bot} stop")
        if os.environ.get("COMPAT_ORG_HIDDEN"):
            check(f"pa {selector} plant", f"{bot} plant")
            check(f"pa {other} stop", f"{bot} stop")
            check(f"pa {selector} bedrock cuboid 0 221 0 0 221 0 false false", f"{bot} bedrock")
            check(f"pa {other} stop", f"{bot} stop")
            check(f"pa {selector} bedrock cylinder 0 221 0 1 1 false true", f"{bot} bedrock")
            check(f"pa {other} stop", f"{bot} stop")
            check(f"pmgr safeafk query {other}", f"SafeAFK {bot} -1.0")
            guest_command(guest, f"orgselect ruleself {wire.account} {pref}", f"{wire.account} {pref} = ")
            guest_command(guest, "orgselect permission navigate.death false", "command.")
            guest_command(guest, f"pa {bot} stop", "argument.entity.notfound.player")
            guest_command(guest, f"pmgr kill {bot}", "playerManager:")
        guest_command(guest, f"playerManager kill {owner_bot}", "playerManager 1")
        owned = False
        check(f'playerManager save {selector} "selector test"', "playerManager 1")
        saved = True
        check(f'playerManager modify "{bot}" resave', "playerManager 1")
        check(f"playerManager safeafk set {other} 4.5", "playerManager 1")
        check(f"playerManager safeafk query {bot}", f"SafeAFK {bot} 4.5")
        check(f"playerManager safeafk set {selector} -3", "playerManager 1")
        check(f"playerManager safeafk query {other}", f"SafeAFK {bot} -1.0")
        check(f"playerManager safeafk set {bot} 5", "playerManager 1")
        check(f"playerManager safeafk cancel {other}", "playerManager 1")
        check(f"playerManager safeafk query {selector}", f"SafeAFK {bot} -1.0")
        check(f"playerManager schedule logout {selector} 20 min", "playerManager 1")
        check(f'playerManager schedule cancel "{bot}"', "playerManager 1")
        check(f'playerManager schedule relogin "{bot}" 24000', "playerManager 24000")
        check(f'playerManager schedule relogin "{bot}" stop', "playerManager 1")
        check(f"playerManager kill {other}", "playerManager 1")
        spawned = False

        check('spawn entities "creature" all', "Loaded entities for creature")
        check("track villager BrEeDiNg", "Villager AI tracking: breeding")
        check("track minecraft:villager IRON_GOLEM_SPAWNING", "Villager AI tracking: iron_golem_spawning")
        check("track villager clear", "Villager AI tracking: clear")
        check('counter reset "pink"', "Restarted counter pink")
        check('counter display "pink" "gametick"', "pink")
        check('counter display pink "realtime"', "pink")
        check('counter display "pink" realtime', "pink")
        check('counter display "pink" "badmode"', "Unknown counter time mode")
        check('counter reset "all"', "Restarted all counters")
        print("PASS Org selectors, ownership, self rules, schedules, quoted arguments and AI aspects")
    finally:
        if owned:
            check(f"player {owner_bot} kill")
        if spawned:
            check(f"playerManager schedule cancel {bot}")
            check(f"player {bot} kill")
        if saved:
            check(f"playerManager remove {bot}")
        check("track villager clear")
        check("carpet fakePlayerSpawnMemoryLeakFix false", "fakePlayerSpawnMemoryLeakFix")
        check("carpet commandPlayer ops", "commandPlayer")
        check("carpet commandPlayerAction ops", "commandPlayerAction")
        check("carpet commandPlayerManager ops", "commandPlayerManager")
        wire.close(guest)


if __name__ == "__main__":
    wire.op = wire.login(wire.admin)
    try:
        run()
    finally:
        wire.close(wire.op)
