package com.blankcanvas.spatial.core.scan

import com.blankcanvas.spatial.core.mesh.SemanticCategory
import com.blankcanvas.spatial.core.mesh.SpatialMeshChunkData
import com.blankcanvas.spatial.core.mesh.Vec3f
import kotlin.math.*

/**
 * Optional post-pass on the frozen WALK capture. Uses the same room calibration
 * as WalkScan, never re-aims a camera and never retains frames in the preview.
 * Only a user-confirmed additive FocusPatch can change the paint engine.
 */
internal object WalkObjects {
    class Batch(val count: Int, val patch: FocusPatch)
    internal class ObjectMesh(val data: SpatialMeshChunkData, val views: Set<Long>)

    private const val MAX_OBJECTS = 8
    // Fragmented seed tracks are cheap to reject. Bound the extra search
    // separately from both the preview size and the five-second deadline.
    private const val MAX_TRIES = 56
    private const val MAX_VIEWS = 72
    private const val WIDTH = 160
    private const val MIN_POINTS = 160
    private const val MIN_BAND = 100
    private const val SLOPE = .18f

    fun prepare(
        native: List<SpatialMeshChunkData>,
        room: List<SpatialMeshChunkData>,
        veto: List<SpatialMeshChunkData>,
        frames: List<DepthFrame>,
        excluded: TransientExclusion,
        review: WalkReview = WalkReview(),
        skip: () -> Boolean = { false },
    ): Batch? {
        if (!excluded.reliable || native.isEmpty() || room.isEmpty()) return review.finish(WalkReview.Reason.UNAVAILABLE)
        if (skip()) return review.finish(WalkReview.Reason.STOPPED)
        val start = System.nanoTime()
        val limit = start + 5_000_000_000L
        fun stopped(): Boolean {
            review.reason = when {
                skip() -> WalkReview.Reason.STOPPED
                System.nanoTime() > limit -> WalkReview.Reason.TIME
                else -> return false
            }
            return true
        }
        val reference = native + veto
        val faces = room.sumOf { it.triangleCount.toLong() }
        if (reference.sumOf { it.triangleCount.toLong() } > 156_000 || faces > 159_500) return review.finish(WalkReview.Reason.LIMIT)
        val valid = frames.filter { !it.referenceOnly && it.pose.valid() }.take(DepthBursts.WALK_LIMIT)
        review.down = valid.count { it.pose.forward.y <= -.25f }
        if (valid.size < 5 || review.down < 4) return review.finish(WalkReview.Reason.LOOK_DOWN)
        val count = min(12, valid.size)
        val sample = List(count) { valid[it * valid.lastIndex / (count - 1)] }
        val alignment = try {
            RoomAlignment.align(reference, sample, excluded, tick = { if (stopped()) throw Stop() })
        } catch (_: Stop) {
            return null
        }
        if (stopped()) return null
        val lens = alignment.lens ?: return review.finish(WalkReview.Reason.ALIGN)
        if (alignment.views.count { it.usable } < 2) return review.finish(WalkReview.Reason.ALIGN)
        val registered = valid.map { f ->
            val pose = if (alignment.constrained) alignment.rig.apply(f.pose) else f.pose
            DepthFrame(pose, f.pixels)
        }
        val found = discover(registered, lens, WalkVolume.guards(reference), excluded, review, ::stopped)
        if (stopped()) return null
        review.found = found.size
        val objects = ArrayList<ObjectMesh>()
        var available = min(28_000, 160_000 - faces.toInt())
        for (item in found) {
            if (stopped()) return null
            if (item.data.triangleCount > available) {
                review.overLimit++
                continue
            }
            if (!visible(item, registered, room + veto, excluded)) {
                review.blocked++
                continue
            }
            objects.add(item)
            available -= item.data.triangleCount
        }
        if (stopped()) return null
        if (objects.isEmpty()) return review.finish(review.noMatch())
        val mesh = WalkObjectsMesh.combine(objects.map { it.data })
        val views = objects.flatMap { it.views }.distinct().size
        val result = ScanResult(room + mesh, requested = true, views = valid.size,
            aligned = alignment.views.count { it.usable }, roomSamples = sample.size,
            patch = mesh, added = mesh.vertexCount,
            volume = VolumeResult(patch = mesh, connected = views, components = objects.size, gridMm = 5),
            local = true, mode = DetailMode.ITEM, constrained = alignment.constrained)
        // A new, independent v3 entry is recorded only on confirmation. Reuse
        // the WALK source mode; zero sensor reads and the 5 mm grid distinguish
        // the local pass from the original 24–65 mm whole-room calculation.
        val translated = valid.count { a -> valid.any { b ->
            val delta = b.pose.eye - a.pose.eye
            abs(b.pose.ms - a.pose.ms) >= 140 && a.pose.forward.dot(b.pose.forward) >= .5f &&
                delta.lengthSquared() <= 1.21f &&
                min(delta.cross(a.pose.forward).lengthSquared(), delta.cross(b.pose.forward).lengthSquared()) >= .0049f
        } }
        val hint = DepthHint(enabled = true, count = valid.size, mode = DetailMode.WALK, translated = translated)
        val elapsed = (System.nanoTime() - start) / 1_000_000L
        val summary = ScanReport.encode(result, hint, elapsed, allow = true, localAttempt = true)
        val patch = ScanSession.prepare(result.copy(durationMs = elapsed, summary = summary),
            room.map { it.id }.toSet()) ?: return null
        if (stopped()) return null
        review.ready = objects.size
        review.reason = WalkReview.Reason.READY
        return Batch(objects.size, patch)
    }

