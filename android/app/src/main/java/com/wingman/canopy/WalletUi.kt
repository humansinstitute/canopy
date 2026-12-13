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
import kotlinx.coroutines.ensureActive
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
            "After Amber approves, your connected wallet pays verified zaps. Some providers require another confirmation. Without a connection, use an external wallet.",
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
    var tab by rememberSaveable(owner) { mutableStateOf("Receive") }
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
            Text("${satText(it)} sats", style = MaterialTheme.typography.headlineMedium)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled = !locked, onClick = { error = ""; model.wallet.refresh(owner) }) {
                Text(if (state.balanceMsat == null) "Balance" else "Refresh")
            }
            TextButton(onClick = settings, enabled = !locked) { Text("Settings") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Receive", "Send", "History").forEach { label ->
                val selected = tab == label
                FilledTonalButton(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    colors = if (selected) filledButton() else ButtonDefaults.filledTonalButtonColors(),
                    enabled = !locked,
                    onClick = { tab = label; review = null; error = "" },
                ) { Text(label) }
            }
        }
        if (locked) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        if (state.message.isNotBlank()) Text(state.message, color = Accent)
        if (tab == "History") {
            key(owner, binding) { TransactionHistory(model.wallet, owner, binding) }
        } else if (tab == "Send") {
            fun reviewInvoice(input: String) {
                recipient = null
                review = runCatching { LightningInvoice.parse(input) }.getOrNull()
                error = if (review == null) "Use an unexpired, fixed whole-sat mainnet Lightning invoice." else ""
            }
            key(owner, binding) {
                ScanInvoiceButton(enabled = !locked) { input ->
                    if (!locked && model.account.value == owner && model.storage.get(owner, "wallet") == binding) {
                        raw = input
                        sendAmount = ""
                        reviewInvoice(input)
                    }
                }
            }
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
                        reviewInvoice(raw)
                    }
                },
            ) { Text("Review payment") }
        } else {
            val bill = state.invoice
            if (bill == null) {
                key(owner, binding) { AddressPanel(model.wallet, owner, binding) }
                Text("Request a specific amount", style = MaterialTheme.typography.titleMedium)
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
                OutlinedButton(enabled = !locked, onClick = { amount = ""; model.wallet.clearInvoice() }) { Text("New invoice") }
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

@Composable
private fun <T> WalletRead(
    label: String,
    fetch: suspend () -> T,
    content: @Composable (T) -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember(attempt) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(attempt) {
        result = try {
            Result.success(fetch())
        } catch (e: Exception) {
            ensureActive()
            Result.failure(e)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = { attempt++ }, enabled = result != null) { Text("Reload") }
    }
    val response = result
    if (response == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (response.isFailure) {
        val message = (response.exceptionOrNull() as? WalletDenied)?.message
        Text(message ?: "Couldn’t load $label. Check the wallet and its relays.", color = Muted)
    } else {
        content(response.getOrThrow())
    }
}

@Composable
private fun AddressPanel(wallet: WalletController, owner: String, binding: String) {
    val context = LocalContext.current
    WalletRead("Lightning Address", { wallet.address(owner, binding) }) { address ->
        if (address == null) {
            Text("No address returned. Register one in your connected wallet or create an invoice below.", color = Muted)
        } else {
            val qr = remember(address) { qrBitmap("lightning:$address").asImageBitmap() }
            Image(qr, "Lightning Address QR code", Modifier.fillMaxWidth().heightIn(max = 200.dp))
            Text(address, style = MaterialTheme.typography.titleMedium)
            OutlinedButton(onClick = { copy(context, address) }) { Text("Copy address") }
        }
    }
    HorizontalDivider()
}

@Composable
private fun TransactionHistory(wallet: WalletController, owner: String, binding: String) {
    WalletRead("Recent transactions", { wallet.history(owner, binding) }) { transactions ->
        if (transactions.isEmpty()) Text("No transactions returned by your wallet.", color = Muted)
        else Text("Up to $HISTORY_LIMIT recent transactions from your wallet", color = Muted)
        val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        transactions.forEach { tx ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val direction = if (tx.incoming) "Incoming" else "Outgoing"
                Text("$direction · ${satText(tx.amountMsat)} sats", style = MaterialTheme.typography.titleMedium)
                Text("${tx.status} · ${formatter.format(Date(tx.created * 1000))}", color = Muted)
                tx.feesMsat?.takeIf { it > 0 }?.let { Text("Fee · ${satText(it)} sats", color = Muted) }
            }
            HorizontalDivider()
        }
    }
}

@Composable
fun ZapReviewDialog(request: ZapReview) {
    AlertDialog(
        onDismissRequest = { request.answer.complete(false) },
        title = { Text("Review zap") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${request.sats} sats to ${request.address}", style = MaterialTheme.typography.titleMedium)
                Text(if (request.address.endsWith("@primal.net"))
                    "Primal’s invoice identifies the username but doesn’t prove which post the zap is for."
                else "This provider’s invoice doesn’t prove who receives the payment or which post it belongs to.")
                Text("Continue only if you trust this provider. A public zap receipt isn’t guaranteed.")
            }
        },
        dismissButton = { TextButton(onClick = { request.answer.complete(false) }) { Text("Cancel") } },
        confirmButton = {
            OutlinedButton(onClick = { request.answer.complete(true) }) {
                Text(if (request.connected) "Pay ${request.sats} sats" else "Show invoice")
            }
        },
    )
}
