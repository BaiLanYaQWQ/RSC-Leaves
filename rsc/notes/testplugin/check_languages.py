"""Check the shipped Carpet dictionaries against the rule index and the pinned metadata."""
import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / 'source' if (ROOT / 'source').is_dir() else ROOT.parent
ASSETS = SOURCE / 'leaves-server/src/main/resources/assets/carpet'


def unique(pairs):
    result = {}
    for key, value in pairs:
        assert key not in result, ('duplicate', key)
        assert isinstance(value, str) and value.strip(), ('empty translation', key)
        result[key] = value
    return result


metadata = {entry['name']: entry for entry in json.loads((ASSETS / 'rules.json').read_text())}
index = (ROOT / 'notes/Carpet规则索引.md').read_text()
rules = re.findall(r'^\| `(\w+)` ', index, re.M)
active = re.findall(r'^\| `(\w+)` .*?\| (?:已接入|Leaves 共享) \|$', index, re.M)
assert len(rules) == 495 and len(active) == 492
packs = {path.stem: json.loads(path.read_text(), object_pairs_hook=unique) for path in (ASSETS / 'lang').glob('*.json')}
assert set(packs) == set(metadata['language']['options'])
english = packs['en_us']
interface = {key for key in english if not key.startswith('rule.')}
for rule in rules:
    assert english.get('rule.' + rule + '.desc') or metadata.get(rule, {}).get('description'), rule
for code, strings in sorted(packs.items()):
    assert not (interface - strings.keys()), (code, interface - strings.keys())
    for key in interface:
        assert strings[key].count('%s') == english[key].count('%s'), (code, key)
    for name in active:
        assert strings.get('rule.' + name + '.name'), (code, name, 'title')
        assert strings.get('rule.' + name + '.desc') or (code == 'en_us' and metadata[name]['description']), (code, name, 'description')
    for key in interface | {'rule.' + name + '.' + suffix for name in active for suffix in ('name', 'desc')}:
        if not code.startswith('zh_'):
            assert not re.search(r'[\u3400-\u9fff]', strings.get(key, '')), (code, key)
    assert 'auto' in strings['rule.language.desc']
    print('PASS', code, len(strings), 'strings,', len(interface), 'UI keys,', len(active), 'active rules')
