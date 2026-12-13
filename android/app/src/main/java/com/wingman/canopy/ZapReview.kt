package com.wingman.canopy

import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl

class ZapReview(val address: String, val sats: Long, val connected: Boolean) {
    val answer = CompletableDeferred<Boolean>()
}

// These providers bind less than a signed zap. Only offer manual review for
// their known response shapes on exact same-origin, recipient-specific routes.
internal fun reviewableZap(
    endpoint: HttpUrl, callback: HttpUrl, providerKey: String,
    exactIdentifier: Boolean, text: String, bill: LightningInvoice,
): Boolean {
    val local = endpoint.pathSegments.last()
    val origin = "https://${endpoint.host}"
    val path = callback.toString()
    return when (endpoint.host) {
        "primal.net" -> providerKey == "f81611363554b64306467234d7396ec88455707633f54738f6c4683535098cd3" &&
            path == "$origin/lnurlp/$local/callback" && text == "sats for $local@primal.net" &&
            bill.descriptionHash == sha256("""[["text/plain","sats for $local"]]""".toByteArray()).hex()
        "wallet.yakihonne.com" -> providerKey == "00e43ba66facdb5bd6abe821b049af419f7762090a6c575fa3ef3513da5850ee" &&
            exactIdentifier && path == "$endpoint/callback" && bill.description == ""
        "minibits.cash" -> providerKey == "beeb48407a6f087ea8f76dc384a5d88c67ced9bd9fb0cdba90930210df3d92e7" &&
            exactIdentifier && callback == endpoint && bill.description == ""
        "zeuspay.com" -> providerKey == "abd32a8bc530142cc04a23f9c07239dbbc6664f4f7eeceb8092c0e3530f94e9d" &&
            exactIdentifier && path == "$origin/api/lnurl/nuts/pay/$local" && bill.description == "ZEUS Pay"
        else -> false
    }
}
