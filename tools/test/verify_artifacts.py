#!/usr/bin/env python3
"""Check final release jars do not accidentally ship test fixtures or optional dependencies."""
import argparse,pathlib,zipfile,hashlib
parser=argparse.ArgumentParser(description='Verify release jar packaging invariants.')
parser.add_argument('--root',default=str(pathlib.Path(__file__).resolve().parents[2]),help='Mod subproject root (default: repo root)')
root=pathlib.Path(parser.parse_args().root).resolve()
descriptor='META-INF/neoforge.mods.toml' if (root/'src/main/resources/META-INF/neoforge.mods.toml').is_file() else 'META-INF/mods.toml'
properties=dict(line.strip().split('=',1) for line in (root/'gradle.properties').read_text().splitlines() if '=' in line and not line.startswith('#'))
for suffix in ('','-standalone','-api','-sources'):
    path=root/'build/libs'/f"{properties['mod_id']}-{properties['mod_version']}{suffix}.jar"
    with zipfile.ZipFile(path) as jar:
        names=jar.namelist()
        assert not any('clienttest' in n or 'mcakingdoms_client_test' in n or 'GameTests' in n or 'acceptance/' in n for n in names),f'Test content leaked: {path}'
        optional=('forge/net/mca/','net/mca/','forge/net/conczin/mca/','net/conczin/mca/',
                  'dev/architectury/','com/talhanation/recruits/','dev/otectus/mcaquests/','dev/otectus/mcaconversations/',
                  'dev/otectus/mcareputation/','com/aetherianartificer/townstead/')
        assert not any(n.startswith(optional) for n in names),f'Optional dependency embedded: {path}'
        if suffix=='-standalone':
            forbidden_standalone=('dev/otectus/mcakingdoms/realm/','data/mcakingdoms/mcakingdoms_realms/',
                                  'dev/otectus/mcakingdoms/interaction/RealmTasks.class',
                                  'dev/otectus/mcakingdoms/compat/companions/',
                                  'data/mcakingdoms/tags/blocks/constructed.json',
                                  'data/mcakingdoms/tags/block/constructed.json',
                                  'data/mcakingdoms/recipes/storehouse.json','data/mcakingdoms/recipes/strongbox.json',
                                  'data/mcakingdoms/recipes/market_stall.json','data/mcakingdoms/recipes/detention_cell.json',
                                  'data/mcakingdoms/recipe/storehouse.json','data/mcakingdoms/recipe/strongbox.json',
                                  'data/mcakingdoms/recipe/market_stall.json','data/mcakingdoms/recipe/detention_cell.json')
            assert not any(n.startswith(forbidden_standalone) for n in names),f'Optional realms module leaked into standalone: {path}'
            assert descriptor in names and 'assets/mcakingdoms/lang/en_us.json' in names and 'assets/mcakingdoms/lang/pt_br.json' in names
            assert not any(n.endswith('.java') for n in names)
        elif suffix=='-sources':
            assert 'dev/otectus/mcakingdoms/McaKingdoms.java' in names,f'Core sources missing from {path}'
            assert 'dev/otectus/mcakingdoms/realm/RealmsModuleBootstrap.java' in names,f'Living Realms sources missing from {path}'
        elif suffix=='-api':
            classes=[n for n in names if n.endswith('.class')]
            assert classes and all(n.startswith('dev/otectus/mcakingdoms/api/') for n in classes)
            assert not any(n.endswith(('.json','.toml','.png')) for n in names)
            forbidden=tuple(s.encode() for s in (*optional,'net/minecraft/client/',
                            'dev/otectus/mcakingdoms/core/','dev/otectus/mcakingdoms/client/',
                            'dev/otectus/mcakingdoms/compat/','dev/otectus/mcakingdoms/factions/',
                            'dev/otectus/mcakingdoms/integration/'))
            assert all(not any(value in jar.read(n) for value in forbidden) for n in classes)
        elif suffix=='':
            assert descriptor in names and 'assets/mcakingdoms/lang/en_us.json' in names and 'assets/mcakingdoms/lang/pt_br.json' in names
            assert not any(n.endswith('.java') for n in names)
        print(f'PASS {path.name}: {len(names)} entries; sha256 {hashlib.sha256(path.read_bytes()).hexdigest()}')
