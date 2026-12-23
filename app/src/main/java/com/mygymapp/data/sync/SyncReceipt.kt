package com.mygymapp.data.sync

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.StringReader

/** A 2xx without the matching ID and an unambiguous recognized status is not a receipt. */
internal fun parseSyncReceipt(body: String, idKey: String, expectedId: String): String? {
    return try {
        val reader = JsonReader(StringReader(body))
        val names = mutableSetOf<String>()
        var id: String? = null
        var status: String? = null
        reader.beginObject()
        while (reader.hasNext()) {
            val name = reader.nextName()
            if (!names.add(name)) return null
            when (name) {
                idKey -> {
                    if (reader.peek() != JsonToken.STRING) return null
                    id = reader.nextString()
                }
                "status" -> {
                    if (reader.peek() != JsonToken.STRING) return null
                    status = reader.nextString()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        if (reader.peek() != JsonToken.END_DOCUMENT || id != expectedId) return null
        status?.takeIf { it in setOf("stored", "updated", "duplicate") }
    } catch (_: Exception) {
        null
    }
}