    private class Stop : Exception()

    /** Reject a proposal behind the current paint surface. This path never
     * cuts into or moves an existing table and never removes existing paint. */
    private fun visible(
        item: ObjectMesh, frames: List<DepthFrame>, room: List<SpatialMeshChunkData>, excluded: TransientExclusion,
    ): Boolean {
        val p = item.data.positions
        val observers = frames.filter { it.pose.ms in item.views }
        for (f in listOf(observers.first(), observers.last())) {
            val pose = f.pose
            val ref = DepthReference(room, pose, excluded)
            var exposed = 0
            var matched = 0
            var total = 0
            // Top and contact vertices are interleaved. Only check measured tops.
            for (k in p.indices step 6 * max(1, p.size / 900)) {
                val q = Vec3f(p[k], p[k+1], p[k+2]) - pose.eye
                val z = pose.forward.dot(q)
                if (z < .3f) continue
                val i = ref.index(pose.right.dot(q) / z, pose.up.dot(q) / z)
                if (ref.protected(i) || ref.label(i) == SemanticCategory.FLOOR ||
                    ref.label(i) == SemanticCategory.CEILING) return false
                total++
                val depth = ref.z(i)
                if (abs(depth - z) < .19f) matched++
                if (z + .002f < depth) exposed++
            }
            if (total >= 8 && matched * 3 >= total && exposed * 2 >= total) return true
        }
        return false
    }

    internal class Plane(val x: Float, val z: Float, val c: Float) {
        fun y(px: Float, pz: Float) = px * x + pz * z + c
        fun height(p: Vec3f) = p.y - y(p.x, p.z)
    }

    internal class View(val pose: DepthPose, val plane: Plane, val points: List<Vec3f>)
    private class Track(val origin: Vec3f, val first: Long) {
        var sum = Vec3f.ZERO
        val times = LinkedHashSet<Long>()
        val center get() = sum * (1f / times.size)
        fun add(p: Vec3f, ms: Long) {
            times.add(ms)
            sum += p
        }
    }

    private class Selection(val frames: List<DepthFrame>, val firstPass: Int = frames.size)
    private class Observation(val view: View, val seeds: List<Vec3f>)

