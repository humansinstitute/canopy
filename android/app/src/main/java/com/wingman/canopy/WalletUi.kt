@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.text.DateFormat
import java.util.Date
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*

@Composable
fun ZapDialog(model: CanopyModel, event: Event, initial: ZapOffer? = null, onClose: () -> Unit) {
    val accountUi by model.account.collectAsStateWithLifecycle()
    val account = accountUi ?: return
    var amount by rememberSaveable {
        mutableStateOf(initial?.sats?.toString() ?: model.storage.get(account, "zapAmount", "21"))
    }
    var comment by rememberSaveable {
        mutableStateOf(initial?.comment ?: model.storage.get(account, "zapMessage"))
    }
    var invoice by rememberSaveable { mutableStateOf(initial?.invoice) }
    var invoiceAmount by rememberSaveable { mutableStateOf(initial?.sats?.toString() ?: "") }
    var error by remember { mutableStateOf<String?>(null) }
    val message by model.message.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    FullDialog("Zap ${model.name(event.pubkey)}", onClose) {
        Field(
            "Amount (sats)",
            amount,
            {
                amount = it
                invoice = null
            },
        )
        Field(
            "Message",
            comment,
            {
                comment = it.take(280)
                invoice = null
            },
        )
        Text(
            "A connected NWC wallet pays this amount after Amber approves. Otherwise, open the returned invoice in your external wallet.",
            color = Muted,
        )
        Button(colors = filledButton(),
            onClick = {
                val sats = amount.toLongOrNull()
                if (sats == null || sats !in 1..1000000) error = "Choose 1 to 1,000,000 sats."
                else
                    model.zap(
                        event,
                        sats,
                        comment,
                        onInvoice = { offer ->
                            invoice = offer.invoice
                            invoiceAmount = offer.sats.toString()
                        },
                        onPaid = onClose,
                    )
            },
            enabled = !busy,
        ) {
            Text(if (busy) "Sending…" else "Send zap")
        }
        invoice?.let { bill ->
            Text("Invoice: $invoiceAmount sats", color = Accent)
            OutlinedButton(onClick = { external(context, "lightning:$bill") { error = it } }) {
                Text("Open in external wallet")
            }
            TextButton(onClick = { copy(context, bill) }) { Text("Copy invoice") }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        message?.let { Text(it, color = Muted) }
    }
}

private fun expiresAt(invoice: LightningInvoice) =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(invoice.expires * 1000))

