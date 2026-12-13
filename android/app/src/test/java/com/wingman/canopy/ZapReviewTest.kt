package com.wingman.canopy

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ZapReviewTest {
    private val key = "beeb48407a6f087ea8f76dc384a5d88c67ced9bd9fb0cdba90930210df3d92e7"
    private var prompts = 0

    private fun attempt(
        approve: Boolean, description: String = "", host: String = "minibits.cash",
        provider: String = key, sats: Long = 21, path: String = "pete", signed: Boolean = true,
        issued: Long = now(),
    ) = runBlocking {
        val address = "pete@$host"
        val info = fixtureInfo().put("callback", "https://$host/.well-known/lnurlp/$path")
            .put("metadata", fixtureMetadata.replace("pete@pay.example", address)).put("nostrPubkey", provider)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val data = if (request.url.queryParameter("amount") == null) info else
                JSONObject().put("pr", fixtureInvoice(description, 1, issued, plain = true))
            fixtureResponse(request, data.toString())
        }.build()
        LightningAddressClient(client).resolve(address, sats, review = { target, amount ->
            prompts++
            assertEquals(address, target)
            assertEquals(21L, amount)
            approve
        }, zap = if (signed) ({ _: String -> Event("id", "pub", now(), 9734, emptyList(), "") }) else null)
    }

    @Test fun eachInvoiceRequiresItsOwnDecision() {
        assertThrows(WalletDenied::class.java) { attempt(false) }
        assertEquals(21L, attempt(true).sats)
        assertThrows(WalletDenied::class.java) { attempt(false) }
        assertEquals(3, prompts)
    }

    @Test fun unexpectedOrExpiredInvoicesNeverReachConfirmation() {
        assertThrows(WalletDenied::class.java) { attempt(true, description = "other") }
        assertThrows(WalletDenied::class.java) { attempt(true, provider = "aa".repeat(32)) }
        assertThrows(WalletDenied::class.java) { attempt(true, host = "other.example") }
        assertThrows(WalletDenied::class.java) { attempt(true, path = "bob") }
        assertThrows(WalletDenied::class.java) { attempt(true, sats = 22) }
        assertThrows(WalletDenied::class.java) { attempt(true, signed = false) }
        assertThrows(WalletDenied::class.java) { attempt(true, issued = now() - 4000) }
        assertEquals(0, prompts)
    }

    @Test fun primalBindsTheUsernameOnly() {
        val endpoint = addressEndpoint("pete@primal.net")
        val callback = endpoint.newBuilder().encodedPath("/lnurlp/pete/callback").build()
        fun allowed(name: String) = reviewableZap(
            endpoint, callback, "f81611363554b64306467234d7396ec88455707633f54738f6c4683535098cd3",
            false, "sats for pete@primal.net",
            LightningInvoice.parse(fixtureInvoice("""[["text/plain","sats for $name"]]""", 1)),
        )
        assertTrue(allowed("pete"))
        assertFalse(allowed("bob"))
    }
}
