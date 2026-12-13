package com.wingman.canopy

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class WalletDenied(message: String) : Exception(message)

data class WalletState(
    val balanceMsat: Long? = null,
    val invoice: LightningInvoice? = null,
    val busy: Boolean = false,
    val message: String = "",
)

/** Kept in the activity model so rotation and navigation cannot restart an operation. */
class WalletController(private val model: CanopyModel, private val scope: CoroutineScope) {
    private val mutable = MutableStateFlow(WalletState())
    val state = mutable.asStateFlow()
    private var generation = 0L
    private val attempts = mutableSetOf<String>()
    private val unresolved = mutableSetOf<String>()

    fun reset() {
        generation++
        mutable.value = WalletState()
    }

    fun clearInvoice() {
        if (!mutable.value.busy) mutable.value = mutable.value.copy(invoice = null, message = "")
    }

    // Read-only panels are cancelled on tab change and never block Send or invoice creation.
    private suspend fun <T> read(owner: String, binding: String, block: suspend (String, () -> Boolean) -> T): T {
        val revision = generation
        fun active() = generation == revision && model.account.value == owner &&
            binding.isNotBlank() && model.storage.get(owner, "wallet") == binding
        check(active())
        val result = block(model.storage.secret(owner), ::active)
        check(active())
        return result
    }

    internal suspend fun address(owner: String, binding: String) = read(owner, binding, model.media::address)

    internal suspend fun history(owner: String, binding: String) = read(owner, binding, model.media::history)

    fun refresh(owner: String) = run(owner) { uri, active ->
        val balance = model.media.balance(uri, active)
        mutable.value.copy(balanceMsat = balance, message = "")
    }

    fun receive(owner: String, sats: Long) = run(owner) { uri, active ->
        val invoice = model.media.makeInvoice(uri, sats, active)
        mutable.value.copy(invoice = invoice, message = "Invoice ready. Check your wallet for settlement.")
    }

    fun pay(owner: String, review: LightningInvoice, address: String?) = run(owner, review) { uri, active ->
        val recipient = address?.let { "address:$owner:$it:${review.sats}" }
        sendOnce(uri, review, recipient, active)
        mutable.value.copy(message = "Paid ${review.sats} sats. Payment verified.")
    }

    // A new address or zap lookup can return a new hash for the same unresolved payment.
    suspend fun sendOnce(uri: String, review: LightningInvoice, recipient: String?, active: () -> Boolean) {
        if (review.expires <= now()) throw WalletDenied("Invoice expired.")
        if (review.paymentHash in attempts || recipient in unresolved)
            throw WalletDenied("Already attempted. Check your wallet before trying again.")
        attempts.add(review.paymentHash)
        if (recipient != null) unresolved.add(recipient)
        try {
            model.media.pay(uri, review, active)
            if (recipient != null) unresolved.remove(recipient)
        } catch (e: WalletDenied) {
            attempts.remove(review.paymentHash)
            if (recipient != null) unresolved.remove(recipient)
            throw e
        }
    }

    private fun run(
        owner: String,
        review: LightningInvoice? = null,
        block: suspend (String, () -> Boolean) -> WalletState,
    ) {
        if (mutable.value.busy || model.account.value != owner) return
        val revision = generation
        val binding = model.storage.get(owner, "wallet")
        fun active() = generation == revision && model.account.value == owner &&
            binding.isNotBlank() && model.storage.get(owner, "wallet") == binding
        if (!active()) return
        mutable.value = mutable.value.copy(busy = true, balanceMsat = null, message = "Waiting for wallet…")
        scope.launch {
            try {
                val next = block(model.storage.secret(owner), ::active)
                if (active()) mutable.value = next.copy(busy = false)
            } catch (error: Exception) {
                if (active()) {
                    val message = when {
                        error is WalletDenied -> error.message.orEmpty()
                        review != null -> "Payment status unknown. Check your wallet before retrying. Canopy won’t resend automatically."
                        else -> "Couldn’t verify a response. Check your wallet, permissions and relays."
                    }
                    mutable.value = mutable.value.copy(busy = false, message = message)
                }
            }
        }
    }
}
