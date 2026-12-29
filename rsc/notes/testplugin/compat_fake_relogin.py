"""Observe /playerManager schedule relogin on a disposable 26.3 loopback world.
Run python3 -B -u notes/testplugin/compat_fake_relogin.py PORT with OP CarpetTester and
whitelisted CarpetGuest. COMPAT_RELOGIN_PROBE=1 also requires CompatFakeReloginProbe
and -Dcarpet.relogin.fixture=true to cancel the second creation and first removal.
"""
import hashlib
import io
import os
import time
import uuid

import compat_fake_shadow as wire


def player_info(data):
    """Decode the 26.3 action mask and each offline player entry in protocol order."""
    read = wire.op["read"]
    mask = data.read(1)[0]
    for _ in range(read(data)):
        identity = data.read(16)
        name = listed = None
        if mask & 1:
            name = data.read(read(data)).decode()
            for _ in range(read(data)):
                data.read(read(data))  # property name
                data.read(read(data))  # value
                if data.read(1) == b"\1":
                    data.read(read(data))
        if mask & 2:
            assert data.read(1) == b"\0", "unexpected signed chat session"
        if mask & 4:
            read(data)
        if mask & 8:
            listed = data.read(1) == b"\1"
        if mask & 16:
            read(data)
        if mask & 32:
            assert data.read(1) == b"\0", "unexpected custom TAB display name"
        if mask & 64:
            read(data)
        if mask & 128:
            data.read(1)
        yield identity, name, listed
    assert not data.read()


class Observer:
    def __init__(self, client, name):
        self.client = client
        self.name = name
        digest = hashlib.md5(("Fakeplayer:" + name).encode(), usedforsecurity=False).digest()
        self.uuid = uuid.UUID(bytes=digest, version=3).bytes
        self.entity = None
        self.events = []

    def receive(self):
        key, raw = wire.packet(self.client)
        ids, read, utf = self.client["ids"], self.client["read"], self.client["utf"]
        data = io.BytesIO(raw)
        if key == ids["CLIENTBOUND_DISCONNECT"]:
            raise AssertionError(raw[:200])
        if key == ids["CLIENTBOUND_PLAYER_INFO_UPDATE"]:
            for identity, name, listed in player_info(data):
                if name == self.name:
                    assert self.uuid == identity, (self.name, self.uuid, identity)
                if identity == self.uuid:
                    self.events.append(("update", name, listed))
        elif key == ids["CLIENTBOUND_PLAYER_INFO_REMOVE"]:
            for _ in range(read(data)):
                if data.read(16) == self.uuid:
                    self.events.append("remove")
            assert not data.read()
        elif key == ids["CLIENTBOUND_ADD_ENTITY"]:
            entity = read(data)
            if data.read(16) == self.uuid:
                self.events.append(("spawn", entity))
                self.entity = entity
        elif key == ids["CLIENTBOUND_REMOVE_ENTITIES"]:
            for _ in range(read(data)):
                if read(data) == self.entity:
                    self.events.append(("despawn", self.entity))
        elif key == ids["CLIENTBOUND_SYSTEM_CHAT"]:
            # Component NBT includes the displayed player's hover UUID as an int array.
            # Match typed fields so another player's login and command feedback cannot count.
            if b"\x0b" + utf("uuid") + b"\0\0\0\4" + self.uuid in raw:
                for action in ("joined", "left"):
                    if b"\x08" + utf("translate") + utf("multiplayer.player." + action) in raw:
                        self.events.append(action)
            return raw
        return b""

    def wait(self, expected=None):
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            chat = self.receive()
            if (expected.encode() in chat if expected else self.entity != self.first):
                return
        raise AssertionError((self.name, expected, self.events))


def exercise(name, guest):
    viewer = Observer(guest, name)
    schedule = f"playerManager schedule relogin {name}"
    wire.check(f"player {name} spawn", f"{name} spawned")
    marker = "tab-start-" + str(time.monotonic_ns())
    wire.send_command(wire.op, f'tellraw {wire.account} "{marker}"')
    viewer.wait(marker)
    assert viewer.entity is not None and ("update", name, True) in viewer.events and "joined" in viewer.events, viewer.events
    viewer.first = viewer.entity
    viewer.events.clear()

    wire.check(schedule + " 20", "playerManager 20")
    if name == "TabCycle":
        viewer.wait()
        wire.check(schedule + " stop", "playerManager 1")
    else:
        expected = -1 if name == "TabNoCreate" else viewer.first
        viewer.wait(f"relogin-veto-{name}-{expected}")
    marker = "tab-end-" + str(time.monotonic_ns())
    wire.send_command(wire.op, f'tellraw {wire.account} "{marker}"')
    viewer.wait(marker)
    events = viewer.events
    print(name, viewer.uuid.hex(), events)
    if name == "TabNoCreate":
        assert events.count("remove") == 1 and ("despawn", viewer.first) in events, events
        assert viewer.entity == viewer.first and not any(e[0] in ('spawn', 'update') for e in events), events
        return
    assert not any(event in ("remove", "joined", "left") or event[0] == "update" and event[2] is False for event in events), events
    if name == "TabCycle":
        assert events.index(("despawn", viewer.first)) < events.index(("spawn", viewer.entity)), events
    else:
        assert ("despawn", viewer.first) not in events and viewer.entity == viewer.first, events

    viewer.events.clear()
    wire.check(f"player {name} kill", f"{name} kill")
    wire.send_command(wire.op, f'tellraw {wire.account} "tab-killed"')
    viewer.wait("tab-killed")
    assert events.count("remove") == 1 and ("despawn", viewer.entity) in events and "left" in events, events


wire.op = wire.login(wire.admin)
try:
    guest = wire.login(wire.account)
    try:
        wire.check("carpet fakePlayerSpawnMemoryLeakFix true", "fakePlayerSpawnMemoryLeakFix")
        exercise("TabCycle", guest)
        if os.environ.get("COMPAT_RELOGIN_PROBE") == "1":
            exercise("TabNoCreate", guest)
            exercise("TabNoRemove", guest)
        print("PASS scheduled same-UUID TAB continuity, entity replacement and ordinary removal")
    finally:
        wire.close(guest)
        wire.check("carpet fakePlayerSpawnMemoryLeakFix false", "fakePlayerSpawnMemoryLeakFix")
finally:
    wire.close(wire.op)
