package com.mygymapp.data.polar

import com.google.protobuf.InvalidProtocolBufferException
import com.google.gson.Gson
import com.polar.androidcommunications.api.ble.model.proto.CommunicationsPftpRequest.PbPFtpOperation
import com.polar.sdk.api.model.PolarDeviceInfo
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Use the SDK's real generated code: compiling the app alone cannot catch linkage failures. */
class PolarDependencyCompatibilityTest {
    private fun request() = PbPFtpOperation.newBuilder()
        .setCommand(PbPFtpOperation.Command.GET)
        .setPath("/U/0")
        .build()

    @Test
    fun `Polar PFTP generated messages preserve wire format with patched protobuf`() {
        val operation = request()
        val wire = byteArrayOf(8, 0, 18, 4, 47, 85, 47, 48)
        assertArrayEquals(wire, operation.toByteArray())
        val restored = PbPFtpOperation.parseFrom(wire)
        assertEquals(PbPFtpOperation.Command.GET, restored.command)
        assertEquals("/U/0", restored.path)
    }

    @Test
    fun `deeply nested unknown protobuf groups fail without exhausting the stack`() {
        // Field 15, wire type 3/4: valid group delimiters, excessive nesting.
        val nested = ByteArray(20_000) { if (it < 10_000) 0x7b else 0x7c }
        assertThrows(InvalidProtocolBufferException::class.java) {
            PbPFtpOperation.parseFrom(request().toByteArray() + nested)
        }
    }

    @Test
    fun `patched Gson can round trip a compiled Polar SDK model`() {
        val device = PolarDeviceInfo(
            "AB1234", "00:11:22:33:44:55", -70, "Polar H10",
            true, true, true, false,
        )
        val gson = Gson()
        assertEquals(device, gson.fromJson(gson.toJson(device), PolarDeviceInfo::class.java))
    }
}
