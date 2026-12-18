"""Verify the SEA2 offshore partitions consumed by AtelierBreeze.kt. Uses Python's standard library."""
from pathlib import Path
import struct
import sys

def hash_code(items):
    value = 1
    for item in items:
        value = (31 * value + item) & 0xffffffff
    return (value + 2**31) % 2**32 - 2**31

def floats(values):
    for value in values:
        yield struct.unpack("<i", struct.pack("<f", value / 500.0))[0]

path = Path(sys.argv[1] if len(sys.argv) > 1 else "coast.bin")
source = path.read_bytes()
assert source[:4] == b"SEA2"
offset = 6
for group in range(struct.unpack_from("<H", source, 4)[0]):
    for field in range(3):
        offset += 1 + source[offset]
    vertices, triangles, lines, parts = struct.unpack_from("<IIIH", source, offset)
    offset += 14 + 4 * parts
    for part in range(parts):
        offset += 1 + source[offset]
    offset += vertices * 13 + triangles * 7 + lines * 4
n, m = struct.unpack_from("<II", source, offset)
offset += 8
coordinates = struct.unpack_from("<%dh" % (3*n), source, offset)
offset += 6*n
colors = source[offset:offset+3*n]
offset += 3*n
indices = struct.unpack_from("<%dH" % (3*m), source, offset)
assert offset + 6*m == len(source)
layout = hash_code(floats(coordinates))
topology = hash_code(indices)
print("Offshore", n, "vertices", m, "triangles")
print("AtelierBreeze positionHash", layout, "indexHash", topology)
assert (layout, topology) == (-679421497, 1780809478), "Review offshore partitions after a geometry change"

def tagged(hex_code):
    value = bytes.fromhex(hex_code)
    return [i for i in range(n) if colors[3*i:3*i+3] == value]

# These markers identify the current bake. Colour is never used as a runtime picker.
assert tagged("fff6db") == list(range(4972, 5560))
assert tagged("649eae") == [24430+56*b+j for b in range(7) for j in range(13)]
assert tagged("38516a") == [24822+7*w+j for w in range(14) for j in range(4)]
assert tagged("4d6279") == [24822+7*w+j for w in range(14) for j in range(4,7)]
def moving(i):
    return 4972 <= i < 5560 or 24430 <= i < 24920
animated = 0
for a,b,c in zip(indices[::3], indices[1::3], indices[2::3]):
    assert moving(a) == moving(b) == moving(c)
    animated += int(moving(a))
assert animated == 637
print("Dynamic", 1078, "vertices", animated, "triangles")

