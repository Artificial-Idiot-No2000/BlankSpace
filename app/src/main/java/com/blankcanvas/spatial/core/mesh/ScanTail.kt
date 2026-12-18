package com.blankcanvas.spatial.core.mesh

/** Called inside ScanSessionGate. One entry per active anchor, including callbacks still
 * waiting on the worker. A superseded conversion can never acknowledge a newer observation. */
internal class ScanTail<K:Any, Raw:Any, Converted:Any> {
    internal class Slot<R:Any,C:Any>(var pending:R?, var ready:C?=null)
    private var current=linkedMapOf<K,Slot<Raw,Converted>>()
    fun observe(id:K, raw:Raw) {
        current.getOrPut(id) { Slot(null) }.pending=raw
    }
    fun forget(id:K) { current.remove(id) }
    fun complete(id:K, raw:Raw, converted:Converted?) {
        val slot=current[id] ?: return
        if (slot.pending !== raw) return
        if (converted==null) forget(id)
        else {
            slot.ready=converted
            slot.pending=null
        }
    }
    fun take():Map<K,Slot<Raw,Converted>> = current.also { current=linkedMapOf() }
}
