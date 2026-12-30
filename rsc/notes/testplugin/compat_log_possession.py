"""Only use with a disposable offline 26.3 loopback server, an OP named CarpetTester and an unused AttachProbe.
Run at the workspace root after applying the source patches. Does not require a modded client.
    python3 -B -u notes/testplugin/compat_log_possession.py PORT
To also exercise a whitelisted CarpetGuest, temporary commandPossession toggles and disconnects,
use COMPAT_POSSESSION_EXTENDED=1 with the default commandPossession ops setting. Set COMPAT_POSSESSION_ALIAS=1
with default commandPlayer ops and the extended flow for /player <name> attach and sender checks.
For COMPAT_POSSESSION_REENTRY=1 use the standalone leavestest.CompatLogPossessionFixture
plugin, register armpossession in its plugin.yml and start with -Dcarpet.possession.fixture=true.
This mode requires a whitelisted loopback server, commandPossession ops and AttachProbe
with an optional numeric suffix. It intentionally disconnects the disposable operator once.
"""
import hashlib
import os
import runpy
import struct
import sys
import time
import uuid
from pathlib import Path

port = int(sys.argv[1])
assert port != 25565
alias = bool(os.environ.get("COMPAT_POSSESSION_ALIAS"))
account, bot = "CarpetTester", os.environ.get("COMPAT_POSSESSION_BOT", "AttachProbe")
assert bot.isascii() and bot.isalnum() and len(bot) <= 16 and bot != account
sys.argv = [sys.argv[0], str(port), account, "_compat_helpers"]
mc = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
ids, send, recv, vi, read, string = (mc[key] for key in ("ids", "send", "recv", "vi", "read", "string"))
offline = uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + account).encode()).digest(), version=3).bytes


def issue(text):
    time.sleep(0.14)
    send(ids["SERVERBOUND_CHAT_COMMAND"], string(text))


def play():
    key, data = recv()
    if key == ids["CLIENTBOUND_DISCONNECT"]:
        raise ValueError(data.read(380))
    if key == ids["CLIENTBOUND_KEEP_ALIVE"]:
        send(ids["SERVERBOUND_KEEP_ALIVE"], data.read())
    elif key == ids["CLIENTBOUND_PING"]:
        send(ids["SERVERBOUND_PONG"], data.read())
    elif key == ids["CLIENTBOUND_CHUNK_BATCH_FINISHED"]:
        send(ids["SERVERBOUND_CHUNK_BATCH_RECEIVED"], struct.pack(">f", 12.0))
    elif key == ids["CLIENTBOUND_PLAYER_POSITION"]:
        tid = read(data)
        position = data.read(24)
        data.read(24)
        send(ids["SERVERBOUND_ACCEPT_TELEPORTATION"], vi(tid) + position + data.read(8))
        send(ids["SERVERBOUND_PLAYER_LOADED"])
    return key, data.read()


def check(text, *expected):
    issue(text)
    sentinel = "compat-end-" + str(time.monotonic_ns())
    issue('tellraw @s "' + sentinel + '"')
    messages = bytearray()
    until = time.monotonic() + 8
    while time.monotonic() < until:
        key, data = play()
        if key == ids["CLIENTBOUND_SYSTEM_CHAT"]:
            if sentinel.encode() in data:
                break
            messages += data
        if key == ids["CLIENTBOUND_START_CONFIGURATION"]:
            raise AssertionError(("unexpected switch", text, messages[:500]))
    else:
        raise AssertionError((text, messages[:500]))
    for value in expected:
        assert value.encode() in messages, (text, value, messages[:500])
    print("PASS", text, len(messages))
    return messages


def switch(text, attaching, zh=False):
    confirmation = ("已附身到" if attaching else "已解除对").encode() if zh else (b"attached" if attaching else b"detached")
    issue(text)
    messages = bytearray()
    until = time.monotonic() + 10
    while time.monotonic() < until:
        key, data = play()
        if key == ids["CLIENTBOUND_START_CONFIGURATION"]:
            print("START", text)
            send(ids["SERVERBOUND_CONFIGURATION_ACKNOWLEDGED"])
            break
        if key == ids["CLIENTBOUND_SYSTEM_CHAT"]:
            messages += data
    else:
        raise AssertionError((text, "no start", messages[:500]))
    while time.monotonic() < until:
        key, data = recv()
        if key == 2:
            raise ValueError(data.read(400))
        if key == 4:
            send(4, data.read())
        elif key == 3:
            send(3)
            break
    else:
        raise AssertionError((text, "no finish"))
    entity_id = None
    positioned = confirmed = tab = False
    chunks = 0
    owner = bot if attaching else account
    until = time.monotonic() + 20
    while time.monotonic() < until:
        key, data = play()
        if key == ids["CLIENTBOUND_LOGIN"]:
            entity_id = struct.unpack(">i", data[:4])[0]
        elif key == ids["CLIENTBOUND_PLAYER_INFO_UPDATE"]:
            tab = tab or offline + string(owner) in data
        elif key == ids["CLIENTBOUND_PLAYER_POSITION"]:
            positioned = True
        elif key == ids["CLIENTBOUND_LEVEL_CHUNK_WITH_LIGHT"]:
            chunks += 1
        elif key == ids["CLIENTBOUND_SYSTEM_CHAT"]:
            messages += data
            confirmed = confirmed or confirmation in data.lower()
        if entity_id is not None and tab and positioned and confirmed and chunks > 0:
            print("PASS", text, "id", entity_id, "tab", owner, "chunks", chunks, "teleport acknowledged")
            return entity_id
    raise AssertionError((text, entity_id, tab, positioned, confirmed, chunks, messages[:800]))


