package com.wingman.canopy

import java.time.Instant

// Only fixed codes enter the log. Never serialize exceptions or request data.
enum class ZapStep {
    PROFILE, ADDRESS, PROVIDER_LOOKUP, PROVIDER_METADATA, ZAP_SUPPORT, SIGNING,
    CALLBACK, INVOICE_PARSE_OR_EXPIRY, AMOUNT_MISMATCH, MISSING_REQUEST_HASH,
    REVIEW_CANCELLED, REVIEWED_PAYMENT_CONFIRMED, REVIEWED_EXTERNAL_INVOICE,
    REQUEST_HASH_MISMATCH, ACCOUNT_OR_WALLET, EXTERNAL_INVOICE_READY,
    WALLET_REQUEST, WALLET_DENIED, PAYMENT_UNKNOWN, PAYMENT_CONFIRMED
}

class ZapTrace {
    var step = ZapStep.PROFILE
    private val started = Instant.now()
    fun append(previous: String): String =
        (previous.lineSequence().filter { it.isNotBlank() }.toList().takeLast(49) +
            "$started build=${BuildConfig.VERSION_CODE} $step").joinToString("\n")
}

const val ZAP_LOG = "zapDiagnostics"
