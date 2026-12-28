#!/usr/bin/env python3
"""Fast resource checks that need no Minecraft (H04): every bundled JSON parses; the three bundled languages have the
same keys and the same placeholders; every keyed message in the Java sources names a key that exists, with an English
fallback equal to en_us. Run: python3 -I tools/test/validate_resources.py"""
import argparse, json, pathlib, re, sys, tomllib
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import outcome
parser = argparse.ArgumentParser(description='Validate bundled JSONs and localization files.')
parser.add_argument('--root', default=str(pathlib.Path(__file__).resolve().parents[2]), help='Mod subproject root (default: repo root)')
ROOT = pathlib.Path(parser.parse_args().root).resolve()
problems = []
for path in sorted((ROOT / 'src/main/resources').rglob('*.json')) + sorted((ROOT / 'src/realms/resources').rglob('*.json')) + sorted((ROOT / 'examples').rglob('*.json')):
    if '/invalid/' in path.as_posix(): continue  # the invalid examples are meant to fail their loaders, not JSON parsing
    try: json.loads(path.read_text(encoding='utf-8'))
    except (ValueError, UnicodeDecodeError) as failure: problems.append(f'{path.relative_to(ROOT)}: {failure}')
lang = {l: json.loads((ROOT / f'src/main/resources/assets/mcakingdoms/lang/{l}.json').read_text(encoding='utf-8')) for l in ('en_us', 'es_es', 'zh_cn', 'pt_br')}
placeholder = re.compile(r'%(?:\d+\$)?s')
for key, english in lang['en_us'].items():
    for locale in ('es_es', 'zh_cn', 'pt_br'):
        other = lang[locale].get(key)
        if other is None: problems.append(f'{locale} lacks {key}'); continue
        if len(placeholder.findall(other.replace('%%', ''))) != len(placeholder.findall(english.replace('%%', ''))):
            problems.append(f'{locale} {key}: placeholder count differs from en_us')
for locale in ('es_es', 'zh_cn', 'pt_br'):
    problems.extend(f'{locale} has extra key {key}' for key in lang[locale] if key not in lang['en_us'])
# A key is a literal, or a file's own prefix constant plus a literal (static final String P = "a.b."; P + "c"). A prefix
# constant may be built on another class's constant (P = DynastyService.P + "page.") or be that constant
# (P = DevelopmentService.P;); the class is looked up by name, so several classes may each have their own P.
call = re.compile(r'Keyed\.(?:text|refuse|require)\((?:[^"]*?[,(]\s*)??(?:([A-Z]+)\s*\+\s*)?"([a-z0-9_.]+)"\s*,\s*"((?:[^"\\]|\\.)*)"')
constant = re.compile(r'static final String ([A-Z]+)\s*=\s*(?:([A-Za-z]+)\.([A-Z]+)\s*(?:\+\s*)?)?(?:"([a-z0-9_.]*)")?\s*;')
prefixes, classes = {}, {}
for java_root in (ROOT / 'src/main/java', ROOT / 'src/realms/java'):
    if not java_root.is_dir(): continue
    for path in java_root.rglob('*.java'):
        classes.setdefault(path.stem, []).append(path)
        for name, owner, outer, value in constant.findall(path.read_text(encoding='utf-8')):
            prefixes.setdefault(path, {})[name] = (owner, outer, value)
def prefix(path, name, depth=0):
    entry = prefixes.get(path, {}).get(name)
    if entry is None or depth > 8: return None
    owner, outer, value = entry
    if not owner: return value
    found = [p for p in classes.get(owner, []) if outer in prefixes.get(p, {})]
    head = prefix(found[0], outer, depth + 1) if len(found) == 1 else None
    return None if head is None else head + value
