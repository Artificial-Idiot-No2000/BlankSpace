"""Read back a BlankCanvas PNG and GLB locally. Requires Pillow."""
import argparse
import json
import math
import struct
from pathlib import Path

from PIL import Image


def validate(model: Path, picture: Path) -> dict:
    data = model.read_bytes()
    magic, version, size, n, tag = struct.unpack_from("<4s4I", data)
    if (magic, version, size, tag) != (b"glTF", 2, len(data), 0x4E4F534A):
        raise ValueError("Incorrect GLB file or JSON chunk header")
    doc = json.loads(data[20:20 + n])
    position, color = doc["accessors"][:2]
    count = position["count"]
    stride = doc["bufferViews"][0]["byteStride"]
    length, kind = struct.unpack_from("<II", data, 20 + n)
    if not (length == len(data) - 28 - n == count * stride and kind == 0x004E4942
            and count > 0 and count % 3 == 0 and stride == 16 and color["count"] == count
            and color["normalized"] and position["type"] == "VEC3" and color["type"] == "VEC4"):
        raise ValueError("Vertex range, stride, or attribute mismatch")
    bounds = [[math.inf] * 3, [-math.inf] * 3]
    colors = set()
    for vertex in struct.iter_unpack("<fffBBBB", memoryview(data)[28 + n:]):
        for i, val in enumerate(vertex[:3]):
            if not math.isfinite(val):
                raise ValueError("Non-finite point")
            bounds[0][i] = min(bounds[0][i], val)
            bounds[1][i] = max(bounds[1][i], val)
        if len(colors) < 16:
            colors.add(vertex[3:])
    for key, coords in zip(("min", "max"), bounds):
        if any(abs(coords[i] - position[key][i]) > .00001 for i in range(3)):
            raise ValueError(f"GLB {key} is wrong")
    with Image.open(picture) as im:
        if im.format != "PNG" or im.mode != "RGBA" or im.size != (1920, 1440):
            raise ValueError("Incorrect PNG size or format")
        alpha = im.getextrema()[3]
        if alpha[0] != 0 or alpha[1] == 0:
            raise ValueError("Expected a visible picture and a transparent background")
        return dict(glbSize=size, triangles=count // 3, min=bounds[0], max=bounds[1],
                    rgba=sorted(colors), image=[im.mode, im.size, im.getbbox()], alpha=alpha)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("glb", type=Path)
    parser.add_argument("png", type=Path)
    args = parser.parse_args()
    print(json.dumps(validate(args.glb, args.png), indent=2))
