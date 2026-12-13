package com.wingman.canopy

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ZapCompatibilityTest {
    private val account = "a".repeat(24)
    private val club = "https://pay-spark.cluborange.org/lnurlp/$account/invoice"
    private val redirect = "https://lnaddress.com:42321/.well-known/lnurlp/alice"

    private fun checkZap(domain: String, callback: String, identifier: String, location: String? = null): LightningInvoice {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val url = request.url
            val signed = url.queryParameter("nostr")
            if (signed != null) {
                assertTrue(signed.contains("wss://relay.example"))
                assertEquals("https://example.com/a/b ⚡", JSONObject(signed).getString("content"))
                fixtureResponse(request, JSONObject().put("pr", fixtureInvoice(signed, 1)).toString())
            } else if (location != null && url.port == 443) {
                fixtureResponse(request, "").newBuilder().code(303).header("Location", location).build()
            } else {
                if (location != null) assertEquals(redirect, url.toString())
                val info = fixtureInfo().put("callback", callback)
                    .put("metadata", fixtureMetadata.replace("pete@pay.example", identifier))
                if (location != null) info.put("nostrPubkey", "0279be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798")
                fixtureResponse(request, info.toString())
            }
        }.build()
        return runBlocking {
            LightningAddressClient(client).resolve("alice@$domain", 21) {
                Event("id", "pubkey", now(), 9734, listOf(listOf("relays", "wss://relay.example")), "https://example.com/a/b ⚡")
            }
        }
    }

    @Test fun clubAliasMustMatchExactAccountAndProvider() {
        val alias = "$account@pay-spark.cluborange.org"
        assertEquals(21L, checkZap("cluborange.org", club, alias).sats)
        assertThrows(WalletDenied::class.java) { checkZap("cluborange.org", club, alias.replaceFirst("a", "b")) }
        assertThrows(WalletDenied::class.java) { checkZap("other.example", club, alias) }
        assertThrows(WalletDenied::class.java) { checkZap("cluborange.org", "$club?target=other", alias) }
    }

    @Test fun discoveryRedirectMustPreserveDomainAndRecipient() {
        val callback = "https://lnaddress.com:42321/lnurlp/callback/" + "a".repeat(32)
        fun resolve(location: String) = checkZap("lnaddress.com", callback, "alice@lnaddress.com", location)
        assertEquals(21L, resolve(redirect).sats)
        for (bad in listOf(redirect.replace("alice", "bob"), redirect.replace("https", "http"),
            redirect.replace("lnaddress.com", "other.example"), redirect.replace("42321", "1234"))) {
            assertThrows(WalletDenied::class.java) { resolve(bad) }
        }
    }
}
