"""
ランチャーアイコン生成スクリプト

icon/app_icon_source.png（単色背景の上にモチーフを描いた正方形の画像）から、
Adaptive Icon の前景 PNG（各 mipmap 解像度）と背景色、ストア用の 512px アイコンを作る。

1. 画像の外周から、背景色に近い色でつながっている領域だけを透過にする
   （色の近さだけで抜くと、背景と似た色のモチーフ内部まで抜けてしまうため）
2. 透過の境目は背景色を差し引いて半透明にし、青いフチが残らないようにする
3. モチーフを切り出し、Adaptive Icon の safe zone（108dp のうち中央 66dp 径の円）に収まる大きさで中央に置く

使い方: python generate_icon.py
"""

from collections import deque
from pathlib import Path

import numpy as np
from PIL import Image

ROOT = Path(__file__).parent
SRC = ROOT / "icon" / "app_icon_source.png"
RES = ROOT / "app" / "src" / "main" / "res"

# Adaptive Icon の前景（108dp）を各密度の px に換算した大きさ
FOREGROUND_SIZES = {
    "mipmap-mdpi": 108,
    "mipmap-hdpi": 162,
    "mipmap-xhdpi": 216,
    "mipmap-xxhdpi": 324,
    "mipmap-xxxhdpi": 432,
}

# モチーフが safe zone の円（直径 66/108）に収まるようにする
SAFE_DIAMETER_RATIO = 66 / 108

# 背景色との距離（RGB ユークリッド）。これ未満は完全に透過、これを超えると不透明
TOL_TRANSPARENT = 28
TOL_OPAQUE = 70


def background_color(rgb: np.ndarray) -> np.ndarray:
    border = np.concatenate([rgb[0], rgb[-1], rgb[:, 0], rgb[:, -1]])
    return np.median(border, axis=0)


def border_connected(near: np.ndarray) -> np.ndarray:
    """外周から near=True の画素だけを辿って到達できる領域"""
    h, w = near.shape
    seen = np.zeros_like(near)
    q = deque()
    for x in range(w):
        for y in (0, h - 1):
            if near[y, x] and not seen[y, x]:
                seen[y, x] = True
                q.append((y, x))
    for y in range(h):
        for x in (0, w - 1):
            if near[y, x] and not seen[y, x]:
                seen[y, x] = True
                q.append((y, x))
    while q:
        y, x = q.popleft()
        for ny, nx in ((y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)):
            if 0 <= ny < h and 0 <= nx < w and near[ny, nx] and not seen[ny, nx]:
                seen[ny, nx] = True
                q.append((ny, nx))
    return seen


def cut_out(src: Image.Image) -> tuple[Image.Image, tuple[int, int, int]]:
    rgb = np.asarray(src.convert("RGB"), dtype=np.float64)
    bg = background_color(rgb)
    dist = np.linalg.norm(rgb - bg, axis=2)

    region = border_connected(dist < TOL_OPAQUE)
    alpha = np.ones(dist.shape)
    ramp = np.clip((dist - TOL_TRANSPARENT) / (TOL_OPAQUE - TOL_TRANSPARENT), 0.0, 1.0)
    alpha[region] = ramp[region]

    # 半透明の画素から背景色の寄与を取り除く（c = a*fg + (1-a)*bg を fg について解く）
    a = alpha[..., None]
    fg = np.where(a > 0, (rgb - (1 - a) * bg) / np.maximum(a, 1e-6), 0)
    out = np.dstack([np.clip(fg, 0, 255), alpha * 255]).astype(np.uint8)
    return Image.fromarray(out, "RGBA"), tuple(int(round(c)) for c in bg)


def place_in_safe_zone(motif: Image.Image, size: int) -> Image.Image:
    bbox = motif.getbbox()
    motif = motif.crop(bbox)
    w, h = motif.size
    # 外接矩形の対角線で収めると四隅の空白の分だけ小さくなるので、
    # 実際に描かれている画素の中心からの最大距離で safe zone の円に収める
    ys, xs = np.nonzero(np.asarray(motif)[..., 3] > 16)
    r_max = np.sqrt((xs - (w - 1) / 2) ** 2 + (ys - (h - 1) / 2) ** 2).max()
    scale = size * SAFE_DIAMETER_RATIO / 2 / r_max
    motif = motif.resize((round(w * scale), round(h * scale)), Image.LANCZOS)
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.alpha_composite(motif, ((size - motif.width) // 2, (size - motif.height) // 2))
    return canvas


def main() -> None:
    motif, bg = cut_out(Image.open(SRC))
    base = place_in_safe_zone(motif, max(FOREGROUND_SIZES.values()) * 2)

    for folder, px in FOREGROUND_SIZES.items():
        out_dir = RES / folder
        out_dir.mkdir(parents=True, exist_ok=True)
        base.resize((px, px), Image.LANCZOS).save(out_dir / "ic_launcher_foreground.png", optimize=True)

    # ストア掲載・README 用（背景色で塗った 512px）
    store = Image.new("RGBA", base.size, bg + (255,))
    store.alpha_composite(base)
    store.convert("RGB").resize((512, 512), Image.LANCZOS).save(ROOT / "icon" / "ic_launcher_512.png", optimize=True)

    print("background color: #%02X%02X%02X" % bg)


if __name__ == "__main__":
    main()
