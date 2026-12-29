"""Check callback priority and app load rollback in an isolated full-mode world."""
from pathlib import Path
import runpy
import sys

port = int(sys.argv[1])
world = Path('.verify/world/scripts')
if not 1024 < port <= 65535 or port == 25565 or not world.is_dir() or world.is_symlink():
    raise SystemExit('use the disposable loopback test workspace')

sys.argv[1:] = [str(port), 'CarpetTester', '_compat_helpers']
client = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
chat = client['chat']
files = []
loaded = []


def load(name, body, *, fails=False):
    app = world / (name + '.sc')
    with app.open('x', encoding='utf8') as script:
        files.append(app)
        script.write(body)
    if fails:
        chat('script load ' + name, 'Failed to add ' + name + ' app')
    else:
        chat('script load ' + name, name + ' app loaded')
        loaded.append(name)


def result(code, expected):
    response = chat('script run ' + code, ' = ')
    assert b'\x08' + client['utf']('text') + client['utf'](expected) in response, (expected, response[-420:])


def listener(priority, label, *, config_last=False):
    config = f"__config() -> {{'scope' -> 'global', 'event_priority' -> {priority}}};\n"
    body = f"""record_order(n) -> system_variable_set('rsc_order', system_variable_get('rsc_order') + '{label}');
handle_event('rsc_dispatch', 'record_order');
"""
    return body + config if config_last else config + body


try:
    load('rsc_first', listener(1, 'a'))
    load('rsc_second', listener(10, 'b'))
    dispatch = ("system_variable_set('rsc_order', ''); signal_event('rsc_dispatch', null, 0); "
                "system_variable_get('rsc_order')")
    result(dispatch, 'ba')
    load('rsc_third', listener(5, 'c', config_last=True))
    result(dispatch, 'bca')
    print('PASS higher-priority callback runs first even when registered last')

    load('rsc_broken', """__config() -> {'scope' -> 'global'};
stale(n) -> 1;
handle_event('rsc_stale', 'stale');
__on_tick(bad_argument) -> 1;
""", fails=True)
    files.pop().unlink()
    load('rsc_broken', """__config() -> {'scope' -> 'global'};
marker(n) -> 1;
handle_event('rsc_sentinel', 'marker');
""")
    handlers = chat('script event', '(from rsc_broken)')
    assert b'rsc_stale' not in handlers and b'marker' in handlers, handlers[-420:]
    result("signal_event('rsc_stale', null, 0)", '0')
    result("signal_event('rsc_sentinel', null, 0)", '1')
    print('PASS failed load removes callbacks before a same-name retry')
finally:
    for app in files:
        app.unlink()
    try:
        for name in reversed(loaded):
            chat('script unload ' + name, name)
    finally:
        client['raw'].close()
        client['conn'].close()
