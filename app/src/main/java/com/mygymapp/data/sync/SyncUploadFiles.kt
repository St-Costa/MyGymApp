package com.mygymapp.data.sync

import java.io.Closeable
import java.io.File
import java.nio.file.Files

/** Immutable request files: the hash and HTTP body must come from the same bytes. */
internal class SyncUploadFiles(cacheDir: File) : Closeable {
    private val dir = Files.createTempDirectory(cacheDir.toPath(), "sync-upload-").toFile()
    private var next = 0

    fun snapshot(source: File): File {
        val parent = File(dir, (++next).toString()).apply { mkdirs() }
        return File(parent, source.name).apply { writeBytes(source.readBytes()) }
    }

    override fun close() { dir.deleteRecursively() }
}
