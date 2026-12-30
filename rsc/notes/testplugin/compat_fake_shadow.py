"""Test the login handoff only on a disposable offline 26.3 loopback world.
Use two disposable whitelisted players named CarpetTester (OP 4) and CarpetGuest.
Run with default commandPlayer ops and realPlayerControlDisabled false.
For the optional COMPAT_SHADOW_VETO=1 case, install a disposable listener that cancels
PlayerKickEvent when the target has the scoreboard tag shadow-veto.
COMPAT_SHADOW_PROBE=1 additionally tests reentry and a temporary file conflict.
Use leavestest.CompatFakeShadowProbe as the standalone test plugin main class.
Create leaves-shadow-test-only in the isolated server directory. Never use a live server.
    python3 -B -u notes/testplugin/compat_fake_shadow.py PORT
"""

import os
import runpy
import struct
import sys
import time
from pathlib import Path

port = int(sys.argv[1])
assert 1024 < port < 65536 and port != 25565
admin, account = "CarpetTester", "CarpetGuest"


def login(name):
    sys.argv = [sys.argv[0], str(port), name, "_compat_helpers"]
    return runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))


def close(mc):
    mc["raw"].close()
    mc["conn"].close()


def packet(mc):
    ids, send = mc["ids"], mc["send"]
    key, data = mc["recv"]()
    if key == ids["CLIENTBOUND_KEEP_ALIVE"]:
        send(ids["SERVERBOUND_KEEP_ALIVE"], data.read())
    elif key == ids["CLIENTBOUND_PING"]:
        send(ids["SERVERBOUND_PONG"], data.read())
    elif key == ids["CLIENTBOUND_CHUNK_BATCH_FINISHED"]:
        send(ids["SERVERBOUND_CHUNK_BATCH_RECEIVED"], struct.pack(">f", 8.0))
    elif key == ids["CLIENTBOUND_PLAYER_POSITION"]:
        tid = mc["read"](data)
        position = data.read(24)
        data.read(24)
        send(ids["SERVERBOUND_ACCEPT_TELEPORTATION"], mc["vi"](tid) + position + data.read(8))
        send(ids["SERVERBOUND_PLAYER_LOADED"])
    return key, data.read()


def send_command(mc, text):
    time.sleep(0.14)
    mc["send"](mc["ids"]["SERVERBOUND_CHAT_COMMAND"], mc["string"](text))


