package com.wingman.canopy

import com.vitorpamplona.quartz.nip19Bech32.bech32.Bech32
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject

const val fixtureMetadata = """[["text/plain","Fixture"],["text/identifier","pete@pay.example"]]"""

// 21 sats, synthetic hash and placeholder signature. Only used by the controlled wallet.
fun fixtureInvoice(description: String, preimage: Byte, at: Long = now(), plain: Boolean = false): String {
    val words = ArrayList<Byte>()
    for (i in 6 downTo 0) words.add(((at ushr (i * 5)) and 31).toByte())
    fun field(tag: Byte, digest: ByteArray) {
        words.add(tag)
        val data = Bech32.eight2five(digest)
        words.add((data.size / 32).toByte())
        words.add((data.size % 32).toByte())
        words.addAll(data)
    }
    field(1, sha256(ByteArray(32) { preimage }))
    if (plain) field(13, description.toByteArray()) else field(23, sha256(description.toByteArray()))
    repeat(104) { words.add(0) }
    return Bech32.encode("lnbc210n", words, Bech32.Encoding.Bech32)
}

fun fixtureInfo() = JSONObject()
    .put("minSendable", 1000)
    .put("maxSendable", 100000)
    .put("tag", "payRequest")
    .put("metadata", fixtureMetadata)
    .put("callback", "https://pay.example/callback?ref=123")
    .put("allowsNostr", true)
    .put("nostrPubkey", "aa".repeat(32))

fun fixtureResponse(request: Request, data: String): Response =
    Response.Builder().request(request).code(200).message("OK").protocol(Protocol.HTTP_1_1)
        .body(data.toResponseBody()).build()
