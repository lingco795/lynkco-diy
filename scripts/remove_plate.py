# -*- coding: utf-8 -*-
"""去掉 360° 实拍车模 30 帧里的「汽车之家」牌照文字。

做法（逐帧）：
1. 在牌照附近取 ROI（候选框外扩若干像素）
2. 把暗像素（车身 / 透明底）从 ROI 边界做洪泛 → 得到「外部」；
   其余不透明像素即牌照区域（白底环 + 被白底包围的深色文字）
3. 牌照区域里的「干净白底」像素作为边界条件，对其余（文字）像素解 Laplace 方程做平滑补全，
   保留牌照本身的明暗渐变，文字完全消失，外圈与车身交界保持原样
4. 只写回 RGB，alpha 不变；另存原图目录覆盖 webp
"""
import os, shutil, sys
from collections import deque
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIR = os.path.join(ROOT, "LynkCoApp", "app", "src", "main", "assets", "car360")

# 各帧牌照白底的大致包围盒（x0, y0, x1, y1），可见牌照的 24 帧；9/10/11/24/25/26 帧牌照侧对不可见
PLATES = {
    0: (181, 208, 254, 238),
    1: (245, 209, 325, 239),
    2: (316, 210, 401, 240),
    3: (392, 211, 479, 240),
    4: (466, 212, 551, 241),
    5: (542, 212, 622, 241),
    6: (612, 212, 685, 240),
    7: (676, 211, 738, 240),
    8: (766, 202, 816, 250),
    12: (38, 188, 87, 228),
    13: (68, 190, 130, 230),
    14: (110, 191, 185, 232),
    15: (164, 192, 250, 233),
    16: (230, 193, 323, 234),
    17: (303, 194, 400, 235),
    18: (380, 195, 479, 235),
    19: (460, 195, 558, 235),
    20: (537, 195, 631, 235),
    21: (610, 195, 696, 235),
    22: (674, 195, 750, 235),
    23: (772, 193, 822, 233),
    27: (38, 188, 97, 239),
    28: (79, 199, 141, 241),
    29: (121, 201, 195, 243),
}

MARGIN = 6
DARK = 100          # 亮度低于此值视为暗（车身 / 文字）
LAPLACE_ITERS = 600


def luma(p):
    return 0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]


def is_clean_white(p):
    """牌照白底：亮、低饱和、暖白（排除蓝字/红字及其浅色描边像素）"""
    r, g, b = p[0], p[1], p[2]
    mx, mn = max(r, g, b), min(r, g, b)
    return luma(p) > 165 and (mx - mn) < 38 and -2 <= (r - b) <= 34 and b <= r + 2


