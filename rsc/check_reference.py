#!/usr/bin/env python3
"""Compare a local Lophine reference with Leaves without compiling or executing upstream code."""
from __future__ import annotations

import argparse
from collections import Counter
from dataclasses import dataclass
from io import BytesIO
import json
from pathlib import Path
import re
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parent.parent
API_PACKAGE = 'fun/bm/lophine/api/carpet'
ASSETS = ROOT / 'leaves-server/src/main/resources/assets/carpet'
CONFIG = re.compile(
    r'(?P<restart>@DoNotLoad\(when\s*=\s*EnumLoadType\.RELOAD\)\s*)?'
    r'@(?P<kind>GlobalConfig|ConfigInfo)\((?P<args>[^\n]+)\)\s*'
    r'public static (?:volatile )?(?P<type>\S+)\s+(?P<field>\w+)\s*=\s*(?P<value>[^;]+);')
COMMENTS = re.compile(r'"(?:[^"\\]|\\.)*"|//[^\n]*|/\*.*?\*/', re.S)


@dataclass(frozen=True)
class Setting:
    module: str
    field: str
    kind: str
    default: str
    restart: bool


def require(condition, message):
    if not condition:
        raise ValueError(message)


def settings(directory):
    result = {}
    for path in sorted(directory.glob('*.java')):
        contents = path.read_text(encoding='utf8')
        declarations = list(CONFIG.finditer(contents))
        require(len(declarations) == len(re.findall(r'@(?:ConfigInfo|GlobalConfig)\(', contents)),
                f'Unparsed setting in {path.name}')
        for match in declarations:
            args = match['args']
            if match['kind'] == 'ConfigInfo':
                name = re.search(r'\bname\s*=\s*"(\w+)"', args)
                section = re.search(r'\bsection\s*=\s*"(\w+)"', args)
                require(name, f'Unknown setting syntax in {path.name}')
                key = (section[1] if section else 'carpet') + '.' + name[1]
            else:
                key = re.search(r'"([\w.]+)"', args)[1]
            require(key not in result, f'Duplicate {key}')
            restart = bool(match['restart'] or re.search(r'\block\s*=\s*true', args))
            result[key] = Setting(path.stem, match['field'], match['type'], match['value'], restart)
    require(result and 'carpet.removed' in result, f'Missing Carpet modules in {directory}')
    return result


def api(directory):
    result = {}
    for path in sorted(directory.rglob('*.java')):
        # Attribution and documentation describe the local server's threading model.
        raw = path.read_text(encoding='utf8')
        code = COMMENTS.sub(lambda m: m[0] if m[0].startswith('"') else ' ', raw)
        result[path.relative_to(directory)] = tuple(line.strip() for line in code.splitlines() if line.strip())
    require(Path('CarpetApi.java') in result, 'Missing Carpet API')
    return result


def compare(name, reference, local):
    keys = set(reference) | set(local)
    changes = [str(k) for k in sorted(keys) if k not in reference or k not in local or reference[k] != local[k]]
    require(not changes, f'{name} changed in {len(changes)} entries: {", ".join(changes[:20])}')
    print(f'PASS {name}: {len(keys)} entries')


def check_protocol(server, config):
    source = server / 'src/main/java/fun/bm/lophine/carpet/CarpetProtocalDataBase.java'
    text = source.read_text(encoding='utf8')
    registrations = re.findall(r'CarpetRule\.of\("([^"]+)", "([^"]+)", (.+)\)\);', text)
    require(registrations and len(registrations) == text.count('CarpetRule.of('),
            f'Unparsed rule registration in {source}')
    observed = {(manager, name): target for manager, name, target in registrations}
    require(len(observed) == len(registrations), 'Duplicate upstream manager and rule pair')
    fixture = json.loads((ROOT / 'rsc/notes/testplugin/wire_rules.json').read_text(encoding='utf8'))

    def pairs(section):
        entries = [(manager, name) for manager, names in fixture[section].items() for name in names]
        require(len(entries) == len(set(entries)), f'Duplicate {section} wire identity')
        return set(entries)

    upstream, extra = pairs('upstream'), pairs('leaves')
    require(not upstream & extra, 'Duplicate upstream and Leaves wire identities')
    targets = {entry.field: f'{entry.module}.{entry.field}' for key, entry in config.items()
               if key != 'carpet.removed'}
    require(len(targets) == len(config) - 1, 'Duplicate config field')
    targets.update({
        'defaultLoggers': 'CarpetLoggerProtocol.serializeConfiguredDefaults(sanitizeDefaultLoggers(GeneralCompatConfig.defaultLoggers))',
        'pcaSyncProtocol': 'PcaSyncProtocolConfig.enabled',
        'pcaSyncPlayerEntity': 'PcaSyncProtocolConfig.syncPlayerEntity',
    })
    bindings = {key: targets.get(key[1]) for key in upstream}
    # TIS receives normalized integers. The carpet aliases receive the raw config value.
    bindings['carpettisaddition', 'tickCommandPermission'] = 'GeneralCompatConfig.normalizedTickCommandPermission()'
    bindings['carpettisaddition', 'tntFuseDuration'] = 'GeneralCompatConfig.normalizedTntFuseDuration()'
    compare('upstream manager/rule pairs and config bindings', observed, bindings)
    require(('pca', 'avoidAnvilTooExpensive') in extra, 'Missing Leaves PCA identity')
    names = {name for _, name in upstream | extra}
    expected = targets.keys() | {'avoidAnvilTooExpensive'}
    require(names == expected, f'Unmatched wire/config names: {sorted(names ^ expected)}')
    print(f'PASS {len(extra)} additional Leaves identities, {len(names)} distinct names including PCA')


