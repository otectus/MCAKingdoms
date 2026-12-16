#!/usr/bin/env python3
"""Generate charter art, heraldic blockstates and gameplay data.

Block models, block item models and their pixel art are authored directly in
src/main/resources/assets/mcakingdoms. Keep those files intact on regeneration.
Run: python3 -I tools/art/heraldry_assets.py
"""
import json, pathlib, random
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parents[2] / 'src/main/resources'
ASSETS, DATA = ROOT / 'assets/mcakingdoms', ROOT / 'data'
WAX = [(120, 24, 28), (148, 34, 38), (176, 52, 54)]
PARCHMENT = [(214, 196, 158), (226, 210, 174), (236, 224, 192), (198, 178, 140)]
INK = (52, 36, 26)


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + '\n')


def texture(name, draw, size=16):
    image = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    draw(image.load(), random.Random(name), size)
    path = ASSETS / 'textures' / f'{name}.png'
    path.parent.mkdir(parents=True, exist_ok=True)
    image.save(path)


def charter(px, rnd, size, sealed=False):
    for y in range(3, 13):
        for x in range(3, 13):
            px[x, y] = PARCHMENT[(x * 2 + y) % 4] + (255,)
    for x in range(2, 14):
        px[x, 2] = PARCHMENT[3] + (255,); px[x, 13] = PARCHMENT[3] + (255,)
    for y in range(5, 11, 2):
        for x in range(5, 11):
            if rnd.random() < 0.8: px[x, y] = INK + (255,)
    if sealed:
        for (x, y) in ((10, 11), (11, 11), (10, 12), (11, 12), (9, 12), (12, 12), (10, 13), (11, 13)):
            px[x, y] = WAX[1 if (x + y) % 2 else 2] + (255,)


def main():
    texture('item/kingdom_charter', lambda px, rnd, size: charter(px, rnd, size))
    texture('item/kingdom_charter_sealed', lambda px, rnd, size: charter(px, rnd, size, sealed=True))

    models = ASSETS / 'models'
    for block in ('kingdom_banner', 'heraldic_shield', 'court_noticeboard', 'seal_press'):
        write_json(ASSETS / f'blockstates/{block}.json', {'variants': {f'facing={f}': {'model': f'mcakingdoms:block/{block}', **({'y': y} if y else {})}
                                                                        for f, y in (('north', 0), ('east', 90), ('south', 180), ('west', 270))}})
    write_json(models / 'item/kingdom_charter.json', {'parent': 'minecraft:item/generated', 'textures': {'layer0': 'mcakingdoms:item/kingdom_charter'},
                                                       'overrides': [{'predicate': {'mcakingdoms:sealed': 1}, 'model': 'mcakingdoms:item/kingdom_charter_sealed'}]})
    write_json(models / 'item/kingdom_charter_sealed.json', {'parent': 'minecraft:item/generated', 'textures': {'layer0': 'mcakingdoms:item/kingdom_charter_sealed'}})

    copy = {'function': 'minecraft:copy_nbt', 'source': 'block_entity', 'ops': [
        {'source': f'Heraldry.{key}', 'target': f'BlockEntityTag.Heraldry.{key}', 'op': 'replace'} for key in ('Kingdom', 'Primary', 'Secondary')]}
    for block in ('kingdom_banner', 'heraldic_shield', 'court_noticeboard', 'seal_press'):
        entry = {'type': 'minecraft:item', 'name': f'mcakingdoms:{block}'}
        if block != 'seal_press': entry['functions'] = [copy]
        write_json(DATA / f'mcakingdoms/loot_tables/blocks/{block}.json', {'type': 'minecraft:block', 'pools': [
            {'rolls': 1, 'entries': [entry], 'conditions': [{'condition': 'minecraft:survives_explosion'}]}], 'random_sequence': f'mcakingdoms:blocks/{block}'})
    # Other registrars contribute to these same tool tags.
    for tool, blocks in [('axe', ('kingdom_banner', 'heraldic_shield', 'court_noticeboard')), ('pickaxe', ('seal_press',))]:
        path = DATA / f'minecraft/tags/blocks/mineable/{tool}.json'
        tag = json.loads(path.read_text()) if path.exists() else {'replace': False, 'values': []}
        for block in blocks:
            if f'mcakingdoms:{block}' not in tag['values']:
                tag['values'].append(f'mcakingdoms:{block}')
        write_json(path, tag)

    recipes = {
        'kingdom_banner': ({'type': 'minecraft:crafting_shaped', 'category': 'building', 'pattern': ['NWN', 'WWW', ' S '],
                            'key': {'N': {'item': 'minecraft:gold_nugget'}, 'W': {'tag': 'minecraft:wool'}, 'S': {'item': 'minecraft:stick'}},
                            'result': {'item': 'mcakingdoms:kingdom_banner'}, 'show_notification': True}, {'tag': 'minecraft:wool'}, 'has_wool'),
        'heraldic_shield': ({'type': 'minecraft:crafting_shaped', 'category': 'building', 'pattern': ['PNP', 'PPP', ' P '],
                             'key': {'P': {'tag': 'minecraft:planks'}, 'N': {'item': 'minecraft:iron_nugget'}},
                             'result': {'item': 'mcakingdoms:heraldic_shield'}, 'show_notification': True}, {'items': ['minecraft:iron_nugget']}, 'has_iron_nugget'),
        'court_noticeboard': ({'type': 'minecraft:crafting_shaped', 'category': 'building', 'pattern': ['SSS', 'PAP', 'PPP'],
                               'key': {'S': {'item': 'minecraft:stick'}, 'P': {'tag': 'minecraft:planks'}, 'A': {'item': 'minecraft:paper'}},
                               'result': {'item': 'mcakingdoms:court_noticeboard'}, 'show_notification': True}, {'items': ['minecraft:paper']}, 'has_paper'),
        'seal_press': ({'type': 'minecraft:crafting_shaped', 'category': 'misc', 'pattern': [' K ', 'IHI', 'PPP'],
                        'key': {'K': {'item': 'minecraft:piston'}, 'I': {'item': 'minecraft:iron_ingot'}, 'H': {'item': 'minecraft:honeycomb'}, 'P': {'tag': 'minecraft:planks'}},
                        'result': {'item': 'mcakingdoms:seal_press'}, 'show_notification': True}, {'items': ['minecraft:honeycomb']}, 'has_honeycomb'),
        'kingdom_charter': ({'type': 'minecraft:crafting_shapeless', 'category': 'misc',
                             'ingredients': [{'item': 'minecraft:paper'}, {'item': 'minecraft:paper'}, {'item': 'minecraft:paper'}, {'item': 'minecraft:ink_sac'}, {'item': 'minecraft:honeycomb'}],
                             'result': {'item': 'mcakingdoms:kingdom_charter'}}, {'items': ['minecraft:paper']}, 'has_paper'),
    }
    for name, (recipe, unlock, criterion) in recipes.items():
        write_json(DATA / f'mcakingdoms/recipes/{name}.json', recipe)
        write_json(DATA / f'mcakingdoms/advancements/recipes/{name}.json', {'parent': 'minecraft:recipes/root', 'criteria': {
            criterion: {'trigger': 'minecraft:inventory_changed', 'conditions': {'items': [unlock]}},
            'has_the_recipe': {'trigger': 'minecraft:recipe_unlocked', 'conditions': {'recipe': f'mcakingdoms:{name}'}}},
            'requirements': [[criterion, 'has_the_recipe']], 'rewards': {'recipes': [f'mcakingdoms:{name}']}})
    print('heraldry resources written')


if __name__ == '__main__':
    main()
