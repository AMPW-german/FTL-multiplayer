#!/usr/bin/env python3
"""
Make the Silent Capital's hangar (see doc/game/mainframe.md): the last
sector is CONCORD's gigafactory, a hangar the player fights their way into,
from left to right, to the Mainframe at its heart in the map's last column.

    python3 tools/capital_art.py ftl.dat                # make them
    python3 tools/capital_art.py ftl.dat --preview out/ # and a sheet there

Each picture goes over a beacon's ordinary background (see
AbstractEnvironment.renderColumnBackdrop), by the beacon's column on the
map: at the start, a sliver of the hangar at the right of the screen; a
jump to the right, more of it; and at the Mainframe, all of it. The
hangar's torn, holed by missiles and torpedoes and cracked, from the
fighting to get in, most of all near its torn edge: by the Mainframe it's
whole. Where there's no hangar, the picture's transparent, so the space
behind it shows.

The hangar's the ship selection screen's, widened,
the ships parked in it and all. Each column has VARIANTS pictures, so two
beacons in the same column don't look alike (the beacon picks one, see
xftlColumnBackdropVariants on the FINAL sector in sector_data.xml.append,
see SectorType.columnBackdrop): img/stars/xftl_capital_<column>_<variant>.png,
the Mainframe's column's all whole.
"""
import math
import random
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter

from ship_variants import MOD, Dat, insert

OUT = MOD / "img" / "stars" / "xftl_capital_%d_%d.png"
HANGAR_SOURCE = "img/customizeUI/custom_background.png"

# Where the hangar's background is stretched, and by how much, to 1920x1080
HANGAR_COLUMN = 923
HANGAR_COLUMNS = 640
HANGAR_ROW = 249
HANGAR_LEFT_ROW = 175
HANGAR_ROWS = 360
HANGAR_LEFT_STRIP = 262

# The map's columns (Sector.GRID_SIZE.x), and the pictures for each
COLUMNS = 9
VARIANTS = 2

# How much of the screen's width the hangar covers in the first column, and
# in the one before the Mainframe's
FIRST_COVER = 0.12
LAST_COVER = 0.88

# For each column before the Mainframe's: how many holes, and how many
# cracks. The fighting was fiercest near the way in.
HOLES = [5, 9, 12, 12, 11, 9, 7, 5]
CRACKS = [10, 18, 24, 28, 30, 30, 28, 24]

# The pictures are the game's window's size: sizes below are for 1280x720,
# scaled up by this
SCALE = 1.5

SOOT = (20, 14, 10, 255)
CRACK = (12, 10, 9, 255)
CRACK_LIGHT = (110, 100, 92, 255)
EMBER_GLOW = (255, 110, 30)
EMBER = (255, 170, 80, 255)
TORN = (45, 38, 34, 255)
RIB = (52, 48, 44, 255)
RIB_LIGHT = (96, 90, 82, 255)
RIB_END = (36, 32, 30, 255)
DEBRIS = (70, 66, 60, 255)
DEBRIS_LIGHT = (120, 112, 100, 255)


def background(dat):
    """The capital hangar's background: vanilla's ship-selection hangar, widened."""
    vanilla = dat.image(HANGAR_SOURCE).convert("RGBA")
    wide = insert(vanilla, "x", HANGAR_COLUMN, HANGAR_COLUMNS, HANGAR_COLUMN - 1)
    w, h = wide.size
    left = insert(wide.crop((0, 0, HANGAR_LEFT_STRIP, h)), "y", HANGAR_LEFT_ROW, HANGAR_ROWS, HANGAR_LEFT_ROW - 1)
    rest = insert(wide.crop((HANGAR_LEFT_STRIP, 0, w, h)), "y", HANGAR_ROW, HANGAR_ROWS, HANGAR_ROW - 1)
    out = Image.new("RGBA", (w, h + HANGAR_ROWS))
    out.paste(left, (0, 0))
    out.paste(rest, (HANGAR_LEFT_STRIP, 0))
    return out


