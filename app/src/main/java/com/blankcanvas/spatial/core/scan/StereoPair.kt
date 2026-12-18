package com.blankcanvas.spatial.core.scan

/** Cropped, rectified RGB. Only the explicitly enabled on-device mode receives these.
 * Ownership is transferred to one solve; not part of the room, receipts or snapshots. */
internal class StereoPair(val left:ByteArray,val right:ByteArray,val camera:StereoCamera) {
    init { require(left.size==BYTES && right.size==BYTES) }
    @Volatile var released=false
        private set
    fun erase() {
        released=true
        left.fill(0)
        right.fill(0)
    }
    companion object {
        const val WIDTH=384
        const val HEIGHT=288
        const val BYTES=WIDTH*HEIGHT*3
    }
}

/** Optional rotation from the depth optical frame into the rectified left
 * camera, in OpenCV (right/down/forward) coordinates. Known in dataset replay. */
internal class StereoCamera(val fx:Float,val fy:Float,val cx:Float,val cy:Float,
                            val rotation:FloatArray?=null) {
    init {
        require(fx in 90f..1300f && fy in 90f..1300f && cx in 0f..383f && cy in 0f..287f)
        require(rotation==null || rotation.size==9 && rotation.all { it.isFinite() })
    }
}

internal interface StereoEstimator:AutoCloseable {
    fun estimate(pair:StereoPair):FloatArray
}
