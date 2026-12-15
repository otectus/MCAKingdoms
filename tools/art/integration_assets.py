#!/usr/bin/env python3
"""Generates the 0.4.0 integration resources: the neutral heraldry emblem for other mods' settlements (Village Ledger,
arrival banner) and Moonlight map-marker types and textures (a small banner on a pole, one per bundled kingdom in its
heraldry colour, one neutral) that Map Atlases and plain maps show; a tintable 16x16 pin for JourneyMap; and the 32x32
Antique Atlas marker with its tintable accent. Deterministic. Run: python3 -I tools/art/integration_assets.py"""
import json, pathlib
from PIL import Image

ROOT = pathlib.Path(__file__).resolve().parents[2] / 'src/main/resources'
ASSETS, DATA = ROOT / 'assets/mcakingdoms', ROOT / 'data/mcakingdoms'
PARCHMENT, INK, GOLD = (226, 210, 174, 255), (52, 36, 26, 255), (176, 140, 72, 255)
KINGDOMS = {}
for path in sorted((DATA / 'mcakingdoms/kingdoms').glob('*.json')):
    data = json.loads(path.read_text())
    KINGDOMS[path.stem] = tuple(int(data['heraldry']['color'][i:i + 2], 16) for i in (1, 3, 5)) + (255,)


def emblem():
    """A parchment shield with an ink rim and a four-point compass star: a place, not a kingdom."""
    size = 64
    image = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    px = image.load()
    for y in range(4, 60):
        half = 26 if y < 36 else max(0, int(26 - (y - 36) * 1.1))
        for x in range(32 - half, 32 + half):
            edge = x in (32 - half, 32 + half - 1) or y in (4, 5) or half - abs(x - 32 + 0.5) < 2.5
            px[x, y] = INK if edge else PARCHMENT
    for d in range(0, 16):
        w = max(0, 3 - d // 5)
        for o in range(-w, w + 1):
            for (x, y) in ((32 + o, 30 - d), (32 + o, 30 + d), (32 - d, 30 + o), (32 + d, 30 + o)):
                px[x, y] = GOLD if abs(o) < w else INK
    out = ASSETS / 'textures/gui/heraldry/external.png'
    out.parent.mkdir(parents=True, exist_ok=True)
    image.save(out)


def marker(name, colour):
    """An 8x8 marker: an ink pole with a banner in the given colour, as Moonlight's own markers are drawn."""
    image = Image.new('RGBA', (8, 8), (0, 0, 0, 0))
    px = image.load()
    for y in range(0, 8):
        px[1, y] = INK
    for y in range(1, 5):
        for x in range(2, 7):
            edge = y in (1, 4) or x == 6
            px[x, y] = INK if edge else colour
    out = ASSETS / f'textures/map_marker/{name}.png'
    out.parent.mkdir(parents=True, exist_ok=True)
    image.save(out)
    marker_type = DATA / f'moonlight/map_markers/{name}.json'
    marker_type.parent.mkdir(parents=True, exist_ok=True)
    marker_type.write_text('{}\n')


def banner_image(size, cloth, ink, accent_only=False, cloth_only=False):
    """A banner on a pole at any size: the pole and outline in ink, the cloth in the given colour."""
    image = Image.new('RGBA', (size, size), (0, 0, 0, 0))
    px = image.load()
    u = size / 16
    pole_x = int(3 * u)
    for y in range(int(1 * u), size - int(1 * u)):
        for dx in range(max(1, int(u))):
            if not cloth_only: px[pole_x + dx, y] = ink
    top, bottom, left, right = int(2 * u), int(10 * u), pole_x + max(1, int(u)), int(14 * u)
    for y in range(top, bottom):
        # the fly end is cut away in a small step in the lower half
        for x in range(left, right):
            edge = y in (top, bottom - 1) or x == right - 1
            tail = y >= (top + bottom) // 2 and x >= right - 1 - (y - (top + bottom) // 2) // 2 and x > right - int(3 * u)
            if tail and not edge:
                continue
            if edge or tail:
                if not cloth_only: px[x, y] = ink
            elif not accent_only or cloth_only:
                px[x, y] = cloth
    return image


def pins():
    white, ink = (240, 240, 240, 255), INK
    out = ASSETS / 'textures/gui/map/settlement_pin.png'
    out.parent.mkdir(parents=True, exist_ok=True)
    banner_image(16, white, ink).save(out)
    marker = ASSETS / 'textures/atlas/marker'
    marker.mkdir(parents=True, exist_ok=True)
    banner_image(32, PARCHMENT, ink).save(marker / 'settlement.png')
    banner_image(32, (200, 200, 200, 255), ink, cloth_only=True).save(marker / 'settlement_accent.png')
    # Antique Atlas draws a marker only between its nearClip and farClip zoom levels; a settlement shows at every zoom.
    (marker / 'settlement.png.mcmeta').write_text(json.dumps({"antique_atlas:marker": {"nearClip": 0}}, indent=2) + '\n')


def main():
    emblem()
    marker('settlement', PARCHMENT)
    for kingdom, colour in KINGDOMS.items():
        marker('settlement_' + kingdom, colour)
    pins()


if __name__ == '__main__':
    main()
