# -*- coding: utf-8 -*-
"""在去字后的牌照白底上，按牌照透视贴「LYNK & CO」字标。

输入：tools/tmp_plate/fixed_XX.png（tools/remove_plate.py 的输出，牌照已抹干净）
输出：tools/tmp_plate/logo_XX.png 预览；加 --write 时把 30 帧写回 assets/car360/*.webp（RGBA）
"""
import math, os, sys
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIR = os.path.join(ROOT, "LynkCoApp", "app", "src", "main", "assets", "car360")
TMP = os.path.join(ROOT, "tools", "tmp_plate")
LOGO_SRC = os.path.join(ROOT, "tools", "icon_src", "lynk_co_wordmark_ref.jpg")

sys.path.insert(0, os.path.join(ROOT, "tools"))
from remove_plate import PLATES, MARGIN, DARK

INK = (20, 22, 27)       # 字标墨色（深炭黑）
INK_OPACITY = 0.92
U0, U1 = 0.085, 0.915    # 字标在牌照上的横向范围（牌照归一化坐标）
LOGO_W_PX, LOGO_H_PX = 710, 100

# 强透视 / 与保险杠亮斑粘连的帧：按放大网格人工读出的牌照四角（TL, TR, BR, BL）
MANUAL_QUAD = {
    8: [(770.0, 210.5), (806.0, 208.5), (804.0, 236.0), (771.0, 237.5)],
    27: [(55.5, 209.5), (88.0, 206.0), (89.5, 233.0), (57.5, 231.5)],
}


# ---------- 牌照区域（与 remove_plate 同一套洪泛） ----------
def plate_points(im, box):
    W, H = im.size
    px = im.load()
    x0, y0, x1, y1 = box
    rx0, ry0 = max(0, x0 - MARGIN), max(0, y0 - MARGIN)
    rx1, ry1 = min(W, x1 + MARGIN), min(H, y1 + MARGIN)
    rw, rh = rx1 - rx0, ry1 - ry0

    def dark(x, y):
        p = px[x, y]
        return p[3] < 128 or (0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]) < DARK

    outside = [[False] * rw for _ in range(rh)]
    q = []
    for x in range(rx0, rx1):
        for y in (ry0, ry1 - 1):
            if dark(x, y):
                outside[y - ry0][x - rx0] = True
                q.append((x, y))
    for y in range(ry0, ry1):
        for x in (rx0, rx1 - 1):
            if dark(x, y) and not outside[y - ry0][x - rx0]:
                outside[y - ry0][x - rx0] = True
                q.append((x, y))
    qi = 0
    while qi < len(q):
        cx, cy = q[qi]; qi += 1
        for nx, ny in ((cx + 1, cy), (cx - 1, cy), (cx, cy + 1), (cx, cy - 1)):
            if rx0 <= nx < rx1 and ry0 <= ny < ry1 and not outside[ny - ry0][nx - rx0] and dark(nx, ny):
                outside[ny - ry0][nx - rx0] = True
                q.append((nx, ny))
    region = [[(not outside[y - ry0][x - rx0]) and px[x, y][3] >= 128 for x in range(rx0, rx1)] for y in range(ry0, ry1)]
    seen = [[False] * rw for _ in range(rh)]
    best = []
    for cy in range(y0, y1):
        for cx in range(x0, x1):
            if region[cy - ry0][cx - rx0] and not seen[cy - ry0][cx - rx0]:
                comp = []
                qq = [(cx, cy)]; seen[cy - ry0][cx - rx0] = True
                while qq:
                    x, y = qq.pop(); comp.append((x, y))
                    for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                        if x0 - 2 <= nx <= x1 + 2 and y0 - 2 <= ny <= y1 + 2 and rx0 <= nx < rx1 and ry0 <= ny < ry1 \
                                and region[ny - ry0][nx - rx0] and not seen[ny - ry0][nx - rx0]:
                            seen[ny - ry0][nx - rx0] = True
                            qq.append((nx, ny))
                if len(comp) > len(best):
                    best = comp
    # 只保留亮白牌照像素（去掉与牌照相邻的保险杠灰亮块），取最大连通域
    bset = set(best)
    bright = set()
    for x, y in best:
        p = px[x, y]
        if p[3] >= 200 and (0.299 * p[0] + 0.587 * p[1] + 0.114 * p[2]) > 160:
            bright.add((x, y))
    seen2 = set()
    best2 = []
    for st in bright:
        if st in seen2:
            continue
        comp = []
        qq = [st]; seen2.add(st)
        while qq:
            x, y = qq.pop(); comp.append((x, y))
            for nx, ny in ((x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)):
                if (nx, ny) in bright and (nx, ny) not in seen2:
                    seen2.add((nx, ny)); qq.append((nx, ny))
        if len(comp) > len(best2):
            best2 = comp
    return best2