def speed_ping(expected):
    utf = mc['utf']
    channel = string("tiscm:network/v1")
    key = "speed_test_ping"
    capabilities = "supported_s2c_packets"
    send(ids["SERVERBOUND_CUSTOM_PAYLOAD"], channel + string(capabilities) + b"\x0a\x09" + utf(capabilities)
         + b"\x08" + struct.pack(">i", 1) + utf(key) + b"\x00")
    magic = struct.pack(">q", time.monotonic_ns())
    send(ids["SERVERBOUND_CUSTOM_PAYLOAD"], channel + string(key) + b"\x0a\x08" + utf("type") + utf("ping")
         + b"\x04" + utf("magic") + magic + b"\x00")
    marker = "ping-end-" + str(time.monotonic_ns())
    issue('tellraw @s "' + marker + '"')
    replies = 0
    until = time.monotonic() + 8
    while time.monotonic() < until:
        packet, data = play()
        if packet == ids["CLIENTBOUND_CUSTOM_PAYLOAD"] and data.startswith(channel + string(key)):
            assert utf("pong") in data and magic in data, data[:160]
            replies += 1
        if packet == ids["CLIENTBOUND_SYSTEM_CHAT"] and marker.encode() in data:
            assert replies == expected, ("speed_test_ping", expected, replies)
            print("PASS speed_test_ping replies", replies)
            return
    raise AssertionError(("missing speed test barrier", replies))


def slot(player, value, label):
    check('execute if data entity ' + player + ' {SelectedItemSlot:' + str(value) + '} run tellraw @s "' + label + '"', label)


def guest_denied():
    guest = os.environ.get("COMPAT_LOG_GUEST", "CarpetGuest")
    assert guest.isalnum() and guest != account
    previous = sys.argv[2]
    sys.argv[2] = guest
    try:
        other = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
    finally:
        sys.argv[2] = previous
    try:
        commands = ["possession attach " + bot, "possess " + bot, "possess attach " + bot]
        if alias:
            commands.append("player " + bot + " attach")
            check("carpet commandPlayer true", "commandPlayer")
        for command in commands:
            other["send"](ids["SERVERBOUND_CHAT_COMMAND"], string(command))
            until = time.monotonic() + 8
            while time.monotonic() < until:
                key, packet = other["recv"]()
                if key == ids["CLIENTBOUND_KEEP_ALIVE"]:
                    other["send"](ids["SERVERBOUND_KEEP_ALIVE"], packet.read())
                elif key == ids["CLIENTBOUND_SYSTEM_CHAT"] and b"fake" in packet.read():
                    print("PASS non-owner guest denied", command)
                    break
                elif key in (ids["CLIENTBOUND_DISCONNECT"], ids["CLIENTBOUND_START_CONFIGURATION"]):
                    raise AssertionError(("unexpected guest response", key, packet.read(300)))
            else:
                raise AssertionError("guest error not received")
        if alias:
            for command in commands + ["possession detach", "possess detach"]:
                check("execute as " + guest + " run " + command, "commands.generic.permission")
            print("PASS sender checks on attach, alias and detach")
    finally:
        other["raw"].close()
        other["conn"].close()
        if alias:
            check("carpet commandPlayer ops", "commandPlayer")


def reconnect():
    global mc, send, recv
    mc["raw"].close()
    mc["conn"].close()
    time.sleep(0.7)
    mc = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
    send, recv = mc["send"], mc["recv"]
    check("player list", bot)


def dropped_configuration():
    issue("possession attach " + bot)
    until = time.monotonic() + 8
    while time.monotonic() < until:
        key, data = play()
        if key == ids["CLIENTBOUND_START_CONFIGURATION"]:
            send(ids["SERVERBOUND_CONFIGURATION_ACKNOWLEDGED"])
            while time.monotonic() < until:
                key, data = recv()
                if key == 3:
                    reconnect()
                    print("PASS reconnect after dropping a configuration exchange")
                    return
                if key == 4:
                    send(4, data.read())
                if key == 2:
                    raise ValueError(data.read(300))
    raise AssertionError("configuration exchange not reached")