    /** Detect compact raised patches anywhere in the near field. The first
     * frame need not face the desk. Repeated or stationary samples do not
     * create extra votes. Moving proposals age out of their spatial track. */
    internal fun discover(
        frames: List<DepthFrame>,
        lens: DepthLens,
        guards: List<SpatialMeshChunkData>,
        excluded: TransientExclusion,
        review: WalkReview = WalkReview(),
        skip: () -> Boolean = { false },
    ): List<ObjectMesh> {
        if (!excluded.reliable || frames.size < 4 || skip()) return emptyList()
        val down = frames.asSequence().take(DepthBursts.WALK_LIMIT)
            .filter { !it.referenceOnly && it.pose.valid() && it.pose.forward.y <= -.25f }
            .distinctBy { it.pixels.contentHashCode() }.sortedBy { it.pose.ms }.toList()
        review.down = down.size
        val plan = if (down.size <= MAX_VIEWS) Selection(down)
            else sample(down, lens, guards.isNotEmpty() || excluded.count > 0, skip)
        if (plan.frames.size < 4) return emptyList()
        val observations = ArrayList<Observation>()
        var original = 0
        for ((i, frame) in plan.frames.withIndex()) {
            if (skip()) return emptyList()
            val pose = frame.pose
            if (observations.any {
                val other = it.view.pose
                val dt = abs(pose.ms - other.ms)
                dt < 65 || dt < 4_500L && other.eye.distanceSquaredTo(pose.eye) < .0004f
            }) continue
            val seeds = ArrayList<Vec3f>()
            val view = inspect(frame, lens, guards, excluded, seeds) ?: continue
            observations.add(Observation(view, seeds))
            if (i < plan.firstPass) original++
            review.planes = observations.size
        }
        if (observations.size < 4) return emptyList()
        // Inspect each view only once. Keep all successful original objects
        // first, then try unused evidence with the remaining search budget.
        val objects = ArrayList<ObjectMesh>()
        val used = if (original < 4) 0 else collect(observations.subList(0, original),
            objects, MAX_TRIES, false, excluded, review, skip)
        if (used < 0 || skip()) return emptyList()
        if (original < observations.size && objects.size < MAX_OBJECTS && used < MAX_TRIES) {
            val combined = observations.sortedBy { it.view.pose.ms }
            if (collect(combined, objects, MAX_TRIES - used, true, excluded, review, skip) < 0) return emptyList()
        }
        return if (skip()) emptyList() else objects
    }

    private fun collect(
        observations: List<Observation>, objects: MutableList<ObjectMesh>, budget: Int, extra: Boolean,
        excluded: TransientExclusion, review: WalkReview, skip: () -> Boolean,
    ): Int {
        val views = observations.map { it.view }
        val tracks = ArrayList<Track>()
        for (observation in observations) {
            if (skip()) return -1
            val pose = observation.view.pose
            for (p in observation.seeds) {
                val match = tracks.asSequence().filter { pose.ms - it.first <= 4_500L &&
                    abs(p.y - it.center.y) <= .026f && p.distanceSquaredTo(it.origin) < .0036f }
                    .minByOrNull { p.distanceSquaredTo(it.center) }
                if (match != null && pose.ms in match.times) continue
                val track = match ?: Track(p, pose.ms).also { tracks.add(it) }
                track.add(p, pose.ms)
            }
        }
        val candidates = tracks.filter { it.times.size >= 3 }.sortedByDescending { it.times.size }
        review.tracks = max(review.tracks, candidates.size)
        val accepted = objects.map { it.data.computeBounds() }
        for (track in candidates.take(budget)) {
            if (skip()) return -1
            val center = track.center
            if (accepted.any { (lo, hi) ->
                center.x in lo.x..hi.x && center.z in lo.z..hi.z && abs(center.y - lo.y) < .09f
            }) continue
            val active = views.filter { view ->
                val p = view.pose
                val d = center - p.eye
                val z = p.forward.dot(d)
                abs(p.ms - track.first) <= 4_500L &&
                    abs(view.plane.height(center)) <= .026f && z in .35f..1.38f &&
                    abs(d.dot(p.right)) < z * .72f && abs(d.dot(p.up)) < z * .64f &&
                    surrounded(view, center)
            }.sortedBy { abs(it.pose.ms - track.first) }.take(18)
            if (active.size < 4) continue
            val positives = active.filter { it.pose.ms in track.times }
            if (positives.size < 3 || positives.none { a -> positives.any { b ->
                val d = a.pose.eye - b.pose.eye
                abs(a.pose.ms - b.pose.ms) >= 140 && d.lengthSquared() < 1.21f &&
                    d.cross(a.pose.forward).lengthSquared() >= .0036f
            } }) continue
            review.attempts++
            val obj = WalkObjectsMesh.build(center, active, excluded, skip) ?: continue
            if (objects.any { overlaps(obj.data, it.data) }) continue
            if (extra && !steady(obj, active)) continue
            objects.add(obj)
            if (objects.size == MAX_OBJECTS) break
        }
        return min(budget, candidates.size)
    }

