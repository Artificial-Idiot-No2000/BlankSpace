package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.RealMeshSource
import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import com.blankcanvas.spatial.core.scan.WalkObjects.View
import kotlin.math.*

/** Per-object, table-relative depth votes. Each measured pose contributes
 * at most once per cell. The side skirt and contact face are estimates. */
internal object WalkObjectsMesh {
    private const val STEP = .005f
    private const val SIDE = 61
    private const val MID = SIDE / 2
    private const val SIZE = SIDE * SIDE
    private val four = intArrayOf(1, -1, SIDE, -SIDE)

    private fun raster(center: Vec3f, view: View): FloatArray {
        val z = (center - view.pose.eye).dot(view.pose.forward)
        val radius = (.014f * z).coerceIn(.007f, .018f)
        val steps = ceil(radius / STEP).toInt()
        val score = FloatArray(SIZE) { radius * radius }
        val field = FloatArray(SIZE) { Float.NaN }
        for (p in view.points) {
            val x = p.x - center.x
            val y = p.z - center.z
            if (abs(x) > .17f || abs(y) > .17f) continue
            val h = view.plane.height(p)
            if (h !in -.026f.. .18f) continue
            val u = MID + (x / STEP).roundToInt()
            val v = MID + (y / STEP).roundToInt()
            for (j in max(0, v - steps)..min(SIDE - 1, v + steps)) {
                val dy = (j - MID) * STEP - y
                for (i in max(0, u - steps)..min(SIDE - 1, u + steps)) {
                    val dx = (i - MID) * STEP - x
                    val d = dx*dx + dy*dy
                    val index = j * SIDE + i
                    if (d >= score[index]) continue
                    field[index] = h
                    score[index] = d
                }
            }
        }
        return field
    }

    fun build(
        center: Vec3f, active: List<View>, excluded: TransientExclusion, skip: () -> Boolean,
    ): WalkObjects.ObjectMesh? {
        val fields = active.map {
            if (skip()) return null
            raster(center, it)
        }
        val values = FloatArray(active.size)
        val height = FloatArray(SIZE)
        val required = max(3, (active.size + 2) / 3)
        for (i in height.indices) {
            var n = 0
            for (v in fields) if (v[i].isFinite()) values[n++] = v[i]
            if (n < required) continue
            values.sort(0, n)
            val h = values[(n - 1) / 2]
            if (h < .010f) continue
            var agree = 0
            for (j in 0 until n) if (values[j] > .007f && abs(values[j] - h) < .013f) agree++
            if (agree >= required && agree * 2 > n) height[i] = h
        }
        val raised = BooleanArray(SIZE)
        for (y in 1 until SIDE - 1) for (x in 1 until SIDE - 1) {
            val i = y*SIDE + x
            if (height[i] <= 0) continue
            var support = 0
            for (dy in -1..1) for (dx in -1..1) if (height[i + dy*SIDE + dx] > 0) support++
            if (support >= 4) raised[i] = true
        }
        val (region, shallow) = select(raised, height) ?: return null
        val on = BooleanArray(SIZE)
        for (i in region) on[i] = true
        if (skip() || !isolated(region, on, height, fields, shallow)) return null
        val tolerance = if (shallow) .009f else .014f
        val accepted = active.indices.filter { k ->
            val f = fields[k]
            region.count { (!shallow || f[it] > .007f) && abs(f[it] - height[it]) < tolerance } * 3 >= region.size
        }.map { active[it] }
        val minViews = if (shallow) 5 else 3
        if (accepted.size < minViews || accepted.none { a -> accepted.any { b ->
            (a.pose.eye - b.pose.eye).cross(a.pose.forward).lengthSquared() > .0036f
        } }) return null
        val mesh = surface(center, on, height, accepted)
        if (excluded.count > 0) for (k in mesh.positions.indices step 3) {
            val p = mesh.positions
            if (excluded.contains(Vec3f(p[k], p[k+1], p[k+2]))) return null
        }
        return WalkObjects.ObjectMesh(mesh, accepted.map { it.pose.ms }.toSet())
    }

