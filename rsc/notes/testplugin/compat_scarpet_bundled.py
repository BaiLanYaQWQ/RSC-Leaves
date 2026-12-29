"""Load each registered bundled Scarpet app in an isolated full-mode server."""
from pathlib import Path
import runpy
import sys


port = int(sys.argv[1])
world = Path('.verify/world/scripts')
if not 1024 < port <= 65535 or port == 25565 or not world.is_dir() or world.is_symlink():
    raise SystemExit('use the disposable loopback test workspace')

# distance_beta and draw_beta are loadable by name even though tab completion hides them.
# event_test and stats_test only register callbacks, with no __config or command tree.
apps = ('ai_tracker', 'camera', 'chunk_display', 'distance_beta', 'draw_beta',
        'event_test', 'overlay', 'stats_test')
reserved = set(apps) | {'math', 'shapes', 'sctest'}
for file in world.iterdir():
    if file.suffix.lower() in ('.sc', '.scl') and file.stem.lower() in reserved:
        raise SystemExit(f'{file} would override a bundled module')

sys.argv[1:] = [str(port), 'CarpetTester', '_compat_helpers']
client = runpy.run_path(str(Path(__file__).with_name('batch2wire.py')))
chat = client['chat']
try:
    chat('script list', 'Loaded apps: (none)')
    for app in apps:
        chat('script load ' + app, app + ' app loaded')
        try:
            chat('script list', 'Loaded apps:', app)
            if app in ('event_test', 'stats_test'):
                chat('script event', '(from ' + app + ')', '__on_')
            else:
                chat('script in ' + app + ' run __config()', ' = ', 'commands:')
        finally:
            chat('script unload ' + app, 'Removed ' + app + ' app')
        chat('script list', 'Loaded apps: (none)')
    print('PASS all eight bundled Scarpet apps load, expose commands or events, and unload')
finally:
    client['raw'].close()
    client['conn'].close()