def fit_line(pts):
    """最小二乘 y = k*x + b"""
    n = len(pts)
    sx = sum(p[0] for p in pts); sy = sum(p[1] for p in pts)
    sxx = sum(p[0] * p[0] for p in pts); sxy = sum(p[0] * p[1] for p in pts)
    den = n * sxx - sx * sx
    k = (n * sxy - sx * sy) / den
    b = (sy - k * sx) / n
    return k, b


def plate_quad(points):
    xs = [p[0] for p in points]; ys = [p[1] for p in points]
    x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
    rows = {}
    cols = {}
    for x, y in points:
        rows.setdefault(y, []).append(x)
        cols.setdefault(x, []).append(y)
    # 左右边：取中间 50% 行，避开圆角
    ya, yb = y0 + (y1 - y0) * 0.24, y1 - (y1 - y0) * 0.24
    left = [(min(v), y) for y, v in rows.items() if ya <= y <= yb]
    right = [(max(v), y) for y, v in rows.items() if ya <= y <= yb]
    xa, xb = x0 + (x1 - x0) * 0.18, x1 - (x1 - x0) * 0.18
    top = [(x, min(v)) for x, v in cols.items() if xa <= x <= xb]
    bot = [(x, max(v)) for x, v in cols.items() if xa <= x <= xb]
    kl, bl = fit_line([(y, x) for x, y in left])     # x = kl*y + bl
    kr, br = fit_line([(y, x) for x, y in right])
    kt, bt = fit_line(top)      # y = kt*x + bt
    kb, bb = fit_line(bot)

    def inter(kv, bv, kh, bh):
        # x = kv*y + bv ; y = kh*x + bh
        y = (kh * bv + bh) / (1 - kh * kv)
        x = kv * y + bv
        return (x, y)

    return [inter(kl, bl, kt, bt), inter(kr, br, kt, bt), inter(kr, br, kb, bb), inter(kl, bl, kb, bb)]


# ---------- 单应矩阵（8 自由度，高斯消元） ----------
def homography(src, dst):
    """求 H 使 dst = H * src（齐次），4 对点"""
    A = []
    for (x, y), (u, v) in zip(src, dst):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y, u])
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y, v])
    n = 8
    for i in range(n):
        piv = max(range(i, n), key=lambda r: abs(A[r][i]))
        A[i], A[piv] = A[piv], A[i]
        pv = A[i][i]
        A[i] = [v / pv for v in A[i]]
        for r in range(n):
            if r != i and A[r][i] != 0:
                f = A[r][i]
                A[r] = [A[r][c] - f * A[i][c] for c in range(n + 1)]
    return [row[n] for row in A] + [1.0]


def apply_h(h, x, y):
    a, b, c, d, e, f, g, hh, i = h
    w = g * x + hh * y + i
    return ((a * x + b * y + c) / w, (d * x + e * y + f) / w)


def load_logo_alpha():
    im = Image.open(LOGO_SRC).convert("L")
    # 原图 1024x752，字标 bbox (157,326)-(867,426)
    im = im.crop((157, 326, 867, 426))
    # 白底黑字 → 不透明度；去掉 JPEG 灰噪
    im = im.point(lambda v: max(0, min(255, int((238 - v) * 255 / (238 - 40)))))
    return im


