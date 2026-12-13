package com.wingman.canopy

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class InvoiceScannerTest {
    private val at = 1900000000L
    private val invoice = fixtureInvoice("QR review", 3, at)

    @Test fun qrRoundTripForReview() {
        val size = 512
        val qr = QRCodeWriter().encode("LIGHTNING:" + invoice.uppercase(), BarcodeFormat.QR_CODE, size, size)
        val pixels = IntArray(size * size) { if (qr[it % size, it / size]) 0 else 0xffffff }
        val bitmap = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(size, size, pixels)))
        assertEquals(invoice, scannedInvoice(QRCodeReader().decode(bitmap).text, at))
    }

    @Test fun rejectExpiredDamagedOrUnrelatedContent() {
        assertNull(scannedInvoice(invoice, at + 3600))
        for (input in listOf("", "https://example.com", "nostr+walletconnect://example", "alice@example.com", invoice + "q")) {
            assertNull(scannedInvoice(input, at))
        }
    }
}
