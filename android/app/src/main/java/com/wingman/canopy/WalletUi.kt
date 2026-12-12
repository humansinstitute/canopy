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
    val connected = model.storage.get(owner, "wallet").isNotBlank()
    val state by model.wallet.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var send by rememberSaveable(owner) { mutableStateOf(false) }
    var raw by remember(owner) { mutableStateOf("") }
    var amount by remember(owner) { mutableStateOf("") }
    var error by remember(owner) { mutableStateOf("") }
    var review by remember(owner, connected) { mutableStateOf<LightningInvoice?>(null) }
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
            OutlinedButton(enabled = !state.busy, onClick = { error = ""; model.wallet.refresh(owner) }) {
                Text(if (state.balanceMsat == null) "Balance" else "Refresh")
            }
            TextButton(onClick = settings, enabled = !state.busy) { Text("Settings") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Receive", "Send").forEach { label ->
                val selected = send == (label == "Send")
                FilledTonalButton(
                    modifier = Modifier.weight(1f),
                    colors = if (selected) filledButton() else ButtonDefaults.filledTonalButtonColors(),
                    enabled = !state.busy,
                    onClick = { send = label == "Send"; review = null; error = "" },
                ) { Text(label) }
            }
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (state.message.isNotBlank()) Text(state.message, color = Accent)
        if (send) {
            Field("Lightning invoice", raw, { if (!state.busy) { raw = it.take(8050); error = "" } }, 3)
            Button(
                colors = filledButton(),
                enabled = raw.isNotBlank() && !state.busy,
                onClick = {
                    review = runCatching { LightningInvoice.parse(raw) }.getOrNull()
                    error = if (review == null) "Paste an unexpired, fixed whole-sat mainnet Lightning invoice." else ""
                },
            ) { Text("Review payment") }
        } else {
            val bill = state.invoice
            if (bill == null) {
                Field("Amount in sats", amount, { if (!state.busy) { amount = it.take(20); error = "" } })
                Button(
                    colors = filledButton(),
                    enabled = amount.isNotBlank() && !state.busy,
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
                OutlinedButton(enabled = !state.busy, onClick = model.wallet::clearInvoice) { Text("New invoice") }
            }
        }
    }
    review?.let { bill ->
        AlertDialog(
            onDismissRequest = { review = null },
            title = { Text("Pay ${bill.sats} sats?") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bill.description?.takeIf { it.isNotBlank() }?.let { Text(it) }
                    Text("Payment hash\n${bill.paymentHash}")
                    Text("Expires ${expiresAt(bill)}. Wallet fees may apply. Payments are final.")
                }
            },
            confirmButton = {
                Button(enabled = !state.busy, colors = filledButton(), onClick = {
                    review = null
                    raw = ""
                    model.wallet.pay(owner, bill)
                }) { Text("Confirm payment") }
            },
            dismissButton = { TextButton(onClick = { review = null }) { Text("Cancel") } },
        )
    }
}