def check(text, *expected, after_save=False):
    send_command(op, text)
    sentinel = "shadow-end-" + str(time.monotonic_ns())
    send_command(op, 'tellraw @s "' + sentinel + '"')
    messages = bytearray()
    marker = False
    until = time.monotonic() + 8
    while time.monotonic() < until:
        key, data = packet(op)
        if key == op["ids"]["CLIENTBOUND_SYSTEM_CHAT"]:
            if sentinel.encode() in data:
                marker = True
            else:
                messages += data
            # AMS acknowledges a permission edit only after the asynchronous save.
            # Wait for its response as well as the marker, without repeating the edit.
            if marker and (not after_save or all(part.encode() in messages for part in expected)):
                break
        if key == op["ids"]["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError((text, data[:200]))
    else:
        raise AssertionError((text, messages[:300]))
    for expected_text in expected:
        assert expected_text.encode() in messages, (text, messages[:420])
    print("PASS", text)
    return messages


def disconnected(mc):
    until = time.monotonic() + 8
    while time.monotonic() < until:
        # The socket is closing. Do not ACK a final plugin teleport sent just before the disconnect.
        key, data = mc["recv"]()
        data = data.read()
        if key == mc["ids"]["CLIENTBOUND_DISCONNECT"]:
            assert b"duplicate_login" in data, data[:200]
            return
    raise AssertionError("shadow did not disconnect the account")


def items(slot, item, count):
    test = f"execute if items entity {account} {slot} minecraft:{item}[count={count}]"
    check(test + ' run tellraw @s "shadow-inventory-ok"', "shadow-inventory-ok")


def player_type(expected):
    code = f"script run query(player('{account}'),'player_type')"
    response = op["chat"](code, " = ")
    assert b"\x08" + op["utf"]("text") + op["utf"](expected) in response, (expected, response[-350:])


def run():
    guest = login(account)
    try:
        player_type("multiplayer")
        check("carpet commandPlayer true", "commandPlayer")
        check("carpet realPlayerControlDisabled true", "realPlayerControlDisabled")
        check("player CarpetGuest shadow")
        check('execute if entity @a[name=CarpetGuest] run tellraw @s "still-online"', "still-online")
        check("carpet realPlayerControlDisabled false", "realPlayerControlDisabled")
        check("execute as CarpetGuest run player CarpetGuest shadow", "No manageable")
        if os.environ.get("COMPAT_SHADOW_VETO"):
            check("tag CarpetGuest add shadow-veto")
            check("player CarpetGuest shadow", "cancelled")
            check('execute if entity @a[name=CarpetGuest] run tellraw @s "veto-ok"', "veto-ok")
            check("tag CarpetGuest remove shadow-veto")
        check("item replace entity CarpetGuest hotbar.0 with minecraft:emerald 7")
        check("item replace entity CarpetGuest hotbar.1 with minecraft:gold_ingot 3")
        check("item replace entity CarpetGuest enderchest.20 with minecraft:diamond 4")
        check("experience set CarpetGuest 8 levels")
        items("hotbar.0", "emerald", 7)
        send_command(guest, "player CarpetGuest shadow")
        disconnected(guest)
        time.sleep(0.7)
        check("player CarpetGuest hotbar 2", "hotbar")
        player_type("shadow")
        check("item replace entity CarpetGuest hotbar.0 with minecraft:emerald 5")
        items("hotbar.0", "emerald", 5)
        close(guest)
        guest = login(account)
        items("hotbar.0", "emerald", 5)
        player_type("multiplayer")
        items("hotbar.1", "gold_ingot", 3)
        items("enderchest.20", "diamond", 4)
        check('execute if entity @a[name=CarpetGuest,level=8] run tellraw @s "xp-ok"', "xp-ok")
        check('execute if entity @a[name=CarpetGuest,nbt={SelectedItemSlot:1}] run tellraw @s "slot-ok"', "slot-ok")
        check("player CarpetGuest shadow", "shadow")
        disconnected(guest)
        time.sleep(0.7)
        check("player CarpetGuest kill", "kill")
        close(guest)
        guest = login(account)
        items("hotbar.0", "emerald", 5)
        check("player CarpetGuest shadow", "shadow")
        disconnected(guest)
        time.sleep(0.7)
        check("item replace entity CarpetGuest hotbar.0 with minecraft:emerald 4")
        check("carpet realPlayerControlDisabled true", "realPlayerControlDisabled")
        time.sleep(0.2)
        check('execute unless entity CarpetGuest run tellraw @s "shadow-ended"', "shadow-ended")
        close(guest)
        guest = login(account)
        items("hotbar.0", "emerald", 4)
        if os.environ.get("COMPAT_SHADOW_PROBE"):
            check("carpet realPlayerControlDisabled false", "realPlayerControlDisabled")
            check("gamemode survival CarpetGuest")
            check("tag CarpetGuest add shadow-probe")
            check("player CarpetGuest shadow", "shadow")
            disconnected(guest)
            time.sleep(0.7)
            check("tag CarpetGuest list", "shadow-checked")
            check("player CarpetGuest hotbar 2", "No manageable")
            close(guest)
            guest = login(account)
            items("hotbar.0", "emerald", 2)
            check("gamemode survival CarpetGuest")
            print("PASS kick and remove reentry, final mode, location, conflict freeze and recovery file")
        print("PASS shadow authorization, UI state, XP, ender chest, login eviction, dismissal and rule disable")
    finally:
        close(guest)
        check("carpet commandPlayer ops")
        check("carpet realPlayerControlDisabled false")


if __name__ == "__main__":
    op = login(admin)
    try:
        run()
    finally:
        close(op)
