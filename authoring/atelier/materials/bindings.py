"""Export suggested repeating-material coverage in SEA2 object-local vertex order.
Read only. Uses the unlit authoring colours to isolate brass pins and trim.
"""
import os, sys, struct
from pathlib import Path
sys.dont_write_bytecode = True
for var in ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS", "NUMEXPR_NUM_THREADS"):
    os.environ[var] = "1"
import numpy as np

root = Path(__file__).resolve().parent
source = Path(sys.argv[1]).resolve() if len(sys.argv) > 1 else root.parent
binary = Path(sys.argv[2]) if len(sys.argv) > 2 else source / 'coast.bin'
sys.path.insert(0, str(source))
import facade as scene
import geometry

# Match the indoor ordering of assemble.py. No renderer or light baker is loaded.
scene.architecture()
scene.props()
scene.garden()
scene.gallery()
scene.rear()
scene.exterior()

# Unspecified objects and details stay untextured. Ranges refer to zero-based parts.
slots = {
    'oak': {
        'rafters': '*', 'chair': [0, 2], 'desk': '*', 'easel': '*', 'palette': [0],
        'door': [0, 1, 3], 'cabinet': '*', 'wall_canvas': [1], 'mural0': [0],
        'mural1': [0], 'canvas': [1], 'table': [0],
    },
    'linen': {
        'canvas': [0], 'wall_canvas': [0], 'curtain': [0], 'chair': [1, 3],
        'sofa': range(1, 11), 'rug': '*',
    },
    'lime': {
        'paving': '*', 'terrace': '*', 'parapet': '*', 'pilasters': '*',
        'stand': [0, 1], 'column_-2.515': [0, 1, 3], 'column_2.515': [0, 1, 3],
        'base': [0, 2], 'eaves': [0, 1], 'rear_face': [4, 5],
    },
    'plaster': {
        'arcade': [0, 2, 4, 6], 'west': [0, 1, 3], 'east': [0, 1],
        'rear': [0, 1], 'roof': '*',
    },
    'glaze': {
        'pitcher': [0], 'brushes': [0], 'citrus': [0], 'tea': [1],
        'sculpture': [0], 'olive': [0], 'oranges': [0], 'agave': [0],
        'agave2': [0], 'fern': [0], 'ivy': [0], 'jasminpot': [0],
        'vases': [0, 1, 3, 4, 5, 6],
    },
}
data = binary.open('rb')

def take(fmt):
    return struct.unpack('<'+fmt, data.read(struct.calcsize('<'+fmt)))

def string():
    return data.read(take('B')[0]).decode('utf8')

assert data.read(4) == b'SEA2'
assert take('H')[0] == len(geometry.scene)
objects = {o.key for o in geometry.scene}
for assignments in slots.values():
    assert set(assignments) <= objects
parts = ['object_id\tpart_index\tpart_name\tsafe_whole_part']
ranges = ['object_id\tvertex_count\ttexture\tlocal_vertex_begin\tlocal_vertex_end_exclusive']
for obj in geometry.scene:
    obj.close()
    key = obj.key
    assert (key, obj.label, obj.cat) == (string(), string(), string())
    n, m, lines, part_count = take('IIIH')
    assert n == obj.n and part_count == len(obj.parts)
    ends = take('I'*part_count)
    labels = [string() for _ in ends]
    # The binary coordinate stream must agree exactly before vertex IDs can be used.
    positions = np.frombuffer(data.read(n * 6), '<i2').reshape(n, 3)
    assert np.array_equal(positions, np.rint(obj.verts[:, :3] * 5000)), key
    data.seek(n*7, 1)
    faces = np.frombuffer(data.read(m*6), '<u2').reshape(m, 3)
    data.seek(m + lines*4, 1)
    # Remove even the untagged brass details drawn inside a wood block.
    rgb = obj.verts[:, 6:9]
    metal = (obj.verts[:, 9] == 2) | (obj.verts[:, 9] == 5)
    for tint in [scene.brass, scene.copper]:
        metal |= (rgb == tint).all(axis=1)
    # The coloured rug border is woven thread, not metal hardware.
    if key == 'rug':
        metal[:] = False
    mask = np.full(n, '-', dtype='U7')
    for part, (begin, end) in enumerate(zip((0,) + ends[:-1], ends)):
        selected = [name for name, rules in slots.items() if key in rules and
                    (rules[key] == '*' or part in rules[key])]
        assert len(selected) <= 1
        full = '-'
        if selected:
            ids = np.unique(faces[begin:end])
            active = ids[~metal[ids]]
            assert len(active), (key, part)
            mask[active] = selected[0]
            if len(ids) == len(active):
                full = selected[0]
        parts.append(f'atelier_{key}\t{part}\t{labels[part]}\t{full}')
    assert (mask[faces] == mask[faces[:, :1]]).all(), key
    begin = 0
    for end in [*list(np.flatnonzero(mask[1:] != mask[:-1]) + 1), n]:
        if mask[begin] != '-':
            ranges.append(f'atelier_{key}\t{n}\t{mask[begin]}\t{begin}\t{end}')
        begin = end
data.close()
(root / 'parts.tsv').write_text('\n'.join(parts) + '\n', encoding='utf8')
(root / 'vertex_ranges.tsv').write_text('\n'.join(ranges) + '\n', encoding='utf8')
print(len(objects), 'verified objects,', len(parts)-1, 'parts,', len(ranges)-1, 'vertex ranges.')
