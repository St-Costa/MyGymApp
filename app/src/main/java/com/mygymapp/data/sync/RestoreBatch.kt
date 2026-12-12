package com.mygymapp.data.sync

import java.security.MessageDigest

internal data class RestoreBatch(
    val files: List<Pair<String, ByteArray>>,
    val failed: Int,
)

internal data class RestoreCounts(
    val exercises: Int = 0,
    val routines: Int = 0,
    val other: Int = 0,
    val overwritten: Int = 0,
    val failed: Int = 0,
) {
    operator fun plus(otherCounts: RestoreCounts) = RestoreCounts(
        exercises + otherCounts.exercises, routines + otherCounts.routines,
        other + otherCounts.other, overwritten + otherCounts.overwritten, failed + otherCounts.failed,
    )
}

/** Apply and release one bounded batch at a time; split only on a resource-limit failure. */
internal suspend fun restoreInBatches(
    wanted: List<ManifestEntry>,
    fetch: suspend (List<String>) -> RestoreResult,
    apply: suspend (List<Pair<String, ByteArray>>, Int) -> RestoreCounts,
): RestoreCounts {
    suspend fun pull(chunk: List<ManifestEntry>): RestoreCounts {
        val result = fetch(chunk.map { it.relPath })
        if (result is RestoreResult.Failure && result.splitToFit && chunk.size > 1) {
            val middle = chunk.size / 2
            return pull(chunk.take(middle)) + pull(chunk.drop(middle))
        }
        val batch = validateRestoreBatch(chunk, result)
        return apply(batch.files, batch.failed)
    }
    var counts = RestoreCounts()
    for (chunk in wanted.chunked(500)) counts += pull(chunk)
    return counts
}

/** Count every requested file, including absent, truncated and failed batch responses. */
internal fun validateRestoreBatch(wanted: List<ManifestEntry>, result: RestoreResult): RestoreBatch {
    val received = (result as? RestoreResult.Files)?.files.orEmpty().groupBy { it.relPath }
    val files = wanted.mapNotNull { entry ->
        val bytes = received[entry.relPath]?.singleOrNull()?.bytes ?: return@mapNotNull null
        val hash = "sha256:" + MessageDigest.getInstance("SHA-256")
            .digest(bytes).joinToString("") { "%02x".format(it) }
        if (hash == entry.contentHash) entry.relPath to bytes else null
    }
    return RestoreBatch(files, wanted.size - files.size)
}
