package com.wingman.canopy

/** Local BOLT11 review. The connected wallet validates the signature before routing. */
data class LightningInvoice(
    val invoice: String,
    val sats: Long,
    val paymentHash: String,
    val expires: Long,
    val description: String?,
    val descriptionHash: String? = null,
) {
    fun verifyProof(preimage: String) {
        require(hexKey.matches(preimage) && sha256(preimage.bytes()).hex() == paymentHash)
    }

    companion object {
        private const val alphabet = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
        private val generators = intArrayOf(0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
        private val prefix = Regex("lnbc([1-9][0-9]{0,17})([munp]?)")

        // BOLT11 extends Bech32 beyond the 90-character address limit.
        private fun words(hrp: String, encoded: String): List<Int> {
            var checksum = 1
            fun step(value: Int) {
                val top = checksum ushr 25
                checksum = ((checksum and 0x1ffffff) shl 5) xor value
                for (i in generators.indices) if ((top ushr i) and 1 != 0) checksum = checksum xor generators[i]
            }
            hrp.forEach { step(it.code ushr 5) }
            step(0)
            hrp.forEach { step(it.code and 31) }
            val words = encoded.map { c -> alphabet.indexOf(c).also { require(it >= 0); step(it) } }
            require(checksum == 1 && words.size >= 7 + 104 + 6)
            return words.dropLast(6)
        }

        private fun unpack(data: List<Int>): ByteArray {
            var bits = 0
            var value = 0
            var index = 0
            val result = ByteArray(data.size * 5 / 8)
            for (word in data) {
                value = (value shl 5) or word
                bits += 5
                if (bits >= 8) {
                    bits -= 8
                    result[index++] = (value ushr bits).toByte()
                }
            }
            require(bits < 5 && value and ((1 shl bits) - 1) == 0)
            return result
        }

        fun parse(raw: String, at: Long = now()): LightningInvoice {
            val input = raw.trim().let { if (it.startsWith("lightning:", true)) it.substring(10) else it }
            require(input.length in 1..8000 && input.all { it.code in 33..126 })
            require(input == input.lowercase() || input == input.uppercase())
            val invoice = input.lowercase()
            val hrp = invoice.substringBeforeLast('1')
            val parts = requireNotNull(prefix.matchEntire(hrp)).groupValues
            val value = parts[1].toLong()
            val sats = when (parts[2]) {
                "p" -> { require(value % 10000 == 0L); value / 10000 }
                "n" -> { require(value % 10 == 0L); value / 10 }
                "u" -> Math.multiplyExact(value, 100L)
                "m" -> Math.multiplyExact(value, 100000L)
                else -> Math.multiplyExact(value, 100000000L)
            }
            require(sats in 1L..2_100_000_000_000_000L)
            val data = words(hrp, invoice.substringAfterLast('1'))
            val end = data.size - 104
            var pos = 7
            val timestamp = data.take(7).fold(0L) { acc, next -> acc * 32 + next }
            var expiry: Long? = null
            var hash: String? = null
            var description: String? = null
            var descriptionHash: String? = null
            while (pos < end) {
                require(pos + 3 <= end)
                val tag = alphabet[data[pos]]
                val length = data[pos+1] * 32 + data[pos+2]
                pos += 3
                require(pos + length <= end)
                val field = data.subList(pos, pos + length)
                when (tag) {
                    'p' -> { require(hash == null && length == 52); hash = unpack(field).hex() }
                    'h' -> { require(descriptionHash == null && description == null && length == 52); descriptionHash = unpack(field).hex() }
                    'd' -> { require(description == null && descriptionHash == null); description = unpack(field).decodeToString(throwOnInvalidSequence = true) }
                    'x' -> {
                        require(expiry == null && length in 1..8)
                        expiry = field.fold(0L) { acc, next -> acc * 32 + next }
                    }
                }
                pos += length
            }
            val expires = timestamp + (expiry ?: 3600)
            require(expires > at)
            return LightningInvoice(invoice, sats, requireNotNull(hash), expires, description, descriptionHash)
        }
    }
}
