package com.blankcanvas.spatial.core.paint

import org.json.JSONArray
import org.json.JSONObject

/** Optional tail on a v4 work. Old works have no tail. Private paths and device poses never enter it. */
data class WorkSetup(
    val locked: Int = 0,
    val active: Int = 0,
    val names: List<String> = defaults,
    val brush: String = "",
    val boards: String = "",
    // Session-local only. Allows an undo within one work to preserve the current working plane.
    val session: Long = 0,
    val family:String="",
) {
    fun encoded(): String = JSONObject().apply {
        put("v",1)
        put("lock",locked and 7)
        put("active",active.coerceIn(0,2))
        put("names",JSONArray(names))
        put("brush",brush)
        put("boards",boards)
        put("family",family)
    }.toString()

    companion object {
        val defaults = listOf("图层 1","图层 2","图层 3")
        fun decode(value: String): WorkSetup {
            if (value.isEmpty()) return WorkSetup()
            val json = JSONObject(value)
            require(json.optInt("v") == 1)
            val names = json.optJSONArray("names")
            return WorkSetup(json.optInt("lock") and 7,json.optInt("active").coerceIn(0,2),
                List(3) { i -> names?.optString(i)?.trim()?.take(12)?.takeIf { it.isNotBlank() } ?: defaults[i] },
                json.optString("brush","").take(512),json.optString("boards","").also { ArtBoard.decode(it) },
                family=json.optString("family","").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,96}")) }.orEmpty())
        }
    }
}
