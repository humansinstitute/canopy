package com.wingman.canopy

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ZapDiagnosticsTest {
    @Test fun missingAndIncorrectHashesStayBlockedAndDistinct() {
        for (plain in listOf(true, false)) {
            val trace = ZapTrace()
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val data = if (request.url.encodedPath == "/callback")
                    JSONObject().put("pr", fixtureInvoice("", 1, plain = plain))
                else fixtureInfo()
                fixtureResponse(request, data.toString())
            }.build()
            assertThrows(WalletDenied::class.java) {
                runBlocking {
                    LightningAddressClient(client).resolve("pete@pay.example", 21, trace) {
                        Event("id", "pubkey", now(), 9734, emptyList(), "private comment")
                    }
                }
            }
            assertEquals(if (plain) ZapStep.MISSING_REQUEST_HASH else ZapStep.REQUEST_HASH_MISMATCH, trace.step)
            val line = trace.append("")
            assertFalse(line.contains("private") || line.contains("pete") || line.contains("lnbc"))
        }
    }

    @Test fun retainsLatestFifty() {
        var log = ZapTrace().append("")
        repeat(50) { log = ZapTrace().apply { step = ZapStep.SIGNING }.append(log) }
        assertEquals(50, log.lines().size)
        assertFalse(log.contains("PROFILE"))
    }
}
