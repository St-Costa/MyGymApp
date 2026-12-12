package com.mygymapp.data.sync

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Limits apply to decompressed bytes, before allocating a member or retaining a batch. */
internal data class RestoreReadLimits(
    val maxMemberBytes: Int = 16 * 1024 * 1024,
    val maxTotalBytes: Long = 32L * 1024 * 1024,
    val maxMetadataBytes: Int = 64 * 1024,
    val maxEntries: Int = 20_000,
) {
    init {
        require(maxMemberBytes >= 0 && maxTotalBytes >= 0 && maxMetadataBytes >= 0 && maxEntries >= 0)
    }
}

internal class RestoreLimitException(message: String) : IOException(message)

/** Read an HTTP part without first materializing an arbitrarily large byte array. */
internal fun readRestoreBytes(input: InputStream, limit: Int): ByteArray {
    require(limit >= 0)
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val remaining = limit - out.size()
        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining.toLong() + 1).toInt())
        if (read < 0) break
        if (read == 0) {
            val byte = input.read()
            if (byte < 0) break
            if (remaining == 0) throw RestoreLimitException("Restore response exceeds $limit bytes")
            out.write(byte)
        } else {
            if (read > remaining) throw RestoreLimitException("Restore response exceeds $limit bytes")
            out.write(buffer, 0, read)
        }
    }
    return out.toByteArray()
}
