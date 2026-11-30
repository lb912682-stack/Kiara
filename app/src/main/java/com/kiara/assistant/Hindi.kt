package com.kiara.assistant

/** Hindi (Devanagari) aur English naam ko ek "skeleton" mein badalna, taaki "मम्मी" aur "Mummy" mil jayein. */
object Hindi {
    private val cons = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh",
        'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d",
        'ध' to "dh", 'न' to "n", 'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r",
        'ल' to "l", 'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h"
    )

    fun skeleton(s: String): String {
        val sb = StringBuilder()
        for (ch in s.lowercase()) {
            val m = cons[ch]
            when {
                m != null -> sb.append(m)
                ch == 'ं' || ch == 'ँ' -> sb.append('n')
                ch in 'a'..'z' -> sb.append(ch)
            }
        }
        var t = sb.toString().replace("ph", "f").replace('w', 'v').replace('z', 'j').replace('q', 'k').replace('c', 'k').replace("x", "ks")
        t = t.filter { it !in "aeiouyh" }
        val out = StringBuilder()
        for (c in t) if (out.isEmpty() || out.last() != c) out.append(c)
        return out.toString()
    }
}
