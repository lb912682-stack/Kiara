package com.kiara.assistant

/** Service aur Activity ke beech ka chhota sa bridge (same process). */
object Core {
    const val DEFAULT_WAKE = "kiara,कियारा,किआरा,क्यारा,kyara"
    val log = ArrayList<Pair<String, Boolean>>()
    var statusText = "बंद है"
    @Volatile var listener: ((String, Boolean) -> Unit)? = null
    @Volatile var status: ((String) -> Unit)? = null

    fun add(t: String, mine: Boolean) {
        synchronized(log) { log.add(t to mine); while (log.size > 60) log.removeAt(0) }
        listener?.invoke(t, mine)
    }
    fun setStatus(s: String) { statusText = s; status?.invoke(s) }
}
