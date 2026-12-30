"""Exercise rule-controlled commands with two real clients on the disposable gameplay world."""
import io
import sys
import time

from carpet_wire import check_rules, read_tag
from compat_fake_shadow import packet
from compat_rule_sweep import Wire, world


class Client(Wire):
    def __init__(self, port, account='CarpetTester'):
        self.guest = account == 'CarpetGuest'
        self.next_command = 0.0
        super().__init__(port, account)

    def receive(self):
        deadline = time.monotonic() + 10
        while time.monotonic() < deadline:
            kind, raw = packet(self.mc)
            if kind == self.ids['CLIENTBOUND_DISCONNECT']:
                raise AssertionError(raw[:250])
            if kind == self.ids['CLIENTBOUND_CUSTOM_PAYLOAD']:
                data = io.BytesIO(raw)
                if data.read(self.mc['read'](data)) == b'carpet:hello':
                    return data.read()
        raise AssertionError('missing command result')

    def run(self, command, ok=True, contains=()):
        if self.guest:
            # Normal Paper spam protection also counts denied attempts.
            time.sleep(max(0, self.next_command - time.monotonic()))
            self.next_command = time.monotonic() + 1.05
        self.serial += 1
        marker = str(self.serial)
        self.send({'clientCommand': {'id': marker, 'command': command}})
        reply = read_tag(self.receive())['clientCommand']
        assert reply['id'] == marker and (ok is None or (reply['return'] > 0) == ok), (command, reply)
        text = '\n'.join(reply.get('output', ()))
        assert all(term in text for term in contains), (command, contains, text)
        print('PROBE' if ok is None else 'OK' if ok else 'BLOCKED', command, reply['return'])
        return reply


def dig(op):
    def await_air(z):
        until = time.monotonic() + 8
        while time.monotonic() < until:
            if op.run(f'execute if block 12 176 {z} air', None)['return'] > 0:
                return
            time.sleep(0.14)
        raise AssertionError(('fake player did not finish mining', z))

    op.run('fill 12 174 12 12 174 18 stone keep')
    op.run('fill 12 176 15 12 176 16 stone keep')
    op.run('player DigActor spawn at 12.5 175 12.5 facing 0 0 in minecraft:overworld in survival')
    op.run('item replace entity DigActor weapon.mainhand with diamond_pickaxe')
    op.run('player DigActor attack continuous')
    await_air(16)
    op.run('player DigActor stop')
    op.run('execute if block 12 176 15 air')
    op.run('execute if items entity DigActor weapon.mainhand minecraft:diamond_pickaxe[minecraft:damage=2]')
    op.run('execute positioned 12 176 15 if entity @e[type=item,distance=..4,nbt={Item:{id:"minecraft:cobblestone"}}]')
    op.run('setblock 12 176 15 obsidian')
    op.run('player DigActor mine continuous')
    time.sleep(0.35)
    op.run('gamemode spectator DigActor')
    op.run('execute if block 12 176 15 obsidian')
    op.run('setblock 12 176 15 stone')
    time.sleep(0.7)
    op.run('execute if block 12 176 15 stone')
    op.run('execute positioned 12.5 175 12.5 if entity @a[name=DigActor,gamemode=spectator,distance=..0.01]')
    op.run('player DigActor stop')
    op.command('fakePlayerTicksLikeRealPlayer true', 'fakePlayerTicksLikeRealPlayer', 'true')
    op.run('gamemode survival DigActor')
    op.run('player DigActor mine continuous')
    await_air(15)
    op.run('player DigActor stop')
    op.run('execute if items entity DigActor weapon.mainhand minecraft:diamond_pickaxe[minecraft:damage=3]')
    op.run('gamemode creative DigActor')
    op.run('fill 12 176 15 12 176 16 stone')
    op.run('player DigActor attack once')
    await_air(15)
    op.run('execute if block 12 176 16 stone')
    op.run('execute if items entity DigActor weapon.mainhand minecraft:diamond_pickaxe[minecraft:damage=3]')
    op.run('player DigActor kill')
    op.command('fakePlayerTicksLikeRealPlayer false', 'fakePlayerTicksLikeRealPlayer', 'false')
    print('PASS fake survival continuous attack and mine, item drops and durability, spectator abort and creative once')