def check_reference(upstream):
    server = upstream / 'lophine-server'
    expected = settings(server / 'src/main/java/fun/bm/lophine/carpet/config/modules')
    actual = settings(ROOT / 'leaves-server/src/main/java/org/leavesmc/leaves/carpet/config/modules')
    compare('config paths, modules, types, defaults and restart flags', expected, actual)
    print('    ', dict(Counter(item.module for item in actual.values())))
    check_protocol(server, actual)

    def metadata(module):
        path = module / 'src/main/resources/assets/carpet/rules.json'
        rows = json.loads(path.read_text(encoding='utf8'))
        require(isinstance(rows, list) and rows, f'Missing metadata in {path}')
        return {(index, item['name']): item for index, item in enumerate(rows)}

    compare('ordered rule metadata', metadata(server), metadata(ROOT / 'leaves-server'))
    reference = server / 'src/main/resources/assets/carpet'

    def scripts(directory):
        return {file.name: [line.strip() for line in file.read_text(encoding='utf8').splitlines()]
                for file in (directory / 'scripts').glob('*.sc*') if file.is_file()}

    compare('Scarpet apps and libraries (line margins ignored)', scripts(reference), scripts(ASSETS))

    def translations(directory):
        return {(file.stem, key): value for file in (directory / 'org').glob('*.json')
                for key, value in json.loads(file.read_text(encoding='utf8')).items()}

    def additions(directory):
        result = {}
        for module in ('ams', 'tis'):
            for path in (directory / module).glob('*.yml'):
                lines = [line.rstrip() for line in path.read_text(encoding='utf8').splitlines()]
                # In the upstream English file only, observer is indented under validator.
                # Leaves uses the same sibling structure as zh_cn and zh_tw.
                if directory == reference and module == 'ams' and path.stem == 'en_us' and '    observer:' in lines:
                    start, end = lines.index('    observer:'), lines.index('  carpet_translations:')
                    lines[start:end] = [line[2:] for line in lines[start:end]]
                result[path.relative_to(directory)] = lines
        return result

    compare('AMS and TIS language files', additions(reference), additions(ASSETS))
    actions = translations(ASSETS)
    upstream_actions = translations(reference)
    require({code for code, _ in actions} == {code for code, _ in upstream_actions}, 'Org locales differ')
    compare('Org action text in Leaves', {key: upstream_actions.get(key) for key in actions}, actions)

    package = Path('src/main/java') / API_PACKAGE
    compare('plugin API source without comments', api(upstream / 'lophine-api' / package),
            api(ROOT / 'leaves-api' / package))
    for directory in (upstream / 'lophine-api/paper-patches', server / 'paper-patches', server / 'minecraft-patches'):
        names = sorted(path.name for path in (directory / 'features').glob('*.patch') if 'carpet' in path.name.lower())
        require(names, f'No Carpet feature patches in {directory}')
        print(directory.relative_to(upstream), ', '.join(names))


def check_bundle(jar):
    """The only upstream package references allowed in the server are the bundled plugin API."""
    with ZipFile(jar) as bundle:
        members = bundle.namelist()
        require(not any('lophine' in name.lower() for name in members if name.endswith('.jar')),
                'Unexpected Lophine jar in the bundler')
        def classes(pattern):
            jars = [name for name in members if re.fullmatch(pattern, name)]
            require(len(jars) == 1, f'Expected one jar matching {pattern}, got {jars}')
            return ZipFile(BytesIO(bundle.read(jars[0])))

        with classes(r'META-INF/libraries/.+/leaves-api-[^/]+\.jar') as api_jar:
            exported = {name[:-6] for name in api_jar.namelist() if name.startswith(API_PACKAGE + '/') and name.endswith('.class')}
        require(API_PACKAGE + '/CarpetApi' in exported, 'No bundled Carpet API')
        refs = set()
        with classes(r'META-INF/versions/.+/[^/]+\.jar') as server:
            assets = {p.relative_to(ASSETS).as_posix(): p.read_bytes() for p in ASSETS.rglob('*') if p.is_file()}
            compare('bundled Carpet resources', assets, {
                name.removeprefix('assets/carpet/'): server.read(name) for name in server.namelist()
                if name.startswith('assets/carpet/') and not name.endswith('/')
            })
            for name in server.namelist():
                if name.endswith('.class'):
                    refs.update(m.decode('ascii') for m in re.findall(
                        rb'(?:fun/bm/lophine|me/earthme/luminol)/[a-zA-Z$0-9/_]+', server.read(name)))
        require(refs and refs <= exported, f'Unexpected or unresolved references: {sorted(refs - exported)}')
        print(f'PASS all {len(refs)} Lophine class references resolve to bundled API classes')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('upstream', type=Path, nargs='?', help='read-only Lophine checkout')
    parser.add_argument('--jar', type=Path, help='Leaves bundler jar')
    args = parser.parse_args()
    if not (args.upstream or args.jar):
        parser.error('supply the reference directory, --jar, or both')
    if args.upstream:
        check_reference(args.upstream)
    if args.jar:
        check_bundle(args.jar)
