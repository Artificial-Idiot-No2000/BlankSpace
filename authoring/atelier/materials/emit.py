"""Compile the checked SEA2 ranges into a tiny per-object Kotlin lookup."""
from pathlib import Path
from collections import defaultdict
import csv
here=Path(__file__).resolve().parent
output=here.parents[2]/'app/src/main/java/com/blankcanvas/spatial/core/mesh/AtelierTiles.kt'
source=defaultdict(list)
zones=dict(oak='WOOD_HARD',linen='SOFT_FABRIC',glaze='ACCENT_CERAMIC_METAL',lime='FLOOR',plaster='WALL')
with (here/'vertex_ranges.tsv').open(encoding="utf-8") as f:
    for row in csv.DictReader(f,delimiter=chr(9)):
        source[row['object_id'],int(row['vertex_count'])].append((
            int(row['local_vertex_begin']),int(row['local_vertex_end_exclusive']),zones[row['texture']]))
lines=["package com.blankcanvas.spatial.core.mesh", "",
    "// Generated from SEA2 by authoring/atelier/materials/emit.py. Never used for scans.",
    "internal object AtelierTiles {",
    "    fun coverage(id: String, count: Int): ByteArray {",
    "        val mask = ByteArray(count) { -1 }",
    "        when (id) {"]
for (key,total),values in sorted(source.items()):
    assert key.startswith('atelier_') and key.isascii() and '"' not in key
    lines+=['            "'+key+'" -> if (count == '+str(total)+') {']
    last=0
    for begin,end,zone in sorted(values):
        assert last<=begin<end<=total
        lines+=['                mask.fill(SurfaceZone.'+zone+'.ordinal.toByte(), '+str(begin)+', '+str(end)+')']
        last=end
    lines+=['            }']
lines+=["        }", "        return mask", "    }", "}", ""]
output.write_text(chr(10).join(lines),encoding='utf-8',newline=chr(10))
