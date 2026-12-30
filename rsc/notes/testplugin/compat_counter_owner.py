"""Verify /carpet owner changes on a dedicated, disposable loopback server only.

Run from a verification workspace with .verify/owner-test-only containing
'disposable', language=en_us and explicit offline ops RuleOwner (4), RuleDeputy (2).
Whitelist RuleGuest without granting operator rights. Start from the default ops rule.
Use --observers to additionally test micro timing feedback and localized chest notices.
"""
import json
import re
import runpy
import sys
import time
from pathlib import Path

from carpet_wire import read_tag

port = int(sys.argv[1])
options = sys.argv[2:]
observers = '--observers' in options
resume = '--resume' in options
initial = '4' if resume else 'ops'
world = Path('.verify')
rule = 'carpetCommandPermissionLevel'
ace = 'commandScriptACE'
config = world / 'carpet/general.yml'
props = (world / 'server.properties').read_text().splitlines()
ops = {entry['name']: entry['level'] for entry in json.loads((world / 'ops.json').read_text())}
if (not 1024 <= port < 65536 or port == 25565 or 'server-ip=127.0.0.1' not in props
        or f'server-port={port}' not in props or 'online-mode=false' not in props
        or (world / 'owner-test-only').read_text().strip() != 'disposable'
        or ('white-list=true' in props and 'RuleGuest' not in {p['name'] for p in json.loads((world / 'whitelist.json').read_text())})
        or ops != {'RuleOwner': 4, 'RuleDeputy': 2}):
    raise SystemExit('use the dedicated local owner test fixture')


def saved(key=rule):
    line = re.search(r'(?m)^  ' + key + r': (.+)$', config.read_text())
    return line.group(1).strip().strip("'\"")


if saved() != initial or saved(ace) != 'ops' or 'carpetAlwaysSetDefault: false' not in config.read_text():
    raise SystemExit('start from the default permission rule and temporary protocol edits')


class Client:
    def __init__(self, name):
        self.name = name
        sys.argv[1:] = [str(port), name, '_compat_helpers']
        self.mc = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
        self.ids = self.mc['ids']
        self.request = 0
        self.messages = []
        self.send('hello', {'420': 'owner-probe'})
        tags = self.packet('Rules')
        assert any(item['Rule'] == rule and item['Value'] == initial for item in tags.values())

    def send(self, channel, fields):
        utf = self.mc['utf']

        def compound(data):
            return b''.join(b'\x08' + utf(k) + utf(v) if isinstance(v, str)
                            else b'\x0a' + utf(k) + compound(v) for k, v in data.items()) + b'\0'

        payload = self.mc['string']('carpet:' + channel) + b'\x0a' + compound(fields)
        self.mc['send'](self.ids['SERVERBOUND_CUSTOM_PAYLOAD'], payload)

    def packet(self, key):
        deadline = time.monotonic() + 7
        while time.monotonic() < deadline:
            packet, data = self.mc['recv']()
            if packet == self.ids['CLIENTBOUND_DISCONNECT']:
                raise RuntimeError(data.read(400))
            if packet == self.ids['CLIENTBOUND_KEEP_ALIVE']:
                self.mc['send'](self.ids['SERVERBOUND_KEEP_ALIVE'], data.read())
            if observers and packet == self.ids['CLIENTBOUND_SYSTEM_CHAT']:
                self.messages.append(data.read())
            if packet != self.ids['CLIENTBOUND_CUSTOM_PAYLOAD'] or data.read(self.mc['read'](data)) != b'carpet:hello':
                continue
            parsed = read_tag(data.read())
            if key in parsed:
                return parsed[key]
        raise AssertionError((self.name, key))

    def command(self, text, allowed=True, legacy=False, key=rule):
        self.request += 1
        request = key if legacy else str(self.request)
        if legacy:
            self.send('rule', {'Rule': key, 'Value': text})
        else:
            self.send('hello', {'clientCommand': {'id': request, 'command': 'carpet ' + text}})
        result = self.packet('clientCommand')
        assert result['id'] == request and result['return'] == int(allowed), (self.name, text, result)
        return result

    def query(self, current, stored, key=rule):
        result = self.command(key)
        assert result['output'][0].startswith(key + ' = ' + current + ' '), result
        assert saved(key) == stored, (result, saved(key))

    def close(self):
        self.mc['raw'].close()
        self.mc['conn'].close()


