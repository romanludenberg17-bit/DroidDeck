package com.rommyapps.empiredroid

import android.content.Context

object EmpireLicenses {
    private val ORDER = listOf("COMPONENTS.txt", "GPL-3.0.txt", "icons-CC-BY-3.0.txt", "icons-Apache-2.0.txt")

    fun text(context: Context): String {
        val sb = StringBuilder()
        for (name in ORDER) append(context, "empire/licenses/$name", name, sb)
        walk(context, "licenses", sb)
        return sb.toString()
    }

    private fun walk(context: Context, path: String, sb: StringBuilder) {
        val kids = runCatching { context.assets.list(path) }.getOrNull()
        if (!kids.isNullOrEmpty()) {
            for (k in kids) walk(context, "$path/$k", sb)
            return
        }
        append(context, path, path.removePrefix("licenses/"), sb)
    }

    private fun append(context: Context, path: String, title: String, sb: StringBuilder) {
        runCatching { context.assets.open(path).use { it.readBytes().toString(Charsets.UTF_8) } }.onSuccess {
            sb.append("=== ").append(title).append(" ===\n").append(it).append("\n\n")
        }
    }
}
