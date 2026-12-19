package com.blankcanvas.spatial.core.mesh

/** Called inside ScanSessionGate. One entry per active anchor, including callbacks still
 * waiting on the worker. A superseded conversion can never acknowledge a newer observation. */
internal class ScanTail<K:Any, Raw:Any, Converted:Any> {
    internal class Slot<R:Any,C:Any>(var pending:R?, var ready:C?=null) {
        var readyAt = -1L
        var ticket:Any? = null
        var throttled = false
    }
    private var current=linkedMapOf<K,Slot<Raw,Converted>>()
    fun observe(id:K, raw:Raw) {
        val slot=current.getOrPut(id) { Slot(null) }
        slot.pending=raw
        slot.throttled=false // Worker has not checked this callback for HUMAN yet.
    }
    fun forget(id:K) { current.remove(id) }
    fun complete(id:K, raw:Raw, converted:Converted?, now:Long = -1L) {
        val slot=current[id] ?: return
        if (slot.pending !== raw) return
        if (converted==null) forget(id)
        else {
            slot.ready=converted
            slot.readyAt=now
            slot.pending=null
            slot.ticket=null
            slot.throttled=false
        }
    }

    // Only a throttled, non-person UPDATE reaches here. Coalesce later updates
    // onto one deadline without postponing it or capturing an old raw anchor.
    fun defer(id:K, raw:Raw):Any? {
        val slot=current[id] ?: return null
        if (slot.pending !== raw) return null
        slot.throttled=true
        if (slot.ticket != null) return null
        return Any().also { slot.ticket=it }
    }

    // Run on the same FIFO consumer as the SDK handlers. A newer callback
    // still waiting behind this timer owns its own conversion or deferral.
    fun due(id:K, ticket:Any):Raw? {
        val slot=current[id] ?: return null
        if (slot.ticket !== ticket) return null
        slot.ticket=null
        if (!slot.throttled) return null
        slot.throttled=false
        return slot.pending
    }

    // An unseen update may contain a person or obstacle. A prior observation
    // can bridge only a checked non-person update in its short throttle window.
    fun preview(now: Long): List<Converted>? {
        if (current.isEmpty() || current.size > 512) return null
        val result = ArrayList<Converted>(current.size)
        for (slot in current.values) {
            if (slot.pending != null && (!slot.throttled || slot.readyAt < 0L ||
                    now - slot.readyAt !in 0L..1250L)) return null
            result.add(slot.ready ?: return null)
        }
        return result
    }

    fun take():Map<K,Slot<Raw,Converted>> = current.also { current=linkedMapOf() }
}