    /** A slow sliding foreground can have a well-supported centre while
     * both edges move. Require the upper measured surface of an extra
     * proposal to remain in place across its contributing observations. */
    private fun steady(item: ObjectMesh, active: List<View>): Boolean {
        val (lo, hi) = item.data.computeBounds()
        val p = item.data.positions
        var peak = 0f
        for (k in p.indices step 6) peak = max(peak, p[k+1] - p[k+4])
        // Small patches need another independent look. A weak fragment
        // near a desk edge may otherwise have just enough cells to pass.
        if (item.views.size < 5) {
            val t = item.data.indices
            var top = 0
            for (i in t.indices step 3) if (((t[i] or t[i+1] or t[i+2]) and 1) == 0) top++
            if (top < 2 * 90) return false // two triangles per measured cell
        }
        val minimum = max(.009f, peak - .005f)
        val centers = ArrayList<Vec3f>()
        val stamps = LongArray(active.size)
        for (view in active.sortedBy { it.pose.ms }) {
            if (view.pose.ms !in item.views) continue
            var x = 0f
            var z = 0f
            var count = 0
            for (v in view.points) {
                if (v.x !in lo.x - .025f..hi.x + .025f || v.z !in lo.z - .025f..hi.z + .025f ||
                    view.plane.height(v) !in minimum..peak + .012f) continue
                x += v.x
                z += v.z
                count++
            }
            if (count >= 3) {
                stamps[centers.size] = view.pose.ms
                centers.add(Vec3f(x / count, 0f, z / count))
            }
        }
        if (centers.size < 3) return false
        // Bound apparent top motion both across the first/last thirds and
        // over elapsed time. Use the actual capture intervals, including
        // skipped views. Allow one grid cell of uncertainty on brief clips.
        val count = centers.size / 3
        var delta = Vec3f.ZERO
        var elapsed = 0L
        for (i in 0 until count) {
            val j = centers.lastIndex - i
            delta += centers[j] - centers[i]
            elapsed += stamps[j] - stamps[i]
        }
        val limit = (.010f * (elapsed * .001f)).coerceIn(.005f * count, .018f * count)
        if (delta.lengthSquared() > limit * limit) return false
        val mean = centers.reduce { a, b -> a + b } * (1f / centers.size)
        val span = stamps[centers.lastIndex] - stamps[0]
        if (span <= 0) return false
        var average = 0f
        for (i in centers.indices) average += (stamps[i] - stamps[0]).toFloat() / span
        average /= centers.size
        var trend = Vec3f.ZERO
        var time = 0f
        for ((i, center) in centers.withIndex()) {
            val t = (stamps[i] - stamps[0]).toFloat() / span - average
            trend += (center - mean) * t
            time += t*t
        }
        val allowance = (.010f * (span * .001f)).coerceIn(.005f, .018f) * time
        return trend.lengthSquared() <= allowance * allowance
    }

    private fun overlaps(a: SpatialMeshChunkData, b: SpatialMeshChunkData): Boolean {
        val (lo, hi) = a.computeBounds()
        val (min, max) = b.computeBounds()
        return lo.x <= max.x + .008f && hi.x >= min.x - .008f &&
            lo.z <= max.z + .008f && hi.z >= min.z - .008f && abs(lo.y - min.y) < .09f
    }

