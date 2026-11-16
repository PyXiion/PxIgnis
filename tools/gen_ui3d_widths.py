#!/usr/bin/env python3
"""Generates the glyph advance table of src/main/resources/ui3d/widgets.lua from the vanilla client jar.

    tools/gen_ui3d_widths.py [client.jar]     # prints the Lua table; paste between the BEGIN/END GENERATED markers

Advance of a bitmap-provider glyph (vanilla BitmapProvider): scale = provider height / cell height,
advance = int(0.5 + (rightmost non-transparent column + 1) * scale) + 1. `space` providers give fixed advances.
The first provider that has a char wins. Only the ranges ui3d text uses are emitted, without the default 6 px; every other glyph counts 6.
"""
import io, json, sys, zipfile
from PIL import Image

jar = sys.argv[1] if len(sys.argv) > 1 else None
if jar is None:
    import glob, os
    jar = glob.glob(os.path.expanduser("~/.gradle/caches/fabric-loom/*/minecraft-client.jar"))[-1]
z = zipfile.ZipFile(jar)
adv = {}

def provider_list(name):
    out = []
    for p in json.loads(z.read(name))["providers"]:
        if p["type"] == "reference":
            out += provider_list("assets/minecraft/font/%s.json" % p["id"].split(":")[-1])
        else:
            out.append(p)
    return out

for p in provider_list("assets/minecraft/font/default.json"):
    if p["type"] == "space":
        for c, a in p["advances"].items():
            adv.setdefault(c, a)
    elif p["type"] == "bitmap" and p["file"].startswith("minecraft:"):
        img = Image.open(io.BytesIO(z.read("assets/minecraft/textures/" + p["file"].split(":")[1]))).convert("RGBA")
        rows = p["chars"]
        cols = max(len(r) for r in rows)
        cw, ch = img.width // cols, img.height // len(rows)
        scale = p.get("height", 8) / ch
        for ri, row in enumerate(rows):
            for ci, c in enumerate(row):
                if c in ("\0", " ") or c in adv:
                    continue
                right = -1
                for x in range(cw):
                    if any(img.getpixel((ci * cw + x, ri * ch + y))[3] for y in range(ch)):
                        right = x
                adv[c] = int(0.5 + (right + 1) * scale) + 1

WANTED = [(0x20, 0x7e), (0xa0, 0xff), (0x400, 0x4ff), (0x2010, 0x2026), (0x2116, 0x2116), (0x20ac, 0x20bd)]
by = {}
for lo, hi in WANTED:
    for cp in range(lo, hi + 1):
        c = chr(cp)
        if c in adv:
            by.setdefault(adv[c], []).append(c)
for a in sorted(by):
    if a == 6:
        continue  # the default advance
    print('    [%d] = "%s",' % (a, "".join(by[a]).replace("\\", "\\\\").replace('"', '\\"')))
