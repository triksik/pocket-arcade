#!/usr/bin/env python3
"""Generate launcher icons (stdlib only, no PIL needed).

Draws the Pocket Arcade bird at 512x512 with a tiny software
rasterizer and downsamples to each mipmap density. Run by build.sh
when icons are missing, so the repo needs no binary files.
"""
import os
import struct
import zlib

S = 512


def write_png(path, size, pixels):
    raw = b""
    for y in range(size):
        raw += b"\x00" + pixels[y * size * 4:(y + 1) * size * 4]

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    png = (b"\x89PNG\r\n\x1a\n"
           + chunk(b"IHDR", struct.pack(">IIBBBBB", size, size, 8, 6, 0, 0, 0))
           + chunk(b"IDAT", zlib.compress(raw, 9))
           + chunk(b"IEND", b""))
    with open(path, "wb") as f:
        f.write(png)


def render():
    # shapes: (kind, coords, rgba) painted in order
    shapes = [
        ("rrect", (8, 8, S - 8, S - 8, 110), (11, 11, 20, 255)),
        ("rect", (330, 300, 430, S), (93, 187, 46, 255)),      # pipe bottom
        ("rect", (318, 300, 442, 352), (77, 163, 36, 255)),
        ("rect", (330, 0, 430, 120), (93, 187, 46, 255)),      # pipe top
        ("rect", (318, 96, 442, 148), (77, 163, 36, 255)),
        ("ellipse", (90, 170, 330, 410), (255, 213, 79, 255)),  # bird
        ("ellipse", (150, 290, 300, 400), (255, 243, 196, 255)),  # belly
        ("ellipse", (110, 250, 230, 340), (255, 179, 0, 255)),  # wing
        ("ellipse", (235, 205, 305, 275), (255, 255, 255, 255)),  # eye
        ("ellipse", (262, 228, 298, 264), (0, 0, 0, 255)),
        ("ellipse", (305, 268, 385, 318), (255, 143, 0, 255)),  # beak
    ]
    px = bytearray(S * S * 4)
    for kind, c, color in shapes:
        x0, y0, x1, y1 = c[0], c[1], c[2], c[3]
        for y in range(max(0, y0), min(S, y1)):
            for x in range(max(0, x0), min(S, x1)):
                if kind == "ellipse":
                    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
                    rx, ry = (x1 - x0) / 2, (y1 - y0) / 2
                    if ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 > 1:
                        continue
                elif kind == "rrect":
                    r = c[4]
                    dx = max(x0 + r - x, x - (x1 - r), 0)
                    dy = max(y0 + r - y, y - (y1 - r), 0)
                    if dx * dx + dy * dy > r * r:
                        continue
                i = (y * S + x) * 4
                px[i:i + 4] = bytes(color)
    return px


def downsample(px, size):
    out = bytearray(size * size * 4)
    step = S / size
    for y in range(size):
        for x in range(size):
            # box average over the source block
            sx0, sy0 = int(x * step), int(y * step)
            sx1, sy1 = max(sx0 + 1, int((x + 1) * step)), max(sy0 + 1, int((y + 1) * step))
            acc = [0, 0, 0, 0]
            n = 0
            for sy in range(sy0, min(sy1, S)):
                for sx in range(sx0, min(sx1, S)):
                    i = (sy * S + sx) * 4
                    for ch in range(4):
                        acc[ch] += px[i + ch]
                    n += 1
            o = (y * size + x) * 4
            for ch in range(4):
                out[o + ch] = acc[ch] // n
    return bytes(out)


def main():
    base = os.path.join(os.path.dirname(__file__), "..",
                        "app", "src", "main", "res")
    sizes = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    px = render()
    for name, size in sizes.items():
        folder = os.path.join(base, "mipmap-" + name)
        os.makedirs(folder, exist_ok=True)
        write_png(os.path.join(folder, "ic_launcher.png"), size,
                  downsample(px, size))
        print("icon", name, size)


if __name__ == "__main__":
    main()
