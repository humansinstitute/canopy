package com.wingman.canopy

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class WalletReadTest {
    @Test fun validateAddressWithoutLookingItUp() {
        assertEquals("pete@pay.example", receivingAddress(JSONObject().put("lud16", "pete@pay.example")))
        assertNull(receivingAddress(JSONObject()))
        assertNull(receivingAddress(JSONObject().put("lud16", JSONObject.NULL)))
        for (bad in listOf("lightning:a@pay.example", "https://pay.example", "a@localhost", "a@pay.example?amount=7")) {
            assertTrue(runCatching { receivingAddress(JSONObject().put("lud16", bad)) }.isFailure)
        }
    }

    @Test fun historyFormatsMsatAndDoesNotCountUnpaidInvoicesAsSettled() {
        val records = JSONObject("""{"transactions":[
            {"type":"incoming","amount":21000,"created_at":10,"state":"pending","expires_at":15},
            {"type":"outgoing","amount":32001,"created_at":20,"settled_at":22,"fees_paid":11},
            {"type":"outgoing","amount":17000,"created_at":25,"state":"failed"},
            {"type":"incoming","amount":4000,"created_at":23}
        ]}""")
        val history = walletHistory(records, 30)
        assertEquals(listOf("Failed", "Pending", "Settled", "Expired"), history.map { it.status })
        assertTrue(history.last().incoming)
        assertFalse(history[2].incoming)
        assertEquals("32.001", satText(history[2].amountMsat))
        assertEquals("0.011", satText(history[2].feesMsat!!))
        assertEquals("21", satText(history.last().amountMsat))
    }

    @Test fun rejectMisleadingAmounts() {
        for (amount in listOf("-1", "1.5", "\"21000\"")) {
            val result = JSONObject("""{"transactions":[{"type":"incoming","amount":$amount,"created_at":10}]}""")
            assertTrue(runCatching { walletHistory(result, 30) }.isFailure)
        }
    }
}