for java_root in (ROOT / 'src/main/java', ROOT / 'src/realms/java'):
    if not java_root.is_dir(): continue
    for path in sorted(java_root.rglob('*.java')):
        for match in call.finditer(path.read_text(encoding='utf-8')):
            head = prefix(path, match.group(1)) if match.group(1) else ''
            if head is None: problems.append(f'{path.name}: keyed message uses unknown prefix {match.group(1)}'); continue
            key, fallback = head + match.group(2), json.loads('"' + match.group(3) + '"')
            if key not in lang['en_us']: problems.append(f'{path.name}: keyed message {key} has no en_us entry')
            elif lang['en_us'][key] != fallback: problems.append(f'{path.name}: {key} fallback differs from en_us')
# Validate docs/presets/**/*.toml against declared config keys so shipped preset examples never drift.
config_map = {
    'mcakingdoms-common.toml': 'src/main/java/dev/otectus/mcakingdoms/config/McaKingdomsConfig.java',
    'mcakingdoms-client.toml': 'src/main/java/dev/otectus/mcakingdoms/presentation/PresentationConfig.java',
    'mcakingdoms-civic-common.toml': 'src/main/java/dev/otectus/mcakingdoms/civic/CivicConfig.java',
    'mcakingdoms-factions-common.toml': 'src/main/java/dev/otectus/mcakingdoms/factions/config/FactionConfig.java',
    'mcakingdoms-warfare-common.toml': 'src/main/java/dev/otectus/mcakingdoms/warfare/WarfareConfig.java',
    'mcakingdoms-evolution-common.toml': 'src/main/java/dev/otectus/mcakingdoms/evolution/EvolutionConfig.java',
    'mcakingdoms-integrations-common.toml': 'src/main/java/dev/otectus/mcakingdoms/integration/IntegrationConfig.java',
    'mcakingdoms-townstead-common.toml': 'src/main/java/dev/otectus/mcakingdoms/compat/townstead/TownsteadIntegrationConfig.java',
    'mcakingdoms-realms-common.toml': 'src/realms/java/dev/otectus/mcakingdoms/realm/RealmConfig.java',
}
cfg_key_re = re.compile(r'\.define(?:InRange|Enum|List|ListAllowEmpty)?\s*\(\s*(?:"([^"]+)"|List\.of\("([^"]+)"\))')
cfg_push_re = re.compile(r'\.push\(\s*"([^"]+)"\s*\)')
presets_dir = ROOT / 'docs/presets'
if presets_dir.is_dir():
    for toml_path in sorted(presets_dir.rglob('*.toml')):
        try:
            parsed_toml = tomllib.loads(toml_path.read_text(encoding='utf-8'))
        except Exception as failure:
            problems.append(f'{toml_path.relative_to(ROOT)}: TOML parse error: {failure}')
            continue
        rel_cfg = config_map.get(toml_path.name)
        if not rel_cfg or not (ROOT / rel_cfg).is_file():
            problems.append(f'{toml_path.relative_to(ROOT)}: unknown config target {toml_path.name}')
            continue
        src_txt = (ROOT / rel_cfg).read_text(encoding='utf-8')
        valid_keys = {a or b for a, b in cfg_key_re.findall(src_txt)}
        valid_sections = set(cfg_push_re.findall(src_txt))
        def check_toml_dict(d, sec_prefix=''):
            for k, v in d.items():
                if isinstance(v, dict):
                    if k not in valid_sections:
                        problems.append(f'{toml_path.relative_to(ROOT)}: unknown section [{sec_prefix}{k}]')
                    check_toml_dict(v, f'{sec_prefix}{k}.')
                elif k not in valid_keys:
                    problems.append(f'{toml_path.relative_to(ROOT)}: unknown key {sec_prefix}{k}')
        check_toml_dict(parsed_toml)
if problems:
    for problem in problems[:60]: print(problem)
    outcome.finish('FAIL', f'{len(problems)} resource problem(s)', 'resources')
outcome.finish('PASS', f'JSON parses; {len(lang["en_us"])} keys in each language with matching placeholders; keyed messages match en_us', 'resources')
