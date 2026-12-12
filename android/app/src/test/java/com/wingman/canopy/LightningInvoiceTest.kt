package com.wingman.canopy

import org.junit.Assert.*
import org.junit.Test

class LightningInvoiceTest {
    // Synthetic Bech32 fixtures, 60-second expiry and placeholder signature, never sent.
    private val bill = "lnbc210n1pcnlvcqpp547tpxas0wf34l0d5ffdq5c7rnuf27v8e2znwuhyhr0sc36yugpgsdq2gdskumms0yxqzpuqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqe02amj"
    private val at = 1900000000L

    @Test
    fun fixedAmountAndPaymentProof() {
        val review = LightningInvoice.parse("lightning:" + bill.uppercase(), at)
        assertEquals(21L, review.sats)
        assertEquals("Canopy", review.description)
        assertEquals(at + 60, review.expires)
        assertEquals(bill, review.invoice)
        review.verifyProof("ff".repeat(32))
        assertThrows(IllegalArgumentException::class.java) { review.verifyProof("aa".repeat(32)) }
    }

    @Test
    fun rejectsExpiredMalformedAmountlessAndFractionalSats() {
        assertThrows(IllegalArgumentException::class.java) { LightningInvoice.parse(bill, at + 60) }
        listOf(
            bill + "q", bill.uppercase().take(5) + bill.drop(5), "lightning:lnbc",
            "lnbc1pcnlvcqpp547tpxas0wf34l0d5ffdq5c7rnuf27v8e2znwuhyhr0sc36yugpgsdq2gdskumms0yxqzpuqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqyehvkk",
            "lnbc211n1pcnlvcqpp547tpxas0wf34l0d5ffdq5c7rnuf27v8e2znwuhyhr0sc36yugpgsdq2gdskumms0yxqzpuqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqcnugx9",
            "lntb210n1pcnlvcqpp547tpxas0wf34l0d5ffdq5c7rnuf27v8e2znwuhyhr0sc36yugpgsdq2gdskumms0yxqzpuqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqqq0qzs69",
        ).forEach { raw ->
            assertThrows(IllegalArgumentException::class.java) { LightningInvoice.parse(raw, at) }
        }
    }
}
