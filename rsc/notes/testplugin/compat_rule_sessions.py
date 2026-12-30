"""Last check in the temporary gameplay server. A confirmed stop must shut it down cleanly."""
import json
import sys
import time

import compat_fake_shadow as wire
from compat_rule_commands import Client, world


def exercise(op, guest):
    def rule(key, value):
        op.command(key + ' ' + value, key, value)

    def chat(expected=(), absent=()):
        sentinel = 'rsc-end-' + str(time.monotonic_ns())
        op.run('tellraw CarpetOther "' + sentinel + '"')
        data = bytearray()
        until = time.monotonic() + 6
        barrier = False
        while time.monotonic() < until:
            key, payload = wire.packet(guest)
            if key == guest['ids']['CLIENTBOUND_DISCONNECT']:
                raise AssertionError(payload[:210])
            if key != guest['ids']['CLIENTBOUND_SYSTEM_CHAT']:
                continue
            if sentinel.encode() in payload:
                barrier = True
            else:
                data += payload
            if barrier and all(token.encode() in data for token in expected):
                break
        else:
            raise AssertionError(('missing chat', expected, data[:360]))
        assert not any(token.encode() in data for token in absent), (absent, data[:360])
        return data

    text = chat(('rsc-greeting-one', 'rsc-greeting-two'))
    assert text.index(b'rsc-greeting-one') < text.index(b'rsc-greeting-two')
    rule('welcomeMessage', 'false')
    print('PASS custom welcomeMessage lines in order')
    for switch in (None, 'true', 'false'):
        if switch is not None:
            rule('displayPlayerSummoner', switch)
        op.run('player ShowSummoner spawn at 4 -60 4')
        if switch == 'true':
            chat(('Summoner: CarpetTester', 'minecraft:overworld', '4, -60, 4'))
        else:
            chat(absent=('Summoner:',))
        op.run('player ShowSummoner kill')
    print('PASS fake player summoner broadcast, hover coordinates and revocation')

    rule('amsNetworkProtocol', 'true')
    rule('incompatibleNetworkProtocolWarningDisabled', 'true')

    def unsupported(warn):
        guest['send'](guest['ids']['SERVERBOUND_CUSTOM_PAYLOAD'], guest['string']('carpetamsaddition:network/v99'))
        key = 'incompatibleNetworkProtocolWarningDisabled'
        if warn:
            chat((key, 'carpetamsaddition:network/v1', 'carpetamsaddition:network/v2'))
        else:
            chat(absent=(key, 'unsupported channel'))

    unsupported(False)
    rule('incompatibleNetworkProtocolWarningDisabled', 'false')
    unsupported(True)
    unsupported(False)
    rule('amsNetworkProtocol', 'false')
    print('PASS suppress, enable and rate limit AMS protocol warnings')


def main():
    port = int(sys.argv[1])
    props = (world / 'server.properties').read_text().splitlines()
    if (not __debug__ or not 1024 < port <= 65535 or port == 25565 or 'server-ip=127.0.0.1' not in props
            or f'server-port={port}' not in props or 'online-mode=false' not in props
            or (world / 'gameplay-test-only').read_text().strip() != 'disposable'):
        raise SystemExit('run verify.py --mode gameplay')
    path = world / 'world/carpetamsaddition/welcomeMessage.json'
    path.parent.mkdir(exist_ok=True, parents=True)
    with path.open('x', encoding='utf8') as data:
        json.dump({'welcomeMessage': ['rsc-greeting-one', 'rsc-greeting-two']}, data)
    op = Client(port)
    try:
        op.command('welcomeMessage true', 'welcomeMessage', 'true')
        guest = wire.login('CarpetOther')
        try:
            exercise(op, guest)
        finally:
            wire.close(guest)
        op.command('stopCommandDoubleConfirmation true', 'stopCommandDoubleConfirmation', 'true')
        op.run('minecraft:stop', False, ('60',))
        op.run('execute if entity CarpetTester')
        wire.send_command(op.mc, 'minecraft:stop')
        # Keep the connection open while the server consumes the second command.
        try:
            deadline = time.monotonic() + 8
            while time.monotonic() < deadline:
                key, payload = wire.packet(op.mc)
                if key == op.ids['CLIENTBOUND_DISCONNECT'] or b'commands.stop.stopping' in payload:
                    break
        except (EOFError, IndexError, ConnectionError):
            pass  # verify.py checks exit status and the server's two received commands.
        print('PASS first player stop held, confirmed stop sent')
    finally:
        op.close()


if __name__ == '__main__':
    main()
