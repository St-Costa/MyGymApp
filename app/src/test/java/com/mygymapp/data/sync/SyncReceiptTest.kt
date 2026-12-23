package com.mygymapp.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncReceiptTest {
    @Test fun `accept only a matching id and recognized success`() {
        assertEquals("stored", parseSyncReceipt("""{"sessionId":"a","status":"stored"}""", "sessionId", "a"))
        assertNull(parseSyncReceipt("""{"sessionId":"b","status":"stored"}""", "sessionId", "a"))
        assertNull(parseSyncReceipt("""{"sessionId":"a","status":"error"}""", "sessionId", "a"))
        assertNull(parseSyncReceipt("""{"sessionId":"a"}""", "sessionId", "a"))
        assertNull(parseSyncReceipt("""{"sessionId":"a","status":"stored","status":"error"}""", "sessionId", "a"))
        assertNull(parseSyncReceipt("not json", "sessionId", "a"))
    }
}
