package com.blankcanvas.spatial.core.paint

import android.content.Context
import com.blankcanvas.spatial.core.Bimanual
import com.blankcanvas.spatial.core.BlankCanvasCoordinator as Studio
import com.blankcanvas.spatial.core.mesh.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.BitSet
import kotlin.math.*

internal enum class BoardTask { MOVE, STAMP, PANE }

/** The history record owns both the pose and world-space artwork. The renderer only shows the frame. */
internal class BoardDesk(
    private val context:()->Context?, private val ink:SurfacePaintBuffer,
    private val main:CoroutineScope, private val worker:CoroutineScope,
    private val change:(String)->Boolean, private val note:(String)->Unit,
) {
    val items=MutableStateFlow<List<ArtBoard>>(emptyList())
    val active=MutableStateFlow(1)
    val task=MutableStateFlow<BoardTask?>(null)
    val busy=MutableStateFlow(false)
    private val renderer=BoardRenderer(main)
    fun setContourGroup(group: com.pico.spatial.core.ecs.DrawOrderGroup?) = renderer.setContourGroup(group)
    private var visible=true
    private var preview:ArtBoard?=null
    private var drag:ArtBoard?=null
    private var draggingInk=BitSet()
    private val hands=Bimanual()
    private var last:MeshRaycastHit?=null
    private var snapshot=""
    private val current get()=find(active.value)
    private val eye get()=Studio.latestEyeOrigin
    private val front get()=Studio.latestEyeForward

    fun encoded()=snapshot
    fun find(id:Int)=items.value.firstOrNull { it.id==id }
    fun restore(text:String) {
        cancel()
        if(text==snapshot) return
        val boards=ArtBoard.decode(text)
        snapshot=text
        items.value=boards
        if (current==null) active.value=boards.firstOrNull()?.id ?: 1
        sync()
    }

    fun opacity(alpha:Float) { renderer.paneOpacity(alpha) }
    fun show(value:Boolean) {
        visible=value
        if(!visible) { cancel();renderer.hide() } else sync()
    }
    fun destroy(){cancel();renderer.destroy();snapshot="";items.value=emptyList()}
    private fun sync() {
        if(!visible || items.value.isEmpty()) { renderer.hide();return }
        val app=context() ?: return
        try { renderer.update(Studio.renderer.rootEntity,app,items.value) }
        catch(e:Exception) { android.util.Log.w("Board","Attach failed",e);note("画板暂时无法显示") }
    }

    private fun commit(label:String,updated:List<ArtBoard>):Boolean {
        if(items.value==updated) return false
        Studio.editor.clearSelection()
        items.value=updated
        snapshot=ArtBoard.encode(updated)
        // The coordinator snapshots the new boards, or restores the entire previous
        // commit on failure. Never mount a board just to roll it back immediately.
        if(!change(label)) return false
        sync()
        return true
    }
    private fun nextId()=(1..3).firstOrNull { find(it)==null }
    fun add(ratio:Float=1.5f,token:String="",reference:Boolean=false):Boolean {
        val id=nextId() ?: run { note("已有三块画板");return false }
        if(Studio.timelineState.value.editNeedsFreeBranch) {
            note("分支已满，请先重做到最后一步")
            return false
        }
        val offset=when(id) { 2-> -.88f; 3->.88f; else ->0f }
        val b=ArtBoard.face(id,eye,front,ratio,offset).copy(ground=if(token.isBlank()) Ground.PAPER else Ground.PHOTO,
            image=token,reference=reference)
        if(!commit(if(reference) "悬挂参考图" else "新建画板",items.value+b)) return false
        active.value=id
        if(items.value.size>1) note("在位置与方向里可将画板并排摆放")
        return true
    }

    fun ground(value:Ground) {
        val before=current ?: return
        if(value==Ground.PHOTO && before.image.isEmpty()) return
        if(value==Ground.TINT && Studio.selectedColor.value.isEraser) { note("请先选一个颜色"); return }
        val tint=if(value==Ground.TINT) Studio.selectedColor.value.argb or (255 shl 24) else before.tint
        replace(before.copy(ground=value,reference=false,tint=tint,pane=false),"画板底色")
    }
    fun flipReference() {
        val b=current ?: return
        if(b.image.isNotBlank()) replace(b.copy(reference=!b.reference,ground=Ground.PHOTO),"参考图模式")
    }
    fun imported(image:Pair<String,Float>,asBackground:Int?) {
        val board=asBackground?.let(::find)
        if(board==null) add(image.second,image.first,true)
        else {
            active.value=board.id
            replace(board.copy(image=image.first,ground=Ground.PHOTO,reference=false,pane=false),"画板背景")
        }
    }

    fun adjust(scale:Float=1f,right:Float=0f,up:Float=0f,depth:Float=0f,turn:Float=0f,tilt:Float=0f,roll:Float=0f,
               reset:Boolean=false) {
        val b=current ?: return
        val facing=ArtBoard.face(b.id,eye,front,b.ratio)
        val center=if(reset) facing.center else b.center+b.right*right+b.up*up-b.normal*depth
        if((center-eye).length() !in .32f..5f && !reset) { note("画板已到距离边界，可移回面前");return }
        val axis=InkPaths.transform(b.normal,Vec3f.ZERO,Vec3f.ZERO,Vec3f.UP,turn,1f)
        val normal=InkPaths.transform(axis,Vec3f.ZERO,Vec3f.ZERO,b.right,tilt,1f).normalized()
        if(abs(normal.y)>.982f && !reset) return
        replace(b.copy(center=center,normal=if(reset) facing.normal else normal,
            width=if(reset) facing.width else (b.width*scale).coerceIn(.2f,min(3.6f,3.6f*b.ratio)),
            roll=if(reset) 0f else b.roll+roll),"调整画板")
    }

    private fun replace(next:ArtBoard,label:String) {
        val prev=find(next.id) ?: return
        if(prev==next) return
        val chosen=ink.onBoard(next.id)
        if(prev.frame!=next.frame && !chosen.isEmpty && ink.placeSelection(chosen,prev.placeLike(next),false,0)<=0) return
        commit(label,items.value.map { if(it.id==next.id) next else it })
    }
    fun lineup() {
        val old=items.value
        if(old.size<2 || task.value!=null) return
        val layout=ArtBoard.lineup(old,eye,front)
        if(layout==old) return
        // Independent board IDs have disjoint triangle sets. No projection or extra capacity
        // is needed for a rigid move of a whole canvas, including its hidden layers.
        for(i in old.indices) {
            val bits=ink.onBoard(old[i].id)
            if(!bits.isEmpty) ink.placeSelection(bits,old[i].placeLike(layout[i]),false,0)
        }
        if(commit("并排摆放画板",layout)) note("画板已排到面前，可撤销")
    }

    fun remove() {
        val b=current ?: return
        val selected=ink.onBoard(b.id)
        if(ink.touchesLocked(selected,Studio.tools.value.locked)) { note("先解锁这块画板上的笔迹");return }
        for(i in 0..2) ink.editLayer(i,delete=true,pinned=selected.clone() as BitSet)
        val remaining=items.value-b
        if(commit("移除画板",remaining)) active.value=remaining.firstOrNull()?.id ?: 1
    }
    fun export() {
        if(busy.value) return
        val app=context() ?: return
        val board=current ?: return
        Studio.checkpoint()
        val captured=ink.captureHistory()
        busy.value=true
        worker.launch {
            val output=runCatching { BoardImages.export(app,board,captured.asSnapshot()) }
            main.launch {
                busy.value=false
                note(output.fold({ "画板已导出到 $it" },{ "画板导出失败，请检查可用空间" }))
            }
        }
    }

    private var firstCorner:MeshRaycastHit?=null
    val paneStep=MutableStateFlow(0)
    private var touched=false
    fun beginPane() {
        if (nextId()==null) { note("已用满三块画板，补窗需要一块空位"); return }
        if (Studio.timelineState.value.editNeedsFreeBranch) { note("分支已满，请先重做到最后一步"); return }
        Studio.checkpoint()
        Studio.closeContext()
        Studio.setSpatialPalette3DVisible(false)
        Studio.chooseTool(CanvasTool.BRUSH)
        cancel()
        task.value=BoardTask.PANE
        Studio.closeToolboxWindow()
    }
    fun restartPane() {
        firstCorner=null
        preview=null
        touched=false
        last=null
        paneStep.value=0
    }
    private fun markCorner() {
        if(!touched || paneStep.value==2) return
        touched=false
        val hit=last
        if (hit==null || !WindowFrame.anchor(hit)) { note("请对准窗框的竖直实面，避开门洞"); return }
        val first=firstCorner
        if (first==null) {
            firstCorner=hit
            paneStep.value=1
            return
        }
        val id=nextId() ?: run { cancel();return }
        val board=WindowFrame.fit(id, first,hit,eye)
        if(board==null) { note("请选择同一窗框的对角，过宽时请分段"); return }
        if (WindowFrame.crossesOpening(board) { o,d -> Studio.paintEngine.raycast(o,d,.31f,.001f) }) {
            note("选区含门洞，请重新选择")
            restartPane()
            return
        }
        preview=board
        paneStep.value=2
    }
    fun confirmPane() {
        val board=preview ?: return
        if(task.value!=BoardTask.PANE || paneStep.value!=2 || board.id!=nextId()) return
        cancel()
        if(commit("补窗面",items.value+board)) {
            active.value=board.id
            note("已添加窗面 · 可在画板中调整或移除")
        }
    }
    private fun paneGuide(hit:MeshRaycastHit?):InkMesh? {
        val first=firstCorner ?: return null
        val frame=preview ?: hit?.let { WindowFrame.fit(nextId() ?: return null,first,it,eye) }
        val normal=frame?.normal ?: SurfacePaintBuffer.orientNormalTowardView(first.position,first.normal,eye)
        val right=Vec3f.UP.cross(normal).normalized()*.023f
        val up=normal.cross(right)
        val c=first.position+normal*.042f
        val points=frame?.frame?.corners()?.map { it+normal*.024f } ?:
            listOf(c+right+up,c-right+up,c-right-up,c+right-up)
        return InkMesh().apply { outline(points,normal,.006f,PaintColor(.08f,.89f,.76f)) }
    }

    fun begin(which:BoardTask) {
        if (which==BoardTask.PANE) { beginPane();return }
        val board=current ?: return
        if(which==BoardTask.STAMP && (board.reference || ink.onBoard(board.id).isEmpty)) {
            note("请在画板上画出笔迹后再贴墙");return
        }
        Studio.checkpoint()
        Studio.closeContext()
        Studio.setSpatialPalette3DVisible(false)
        Studio.chooseTool(CanvasTool.BRUSH)
        cancel()
        task.value=which
        Studio.closeToolboxWindow()
        note(if(which==BoardTask.MOVE) "按住扳机拖动画板 · 副手握持可缩放旋转" else "指向目标墙面，松开后复制图案")
    }

    fun cancel(){
        restartPane()
        drag=null;preview=null;last=null;task.value=null;hands.clear();draggingInk.clear()
    }
    fun secondHand(grip:Boolean,primary:Vec3f?,other:Vec3f?):Boolean {
        val b=drag ?: return false
        hands.update(if(grip) other else null,primary,b.normal)
        return grip
    }

    fun capture(o:Vec3f,d:Vec3f,wall:MeshRaycastHit?):Boolean {
        val which=task.value ?: return false
        if(which==BoardTask.PANE) {
            if (paneStep.value!=2) {
                touched=true
                last=wall
            }
            return true
        }
        val b=current ?: run { cancel();return true }
        if(drag==null) {
            drag=b
            draggingInk=ink.onBoard(b.id)
        }
        val size=(b.width*hands.scale).coerceIn(.2f,min(3.6f,3.6f*b.ratio))
        if(which==BoardTask.STAMP) {
            last=wall
            preview=wall?.let {
                val n=SurfacePaintBuffer.orientNormalTowardView(it.position,it.normal,o)
                b.copy(center=it.position,normal=n,width=size,roll=b.roll+hands.angle)
            }
        } else {
            val desired=(b.center-eye).length().coerceIn(.46f,2.6f)
            val p=o+d*min(desired,(wall?.distance ?: 12f)-.06f).coerceAtLeast(.35f)
            preview=b.copy(center=p,normal=(eye-p).let { if(it.lengthSquared()<.01f) b.normal else it.normalized() },
                width=size,roll=b.roll+hands.angle)
        }
        return true
    }
    fun guide(hit:MeshRaycastHit?=null):InkMesh? {
        if (task.value==BoardTask.PANE) return paneGuide(hit)
        val b=drag ?: return null
        val target=preview ?: return null
        val mesh=InkMesh()
        mesh.outline(target.frame.corners().map { it+target.normal*.026f },target.normal,.003f,PaintColor(.23f,1f,.84f))
        ink.ghost(draggingInk,b.placeLike(target),mesh)
        return mesh
    }

    fun finish():Boolean {
        if (task.value==BoardTask.PANE) { markCorner();return true }
        val b=drag ?: return false
        val to=preview
        val target=last
        val command=task.value
        val selected=draggingInk.clone() as BitSet
        cancel()
        if(to==null) { note("没有找到可用表面");return true }
        if(command==BoardTask.MOVE) replace(to,"移动画板")
        else if(target!=null) {
            if(ink.touchesLocked(selected,Studio.tools.value.locked or Studio.tools.value.visible.inv())) {
                note("画板有隐藏或锁定的笔迹，请先显示并解锁");return true
            }
            val group=Studio.paintEngine.getChunk(target.chunkId)?.data?.sourceGroupId
            val contact=Contact(target.position,to.normal,target.semanticCategory,group)
            val moved=InkPlacement(b.frame,to.frame.copy(board=0),to.width/b.width,contact)
            val count=ink.placeSelection(selected,moved,true,ink.maxStrokeId()+1) { p ->
                val hit=Studio.paintEngine.raycast(p+to.normal*.055f,to.normal * -1f,.11f,.001f)
                if(hit==null || abs(hit.normal.dot(to.normal))<.85f ||
                    group!=Studio.paintEngine.getChunk(hit.chunkId)?.data?.sourceGroupId) null
                else contact.copy(pos=hit.position,category=hit.semanticCategory)
            }
            if(count<=0) note("图案放不下或超出容量，未修改原作")
            else if(change("画板贴墙")) note("笔迹已复制到墙面，原画板保留")
        }
        return true
    }
}
