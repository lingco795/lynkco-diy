# -*- coding: utf-8 -*-
"""把 30 帧实拍素材（12°/帧）用双向光流插值成 360 帧（1°/帧）。

- 原帧 i 对应角度 i*12°，输出帧号 a = i*12 + s（s=0..11），a%12==0 直接沿用原帧
- 中间帧：DIS 光流对 (i -> i+1) 与 (i+1 -> i)，按 t=s/12 双向 warp 后「就近帧覆盖」合成：
  warp0(x) = frame_i(x - t*F_ij(x)),  warp1(x) = frame_j(x - (1-t)*F_ji(x))
  t<=0.5 用 warp0 作前景、warp1 补洞；t>0.5 反之（前景 over 补洞，预乘 alpha，避免重影与透明边缘发黑）
  两帧线性混合会在 12° 大跨度下产生明显双轮廓；就近帧覆盖只在遮挡新露出的空洞处取另一方向
- 输出：out/000.webp … 359.webp（RGBA WebP）
"""
import os
import sys
import shutil

import cv2
import numpy as np
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ORIG_DIR = os.path.join(ROOT, "tools", "car360_src30")          # 30 帧原素材（12°/帧）
OUT_DIR = os.path.join(ROOT, "tools", "tmp_360gen", "frames")    # 输出 360 帧（1°/帧）
ASSET_DIR = os.path.join(ROOT, "LynkCoApp", "app", "src", "main", "assets", "car360")
SUB = 12          # 每对原帧之间插入的子帧数（含端点步长），30 * 12 = 360 帧
QUALITY = 86


def load_rgba(path):
    return np.asarray(Image.open(path).convert("RGBA"), dtype=np.float32) / 255.0


def to_gray_composited(rgba):
    a = rgba[..., 3:4]
    rgb = rgba[..., :3] * a + (np.array([0.94, 0.91, 0.86], dtype=np.float32) * (1.0 - a))
    g = 0.299 * rgb[..., 0] + 0.587 * rgb[..., 1] + 0.114 * rgb[..., 2]
    return (g * 255.0).astype(np.uint8)


def premultiply(rgba):
    out = rgba.copy()
    out[..., :3] *= out[..., 3:4]
    return out


def unpremultiply(pm):
    out = pm.copy()
    a = np.clip(out[..., 3:4], 0.0, 1.0)
    safe = np.where(a > 1e-4, a, 1.0)
    out[..., :3] = np.where(a > 1e-4, out[..., :3] / safe, 0.0)
    out = np.clip(out, 0.0, 1.0)
    return out


def make_dis():
    # 预设 MEDIUM 默认参数最稳（自定义大步长/变分细化在纯色背景上会发散，车轮廓出现双影）
    return cv2.DISOpticalFlow_create(cv2.DISOPTICAL_FLOW_PRESET_MEDIUM)


def build_maps(flow, t):
    h, w = flow.shape[:2]
    gx, gy = np.meshgrid(np.arange(w, dtype=np.float32), np.arange(h, dtype=np.float32))
    return gx - t * flow[..., 0], gy - t * flow[..., 1]


def interpolate(fa, fb, flow_ab, flow_ba, t):
    """返回 t 时刻的 RGBA（float 0..1）：就近帧作前景覆盖，另一方向只补前景缺失的空洞"""
    pa = premultiply(fa)
    pb = premultiply(fb)
    mx0, my0 = build_maps(flow_ab, t)
    mx1, my1 = build_maps(flow_ba, 1.0 - t)
    wa = cv2.remap(pa, mx0, my0, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
    wb = cv2.remap(pb, mx1, my1, cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT, borderValue=0)
    top, bot = (wa, wb) if t <= 0.5 else (wb, wa)
    out = top + bot * (1.0 - top[..., 3:4])
    return unpremultiply(out)


def main():
    os.makedirs(OUT_DIR, exist_ok=True)

    frames = [load_rgba(os.path.join(ORIG_DIR, f"{i:02d}.webp")) for i in range(30)]
    grays = [to_gray_composited(f) for f in frames]
    h, w = frames[0].shape[:2]
    dis = make_dis()

    preview = "--preview" in sys.argv
    indices = [0] if preview else range(30)
    total_bytes = 0
    for i in indices:
        j = (i + 1) % 30
        fa, fb = frames[i], frames[j]
        flow_ab = dis.calc(grays[i], grays[j], None)
        flow_ba = dis.calc(grays[j], grays[i], None)
        # 端点：直接写原帧（原封不动拷贝字节，不重新编码）
        a0 = i * SUB
        if not preview:
            dst0 = os.path.join(OUT_DIR, f"{a0:03d}.webp")
            shutil.copyfile(os.path.join(ORIG_DIR, f"{i:02d}.webp"), dst0)
            total_bytes += os.path.getsize(dst0)
        for s in range(1, SUB):
            t = s / SUB
            out = interpolate(fa, fb, flow_ab, flow_ba, t)
            arr = (out * 255.0 + 0.5).astype(np.uint8)
            im = Image.fromarray(arr, "RGBA")
            if preview:
                im.save(os.path.join(OUT_DIR, f"prev_{a0 + s:03d}.png"))
            else:
                dst = os.path.join(OUT_DIR, f"{a0 + s:03d}.webp")
                im.save(dst, "WEBP", quality=QUALITY, method=4, alpha_quality=92)
                total_bytes += os.path.getsize(dst)
        if not preview:
            print(f"pair {i:02d} done", flush=True)
    print("frames bytes", total_bytes, "MB", round(total_bytes / 1048576, 2))
    if "--install" in sys.argv:
        for name in os.listdir(ASSET_DIR):
            if name.endswith(".webp"):
                os.remove(os.path.join(ASSET_DIR, name))
        for a in range(360):
            shutil.copyfile(os.path.join(OUT_DIR, f"{a:03d}.webp"), os.path.join(ASSET_DIR, f"{a:03d}.webp"))
        print("installed 360 frames ->", ASSET_DIR)


if __name__ == "__main__":
    main()