@Composable
fun WalletPage(model: CanopyModel, settings: () -> Unit) {
    val account by model.account.collectAsStateWithLifecycle()
    val owner = account ?: return
    val binding = model.storage.get(owner, "wallet")
    val connected = binding.isNotBlank()
    val scope = rememberCoroutineScope()
    var resolving by remember(owner, binding) { mutableStateOf(false) }
    var sendAmount by remember(owner) { mutableStateOf("") }
    var recipient by remember(owner, binding) { mutableStateOf<String?>(null) }
    val state by model.wallet.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var send by rememberSaveable(owner) { mutableStateOf(false) }
    var raw by remember(owner) { mutableStateOf("") }
    var amount by remember(owner) { mutableStateOf("") }
    var error by remember(owner) { mutableStateOf("") }
    val locked = state.busy || resolving
    var review by remember(owner, binding) { mutableStateOf<LightningInvoice?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Heading("Wallet", "Lightning · Nostr Wallet Connect")
        if (!connected) {
            Text("Save an NWC connection in Settings to send and receive sats on this device.")
            Button(onClick = settings, colors = filledButton()) { Text("Open settings") }
            return@Column
        }
        state.balanceMsat?.let {
            Text("${BigDecimal.valueOf(it, 3).stripTrailingZeros().toPlainString()} sats", style = MaterialTheme.typography.headlineMedium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !locked, onClick = { error = ""; model.wallet.refresh(owner) }) {
                Text(if (state.balanceMsat == null) "Balance" else "Refresh")
            }
            TextButton(onClick = settings, enabled = !locked) { Text("Settings") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Receive", "Send").forEach { label ->
                val selected = send == (label == "Send")
                FilledTonalButton(
                    modifier = Modifier.weight(1f),
                    colors = if (selected) filledButton() else ButtonDefaults.filledTonalButtonColors(),
                    enabled = !locked,
                    onClick = { send = label == "Send"; review = null; error = "" },
                ) { Text(label) }
            }
        }
        if (locked) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (state.message.isNotBlank()) Text(state.message, color = Accent)
        if (send) {
            val isAddress = '@' in raw
            Field("Lightning invoice or address", raw, { if (!locked) { raw = it.take(8050); error = "" } }, 2)
            if (isAddress) {
                Field("Amount in sats", sendAmount, { if (!locked) { sendAmount = it.take(20); error = "" } })
            } else if (raw.isBlank()) Text("Paste a Lightning invoice or enter name@example.com.", color = Muted)
            Button(
                colors = filledButton(),
                enabled = raw.isNotBlank() && !locked,
                onClick = {
                    if (isAddress) {
                        val destination = raw.trim().lowercase()
                        val sats = sendAmount.toLongOrNull()
                        if (sats == null || sats !in 1L..2_100_000_000_000_000L) {
                            error = "Enter a positive whole number of sats."
                        } else if (!resolving) {
                            resolving = true
                            error = ""
                            scope.launch {
                                try {
                                    val bill = model.media.addresses.resolve(destination, sats)
                                    if (model.account.value == owner && model.storage.get(owner, "wallet") == binding) {
                                        recipient = destination.replaceFirst(Regex("^lightning:", RegexOption.IGNORE_CASE), "")
                                        review = bill
                                    }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    error = if (e is WalletDenied) e.message.orEmpty() else "Couldn’t verify this address."
                                } finally { resolving = false }
                            }
                        }
                    } else {
                        recipient = null
                        review = runCatching { LightningInvoice.parse(raw) }.getOrNull()
                        error = if (review == null) "Paste an unexpired, fixed whole-sat mainnet Lightning invoice." else ""
                    }
                },
            ) { Text("Review payment") }
        } else {
            val bill = state.invoice
            if (bill == null) {
                Field("Amount in sats", amount, { if (!locked) { amount = it.take(20); error = "" } })
                Button(
                    colors = filledButton(),
                    enabled = amount.isNotBlank() && !locked,
                    onClick = {
                        val sats = amount.toLongOrNull()
                        if (sats == null || sats !in 1..2_100_000_000_000_000L) error = "Enter a positive whole number of sats."
                        else { error = ""; model.wallet.receive(owner, sats) }
                    },
                ) { Text("Create invoice") }
            } else {
                Text("${bill.sats} sats", style = MaterialTheme.typography.headlineMedium)
                val qr = remember(bill.invoice) { runCatching { qrBitmap(bill.invoice.uppercase()) }.getOrNull() }
                if (qr != null) Image(qr.asImageBitmap(), "Lightning invoice QR code", Modifier.fillMaxWidth().heightIn(max = 300.dp))
                Text("Expires ${expiresAt(bill)}", color = Muted)
                Button(onClick = { copy(context, bill.invoice) }, colors = filledButton()) { Text("Copy invoice") }
                OutlinedButton(enabled = !locked, onClick = model.wallet::clearInvoice) { Text("New invoice") }
            }
        }
    }
    review?.let { bill ->
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text("Pay ${bill.sats} sats?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    recipient?.let { Text("To $it", style = MaterialTheme.typography.titleMedium) }
                    bill.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                    Text("Payment hash\n${bill.paymentHash}")
                    Text("Expires ${expiresAt(bill)}. Wallet fees may apply. Payments are final.")
                }
            },
            confirmButton = {
                Button(enabled = !locked, colors = filledButton(), onClick = {
                    review = null
                    raw = ""
                    sendAmount = ""
                    model.wallet.pay(owner, bill, recipient?.lowercase())
                }) { Text("Confirm payment") }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("Cancel") } },
        )
    }
}
