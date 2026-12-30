"""Run against an isolated 26.3 server with full Scarpet and OP CarpetTester."""
import runpy
import struct
import sys
import time
from pathlib import Path

port = int(sys.argv[1])
if port == 25565 or not 1024 <= port <= 65535:
    raise SystemExit("An isolated server port is required")
sys.argv[1:] = [str(port), "CarpetTester", "_compat_helpers"]
mc = runpy.run_path(str(Path(__file__).with_name("batch2wire.py")))
ids, send, recv, utf, vi, string, read = (mc[key] for key in ("ids", "send", "recv", "utf", "vi", "string", "read"))


def run(expression):
    send(ids["SERVERBOUND_CHAT_COMMAND"], string("script run " + expression))


def observe(expected):
    deadline = time.monotonic() + 8
    messages = []
    while time.monotonic() < deadline:
        key, packet = recv()
        if key == ids["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError(packet.read(250))
        if key == ids["CLIENTBOUND_KEEP_ALIVE"]:
            send(ids["SERVERBOUND_KEEP_ALIVE"], packet.read())
        if key == ids["CLIENTBOUND_PING"]:
            send(ids["SERVERBOUND_PONG"], packet.read())
        if key == ids["CLIENTBOUND_CHUNK_BATCH_FINISHED"]:
            send(ids["SERVERBOUND_CHUNK_BATCH_RECEIVED"], struct.pack(">f", 12.0))
        if key == ids["CLIENTBOUND_PLAYER_POSITION"]:
            teleport, position = read(packet), packet.read(24)
            packet.read(24)
            send(ids["SERVERBOUND_ACCEPT_TELEPORTATION"], vi(teleport) + position + packet.read(8))
            send(ids["SERVERBOUND_PLAYER_LOADED"])
        if key != ids["CLIENTBOUND_SYSTEM_CHAT"]:
            continue
        message = packet.read()
        messages.append(message[:240])
        if b"Error while evaluating" in message or b"command.unknown" in message:
            raise AssertionError(messages[-3:])
        for marker in expected:
            if utf(marker) in message:
                return marker
    raise AssertionError(("Scarpet failed to resume", expected, messages[-5:]))


try:
    key = "scarpet_lock_probe"
    prefix = f"sl{time.monotonic_ns():x}_"
    held, waiting, released, entered, other = [prefix + part for part in ("held", "waiting", "released", "entered", "other")]
    # Run independent interpreter invocations so the owner must reacquire the interpreter
    # between ticks while another invocation waits for the same script lock.
    run(f"synchronize('{key}', synchronize('{key}', 40+2))")
    assert observe(["42"]) == "42"
    run(f"synchronize('{key}', (print('{held}'); loop(12, game_tick()); print('{released}'); 1))")
    observe([held])
    run(f"print('{waiting}'); synchronize('{key}', print('{entered}')); 2")
    run(f"synchronize('{key}_other', print('{other}')); 3")
    remaining = [waiting, released, entered, other]
    seen = []
    while remaining:
        event = observe(remaining)
        seen.append(event)
        remaining.remove(event)
    assert seen.index(waiting) < seen.index(released) < seen.index(entered), seen
    assert seen.index(other) < seen.index(released), seen
    print("PASS Scarpet named lock reentry, suspension, exclusivity and progress on another key")
    run(f"try(synchronize('{key}', throw('probe')), 97)")
    observe(["97"])
    run(f"synchronize('{key}', synchronize(101))")
    observe(["101"])
    print("PASS Scarpet named lock released after throw and default lock remains usable")
finally:
    mc["raw"].close()
    mc["conn"].close()
