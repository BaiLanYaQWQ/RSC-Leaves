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
labels = re.findall(r'^\| `(\w+)` .*?\| (已接入|Leaves 共享|原版内置|测试专用|占位) \|$', index, re.M)
active = [name for name, label in labels if label != '占位']
assert len(rules) == len(set(rules)) == len(labels) == 495 and len(active) == 494
assert {k for k, v in labels if v == '原版内置'} == {'cauldronBlockItemInteractFix', 'minecartFullDropBackport', 'ctrlQCraftingFix'}
assert [k for k, v in labels if v == '测试专用'] == ['testRule']
assert [k for k, v in labels if v == '占位'] == ['removed']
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
    print('PASS', code, len(strings), 'strings,', len(interface), 'UI keys,', len(active), 'covered rules')


def argument_indices(value):
    # Some locales reorder arguments with positional placeholders such as %4$s.
    implicit = iter(range(1, len(value) + 1))
    return sorted(int(i) if i else next(implicit) for i in re.findall(r'%(?:(\d+)\$)?s', value))


actions = {path.stem: json.loads(path.read_text(), object_pairs_hook=unique) for path in (ASSETS / 'org').glob('*.json')}
assert set(actions) == {'en_us', 'zh_cn', 'zh_tw'}
for code, strings in sorted(actions.items()):
    assert strings.keys() == actions['en_us'].keys(), code
    for key, value in strings.items():
        assert argument_indices(value) == argument_indices(actions['en_us'][key]), (code, key)
    print('PASS', code, len(strings), 'Org action messages')