def render_frame(f, logo_alpha, write=False):
    src = os.path.join(TMP, f"fixed_{f:02d}.png")
    im = Image.open(src).convert("RGBA")
    box = PLATES[f]
    if f in MANUAL_QUAD:
        tl, tr, br, bl = MANUAL_QUAD[f]
    else:
        pts = plate_points(im, box)
        tl, tr, br, bl = plate_quad(pts)
    unit = [(0, 0), (1, 0), (1, 1), (0, 1)]
    h_p2f = homography(unit, [tl, tr, br, bl])
    h_f2p = homography([tl, tr, br, bl], unit)

    # 字标在牌照上的位置（归一化 v 居中，按物理宽高比保持形状）
    wp = (math.dist(tl, tr) + math.dist(bl, br)) / 2
    hp = (math.dist(tl, bl) + math.dist(tr, br)) / 2
    logo_phys_w = (U1 - U0) * wp
    logo_phys_h = logo_phys_w * LOGO_H_PX / LOGO_W_PX
    dv = (logo_phys_h / hp) / 2
    dv = min(dv, 0.34)
    V0, V1 = 0.5 - dv, 0.5 + dv

    lpx = logo_alpha.load()
    lw, lh = logo_alpha.size

    # 4x 超采样把字标印到帧坐标
    bxs = [p[0] for p in (tl, tr, br, bl)]; bys = [p[1] for p in (tl, tr, br, bl)]
    bx0, bx1 = int(math.floor(min(bxs))) - 1, int(math.ceil(max(bxs))) + 1
    by0, by1 = int(math.floor(min(bys))) - 1, int(math.ceil(max(bys))) + 1
    SS = 4
    ink = {}
    for y in range(by0, by1 + 1):
        for x in range(bx0, bx1 + 1):
            acc = 0.0
            for sy in range(SS):
                for sx in range(SS):
                    fx = x + (sx + 0.5) / SS
                    fy = y + (sy + 0.5) / SS
                    u, v = apply_h(h_f2p, fx, fy)
                    if not (U0 <= u <= U1 and V0 <= v <= V1):
                        continue
                    lx = (u - U0) / (U1 - U0) * (lw - 1)
                    ly = (v - V0) / (V1 - V0) * (lh - 1)
                    ix, iy = int(lx), int(ly)
                    ixx, iyy = min(ix + 1, lw - 1), min(iy + 1, lh - 1)
                    tx, ty = lx - ix, ly - iy
                    a00 = lpx[ix, iy]; a10 = lpx[ixx, iy]; a01 = lpx[ix, iyy]; a11 = lpx[ixx, iyy]
                    a = (a00 * (1 - tx) + a10 * tx) * (1 - ty) + (a01 * (1 - tx) + a11 * tx) * ty
                    acc += a / 255.0
            if acc > 0:
                ink[(x, y)] = acc / (SS * SS)

    px = im.load()
    for (x, y), a in ink.items():
        if not (0 <= x < im.size[0] and 0 <= y < im.size[1]):
            continue
        p = px[x, y]
        k = min(1.0, a * INK_OPACITY)
        nr = p[0] * (1 - k) + INK[0] * k
        ng = p[1] * (1 - k) + INK[1] * k
        nb = p[2] * (1 - k) + INK[2] * k
        px[x, y] = (int(round(nr)), int(round(ng)), int(round(nb)), p[3])

    out = os.path.join(TMP, f"logo_{f:02d}.png")
    im.save(out)
    if write:
        dst = os.path.join(DIR, f"{f:02d}.webp")
        im.save(dst, "WEBP", quality=94, method=6)
    return (tl, tr, br, bl), len(ink)


def main():
    write = "--write" in sys.argv
    args = [int(a) for a in sys.argv[1:] if not a.startswith("--")]
    os.makedirs(os.path.dirname(LOGO_SRC), exist_ok=True)
    if not os.path.exists(LOGO_SRC):
        # 字标参考图随仓库提供（tools/icon_src/lynk_co_wordmark_ref.jpg）。
        # 若缺失，请自行放置一张 LyNK & CO 字标图到该路径，或用 --logo <文件> 指定。
        alt = None
        for i, a in enumerate(sys.argv[1:]):
            if a == "--logo" and i + 2 < len(sys.argv):
                alt = sys.argv[i + 2]
        if alt and os.path.exists(alt):
            import shutil
            shutil.copyfile(alt, LOGO_SRC)
        else:
            raise SystemExit(
                "缺少字标参考图：请把 LYNK & CO 字标图放到 "
                + LOGO_SRC + "，或运行 `python apply_plate_logo.py --logo <你的字标图片路径>`"
            )
    logo = load_logo_alpha()
    frames = args or sorted(PLATES.keys())
    for f in frames:
        if f not in PLATES:
            continue
        quad, n = render_frame(f, logo, write=write)
        print(f"frame {f:02d}: ink px {n} quad " + " ".join(f"({x:.1f},{y:.1f})" for x, y in quad))
    # 没有牌照可见的帧：直接用原帧去字版（原图即无牌），写回时保持备份
    if write:
        for f in range(30):
            if f in PLATES:
                continue
            dst = os.path.join(DIR, f"{f:02d}.webp")
            bak = os.path.join(TMP, "orig", f"{f:02d}.webp")
            if not os.path.exists(bak):
                os.makedirs(os.path.dirname(bak), exist_ok=True)
                import shutil
                shutil.copyfile(dst, bak)
    print("done", "written" if write else "preview")


if __name__ == "__main__":
    main()