def verify_observers(owner, deputy, guest):
    expected = {'microTiming': 'false', 'microTimingTarget': 'marker_only', 'largeEnderChest': 'false'}
    for key, value in {**expected, 'instantBlockUpdaterReintroduced': 'false', 'amsTranslationMode': 'client'}.items():
        owner.query(value, value, key)
    for player, locale in ((owner, 'en_us'), (deputy, 'zh_cn'), (guest, 'zh_tw')):
        player.mc['send'](player.ids['SERVERBOUND_CLIENT_INFORMATION'], player.mc['client_info'](locale))
        player.command(rule, player is not guest)
        player.messages.clear()
    try:
        for key, new, text in (('microTiming', 'true', b'queued neighbor updates'),
                               ('microTimingTarget', 'all', b'other than marker_only')):
            owner.command(key + ' ' + new)
            owner.command(key + ' ' + new)
            owner.query(new, expected[key], key)
            assert sum(text in msg for msg in owner.messages) == 1, (key, owner.messages)
        owner.command('largeEnderChest true')
        owner.command('largeEnderChest true')
        owner.command('largeEnderChest false')
        for player, text in ((owner, 're-entering the game'), (deputy, '重新进入游戏后生效'), (guest, '重新進入遊戲後生效')):
            player.command(rule, player is not guest)
            assert sum(text.encode() in msg for msg in player.messages) == 1, (player.name, player.messages)
            if player is not owner:
                assert not any(b'queued neighbor updates' in msg or b'other than marker_only' in msg for msg in player.messages)
    finally:
        for key, value in expected.items():
            owner.command(key + ' ' + value)
            owner.query(value, value, key)
    print('PASS actor-only micro timing hints and one localized chest notice per player on enable')


def main():
    clients = []
    checkpoint = False
    try:
        for name in ('RuleOwner', 'RuleDeputy', 'RuleGuest'):
            clients.append(Client(name))
        owner, deputy, guest = clients
        if resume:
            owner.query('4', '4')
            deputy.command(rule, False)
            guest.command(rule, False)
            owner.command('removeDefault ' + rule)
            owner.query('ops', 'ops')
            deputy.query('ops', 'ops')
            print('PASS clicked permission survived restart, owner-only access and default restoration')
            return
        owner.query('ops', 'ops')
        deputy.query('ops', 'ops')
        owner.query('ops', 'ops', ace)
        guest.command(ace + ' 4', False)
        deputy.command(ace + ' 4', False)
        deputy.command('setDefault ' + ace + ' 3', False)
        deputy.command('4', False, legacy=True, key=ace)
        warning = 'Scarpet execution levels'
        deputy.mc['chat']('carpet ' + ace + ' 4', warning)
        deputy.mc['chat']('execute as RuleOwner run carpet ' + ace + ' 2', warning)
        owner.mc['chat']('execute as RuleDeputy run carpet ' + ace + ' 2', warning)
        owner.query('ops', 'ops', ace)
        owner.command('setDefault ' + ace + ' 4')
        deputy.command('removeDefault ' + ace, False)
        deputy.command(ace + ' 2', False)
        owner.query('4', '4', ace)
        owner.command(ace + ' 2')
        owner.query('2', '4', ace)
        deputy.command(ace + ' ops')
        deputy.command('setDefault ' + ace + ' 2', False)
        deputy.command('removeDefault ' + ace, False)
        deputy.command('2', False, legacy=True, key=ace)
        owner.query('ops', '4', ace)
        owner.command('2', legacy=True, key=ace)
        deputy.command('removeDefault ' + ace)
        owner.query('ops', 'ops', ace)
        print('PASS Scarpet ACE actor, requested, current and stored levels across chat, clientCommand and carpet:rule')
        guest.command(rule + ' 4', False)
        guest.command('4', False, legacy=True)
        owner.command(rule + ' 3', False)
        owner.query('ops', 'ops')
        denied = deputy.command('setDefault ' + rule + ' 4', False)
        assert 'level 4' in denied.get('error', ''), denied
        deputy.command('removeDefault ' + rule, False)
        deputy.command('4', False, legacy=True)
        deputy.mc['chat']('execute as RuleOwner run carpet ' + rule + ' 4', 'level 4')
        owner.mc['chat']('execute as RuleDeputy run carpet ' + rule + ' 4', 'level 4')
        owner.query('ops', 'ops')
        owner.command(rule + ' 4')
        owner.query('4', 'ops')
        deputy.command(rule, False)
        owner.command('removeDefault ' + rule)
        owner.query('ops', 'ops')
        owner.command('setDefault ' + rule + ' 2')
        owner.query('2', '2')
        deputy.query('2', '2')
        deputy.command('removeDefault ' + rule, False)
        owner.query('2', '2')
        owner.command('4', legacy=True)
        owner.query('4', '4')
        owner.mc['chat']('carpet removeDefault ' + rule, rule)
        owner.query('ops', 'ops')
        if observers:
            verify_observers(owner, deputy, guest)
        click = owner.mc['change_offer'](rule, '4')
        owner.query('4', 'ops')
        deputy.command(rule, False)
        owner.mc['chat'](click, rule)
        owner.query('4', '4')
        checkpoint = '--checkpoint' in options
        print('PASS owner-only temporary chat, permanent button, clientCommand, defaults, carpet:rule and delegated sources')
    finally:
        try:
            if clients:
                clients[0].command('removeDefault ' + ace)
                clients[0].query('ops', 'ops', ace)
                if not checkpoint:
                    clients[0].command('removeDefault ' + rule)
                    clients[0].query('ops', 'ops')
        finally:
            for client in clients:
                client.close()


if __name__ == '__main__':
    main()
