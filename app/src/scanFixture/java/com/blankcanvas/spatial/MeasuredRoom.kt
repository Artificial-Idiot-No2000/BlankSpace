package com.blankcanvas.spatial

import com.blankcanvas.spatial.core.mesh.*
import com.blankcanvas.spatial.core.mesh.SemanticCategory.*
import com.blankcanvas.spatial.core.scan.*
import kotlin.math.*

/** Deterministic depth-only fixture in metres. The native scan has a hole where
 * the subject should be. It also contains full planes crossing the near clip. */
internal object MeasuredRoom {
    private val front=Vec3f(0f,0f,-1f)
    val camera=DepthPose(100,Vec3f.ZERO,front,Vec3f.UP)
    const val RANGE=1.65f
    val lens=DepthLens()

    fun panel(id:String,tag:SemanticCategory,a:Vec3f,b:Vec3f,c:Vec3f,d:Vec3f):SpatialMeshChunkData {
        val p=floatArrayOf(a.x,a.y,a.z,b.x,b.y,b.z,c.x,c.y,c.z,d.x,d.y,d.z)
        val t=intArrayOf(0,1,2,0,2,3)
        return SpatialMeshChunkData(id,id,p,RealMeshSource.computeSmoothNormals(p,t),t,Array(4){tag},tag)
    }

    fun back(distance:Float=3.4f,label:SemanticCategory=WALL,id:String="plane_back")=
        panel(id,label,Vec3f(-1.8f,-1.2f,-distance),Vec3f(1.8f,-1.2f,-distance),
            Vec3f(1.8f,1.4f,-distance),Vec3f(-1.8f,1.4f,-distance))
    val native=listOf(back(),
        panel("plane_left",WALL,Vec3f(-1.8f,-1.2f,1f),Vec3f(-1.8f,-1.2f,-3.4f),
            Vec3f(-1.8f,1.4f,-3.4f),Vec3f(-1.8f,1.4f,1f)),
        panel("plane_right",WALL,Vec3f(1.8f,-1.2f,-3.4f),Vec3f(1.8f,-1.2f,1f),
            Vec3f(1.8f,1.4f,1f),Vec3f(1.8f,1.4f,-3.4f)),
        panel("plane_floor",FLOOR,Vec3f(-1.8f,-1.2f,1f),Vec3f(1.8f,-1.2f,1f),
            Vec3f(1.8f,-1.2f,-3.4f),Vec3f(-1.8f,-1.2f,-3.4f)),
        panel("plane_ceiling",CEILING,Vec3f(-1.8f,1.4f,-3.4f),Vec3f(1.8f,1.4f,-3.4f),
            Vec3f(1.8f,1.4f,1f),Vec3f(-1.8f,1.4f,1f)))

    fun coarseTarget(z:Float=-RANGE-.04f,tag:SemanticCategory=OTHER)=
        panel("real_target",tag,Vec3f(-.41f,-.31f,z),Vec3f(.41f,-.31f,z),
            Vec3f(.41f,.31f,z),Vec3f(-.41f,.31f,z))

    fun jitter(frames:List<DepthFrame>):List<DepthFrame> {
        val noise=floatArrayOf(1f,-.9f,.65f,-.75f,.9f,-1f,.1f)
        return frames.mapIndexed { i,f ->
            val a=noise[i%noise.size]
            val b=noise[(i+3)%noise.size]
            val error=CameraCorrection(Vec3f(.009f*b,.006f*a,.012f*a),Vec3f(.004f*a,.005f*b,0f))
            f.copy(pose=error.apply(f.pose))
        }
    }

    fun views(count:Int=5,offset:Vec3f=Vec3f.ZERO,half:Float=.38f,
              noise:Float=0f,other:Boolean=false,motion:Boolean=false,
              lens:DepthLens=this.lens):List<DepthFrame> {
        val positions=floatArrayOf(0f,.19f,-.18f,.38f,-.39f,.57f,-.55f,.75f,-.71f)
        val random=java.util.Random(230)
        return List(count) { n ->
            val x=positions[n%positions.size]
            val origin=Vec3f(x,if(n==0) 0f else sin(n.toFloat())*.065f,-.04f*abs(x))
            val f=Vec3f(-x*.38f,0f,-1f).normalized()
            val pose=DepthPose(200L+n*840,origin,f,Vec3f.UP)
            val image=FloatArray(DepthFrame.COUNT) { i ->
                val u=(i%DepthFrame.W).toFloat();val v=(i/DepthFrame.W).toFloat()
                val ray=lens.point(pose,u,v,1f)-origin
                var depth=(-3.4f-origin.z)/ray.z
                if(ray.x!=0f) depth=min(depth,((if(ray.x<0f) -1.8f else 1.8f)-origin.x)/ray.x)
                if(ray.y!=0f) depth=min(depth,((if(ray.y<0f) -1.2f else 1.4f)-origin.y)/ray.y)
                val z=(-RANGE-origin.z)/ray.z
                val px=origin.x+z*ray.x
                val py=origin.y+z*ray.y
                val visible=!motion || n<2
                if (visible && abs(px)<=half && abs(py)<.29f ||
                    other && abs(px-.98f)<.14f && abs(py)<.22f) depth=min(z,depth)
                val raw=if(lens.radial) depth*ray.length() else depth
                raw+noise*(random.nextFloat()*2f-1f)
            }
            DepthFrame(pose.copy(eye=origin+offset),image)
        }
    }
}