def noise1d(rng, n, octaves):
    """Smooth random offsets, n of them: each octave's (period, amplitude)."""
    out = [0.0] * n
    for period, amp in octaves:
        knots = [rng.uniform(-amp, amp) for _ in range(n // period + 3)]
        for i in range(n):
            k, t = divmod(i / period, 1)
            k = int(k)
            t = t * t * (3 - 2 * t)
            out[i] += knots[k] * (1 - t) + knots[k + 1] * t
    return out


def hole(rng, cx, cy, r, points=40):
    """A rough round hole: smooth on the whole, jagged in the small."""
    wobble = noise1d(rng, points + 1, ((8, 0.18), (2, 0.08)))
    squash = rng.uniform(0.7, 1.0)
    turn = rng.uniform(0, math.pi)
    pts = []
    for i in range(points):
        a = 2 * math.pi * i / points
        rr = r * (1 + wobble[i])
        x, y = rr * math.cos(a), rr * math.sin(a) * squash
        pts.append((cx + x * math.cos(turn) - y * math.sin(turn), cy + x * math.sin(turn) + y * math.cos(turn)))
    return pts


def crack(dark, light, rng, x, y, length, angle, width, depth=0):
    """A crack wandering across the plating, branching now and then."""
    while length > 0:
        angle += rng.uniform(-0.45, 0.45)
        step = rng.uniform(4, 9) * SCALE
        nx, ny = x + step * math.cos(angle), y + step * math.sin(angle)
        dark.line((x, y, nx, ny), fill=255, width=width)
        light.line((x + 1, y + 1, nx + 1, ny + 1), fill=255, width=1)
        x, y = nx, ny
        if depth < 2 and rng.random() < 0.12:
            crack(dark, light, rng, x, y, length / 3,
                  angle + rng.choice((-1, 1)) * rng.uniform(0.6, 1.2), max(1, width - 1), depth + 1)
        length -= 1


def fill(size, colour):
    return Image.new("RGBA", size, colour)


def picture(hangar, cover, holes, cracks, seed):
    """The hangar covering [cover] of the screen from the right, torn."""
    w, h = hangar.size
    rng = random.Random(seed)
    if cover >= 1:
        return whole(hangar)

    # Its torn edge
    base = w * (1 - cover)
    edge = [base + o for o in noise1d(rng, h, ((90, 60), (27, 21), (8, 6)))]
    present = Image.new("L", (w, h), 0)
    pd = ImageDraw.Draw(present)
    for y in range(h):
        pd.line((max(0, edge[y]), y, w, y), fill=255)

    # The holes punched through it, more of them near the edge
    holes_mask = Image.new("L", (w, h), 0)
    hd = ImageDraw.Draw(holes_mask)
    punched = []
    for _ in range(holes):
        y = rng.uniform(30, h - 30)
        left = max(0, edge[int(y)])
        span = w - left
        x = left + span * (rng.random() ** 1.8)
        r = rng.uniform(14, 46) * SCALE * (1.25 if x - left < span * 0.3 else 0.85)
        punched.append((x, y, r))
        hd.polygon(hole(rng, x, y, r), fill=255)
    present = ImageChops.subtract(present, holes_mask)

    # Soot, blotchy, near every opening
    opening = ImageChops.invert(present)
    near = opening.filter(ImageFilter.MaxFilter(13)).filter(ImageFilter.GaussianBlur(24)) \
        .point(lambda v: min(255, v * 2))
    plate = Image.composite(fill((w, h), SOOT), hangar, near.point(lambda v: int(v * 0.9)))
    rng_state = rng.getstate()
    random.seed(seed)
    blotch = Image.effect_noise((w // 12, h // 12), 60).resize((w, h), Image.BILINEAR)
    plate = Image.composite(fill((w, h), SOOT), plate,
                            ImageChops.multiply(near, blotch.point(lambda v: max(0, v - 128))))
    rng.setstate(rng_state)

    # Cracks, from the holes and the edge
    dark_mask = Image.new("L", (w, h), 0)
    light_mask = Image.new("L", (w, h), 0)
    dark, light = ImageDraw.Draw(dark_mask), ImageDraw.Draw(light_mask)
    for _ in range(cracks):
        if punched and rng.random() < 0.7:
            x, y, r = rng.choice(punched)
            a = rng.uniform(0, 2 * math.pi)
            x, y = x + r * math.cos(a), y + r * math.sin(a)
        else:
            y = rng.uniform(0, h - 1)
            x = max(0, edge[int(y)]) + 2
            a = rng.uniform(-0.6, 0.6)
        crack(dark, light, rng, x, y, rng.uniform(8, 30), a, 3)
    plate = Image.composite(fill((w, h), CRACK_LIGHT), plate, light_mask.point(lambda v: v // 3))
    plate = Image.composite(fill((w, h), CRACK), plate, dark_mask)

    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(plate, (0, 0), present)

    # The ribs under the plating, sticking out of its torn edge
    od = ImageDraw.Draw(out)
    y = rng.randint(0, 30)
    while y < h:
        x = edge[y]
        length = rng.randint(12, 46) * SCALE
        thick = round(5 * SCALE)
        od.rectangle((x - length, y, x + 2, y + thick), fill=RIB)
        od.line((x - length, y, x + 2, y), fill=RIB_LIGHT)
        od.rectangle((x - length - 4, y - 1, x - length, y + thick + 1), fill=RIB_END)
        y += rng.randint(57, 90)

    # The torn metal's rim: hot in patches, charred elsewhere, with a glow
    # (over the space behind, so it's partly see-through)
    rim = ImageChops.subtract(opening.filter(ImageFilter.MaxFilter(7)), opening)
    random.seed(seed + 1)
    patches = Image.effect_noise((w // 15, h // 15), 90).resize((w, h), Image.NEAREST) \
        .point(lambda v: 255 if v > 175 else 0)
    hot = ImageChops.multiply(rim.point(lambda v: 255 if v else 0), patches)
    glow = hot.filter(ImageFilter.GaussianBlur(7)).point(lambda v: min(255, v * 3) // 3)
    out = Image.alpha_composite(out, Image.merge("RGBA", (*fill((w, h), EMBER_GLOW + (0,)).split()[:3], glow)))
    out.paste(fill((w, h), TORN), (0, 0), ImageChops.subtract(rim, hot))
    out.paste(fill((w, h), EMBER), (0, 0), hot)

    # Debris drifting out of the holes, towards the way in
    od = ImageDraw.Draw(out)
    for x, y, r in punched:
        for _ in range(rng.randint(2, 6)):
            a = rng.uniform(math.pi * 0.6, math.pi * 1.4)
            d = r + rng.uniform(5, 60) * SCALE
            px, py = x + d * math.cos(a), y + d * math.sin(a)
            s = rng.randint(2, 5) * SCALE
            od.rectangle((px, py, px + s, py + s - 1), fill=DEBRIS)
            od.point((px, py), fill=DEBRIS_LIGHT)
    return out


def whole(hangar):
    """The Mainframe's hangar: whole, its corners in shadow."""
    w, h = hangar.size
    shade = Image.new("L", (w, h), 0)
    ImageDraw.Draw(shade).ellipse((-300, -375, w + 300, h + 375), fill=255)
    shade = ImageChops.invert(shade.filter(ImageFilter.GaussianBlur(180))).point(lambda v: v // 2)
    return Image.composite(fill((w, h), (0, 0, 0, 255)), hangar, shade)


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    hangar = background(Dat(sys.argv[1])).convert("RGBA")
    OUT.parent.mkdir(parents=True, exist_ok=True)
    made = []
    for column in range(COLUMNS - 1):
        cover = FIRST_COVER + (LAST_COVER - FIRST_COVER) * column / (COLUMNS - 2)
        for variant in range(VARIANTS):
            image = picture(hangar, cover, HOLES[column], CRACKS[column], column * 100 + variant)
            image.save(str(OUT) % (column, variant), optimize=True)
            made.append(image)
    # (the Mainframe's, whole: the same for every variant)
    image = whole(hangar)
    for variant in range(VARIANTS):
        image.save(str(OUT) % (COLUMNS - 1, variant), optimize=True)
    made.append(image)
    print("Made the Silent Capital's hangar, %d pictures" % len(made))

    if len(sys.argv) >= 4 and sys.argv[2] == "--preview":
        out = Path(sys.argv[3])
        out.mkdir(parents=True, exist_ok=True)
        # Each column's first, over plain black, on one sheet
        w, h = made[0].width // 4, made[0].height // 4
        sheet = Image.new("RGB", (w * 3, h * 3), (0, 0, 0))
        for i, image in enumerate(made[0:-1:VARIANTS] + made[-1:]):
            tile = Image.new("RGBA", image.size, (8, 8, 20, 255))
            tile.alpha_composite(image)
            sheet.paste(tile.convert("RGB").resize((w, h), Image.LANCZOS), ((i % 3) * w, (i // 3) * h))
        sheet.save(out / "capital_hangar.png")


if __name__ == "__main__":
    main()