def reentry():
    command = "possession attach " + bot
    alternate = "player " + bot + " attach" if alias else command
    check("armpossession detach " + bot, "armed-detach")
    check(command, "reentered-detach", "cancelled")
    check("possession detach", "attached")
    try:
        check("armpossession revoke " + bot, "armed-revoke")
        check(alternate, "reentered-revoke", "cancelled")
    finally:
        check("carpet commandPossession ops", "commandPossession")
    check("possession detach", "attached")
    check("armpossession kick " + bot, "armed-kick")
    issue(command)
    until = time.monotonic() + 8
    while time.monotonic() < until:
        try:
            key, data = play()
        except ValueError as error:
            assert b"fixture-disconnect" in error.args[0], error
            break
        if key == ids["CLIENTBOUND_START_CONFIGURATION"]:
            raise AssertionError("kicked account received a reconfiguration")
    else:
        raise AssertionError("missing disconnect")
    reconnect()
    check("possession detach", "attached")
    check("armpossession remove " + bot, "armed-remove")
    check(alternate, "reentered-remove", "cancelled")
    assert bot.encode() not in check("player list")
    check("player " + bot + " spawn", bot)
    print("PASS inventory-close detach, permission change, disconnect and target removal before configuration")


def run():
    assert bot.encode() not in check("player list")
    check("possession attach " + account, "fake")
    check("possession detach", "attached")
    # Choose a different selected slot than the real player. Never alter the account inventory.
    initial = None
    for n in range(9):
        key = "account-slot-" + str(n)
        if key.encode() in check('execute if data entity @s {SelectedItemSlot:' + str(n) + '} run tellraw @s "' + key + '"'):
            initial = n
            break
    assert initial is not None
    target = (initial + 4) % 9
    created = attached = changed = False
    tis_enabled = False
    try:
        check("player " + bot + " spawn", bot)
        created = True
        check("player list", bot)
        if os.environ.get("COMPAT_POSSESSION_REENTRY"):
            reentry()
        check("carpet tiscmNetworkProtocol true", "tiscmNetworkProtocol")
        tis_enabled = True
        speed_ping(1)
        body_id = switch("possession attach " + bot, True)
        attached = True
        speed_ping(0)
        check('execute if entity @s[name=' + account + '] run tellraw @s "sender-ok"', "sender-ok")
        check("possession attach " + bot, "attach")
        send(ids["SERVERBOUND_SET_CARRIED_ITEM"], struct.pack(">h", target))
        send(ids["SERVERBOUND_CLIENT_TICK_END"])
        slot(bot, target, "body-ok")
        slot("@s", initial, "account-ok")
        account_id = switch("possession detach", False)
        attached = False
        assert account_id != body_id
        speed_ping(1)
        check("carpet tiscmNetworkProtocol false", "tiscmNetworkProtocol")
        tis_enabled = False
        slot(bot, target, "body-after")
        slot("@s", initial, "account-after")
        for command in ("possess " + bot, "carpet:possess attach " + bot):
            assert switch(command, True) == body_id
            attached = True
            assert switch("possess detach", False) == account_id
            attached = False
        if os.environ.get("COMPAT_POSSESSION_EXTENDED"):
            changed = True
            check("carpet commandPossession true", "commandPossession")
            guest_denied()
            send(ids["SERVERBOUND_CLIENT_INFORMATION"], mc["client_info"]("zh_cn"))
            check("possession detach", "你当前没有附身到假人")
            command = "execute as @s at @s run player " + bot + " attach" if alias else "possession attach " + bot
            assert switch(command, True, zh=True) == body_id
            attached = True
            assert switch("carpet commandPossession false", False, zh=True) == account_id
            attached = False
            send(ids["SERVERBOUND_CLIENT_INFORMATION"], mc["client_info"]("en_us"))
            check("carpet commandPossession ops", "commandPossession")
            changed = False
            dropped_configuration()
            command = "player " + bot + " attach" if alias else "possession attach " + bot
            assert switch(command, True) == body_id
            reconnect()
            print("PASS account rejoined after disconnecting during active possession")
        assert switch("possession attach " + bot, True) == body_id
        attached = True
        restored = switch("player " + bot + " kill", False)
        assert restored != body_id
        if not os.environ.get("COMPAT_POSSESSION_EXTENDED"):
            assert restored == account_id
        created = attached = False
        assert bot.encode() not in check("player list")
        slot("@s", initial, "account-restored")
        check("possession detach", "attached")
    finally:
        if attached:
            issue("possession detach")
            time.sleep(0.35)
        if tis_enabled:
            issue("carpet tiscmNetworkProtocol false")
        if changed:
            issue("carpet commandPossession ops")
        if created:
            issue("player " + bot + " kill")
            time.sleep(0.3)
    print("PASS account command identity, bot-only inventory input, repeated reconfiguration and forced return on removal")


try:
    run()
finally:
    mc["conn"].close()