def exercise(op, guest):
    def setting(name, value):
        op.command(name + ' ' + value, name, value)
        guest.snapshot.update(check_rules(guest.receive(), name))
        guest.verify(name, value)

    guest.run('tp 8 -60 8', False)
    setting('openTpPermission', 'true')
    guest.run('tp 8 -60 8')
    op.run('execute positioned 8.5 -60 8.5 if entity @a[name=CarpetGuest,distance=..0.5]')
    setting('openTpPermission', 'false')
    guest.run('teleport 12 -60 12', False)
    op.run('execute positioned 8.5 -60 8.5 if entity @a[name=CarpetGuest,distance=..0.5]')
    print('PASS guest /tp enable, actual position and /teleport revocation')

    distance = 'distance from 0 0 0 to 3 0 4'
    guest.run(distance, contains=('5.00', '7.0'))
    setting('commandDistance', 'ops')
    guest.run(distance, False)
    op.run(distance, contains=('5.00', '7.0'))
    setting('commandDistance', 'true')
    guest.run(distance, contains=('5.00', '7.0'))
    op.run('item replace entity CarpetGuest weapon.mainhand with minecraft:diamond 3')
    for key, command in [('commandGetHeldItemID', 'getHeldItemID'), ('commandWhere', 'where CarpetTester'),
                         ('commandHere', 'here'), ('commandGoto', 'goto minecraft:overworld 11 -60 11')]:
        guest.run(command, False)
        setting(key, 'true')
        guest.run(command)
        if key == 'commandGoto':
            op.run('execute positioned 11 -60 11 if entity @a[name=CarpetGuest,distance=..1.5]')
        setting(key, 'false')
        guest.run(command, False)
    print('PASS distance calculation and AMS live command access, use and revocation')

    op.run('setblock 14 15 14 minecraft:oak_stairs[facing=west,half=top]')
    setting('fillCommandModeEnhance', 'false')
    op.run('fill 14 15 14 14 15 14 minecraft:birch_stairs softreplace', False)
    op.run('execute if block 14 15 14 minecraft:oak_stairs[facing=west,half=top]')
    setting('fillCommandModeEnhance', 'true')
    op.run('fill 14 15 14 14 15 14 minecraft:birch_stairs[facing=east] softreplace')
    op.run('execute if block 14 15 14 minecraft:birch_stairs[facing=east,half=top]')
    setting('forceloadLimit', '1')
    op.run('forceload add 0 0 31 0', False)
    op.run('forceload query 0 0', False)
    setting('forceloadLimit', '2')
    op.run('forceload add 0 0 31 0')
    op.run('forceload query 0 0')
    op.run('forceload query 31 0')
    op.run('forceload remove 0 0 31 0')
    setting('forceloadLimit', '256')
    print('PASS softreplace explicit and preserved states, two-chunk forceload cap and rollback')

    summon = 'player ModelBot mannequin'
    guest.run(summon, False)
    setting('playerCommandSummonMannequin', 'true')
    guest.run(summon)
    op.run('execute if entity @e[type=minecraft:mannequin]')
    setting('playerCommandSummonMannequin', 'false')
    guest.run(summon, False)
    op.run('kill @e[type=minecraft:mannequin]')
    op.run('player CreativeActor spawn in creative')
    setting('creativeImmuneKill', 'true')
    op.run('kill CreativeActor', False)
    # Both Leaves and Lophine restrict the global @a lookup to real connections.
    op.run('execute if entity CreativeActor')
    op.run('execute if entity @a[name=CreativeActor,distance=0..,gamemode=creative]')
    setting('creativeImmuneKill', 'false')
    op.run('kill CreativeActor')
    op.run('execute unless entity CreativeActor')
    op.run('execute unless entity @e[name=CreativeActor]')
    print('PASS mannequin summon permissions and creative /kill immunity on a real /player actor')

    def gated(key, command, initial='false', enabled='true'):
        guest.run(command, False)
        setting(key, enabled)
        result = guest.run(command)
        setting(key, initial)
        guest.run(command, False)
        return result

    draw = 'draw ball 9 25 9 2 minecraft:lapis_block'
    gated('commandDraw', draw, 'ops')
    op.run('execute if block 9 25 9 minecraft:lapis_block')
    op.run('execute if block 10 25 9 minecraft:lapis_block')
    op.run('execute if block 12 25 9 minecraft:air')
    setting('commandInfo', 'ops')
    guest.run('info block 9 25 9', False)
    setting('commandInfo', 'true')
    guest.run('info block 9 25 9')
    setting('commandProfile', 'ops')
    guest.run('profile health 20', False)
    setting('commandProfile', 'true')
    guest.run('profile health 20')
    print('PASS commandDraw world changes and revocation, commandInfo and commandProfile')

    gated('commandGetPlayerSkull', 'getPlayerSkull CarpetTester 3')
    heads = op.run('clear CarpetGuest minecraft:player_head 0')
    assert heads['return'] == 3, heads
    op.run('clear CarpetGuest minecraft:player_head')
    gated('commandGetSystemInfo', 'getSystemInfo')
    gated('commandGetSaveSize', 'getSaveSize')
    gated('commandAtSomeOnePlayer', '@ CarpetTester rsc-at-test')
    gated('commandCarpetExtensionModWikiHyperlink', 'carpetExtensionModWikiHyperlink Carpet-AMS-Addition')
    gated('commandPacketInternetGroper', 'pings help')
    print('PASS AMS skull inventory, system and world queries, mentions, hyperlinks and ping help')

    guest.run('leader list', False)
    setting('commandPlayerLeader', 'true')
    guest.run('leader add CarpetTester')
    guest.run('leader list')
    guest.run('leader remove CarpetTester')
    setting('commandPlayerLeader', 'false')
    guest.run('leader list', False)
    guest.run('killMe', False)
    setting('commandKillMe', 'true')
    guest.run('killMe')
    op.run('execute if data entity CarpetGuest {Health:0.0f}')
    print('PASS leader add/list/remove and Org suicide against an ordinary player')


def main():
    port = int(sys.argv[1])
    props = (world / 'server.properties').read_text().splitlines()
    if (not __debug__ or not 1024 < port <= 65535 or port == 25565 or 'server-ip=127.0.0.1' not in props
            or f'server-port={port}' not in props or 'online-mode=false' not in props
            or (world / 'gameplay-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('run verify.py --mode gameplay')
    op = Client(port)
    try:
        dig(op)
        guest = Client(port, 'CarpetGuest')
        try:
            exercise(op, guest)
        finally:
            guest.close()
    finally:
        op.close()


if __name__ == '__main__':
    main()