def clean_plate(im, box, debug=None):
    W, H = im.size
    px = im.load()
    x0, y0, x1, y1 = box
    rx0, ry0 = max(0, x0 - MARGIN), max(0, y0 - MARGIN)
    rx1, ry1 = min(W, x1 + MARGIN), min(H, y1 + MARGIN)
    rw, rh = rx1 - rx0, ry1 - ry0

    def opaque(x, y):
        return px[x, y][3] >= 128

    def dark(x, y):
        return (not opaque(x, y)) or luma(px[x, y]) < DARK

    # 1) 从 ROI 边界沿暗像素洪泛，标记「外部」
    outside = [[False] * rw for _ in range(rh)]
    dq = deque()
    for x in range(rx0, rx1):
        for y in (ry0, ry1 - 1):
            if dark(x, y) and not outside[y - ry0][x - rx0]:
                outside[y - ry0][x - rx0] = True
                dq.append((x, y))
    for y in range(ry0, ry1):
        for x in (rx0, rx1 - 1):
            if dark(x, y) and not outside[y - ry0][x - rx0]:
                outside[y - ry0][x - rx0] = True
                dq.append((x, y))
    while dq:
        cx, cy = dq.popleft()
        for nx, ny in ((cx + 1, cy), (cx - 1, cy), (cx, cy + 1), (cx, cy - 1)):
            if rx0 <= nx < rx1 and ry0 <= ny < ry1 and not outside[ny - ry0][nx - rx0] and dark(nx, ny):
                outside[ny - ry0][nx - rx0] = True
                dq.append((nx, ny))

    # 2) 牌照区域 = 不透明且非外部（白底 + 被包围的深色文字）
    region = [[(not outside[y - ry0][x - rx0]) and opaque(x, y) for x in range(rx0, rx1)] for y in range(ry0, ry1)]

    # 找包含候选框中心的连通域（避免误吃 ROI 里其他封闭亮块）
    ccx, ccy = (x0 + x1) // 2, (y0 + y1) // 2
    seeds = [(cx, cy) for cy in range(y0, y1) for cx in range(x0, x1) if region[cy - ry0][cx - rx0]]
    if not seeds:
        return 0
    # 取最大连通域
    seen = [[False] * rw for _ in range(rh)]
    best = []
    for sy, sx in [(s[1], s[0]) for s in seeds]:
        if seen[sy - ry0][sx - rx0]:
            continue
        comp = []
        q = deque([(sx, sy)])
        seen[sy - ry0][sx - rx0] = True
        while q:
            cx, cy = q.popleft()
            comp.append((cx, cy))
            for nx, ny in ((cx + 1, cy), (cx - 1, cy), (cx, cy + 1), (cx, cy - 1)):
                if (x0 - 2 <= nx <= x1 + 2 and y0 - 2 <= ny <= y1 + 2 and
                        rx0 <= nx < rx1 and ry0 <= ny < ry1 and
                        region[ny - ry0][nx - rx0] and not seen[ny - ry0][nx - rx0]):
                    seen[ny - ry0][nx - rx0] = True
                    q.append((nx, ny))
        if len(comp) > len(best):
            best = comp
    mask = [[False] * rw for _ in range(rh)]
    for x, y in best:
        mask[y - ry0][x - rx0] = True

    # 3) 牌照外圈 2px 白底作为固定边界，其余内部（文字+描边）全部解 Laplace
    inner = [row[:] for row in mask]
    for _ in range(2):
        nxt = [row[:] for row in inner]
        for y in range(rh):
            for x in range(rw):
                if not inner[y][x]:
                    continue
                if x == 0 or y == 0 or x == rw - 1 or y == rh - 1 or not (
                        inner[y][x - 1] and inner[y][x + 1] and inner[y - 1][x] and inner[y + 1][x]):
                    nxt[y][x] = False
        inner = nxt
    vals = {}
    fill = []
    for y, x in [(pt[1], pt[0]) for pt in best]:
        p = px[x, y]
        if inner[y - ry0][x - rx0]:
            fill.append((x, y))
        else:
            vals[(x, y)] = (float(p[0]), float(p[1]), float(p[2]))
    if not fill or len(vals) == len(best):
        return 0
    mr = sum(v[0] for v in vals.values()) / len(vals)
    mg = sum(v[1] for v in vals.values()) / len(vals)
    mb = sum(v[2] for v in vals.values()) / len(vals)
    for x, y in fill:
        vals[(x, y)] = (mr, mg, mb)

    # Gauss-Seidel（SOR）迭代：每个待补像素取上下左右四邻平均（越界邻居忽略）
    omega = 1.7
    for _ in range(LAPLACE_ITERS):
        maxd = 0.0
        for x, y in fill:
            s0 = s1 = s2 = 0.0
            n = 0
            for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                v = vals.get((nx, ny))
                if v is not None:
                    s0 += v[0]; s1 += v[1]; s2 += v[2]; n += 1
            if not n:
                continue
            r0, g0, b0 = vals[(x, y)]
            nr, ng, nb = r0 + omega * (s0 / n - r0), g0 + omega * (s1 / n - g0), b0 + omega * (s2 / n - b0)
            d = abs(nr - r0) + abs(ng - g0) + abs(nb - b0)
            if d > maxd:
                maxd = d
            vals[(x, y)] = (nr, ng, nb)
        if maxd < 0.02:
            break

    # 4) 写回内部像素
    for x, y in fill:
        r, g, b = vals[(x, y)]
        px[x, y] = (int(round(r)), int(round(g)), int(round(b)), px[x, y][3])

    if debug:
        dbg = im.crop((rx0, ry0, rx1, ry1)).convert("RGB")
        dbg.save(debug)
    return len(fill)


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    frames = [int(a) for a in args] or sorted(PLATES.keys())
    apply_back = "--apply" in sys.argv
    tmp = os.path.join(ROOT, "tools", "tmp_plate")
    os.makedirs(tmp, exist_ok=True)
    total = 0
    for f in frames:
        if f not in PLATES:
            print("skip", f); continue
        path = os.path.join(DIR, f"{f:02d}.webp")
        src = os.path.join(tmp, "orig", f"{f:02d}.webp")
        if not os.path.exists(src):
            os.makedirs(os.path.dirname(src), exist_ok=True)
            shutil.copyfile(path, src)
        im = Image.open(src).convert("RGBA")
        n = clean_plate(im, PLATES[f], debug=None)
        out = os.path.join(tmp, f"fixed_{f:02d}.png")
        im.save(out)
        print(f"frame {f:02d}: filled {n} px")
        total += n
    print("total filled", total)


if __name__ == "__main__":
    main()
