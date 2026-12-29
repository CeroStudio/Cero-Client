#!/usr/bin/env python3
"""Draws the name of the main menu from its Blockbench model: python3 tools/title.py [preview.png]

From tools/title/title.gltf, where each letter is a group. Writes in agent/src/main/resources/cero the whole name
(ui/title.png), and its letters alone for the introduction (intro/letters.png, ten cells in two rows). Prints the
middle of each letter, for Intro.java. Needs numpy and Pillow.
"""
import base64
import io
import json
import os
import sys

import numpy as np
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RESOURCES = os.path.join(ROOT, "agent", "src", "main", "resources", "cero")
WIDTH, HEIGHT, CELL, SAMPLES = 2048, 332, 336, 4  # pixels, and rays on each side of a pixel
# From below, looking up at the middle of the name: height, distance, angle, zoom, then the place on the picture.
CAMERA_Y, CAMERA_Z, PITCH, ZOOM, LEFT, TOP = -15.37, -28.33, 0.5384, 3276.0, 1024.0, 150.0
ORDER = [0, 1, 2, 3, 9, 8, 7, 6, 5, 4]  # the middle hides the sides of the others
COMPONENTS = {"SCALAR": 1, "VEC2": 2, "VEC3": 3}
TYPES = {5123: np.uint16, 5125: np.uint32, 5126: np.float32}


class Model:
    def __init__(self, path):
        with open(path, encoding="utf-8") as f:
            self.json = json.load(f)
        data = lambda uri: base64.b64decode(uri.split(",", 1)[1])
        self.bytes = data(self.json["buffers"][0]["uri"])
        self.texture = np.array(Image.open(io.BytesIO(data(self.json["images"][0]["uri"]))).convert("RGBA"))

    def read(self, index):
        accessor = self.json["accessors"][index]
        view = self.json["bufferViews"][accessor["bufferView"]]
        size = COMPONENTS[accessor["type"]]
        start = view.get("byteOffset", 0) + accessor.get("byteOffset", 0)
        return np.frombuffer(self.bytes, TYPES[accessor["componentType"]], accessor["count"] * size, start).reshape(-1, size)

    def triangles(self, node):
        """Corners and places in the texture."""
        node = self.json["nodes"][node]
        assert not {"matrix", "rotation", "translation", "scale"} & node.keys(), "moved nodes are not read"
        if "mesh" in node:
            for part in self.json["meshes"][node["mesh"]]["primitives"]:
                order = self.read(part["indices"]).ravel()
                points, places = (self.read(part["attributes"][name])[order] for name in ("POSITION", "TEXCOORD_0"))
                yield from zip(points.reshape(-1, 3, 3).astype(float), places.reshape(-1, 3, 2).astype(float))
        for child in node.get("children", []):
            yield from self.triangles(child)

    def letters(self):
        """The groups that only have cubes, from left to right."""
        nodes = self.json["nodes"]
        groups = [i for i, node in enumerate(nodes) if node.get("children") and all("mesh" in nodes[c] for c in node["children"])]
        middle = lambda group: np.mean([corners[:, 0].mean() for corners, _ in self.triangles(group)])
        return sorted(groups, key=middle, reverse=True)


def project(points):
    """x and y on the picture, then the distance."""
    y, z = points[:, 1] - CAMERA_Y, points[:, 2] - CAMERA_Z
    cos, sin = np.cos(PITCH), np.sin(PITCH)
    far = y * sin + z * cos
    return np.stack([LEFT - ZOOM * points[:, 0] / far, TOP - ZOOM * (y * cos - z * sin) / far, far], 1)


def draw(model, group):
    colors, near = np.zeros((HEIGHT * SAMPLES, WIDTH * SAMPLES, 3)), np.zeros((HEIGHT * SAMPLES, WIDTH * SAMPLES))
    rows, columns = model.texture.shape[:2]
    for corners, places in model.triangles(group):
        shown = project(corners)
        (ax, ay), (bx, by), (cx, cy) = shown[:, :2] * SAMPLES
        area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)
        if area >= -1e-9:
            continue  # seen from behind
        left, right = max(0, int(min(ax, bx, cx))), min(WIDTH * SAMPLES, int(max(ax, bx, cx)) + 2)
        top, bottom = max(0, int(min(ay, by, cy))), min(HEIGHT * SAMPLES, int(max(ay, by, cy)) + 2)
        x, y = np.meshgrid(np.arange(left, right) + 0.5, np.arange(top, bottom) + 0.5)
        b = ((x - ax) * (cy - ay) - (y - ay) * (cx - ax)) / area
        c = ((bx - ax) * (y - ay) - (by - ay) * (x - ax)) / area
        weights = np.stack([1 - b - c, b, c], -1) / shown[:, 2]
        close = weights.sum(-1)
        u, v = np.moveaxis(weights @ places / close[..., None], -1, 0)
        texel = model.texture[np.clip((v * rows).astype(int), 0, rows - 1), np.clip((u * columns).astype(int), 0, columns - 1)]
        mask = (weights >= -1e-9).all(-1) & (texel[..., 3] > 12) & (close > near[top:bottom, left:right])
        near[top:bottom, left:right][mask] = close[mask]
        colors[top:bottom, left:right][mask] = texel[mask][:, :3]
    found = near > 0
    grid = (HEIGHT, SAMPLES, WIDTH, SAMPLES)
    alpha = found.reshape(grid).mean((1, 3))
    average = (colors * found[..., None]).reshape(*grid, 3).mean((1, 3)) / np.maximum(alpha, 1e-6)[..., None]
    return Image.fromarray(np.dstack([average, alpha * 255]).round().astype(np.uint8), "RGBA")


def together(letters):
    title = Image.new("RGBA", (WIDTH, HEIGHT))
    for i in ORDER:
        title.alpha_composite(letters[i])
    return title


def main():
    model = Model(os.path.join(ROOT, "tools", "title", "title.gltf"))
    letters = [draw(model, group) for group in model.letters()]
    assert len(letters) == 10, len(letters)
    sheet = Image.new("RGBA", (CELL * 5, CELL * 2))
    boxes = [letter.getbbox() for letter in letters]
    middles = [(box[0] + box[2]) // 2 for box in boxes]
    for i, letter in enumerate(letters):
        assert boxes[i][2] - boxes[i][0] <= CELL - 2, "a letter is wider than its cell"
        left, top = middles[i] - CELL // 2, (HEIGHT - CELL) // 2
        sheet.paste(letter.crop((left, top, left + CELL, top + CELL)), (i % 5 * CELL, i // 5 * CELL))
    sheet.save(os.path.join(RESOURCES, "intro", "letters.png"), optimize=True)
    title = together(letters)
    print("box", title.getbbox(), "middles", ", ".join(map(str, middles)))
    title = title.crop(title.getbbox())
    title = title.resize((title.width // 2, title.height // 2), Image.BOX)
    title.save(os.path.join(RESOURCES, "ui", "title.png"), optimize=True)
    if len(sys.argv) > 1:
        title = together(letters)
        shown = Image.new("RGBA", title.size, (120, 60, 30, 255))
        shown.alpha_composite(title)
        shown.save(sys.argv[1])


if __name__ == "__main__":
    main()
