package com.mygymapp.data.sync

/** Escape the contents of a double-quoted YAML scalar, including server error bodies. */
internal fun escapeLedgerString(value: String): String = buildString {
    value.forEach { c ->
        append(when (c) {
            '\\' -> "\\\\"
            '"' -> "\\\""
            '\n' -> "\\n"
            '\r' -> "\\r"
            '\t' -> "\\t"
            else -> if (c.code < 32) "\\u%04x".format(c.code) else c.toString()
        })
    }
}
