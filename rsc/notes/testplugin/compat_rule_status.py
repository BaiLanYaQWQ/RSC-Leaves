"""Exercise the real 26.3 status socket independently of the Carpet command connection."""
import json
import socket
import struct
import sys

from compat_rule_sweep import Wire, world


def status(port, mc):
    vi, string, read = mc['vi'], mc['string'], mc['read']
    handshake = b'\0' + vi(777) + string('localhost') + struct.pack('>H', port) + b'\1'
    with socket.create_connection(('127.0.0.1', port), timeout=4) as connection:
        connection.sendall(vi(len(handshake)) + handshake + b'\1\0')
        with connection.makefile('rb') as raw:
            assert 0 < read(raw) < 131072 and read(raw) == 0
            size = read(raw)
            assert 0 < size < 131072
            return json.loads(raw.read(size))


def check(port, wire, count, sample, expected_motd):
    # Wait for a command on a subsequent tick, then check the next externally visible status.
    wire.mc['chat']('tellraw @s "rsc-status-sync"', 'rsc-status-sync')
    value = status(port, wire.mc)
    players = value['players']
    # The protocol fixture keeps the real account's default opt-out from public listing.
    names = [profile['name'] for profile in players.get('sample', [])]
    print('status', players['online'], names, str(value['description'])[:100])
    assert players['online'] == count, (count, players)
    assert len(names) == sample and set(names) <= {'Anonymous Player', 'StatusActor'}, players
    if sample == count:
        assert set(names) == ({'Anonymous Player'} if count == 1 else {'Anonymous Player', 'StatusActor'}), players
    assert value['description'] == expected_motd, value['description']


def main():
    port = int(sys.argv[1])
    props = (world / 'server.properties').read_text().splitlines()
    if (not __debug__ or not 1024 < port <= 65535 or port == 25565 or 'server-ip=127.0.0.1' not in props
            or f'server-port={port}' not in props or 'online-mode=false' not in props
            or (world / 'gameplay-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('run verify.py --mode gameplay')
    wire = Wire(port)
    chat = wire.mc['chat']
    motd = status(port, wire.mc)['description']
    try:
        chat('player StatusActor spawn at 12 -60 12 facing 0 0 in minecraft:overworld in survival', 'StatusActor')
        check(port, wire, 1, 1, motd)
        wire.command('allowListingFakePlayers true', 'allowListingFakePlayers', 'true')
        check(port, wire, 2, 2, motd)
        wire.command('pingPlayerListLimit 1', 'pingPlayerListLimit', '1')
        check(port, wire, 2, 1, motd)
        wire.command('pingPlayerListLimit 0', 'pingPlayerListLimit', '0')
        check(port, wire, 2, 0, motd)
        wire.command('pingPlayerListLimit 12', 'pingPlayerListLimit', '12')
        wire.command('customMOTD RSC-status', 'customMOTD', 'RSC-status')
        check(port, wire, 2, 2, 'RSC-status')
        wire.command('allowListingFakePlayers false', 'allowListingFakePlayers', 'false')
        check(port, wire, 1, 1, 'RSC-status')
        wire.command('customMOTD _', 'customMOTD', '_')
        wire.command('allowListingFakePlayers true', 'allowListingFakePlayers', 'true')
        check(port, wire, 2, 2, motd)
        chat('player StatusActor kill', 'StatusActor')
        check(port, wire, 1, 1, motd)
        chat('player StatusActor spawn in survival', 'StatusActor')
        check(port, wire, 2, 2, motd)
        print('PASS live status changes, sample limits, custom MOTD, fake player privacy and relogin')
    finally:
        try:
            chat('player StatusActor kill', 'StatusActor')
        finally:
            wire.close()


if __name__ == '__main__':
    main()
