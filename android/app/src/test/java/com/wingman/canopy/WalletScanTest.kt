package com.wingman.canopy

import org.junit.Assert.*
import org.junit.Test

class WalletScanTest {
    @Test fun recognizeOnlyAddressOrInvoice() {
        val bill = fixtureInvoice("coffee", 1)
        assertEquals(bill, scannedPayment("LIGHTNING:" + bill.uppercase()))
        assertEquals("pete@pay.example", scannedPayment("lightning:pete@pay.example"))
        assertEquals("pete@pay.example", scannedPayment("PETE@PAY.EXAMPLE"))
        for (bad in listOf("nostr+walletconnect://test?secret=abc", "https://a@pay.example",
            "lightning:user@localhost", "not a payment", fixtureInvoice("old", 1, now() - 4000))) {
            assertNull(scannedPayment(bad))
        }
    }
}
