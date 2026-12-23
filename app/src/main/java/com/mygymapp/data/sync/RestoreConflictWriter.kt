package com.mygymapp.data.sync

import com.mygymapp.data.util.AtomicFiles
import java.io.File
import java.security.MessageDigest

internal data class RestoreWrite(
    val hash: String,
    val unchanged: Boolean,
    val overwroteLocal: Boolean,
    val wrote: Boolean,
)

/** Preserve the old local bytes first; never replace them if the stash cannot be written. */
internal fun writeRestoredFileSafely(
    target: File,
    stash: File,
    bytes: ByteArray,
    write: (File, ByteArray) -> Unit = AtomicFiles::writeBytesAtomically,
): RestoreWrite {
    val hash = "sha256:" + MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    fun failed() = RestoreWrite(hash, unchanged = false, overwroteLocal = false, wrote = false)
    val local = if (target.exists()) try { target.readBytes() } catch (_: Exception) { return failed() } else null
    if (local != null && local.contentEquals(bytes)) return RestoreWrite(hash, true, false, true)
    if (local != null) {
        try {
            stash.parentFile?.mkdirs()
            write(stash, local)
        } catch (_: Exception) { return failed() }
    }
    val unchanged = try {
        if (local == null) !target.exists() else target.isFile && target.readBytes().contentEquals(local)
    } catch (_: Exception) { false }
    if (!unchanged) return failed()
    return try {
        target.parentFile?.mkdirs()
        write(target, bytes)
        RestoreWrite(hash, false, local != null, true)
    } catch (_: Exception) { failed() }
}
