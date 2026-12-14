package com.wingman.canopy

import com.vitorpamplona.quartz.nip19Bech32.bech32.Bech32
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")
private val username = Regex("[a-z0-9_.-]+(?:[+][a-z0-9_.-]+)?")

private fun requirePublicDomain(host: String) {
    val parts = host.split('.')
    require(host.length <= 253 && parts.size > 1 && parts.all { label.matches(it) })
    require(!host.endsWith(".home.arpa") && parts.last().length >= 2 && parts.last().first() in 'a'..'z' && parts.last() !in setOf("localhost", "local", "internal", "lan", "onion"))
}

fun addressEndpoint(raw: String): HttpUrl {
    val address = raw.trim().replaceFirst(Regex("^lightning:", RegexOption.IGNORE_CASE), "")
    require(address.length <= 318 && address.all { it.code in 33..126 })
    val user = address.substringBefore('@').lowercase()
    val domain = address.substringAfter('@', "").lowercase()
    require(user.length <= 64 && username.matches(user) && user !in setOf(".", ".."))
    requirePublicDomain(domain)
    return "https://$domain/.well-known/lnurlp/$user".toHttpUrl()
}

// Filter the resolver used for the actual socket, including callbacks and repeated lookups.
fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    val b = address.address.map { it.toInt() and 255 }
    if (b.size == 16) {
        if (b[0] !in 0x20..0x3f) return false
        return !(b[0] == 0x20 && (b[1] == 2 || (b[1] == 1 && (b[2] == 0 || (b[2] == 13 && b[3] == 184)))))
    }
    return b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) &&
        !(b[0] == 192 && b[1] in listOf(0, 88)) &&
        !(b[0] == 198 && (b[1] in 18..19 || b[1] == 51 && b[2] == 100)) &&
        !(b[0] == 203 && b[1] == 0 && b[2] == 113)
}

private fun JSONObject.integer(name: String): Long {
    val number = get(name)
    require(number is Long || number is Int)
    return (number as Number).toLong()
}

