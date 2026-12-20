# -*- coding: utf-8 -*-
"""从参考图生成 LYNK 启动图标（全出血双色拉丝 Logo）。
- 取参考 JPG 中方形 Logo 的内部区域（去掉外框细线），四周按边缘色延展成满幅图案
- ic_launcher_foreground: 108dp 画布中居中放 72dp 图案（自适应图标各形状裁切后图案完整可见）
- ic_launcher / ic_launcher_round: 圆角方形 / 圆形 旧式图标
"""
from PIL import Image, ImageDraw, ImageFilter
import os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "tools", "icon_src", "lynk_logo_ref.jpg")
RES = os.path.join(ROOT, "LynkCoApp", "app", "src", "main", "res")
OUT = os.path.join(ROOT, "tools", "icon_src")

def build_art():
    im = Image.open(SRC).convert("RGB")
    # 参考图中 Logo 方块 bbox = (257,36)-(764,545)，向里收 14px 去掉外框细线与圆角
    inner = im.crop((271, 50, 751, 532))  # 480 x 482
    w, h = inner.size
    big = 512
    px, py = (big - w) // 2, (big - h) // 2
    art = Image.new("RGB", (big, big))
    art.paste(inner, (px, py))
    # 图案由竖直/水平色带构成：上下用首末行延展，左右用首末列延展，四角取角点色
    top = inner.crop((0, 0, w, 1)).resize((w, py))
    bot = inner.crop((0, h - 1, w, h)).resize((w, big - py - h))
    art.paste(top, (px, 0))
    art.paste(bot, (px, py + h))
    left = art.crop((px, 0, px + 1, big)).resize((px, big))
    right = art.crop((px + w - 1, 0, px + w, big)).resize((big - px - w, big))
    art.paste(left, (0, 0))
    art.paste(right, (px + w, 0))
    art.paste(art.getpixel((px, 0)), (0, 0, px, py))
    art.paste(art.getpixel((px + w - 1, 0)), (px + w, 0, big, py))
    art.paste(art.getpixel((px, big - 1)), (0, py + h, px, big))
    art.paste(art.getpixel((px + w - 1, big - 1)), (px + w, py + h, big, big))
    master = art.resize((1024, 1024), Image.LANCZOS)
    return master

def rounded_mask(size, radius, shape="rect"):
    m = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(m)
    if shape == "circle":
        d.ellipse((0, 0, size - 1, size - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, size - 1, size - 1), radius=radius, fill=255)
    return m

def main():
    src_ref = os.path.join(ROOT, "tools", "icon_src", "lynk_logo_ref.jpg")
    if not os.path.exists(src_ref) and len(sys.argv) > 1:
        import shutil
        shutil.copyfile(sys.argv[1], src_ref)
    master = build_art()
    master.save(os.path.join(OUT, "lynk_icon_master.png"))

    dens = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}
    for name, k in dens.items():
        d = os.path.join(RES, "mipmap-" + name)
        # 旧式圆角方形 48dp
        s = int(round(48 * k))
        ic = master.resize((s, s), Image.LANCZOS).convert("RGBA")
        ic.putalpha(rounded_mask(s, int(s * 0.225)))
        ic.save(os.path.join(d, "ic_launcher.png"))
        # 旧式圆形 48dp
        rc = master.resize((s, s), Image.LANCZOS).convert("RGBA")
        rc.putalpha(rounded_mask(s, 0, "circle"))
        rc.save(os.path.join(d, "ic_launcher_round.png"))
        # 自适应前景 108dp：图案占中间 72dp
        f = int(round(108 * k))
        art_s = int(round(72 * k))
        fg = Image.new("RGBA", (f, f), (0, 0, 0, 0))
        art = master.resize((art_s, art_s), Image.LANCZOS).convert("RGBA")
        fg.paste(art, ((f - art_s) // 2, (f - art_s) // 2))
        fg.save(os.path.join(d, "ic_launcher_foreground.png"))

    # 预览：深色/浅色背景 + 各形状遮罩
    def masked(art, size, shape):
        if shape == "squircle":
            # 近似 ColorOS 超椭圆
            m = Image.new("L", (size, size), 0)
            d = ImageDraw.Draw(m)
            d.rounded_rectangle((0, 0, size - 1, size - 1), radius=int(size * 0.30), fill=255)
        elif shape == "circle":
            m = rounded_mask(size, 0, "circle")
        else:
            m = Image.new("L", (size, size), 255)
        a = art.resize((size, size), Image.LANCZOS).convert("RGBA")
        a.putalpha(m)
        return a
    prev = Image.new("RGB", (4 * 230 + 20, 2 * 250 + 20), (245, 245, 245))
    dd = ImageDraw.Draw(prev)
    dd.rectangle((0, 250, prev.size[0], prev.size[1]), fill=(12, 13, 16))
    shapes = ["squircle", "circle", "roundrect", "square"]
    for i, sh in enumerate(shapes):
        for row in range(2):
            tile = masked(master, 200, sh)
            prev.paste(tile, (20 + i * 230, 25 + row * 250), tile)
    prev.save(os.path.join(ROOT, "tools", "tmp_icon", "icon_preview.png"))
    # 小尺寸预览
    small = Image.new("RGB", (5 * 70 + 10, 90), (245, 245, 245))
    for i, s in enumerate([48, 60, 72, 96, 128]):
        t = masked(master, s, "squircle")
        small.paste(t, (8 + i * 70, (90 - s) // 2), t)
    small.save(os.path.join(ROOT, "tools", "tmp_icon", "icon_small_preview.png"))
    print("done")

if __name__ == "__main__":
    main()
