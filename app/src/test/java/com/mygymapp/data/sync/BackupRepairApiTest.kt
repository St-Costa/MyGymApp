package com.mygymapp.data.sync

import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupRepairApiTest {
    private class TestServer(private val response: String) : AutoCloseable {
        private val socket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        @Volatile var request = ""
        private val worker = thread {
            socket.accept().use { client ->
                val input = client.getInputStream().buffered()
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) {
                    val byte = input.read()
                    if (byte < 0) break
                    head.append(byte.toChar())
                }
                val length = Regex("(?im)^content-length:\\s*(\\d+)")
                    .find(head)?.groupValues?.get(1)?.toInt() ?: 0
                val body = ByteArray(length)
                var offset = 0
                while (offset < length) {
                    val read = input.read(body, offset, length - offset)
                    if (read < 0) break
                    offset += read
                }
                request = head.toString() + body.toString(Charsets.UTF_8)
                val payload = response.toByteArray()
                client.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(payload)
                    flush()
                }
            }
        }
        override fun close() { socket.close(); worker.join(5_000) }
    }

    @Test fun `conditional session request carries observed baseline and requires it to exist`() {
        TestServer("""{"sessionId":"abc12345","status":"updated"}""").use { server ->
            val file = Files.createTempFile("session", ".md").toFile()
            val record = BackupLocalRecord(BackupRecordType.SESSION, "2026/12/workout_abc12345.md", "abc12345", file)
            val base = "sha256:" + "a".repeat(64)
            val result = BackupRepairApi().post("http://127.0.0.1:${server.port}", "test", record, "contents".toByteArray(), base)
            assertTrue(result is SyncResult.Success)
            assertTrue(server.request.contains("POST /v1/sync-safe/sessions "))
            assertTrue(server.request.contains(base))
            assertTrue(server.request.contains("\"mustExist\":true"))
            assertTrue(server.request.contains("contents"))
        }
    }

    @Test fun `repair rejects a successful response for another file`() {
        TestServer("""{"relPath":"exercises/other.md","status":"stored"}""").use { server ->
            val file = Files.createTempFile("exercise", ".md").toFile()
            val record = BackupLocalRecord(BackupRecordType.EXERCISE, "exercises/a.md", "a", file)
            val result = BackupRepairApi().post("http://127.0.0.1:${server.port}", "test", record, "contents".toByteArray())
            assertTrue(result is SyncResult.Failure)
            assertTrue(server.request.contains("POST /v1/repair/repo "))
        }
    }
}