    /**
     * Require measured tabletop 10–30 mm outside the component. Missing depth
     * is neutral. Many similar heights continuing across a scan hole
     * may indicate one surface unless real tabletop was seen in between.
     */
    private fun isolated(
        region: IntArray, on: BooleanArray, height: FloatArray,
        fields: List<FloatArray>, shallow: Boolean,
    ): Boolean {
        val distance = IntArray(SIZE) { 100 }
        var x = 0
        var y = 0
        for (i in region) {
            val a = i % SIDE
            val b = i / SIDE
            x += a
            y += b
            if (four.all { on[i + it] }) continue
            for (v in max(0, b-6)..min(SIDE-1, b+6)) for (u in max(0, a-6)..min(SIDE-1, a+6)) {
                val j = v*SIDE + u
                val d = (a-u)*(a-u) + (b-v)*(b-v)
                if (d < distance[j]) distance[j] = d
            }
        }
        x /= region.size
        y /= region.size
        var perimeter = 0
        var clear = 0
        var raised = 0
        val sectors = IntArray(4)
        val table = BooleanArray(SIZE)
        val tolerance = if (shallow) .006f else .010f
        for (i in distance.indices) {
            if (on[i]) continue
            var valid = 0
            var flat = 0
            var high = 0
            for (field in fields) {
                val h = field[i]
                if (!h.isFinite()) continue
                valid++
                if (abs(h) < tolerance) flat++
                if (h > .013f) high++
            }
            table[i] = flat >= 2 && flat*2 >= valid
            if (distance[i] !in 4..36) continue
            perimeter++
            if (table[i]) {
                sectors[(if (i%SIDE > x) 2 else 0) + (if (i/SIDE > y) 1 else 0)]++
                clear++
            }
            if (high >= 2 && high*2 >= valid) raised++
        }
        if (sectors.count { it >= 5 } < 3 || clear * 5 < perimeter || clear < raised) return false
        if (shallow && (clear * 3 < perimeter * 2 || raised * 5 >= perimeter)) return false
        // Follow each outward edge for up to 70 mm. Do not interpret
        // separate surfaces at the same elevation as one across a desk gap.
        var shared = 0
        for (i in region) {
            for (d in four) {
                var j = i
                for (step in 1..14) {
                    j += d
                    if (on[j] || table[j]) break
                    if (height[j] > 0f && abs(height[i] - height[j]) < .008f) {
                        if (++shared >= 12) return false
                        break
                    }
                    if (j < SIDE || j >= SIZE - SIDE || j % SIDE == 0 || j % SIDE == SIDE-1) break
                }
            }
        }
        return true
    }

    private data class Region(val cells: IntArray, val shallow: Boolean)

    /** Never include a truncated region extending out of the sample window.
     * A few collinear returns on a wall are not evidence of an object top. */
    private fun select(raised: BooleanArray, height: FloatArray): Region? {
        val queue = IntArray(SIZE)
        var best: Region? = null
        var nearest = 8*8 + 1
        for (i in raised.indices) {
            if (!raised[i]) continue
            var head = 0
            var tail = 1
            queue[0] = i
            raised[i] = false
            var edge = false
            var peak = 0f
            var minDist = Int.MAX_VALUE
            var x = 0f; var y = 0f; var xx = 0f; var yy = 0f; var xy = 0f
            var core = 0
            while (head < tail) {
                val j = queue[head++]
                val a = j % SIDE - MID
                val b = j / SIDE - MID
                if (max(abs(a), abs(b)) >= MID - 2) edge = true
                minDist = min(minDist, a*a + b*b)
                peak = max(peak, height[j])
                if (height[j] >= .016f) core++
                x += a; y += b; xx += a*a; yy += b*b; xy += a*b
                for (d in four) if (raised[j+d]) {
                    queue[tail++] = j+d
                    raised[j+d] = false
                }
            }
            val shallow = core < 20 || peak < .018f
            val minArea = if (shallow) 90 else 48
            if (edge || tail !in minArea..1750 || peak < .014f || minDist >= nearest) continue
            if ((x*x + y*y)/(tail*tail) > 12*12) continue
            xx -= x*x/tail; yy -= y*y/tail; xy -= x*y/tail
            val minor = (xx + yy - sqrt((xx - yy)*(xx - yy) + 4*xy*xy)) / (2*tail)
            if (minor < 1.65f) continue
            nearest = minDist
            best = Region(queue.copyOf(tail), shallow)
        }
        return best
    }

