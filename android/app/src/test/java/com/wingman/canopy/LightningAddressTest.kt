package com.wingman.canopy

import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LightningAddressTest {
    @Test
    fun onlyPublicHttpsOrigins() {
        assertEquals("https://pay.example/.well-known/lnurlp/pete", addressEndpoint("Lightning:pete@PAY.EXAMPLE").toString())
        for (raw in listOf("pete@127.0.0.1", "pete@localhost", "a@foo.local", "a@pay.example/path", "a@@pay.example", "a@host.example:443", "a@host.example#fragment", "a@host.home.arpa")) {
            assertThrows(IllegalArgumentException::class.java) { addressEndpoint(raw) }
        }
        for (ip in listOf("127.0.0.1", "100.64.0.8", "10.0.0.8", "169.254.169.254", "192.168.1.1", "::1", "fc00::1", "::ffff:10.0.0.8", "2002:7f00:1::")) {
            assertFalse(ip, isPublicAddress(InetAddress.getByName(ip)))
        }
        assertTrue(isPublicAddress(InetAddress.getByName("1.1.1.1")))
    }

    private fun lookup(info: JSONObject = fixtureInfo(), bill: String = fixtureInvoice(fixtureMetadata, 1), sats: Long = 21, name: String = "pete") = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = when (request.url.encodedPath) {
                "/.well-known/lnurlp/$name" -> info
                "/callback" -> {
                    assertEquals((sats * 1000).toString(), request.url.queryParameter("amount"))
                    assertEquals("123", request.url.queryParameter("ref"))
                    assertNull(request.url.queryParameter("nostr"))
                    JSONObject().put("pr", bill)
                }
                else -> error("Unexpected request")
            }
            fixtureResponse(request, data.toString())
        }.build()
        LightningAddressClient(client).resolve("$name@pay.example", sats)
    }

    @Test
    fun validatesOriginMetadataAmountAndExpiry() {
        assertEquals(21L, lookup(name = "pete+tip").sats)
        val review = lookup()
        assertEquals(21L, review.sats)
        review.verifyProof("01".repeat(32))
        assertThrows(WalletDenied::class.java) { lookup(sats = 20) }
        assertThrows(WalletDenied::class.java) { lookup(sats = 200) }
        assertThrows(WalletDenied::class.java) { lookup(bill = fixtureInvoice("tampered", 1)) }
        assertThrows(WalletDenied::class.java) { lookup(bill = fixtureInvoice(fixtureMetadata, 1, now() - 3601)) }
        for (kind in listOf("text/identifier", "text/email")) {
            val mismatch = fixtureMetadata.replace("pete", "wrong").replace("text/identifier", kind)
            assertThrows(WalletDenied::class.java) {
                lookup(fixtureInfo().put("metadata", mismatch), fixtureInvoice(mismatch, 1))
            }
        }
        assertThrows(WalletDenied::class.java) { lookup(fixtureInfo().put("metadata", "x".repeat(66000))) }
        for (url in listOf("http://pay.example/callback", "https://localhost/callback", "https://127.0.0.1/callback", "https://user@pay.example/callback", "https://pay.example/callback?amount=1")) {
            assertThrows(WalletDenied::class.java) { lookup(fixtureInfo().put("callback", url)) }
        }
    }

    @Test
    fun walletOfSatoshiDirectDescription() {
        val text = "Wallet of Satoshi: alice"
        fun checkBill(desc: String = text, host: String = "livingroomofsatoshi.com", meta: String = text, plain: Boolean = true) = runBlocking {
            val info = fixtureInfo()
                .put("metadata", """[["text/plain","$meta"],["text/identifier","alice@walletofsatoshi.com"]]""")
                .put("callback", "https://$host/api/v1/lnurl/payreq/00000000-0000-4000-8000-000000000000")
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val result = if (request.url.host == "walletofsatoshi.com") info
                    else JSONObject().put("pr", fixtureInvoice(desc, 1, plain = plain))
                fixtureResponse(request, result.toString())
            }.build()
            LightningAddressClient(client).resolve("alice@walletofsatoshi.com", 21)
        }
        assertEquals(21L, checkBill().sats)
        assertThrows(WalletDenied::class.java) { checkBill("Wallet of Satoshi: bob") }
        assertThrows(WalletDenied::class.java) { checkBill(host = "pay.example") }
        assertThrows(WalletDenied::class.java) { checkBill(meta = "different") }
        assertThrows(WalletDenied::class.java) { checkBill(plain = false) }
        assertThrows(WalletDenied::class.java) { lookup(bill = fixtureInvoice(text, 1, plain = true)) }
    }
}
