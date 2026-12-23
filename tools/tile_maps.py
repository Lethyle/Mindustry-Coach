"""Pixel-accurate map layers and responsive contact sheet."""
import math
from functools import lru_cache
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageColor
from matplotlib import colormaps
from tile_data import CHANNELS

BG, CARD, VOID = "#0e1219", "#1a222f", "#080d13"
TEXT, DIM, GOLD = "#edf2fa", "#a4b4c9", "#ffd277"
ORES = ["Copper", "Lead", "Coal", "Sand", "Scrap", "Titanium", "Thorium"]
COLORS = ["#ff995d", "#be95e8", "#8796a9", "#f7de87", "#da8077", "#599cff", "#fa76ca"]
TINT = dict(playable="#465870", built="#64d5e8", friendly_core="#66eda3", enemy_core="#ff5369")
TITLES = {"all": "All layers", "playable_ore": "Terrain + ore", "playable_built": "Terrain + built",
          "playable_factory": "Terrain + factories", "factory": "Factories", "playable": "Playable"}
FACTORIES = ("Graphite press|Multi-press|Silicon smelter|Silicon crucible|Kiln|Plastanium compressor|"
             "Phase weaver|Surge smelter|Cryofluid mixer|Pyratite mixer|Blast mixer|Melter|Separator|"
             "Disassembler|Spore press|Pulverizer|Coal centrifuge").split("|")


@lru_cache(None)
def font(size, bold=False):
    try:
        return ImageFont.truetype("seguisb.ttf" if bold else "segoeui.ttf", size)
    except OSError:
        return ImageFont.load_default(size=size)


def layers(name):
    if name == "all":
        return ["playable", "ore", "built", "factory", "friendly_core", "enemy_core"]
    if name.startswith("playable_"):
        return ["playable"] + layers(name[9:])
    if name == "cores":
        return ["friendly_core", "enemy_core"]
    if name.startswith("ch"):
        return [CHANNELS[int(k[2:])] for k in name.split("_")]
    return [name]


class Maps:
    def __init__(self, data, names, cmap):
        self.data = data
        self.h, self.w = data["playable"].shape
        self.images = {}
        self.counts = {}
        self.palette = (colormaps[cmap](np.linspace(0, 1, 17))[:, :3] * 255).astype("uint8")
        for name in names:
            keys = layers(name)
            if name != "all" and not any(k in data for k in keys[1:] or keys):
                continue
            rgb = np.empty((self.h, self.w, 3), dtype="uint8")
            rgb[:] = ImageColor.getrgb(VOID)
            for k in keys:
                if k not in data:
                    continue
                a = data[k]
                mask = a != 0
                if k in TINT:
                    rgb[mask] = ImageColor.getrgb(TINT[k])
                elif k == "ore":
                    rgb[mask] = np.array([ImageColor.getrgb(c) for c in COLORS])[(a[mask].astype(int)-1) % 7]
                else:
                    ids = a[mask].astype(int)
                    colors = self.palette[(ids-1) % 17].copy()
                    if k == "factory":
                        colors[ids > 17] //= 2
                    rgb[mask] = colors
            self.images[name] = Image.fromarray(rgb)
            if name != "all":
                self.counts[name] = sum(np.count_nonzero(data[k]) for k in keys[-1:] if k in data)

    def inspect(self, x, y):
        info = []
        for k, a in self.data.items():
            n = int(a[y, x])
            if not n:
                continue
            if k == "ore" and 1 <= n <= 7:
                info.append(ORES[n-1])
            elif k == "factory" and 1 <= n <= 34:
                info.append(("Enemy " if n > 17 else "") + FACTORIES[(n-1) % 17])
            else:
                info.append(k.replace("_", " ").capitalize() + (f" {n}" if n > 1 else ""))
        return "   ·   ".join(info) or "Obstructed"

    def render(self, width, height, focus=None, zoom=1, center=(.5, .5)):
        sheet = Image.new("RGB", (width, height), BG)
        pen = ImageDraw.Draw(sheet)
        names = [focus] if focus else list(self.images)
        count = len(names)
        if not count:
            return sheet, {}
        gap = 10

        def layout(cols):
            rows = math.ceil(count / cols)
            w, h = (width-gap)//cols, (height-gap)//rows
            return w, h, min((w-30)/self.w, (h-58)/self.h)

        cols = max(range(1, count+1), key=lambda c: layout(c)[2])
        w, h, scale = layout(cols)
        boxes = {}
        for i, name in enumerate(names):
            x, y = gap + i % cols*w, gap + i//cols*h
            pen.rounded_rectangle((x,y,x+w-gap,y+h-gap), 9, CARD, "#2c394b")
            title = TITLES.get(name, name.replace("_"," ").capitalize())
            pen.text((x+12,y+17), title, GOLD if name=="all" else TEXT, font(14,True), anchor="lm")
            label = f"{self.counts[name]:,}" if name in self.counts else ""
            if pen.textlength(title+label, font(14,True)) < w-46:
                pen.text((x+w-22,y+17), label, DIM, font(13), anchor="rm")
            mw, mh = max(1,round(self.w*scale)), max(1,round(self.h*scale))
            left, top = x+(w-gap-mw)//2, y+16+(h-gap-mh)//2
            src = self.images[name]
            sw, sh = max(1,round(self.w/zoom)), max(1,round(self.h/zoom))
            sx = max(0,min(self.w-sw,round(center[0]*self.w-sw/2)))
            sy = max(0,min(self.h-sh,round(center[1]*self.h-sh/2)))
            tile = src.resize((mw,mh), Image.Resampling.NEAREST, box=(sx,sy,sx+sw,sy+sh))
            sheet.paste(tile,(left,top))
            boxes[name] = (left,top,mw,mh,sx,sy,sw,sh)
        return sheet, boxes