    private fun surrounded(view: View, center: Vec3f): Boolean {
        var sides = 0
        var count = 0
        for (p in view.points) {
            val x = p.x - center.x
            val z = p.z - center.z
            if (x*x + z*z !in .0064f.. .0625f || abs(view.plane.height(p)) > .011f) continue
            sides = sides or (1 shl ((if (x > 0) 1 else 0) + (if (z > 0) 2 else 0)))
            if (++count >= 24 && sides.countOneBits() >= 3) return true
        }
        return false
    }

    /** A short pass at a table can occupy only four to eight of 180
     * downward views. Preserve every feasible original inspection. Spend
     * the slots lost to far walls and floors evenly on remaining views,
     * including empty tabletop observations that can reject a transient. */
    private fun sample(
        down: List<DepthFrame>, lens: DepthLens, masked: Boolean, skip: () -> Boolean,
    ): Selection {
        val used = BooleanArray(down.size)
        val chosen = ArrayList<DepthFrame>(MAX_VIEWS)
        for (k in 0 until MAX_VIEWS) {
            if (skip()) return Selection(emptyList())
            val i = k * down.lastIndex / (MAX_VIEWS - 1)
            used[i] = true
            if (possible(down[i], lens, masked)) chosen.add(down[i])
        }
        val retained = chosen.size
        if (retained == MAX_VIEWS) return Selection(chosen)
        val remaining = down.filterIndexed { i, frame ->
            if (skip()) return Selection(emptyList())
            !used[i] && possible(frame, lens, masked)
        }
        val slots = min(MAX_VIEWS - chosen.size, remaining.size)
        for (k in 0 until slots) chosen.add(remaining[(2*k + 1)*remaining.size / (2*slots)])
        return Selection(chosen, retained)
    }

    private inline fun near(
        f: DepthFrame, lens: DepthLens, visit: (Int, Float, Float, Float) -> Unit,
    ) {
        for (v in 18..109) for (u in 24..135) {
            val i = v * WIDTH + u
            val raw = f.pixels[i]
            if (!DepthFrame.usable(raw)) continue
            val x = u.toFloat()
            val y = v.toFloat()
            if (abs(lens.dx(x)) > .75f || abs(lens.dy(y)) > .67f) continue
            val z = lens.axial(x, y, raw)
            if (z in .35f..1.48f) visit(i, x, y, z)
        }
    }

    /** Necessary conditions only. Project Y with the same operation order
     * as DepthLens.point, without allocating vectors or rasterizing masks.
     * A mask can raise the inlier fraction but cannot add band votes.
     * No observation from this test is used by tracking or reconstruction. */
    private fun possible(f: DepthFrame, lens: DepthLens, masked: Boolean): Boolean {
        val p = f.pose
        val bins = IntArray(128)
        var count = 0
        var peak = 0
        near(f, lens) { _, x, y, z ->
            val worldY = p.eye.y + p.forward.y*z + p.right.y*(lens.dx(x)*z) + p.up.y*(lens.dy(y)*z)
            val drop = p.eye.y - worldY
            if (drop !in .14f..1.22f) return@near
            count++
            val k = (drop * 100).roundToInt()
            for (j in k-1..k+1) peak = max(peak, ++bins[j])
        }
        return count >= MIN_POINTS && peak >= MIN_BAND && (masked || peak >= count / 6)
    }