    /** Build a closed cell complex. Neighbouring tops share an edge, while
     * diagonal-only contacts get two private side edges to avoid a seam. */
    private fun surface(center: Vec3f, on: BooleanArray, h: FloatArray, views: List<View>): SpatialMeshChunkData {
        fun median(f: (View) -> Float) = views.map(f).sorted()[views.size / 2]
        val base = median { it.plane.y(center.x, center.z) }
        val slopeX = median { it.plane.x }
        val slopeZ = median { it.plane.z }
        val slots = IntArray(SIZE * 2) { -1 }
        val xyz = FloatArray(12 * SIZE)
        val t = IntArray(36 * on.count { it })
        var used = 0
        var n = 0
        fun vertex(i: Int, cell: Int): Int {
            val diagonal = on[i] == on[i-SIDE-1] && on[i-1] == on[i-SIDE] && on[i] != on[i-1]
            val slot = if (diagonal && cell < i - 1) SIZE + i else i
            if (slots[slot] >= 0) return slots[slot]
            var total = 0f
            var count = 0
            for (dy in -1..0) for (dx in -1..0) {
                val j = i + dy * SIDE + dx
                if (on[j] && (!diagonal || j == cell)) {
                    total += h[j]
                    count++
                }
            }
            val x = (i % SIDE - MID - .5f) * STEP
            val z = (i / SIDE - MID - .5f) * STEP
            val y = base + slopeX*x + slopeZ*z
            slots[slot] = n / 3
            xyz[n++] = center.x + x
            xyz[n++] = y + total / count
            xyz[n++] = center.z + z
            xyz[n++] = center.x + x
            xyz[n++] = y + .0005f
            xyz[n++] = center.z + z
            return slots[slot]
        }
        fun quad(a: Int, b: Int, c: Int, d: Int) {
            t[used++] = a; t[used++] = b; t[used++] = c
            t[used++] = a; t[used++] = c; t[used++] = d
        }
        fun side(a: Int, b: Int) = quad(a, a+1, b+1, b)
        for (i in on.indices) {
            if (!on[i]) continue
            val a = vertex(i, i)
            val b = vertex(i+SIDE, i)
            val c = vertex(i+SIDE+1, i)
            val d = vertex(i+1, i)
            quad(a, b, c, d)
            quad(d+1, c+1, b+1, a+1)
            if (!on[i-1]) side(a, b)
            if (!on[i+SIDE]) side(b, c)
            if (!on[i+1]) side(c, d)
            if (!on[i-SIDE]) side(d, a)
        }
        return mesh(xyz.copyOf(n), t.copyOf(used))
    }

    fun combine(objects: List<SpatialMeshChunkData>): SpatialMeshChunkData {
        if (objects.size == 1) return objects.first()
        val xyz = FloatArray(objects.sumOf { it.positions.size })
        val t = IntArray(objects.sumOf { it.indices.size })
        var offset = 0
        var used = 0
        for (obj in objects) {
            obj.positions.copyInto(xyz, 3 * offset)
            for (i in obj.indices) t[used++] = i + offset
            offset += obj.vertexCount
        }
        return mesh(xyz, t)
    }

    private fun mesh(p: FloatArray, t: IntArray) = SpatialMeshChunkData(
        CrossViewDepth.ID, "桌面候选", p, RealMeshSource.computeSmoothNormals(p, t), t,
        Array(p.size / 3) { SemanticCategory.OTHER }, SemanticCategory.OTHER, DepthContours.itemRims(t))
}