class LightningAddressClient(http: OkHttpClient) {
    private val client = http.newBuilder()
        .proxy(Proxy.NO_PROXY)
        .connectionPool(ConnectionPool())
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty() || !addresses.all(::isPublicAddress)) throw UnknownHostException("Unsafe Lightning endpoint")
                return addresses
            }
        })
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .build()

    private suspend fun fetch(url: HttpUrl, discovery: Boolean = false): JSONObject = withContext(Dispatchers.IO) {
        require(url.toString().length <= 16384)
        val request = Request.Builder().url(url).header("Accept", "application/json")
            .header("User-Agent", "Canopy/${BuildConfig.VERSION_NAME}").build()
        val redirect = url.newBuilder().port(42321).build()
        val first = client.newCall(request).execute()
        // Only LNAddress discovery may move to its observed service port.
        val response = if (discovery && url.host == "lnaddress.com" && first.code == 303 &&
            first.headers.values("Location") == listOf(redirect.toString())) {
            first.close()
            client.newCall(request.newBuilder().url(redirect).build()).execute()
        } else first
        response.use {
            require(response.code == 200)
            val bytes = response.body.byteStream().readBounded(65537)
            require(bytes.size <= 65536)
            JSONObject(bytes.decodeToString(throwOnInvalidSequence = true)).also { require(it.optString("status") != "ERROR") }
        }
    }

    suspend fun resolve(
        raw: String,
        sats: Long,
        trace: ZapTrace? = null,
        review: (suspend (String, Long) -> Boolean)? = null,
        zap: (suspend (String) -> Event)? = null,
    ): LightningInvoice {
        trace?.step = ZapStep.ADDRESS
        val endpoint = try { addressEndpoint(raw) } catch (_: Exception) {
            throw WalletDenied("Enter a Lightning address like name@example.com.")
        }
        if (sats !in 1L..2_100_000_000_000_000L) throw WalletDenied("Enter a positive whole number of sats.")
        val amount = sats * 1000
        trace?.step = ZapStep.PROVIDER_LOOKUP
        val info = try { fetch(endpoint, discovery = true) } catch (e: Exception) {
            if (e is CancellationException) throw e
            throw WalletDenied("Couldn’t read the Lightning address. Check the address and provider.")
        }
        val callback: HttpUrl
        trace?.step = ZapStep.PROVIDER_METADATA
        val metadata: String
        val wosDescription: String?
        val lnAddress: Boolean
        var exactIdentifier = false
        var text = ""
        try {
            require(info.getString("tag") == "payRequest")
            val min = info.integer("minSendable")
            val max = info.integer("maxSendable")
            require(min > 0 && max >= min)
            if (amount !in min..max) throw WalletDenied("Amount outside the provider’s allowed range.")
            metadata = info.get("metadata") as String
            require(metadata.length <= 32768)
            val entries = JSONArray(metadata)
            val local = endpoint.pathSegments.last()
            val addresses = setOf("$local@${endpoint.host}", "${local.substringBefore('+')}@${endpoint.host}")
            val rawCallback = info.getString("callback")
            lnAddress = endpoint.host == "lnaddress.com" &&
                Regex("https://lnaddress[.]com:42321/lnurlp/callback/[0-9a-f]{32}").matches(rawCallback)
            require(rawCallback.length <= 4096 && (safeHttps(rawCallback) || lnAddress))
            callback = rawCallback.toHttpUrl()
            requirePublicDomain(callback.host)
            // Club Orange resolves public names to a Spark account on its own subdomain.
            val clubId = if (zap != null && endpoint.host == "cluborange.org")
                Regex("https://pay-spark[.]cluborange[.]org/lnurlp/([0-9a-f]{24})/invoice")
                    .matchEntire(rawCallback)?.groupValues?.get(1)
            else null
            var albyAlias = false
            var descriptions = 0
            for (i in 0 until entries.length()) {
                val pair = entries.getJSONArray(i)
                require(pair.get(0) is String && pair.get(1) is String)
                when (pair.getString(0)) {
                    "text/plain" -> { descriptions++; text = pair.getString(1) }
                    "text/identifier" -> {
                        val identifier = pair.getString(1).lowercase()
                        if (zap != null && endpoint.host != "getalby.com" && identifier == "$local@getalby.com") {
                            require(rawCallback == "https://getalby.com/lnurlp/$local/callback")
                            albyAlias = true
                        } else {
                            require(identifier in addresses ||
                                (clubId != null && identifier == "$clubId@pay-spark.cluborange.org"))
                        }
                        if (pair.getString(1) == "$local@${endpoint.host}") exactIdentifier = true
                    }
                    "text/email" -> require(pair.getString(1).lowercase() in addresses)
                }
            }
            require(descriptions == 1)
            // Only corroborate same-name zap aliases at Alby's fixed discovery endpoint.
            // Keep the original LNURL in the signed request and verify its invoice as usual.
            if (albyAlias) {
                val canonical = fetch(addressEndpoint("$local@getalby.com"))
                require(canonical.getString("tag") == "payRequest" && canonical.opt("allowsNostr") == true)
                require(canonical.getString("callback") == rawCallback && canonical.getString("metadata") == metadata)
                require(canonical.getString("nostrPubkey") == info.getString("nostrPubkey"))
                require(canonical.integer("minSendable") == min && canonical.integer("maxSendable") == max)
            }
            // Only direct WoS payments can bind the recipient via a BOLT11 d tag.
            wosDescription = text.takeIf {
                zap == null && endpoint.host == "walletofsatoshi.com" &&
                    callback.host == "livingroomofsatoshi.com" &&
                    Regex("/api/v1/lnurl/payreq/[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(callback.encodedPath) &&
                    exactIdentifier && text == "Wallet of Satoshi: $local"
            }
            require(callback.fragment == null && callback.queryParameterNames.none { it.lowercase() in setOf("amount", "nostr", "lnurl") })
        } catch (e: Exception) {
            if (e is CancellationException || e is WalletDenied) throw e
            throw WalletDenied("The Lightning provider returned invalid payment details.")
        }
        val lnurl = Bech32.encodeBytes("lnurl", endpoint.toString().toByteArray(), Bech32.Encoding.Bech32)
        trace?.step = ZapStep.ZAP_SUPPORT
        val providerKey = info.optString("nostrPubkey")
        val compressed = lnAddress && Regex("0[23][0-9a-f]{64}").matches(providerKey) &&
            runCatching { fr.acinq.secp256k1.Secp256k1.pubkeyParse(providerKey.bytes()) }.isSuccess
        if (zap != null && (info.opt("allowsNostr") != true || !(hexKey.matches(providerKey) || compressed)))
            throw WalletDenied("Lightning provider does not support Nostr zaps.")
        trace?.step = ZapStep.SIGNING
        // Android JSONObject escapes slashes. Send compact JSON and verify exactly those bytes.
        val signed = zap?.invoke(lnurl)?.json()?.toString()?.replace("\\/", "/")
        trace?.step = ZapStep.CALLBACK
        val url = callback.newBuilder().addQueryParameter("amount", amount.toString()).apply {
            if (signed != null) addQueryParameter("nostr", signed).addQueryParameter("lnurl", lnurl)
        }.build()
        try {
            val rawInvoice = fetch(url).getString("pr")
            trace?.step = ZapStep.INVOICE_PARSE_OR_EXPIRY
            val bill = LightningInvoice.parse(rawInvoice)
            trace?.step = ZapStep.AMOUNT_MISMATCH
            require(bill.sats == sats)
            if (signed != null && review != null &&
                bill.descriptionHash != sha256(signed.toByteArray()).hex() &&
                reviewableZap(endpoint, callback, providerKey, exactIdentifier, text, bill)) {
                trace?.step = ZapStep.REVIEW_CANCELLED
                if (!review("${endpoint.pathSegments.last()}@${endpoint.host}", bill.sats))
                    throw WalletDenied("Zap cancelled. No payment sent.")
                if (bill.expires <= now()) throw WalletDenied("Invoice expired. No payment sent.")
                return bill
            }
            if (bill.descriptionHash != null) {
                trace?.step = ZapStep.REQUEST_HASH_MISMATCH
                if (bill.descriptionHash != sha256((signed ?: metadata).toByteArray()).hex()) {
                    if (signed != null) throw WalletDenied("Invoice hash doesn’t match the signed zap. No payment sent.")
                    throw WalletDenied("Invoice hash doesn’t match the address metadata.")
                }
            } else {
                trace?.step = ZapStep.MISSING_REQUEST_HASH
                if (signed != null) throw WalletDenied("Provider omitted the zap request hash. No payment sent.")
                require(wosDescription != null && bill.description == wosDescription)
            }
            return bill
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            if (e is WalletDenied) throw e
            throw WalletDenied("Couldn’t verify the provider’s invoice, amount, expiry and recipient.")
        }
    }
}