    private fun inspect(
        f: DepthFrame, lens: DepthLens, guards: List<SpatialMeshChunkData>,
        excluded: TransientExclusion, seeds: MutableList<Vec3f>,
    ): View? {
        val pose = f.pose
        val mask = if (guards.isEmpty()) null else DepthReference(guards, pose, excluded)
        val samples = arrayOfNulls<Vec3f>(DepthFrame.COUNT)
        val points = ArrayList<Vec3f>()
        near(f, lens) { i, x, y, z ->
            if (mask != null && mask.protected(mask.index(lens.dx(x), lens.dy(y)))) return@near
            val p = lens.point(pose, x, y, z)
            if (pose.eye.y - p.y !in .14f..1.22f || excluded.count > 0 && excluded.contains(p)) return@near
            samples[i] = p
            points.add(p)
        }
        val plane = fit(points, pose.eye) ?: return null
        val view = View(pose, plane, points)
        // Only let a low rise start a track on a well-observed, flat slab.
        // The final geometry still needs independent views and a clear rim.
        val quiet = points.count { abs(plane.height(it)) < .005f } * 2 >= points.size
        val threshold = if (quiet) .012f else .016f
        val queue = IntArray(points.size)
        val seen = BooleanArray(samples.size)
        // At the native depth resolution a diagonal contact can bridge a
        // real gap. Accept only side neighbours within about 37 mm in 3-D.
        val neighbors = intArrayOf(-1, 1, -WIDTH, WIDTH)
        for (i in samples.indices) {
            if (seen[i]) continue
            val p = samples[i] ?: continue
            if (plane.height(p) !in threshold.. .175f) continue
            var head = 0
            var tail = 1
            queue[0] = i
            seen[i] = true
            var sum = Vec3f.ZERO
            var minX = p.x
            var maxX = p.x
            var minZ = p.z
            var maxZ = p.z
            while (head < tail) {
                val j = queue[head++]
                val q = checkNotNull(samples[j])
                sum += q
                minX = min(minX, q.x)
                minZ = min(minZ, q.z)
                maxX = max(maxX, q.x)
                maxZ = max(maxZ, q.z)
                for (d in neighbors) {
                    if (seen[j + d]) continue
                    val r = samples[j + d] ?: continue
                    if (plane.height(r) !in threshold.. .175f || r.distanceSquaredTo(q) > .00135f) continue
                    seen[j + d] = true
                    queue[tail++] = j + d
                }
            }
            if (tail < 4 || maxX - minX !in .009f.. .23f || maxZ - minZ !in .009f.. .23f) continue
            val center = sum * (1f / tail)
            seeds += Vec3f(center.x, plane.y(center.x, center.z), center.z)
            // Heavy fragmentation is usually a bad plane or depth noise.
            // Bound track matching even for all-checkerboard input.
            if (seeds.size > 32) return null
        }
        return view
    }

    /** Pick the dominant height band, then fit a slightly sloping tabletop
     * using only nearby inliers. A vertical wall cannot provide XZ support. */
    private fun fit(points: List<Vec3f>, eye: Vec3f): Plane? {
        if (points.size < MIN_POINTS) return null
        val bins = IntArray(128)
        for (p in points) {
            val k = ((eye.y - p.y) * 100).roundToInt()
            for (i in k-1..k+1) bins[i]++
        }
        val index = bins.indices.maxByOrNull { bins[it] } ?: return null
        if (bins[index] < max(MIN_BAND, points.size / 6)) return null
        var plane = Plane(0f, 0f, eye.y - index * .01f)
        repeat(3) { pass ->
            var x = 0f; var z = 0f; var y = 0f
            var xx = 0f; var zz = 0f; var xz = 0f; var xy = 0f; var zy = 0f
            var n = 0
            for (p in points) {
                if (abs(plane.height(p)) > if (pass == 0) .019f else .011f) continue
                val a = p.x - eye.x
                val b = p.z - eye.z
                val c = p.y - eye.y
                x += a; z += b; y += c; n++
                xx += a*a; zz += b*b; xz += a*b; xy += a*c; zy += b*c
            }
            if (n < 80) return null
            xx -= x*x/n; zz -= z*z/n; xz -= x*z/n; xy -= x*y/n; zy -= z*y/n
            val det = xx*zz - xz*xz
            if (det < n*n*.00008f) return null
            val a = (xy*zz - zy*xz)/det
            val b = (zy*xx - xy*xz)/det
            if (a*a + b*b > SLOPE*SLOPE) return null
            plane = Plane(a, b, eye.y + (y - a*x - b*z)/n - a*eye.x - b*eye.z)
        }
        return plane
    }
}
