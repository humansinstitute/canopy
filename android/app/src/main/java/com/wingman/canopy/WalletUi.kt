@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import androidx.compose.foundation.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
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

private val WalletShape = RoundedCornerShape(12.dp)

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
    var tab by remember(owner, binding) { mutableStateOf("Wallet") }
    var raw by remember(owner) { mutableStateOf("") }
    var amount by remember(owner) { mutableStateOf("") }
    var note by remember(owner) { mutableStateOf("") }
    var error by remember(owner) { mutableStateOf("") }
    val locked = state.busy || resolving
    var review by remember(owner, binding) { mutableStateOf<LightningInvoice?>(null) }
    fun go(page: String) {
        tab = page
        error = ""
        review = null
    }
    fun reviewInvoice(input: String) {
        recipient = null
        review = runCatching { LightningInvoice.parse(input) }.getOrNull()
        error = if (review == null) "Use an unexpired, fixed whole-sat mainnet Lightning invoice." else ""
    }
    fun back() = go(if (tab == "Amount") "Receive" else "Wallet")
    BackHandler(enabled = tab != "Wallet" && review == null) { if (!locked) back() }
    var balance by remember(owner, binding) { mutableStateOf<WalletSnapshot<Long>?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var checking by remember { mutableStateOf(false) }
    var balanceError by remember(owner, binding) { mutableStateOf("") }
    LaunchedEffect(owner, binding, refresh, tab, state.busy) {
        if (!connected || tab != "Wallet" || state.busy) return@LaunchedEffect
        checking = true
        balanceError = ""
        try {
            if (balance == null) balance = model.storage.cachedPanel(owner, binding, WalletPanel.Balance)
            val current = WalletSnapshot(model.wallet.balance(owner, binding))
            balance = current
            model.storage.savePanel(owner, binding, WalletPanel.Balance, current)
        } catch (_: Exception) {
            ensureActive()
            balanceError = if (balance == null) "Balance unavailable. Check wallet permissions."
                else "Couldn’t refresh. Showing the last known balance."
        } finally {
            checking = false
        }
    }
    LaunchedEffect(state.busy, state.invoice) {
        if (!state.busy && (state.invoice?.expires ?: 0) > now() && tab == "Amount") go("Receive")
    }
    val home = tab == "Wallet"
    LaunchedEffect(tab, state.invoice) {
        val invoice = state.invoice
        if (tab == "Receive" && invoice != null) {
            kotlinx.coroutines.delay((invoice.expires - now()).coerceIn(0, 315360000L) * 1000L)
            if (invoice.expires <= now() && model.wallet.state.value.invoice === invoice) {
                model.wallet.clearInvoice()
                error = "Invoice expired."
            }
        }
    }
    val accent = Palette.lilac
    Surface(Modifier.fillMaxSize(), color = Palette.bg, contentColor = Palette.fg) {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize()
                    .padding(horizontal = if (tab == "Scan") 0.dp else 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (home) { CanopyMark(28); Spacer(Modifier.width(8.dp)) }
                    else Spacer(Modifier.width(48.dp))
                    Text(when (tab) {
                        "Receive" -> "Lightning"
                        "Amount" -> "Request sats"
                        "Scan" -> "Scan to pay"
                        else -> tab
                    }, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium,
                        color = Palette.fg, textAlign = if (home) TextAlign.Start else TextAlign.Center)
                    if (home) IconButton(onClick = settings, enabled = !locked) {
                        Icon(Icons.Outlined.Settings, "Wallet settings", tint = Palette.fg2)
                    } else IconButton(onClick = { back() }, enabled = !locked) {
                        Icon(Icons.Outlined.Close, "Close", tint = Palette.fg2)
                    }
                }
                if (locked) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (home) {
                    Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        if (!connected) {
                            Text("Connect your wallet", style = MaterialTheme.typography.headlineSmall, color = Palette.fg)
                            Text("Add a Nostr Wallet Connect link to send and receive sats.", Modifier.padding(16.dp),
                                color = Palette.fg2, textAlign = TextAlign.Center)
                            Button(onClick = settings, colors = filledButton()) { Text("Open settings") }
                        } else {
                            Text("Lightning balance", color = Palette.fg2)
                            val value = balance?.value?.let {
                                java.text.DecimalFormat("#,##0.###", java.text.DecimalFormatSymbols(java.util.Locale.US))
                                    .format(java.math.BigDecimal.valueOf(it, 3))
                            } ?: "—"
                            Text(buildAnnotatedString {
                                append(value)
                                withStyle(SpanStyle(fontSize = 20.sp)) { append(" sats") }
                            }, Modifier.padding(vertical = 12.dp), color = accent, textAlign = TextAlign.Center,
                                fontSize = when { value.length > 14 -> 21.sp; value.length > 9 -> 30.sp; else -> 44.sp },
                                lineHeight = 48.sp)
                            balance?.let { SnapshotTime(it.updated, checking) }
                            OutlinedIconButton(enabled = !locked && !checking, onClick = { refresh++ }) {
                                if (checking) CircularProgressIndicator(Modifier.size(18.dp), color = accent, strokeWidth = 2.dp)
                                else Icon(Icons.Outlined.Refresh, "Refresh balance", Modifier.size(20.dp), tint = Palette.fg2)
                            }
                            if (balanceError.isNotBlank()) Text(balanceError, color = Palette.fg2, textAlign = TextAlign.Center)
                            if (state.message.isNotBlank()) Text(state.message, color = Palette.fg2, textAlign = TextAlign.Center)
                        }
                    }
                    if (connected) {
                        TextButton(onClick = { go("History") }, enabled = !locked) {
                            Icon(Icons.Outlined.KeyboardArrowUp, null, tint = Palette.fg2)
                            Text("History", color = Palette.fg2)
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton(onClick = { go("Receive") }, enabled = !locked, shape = WalletShape,
                                border = BorderStroke(1.5.dp, accent), modifier = Modifier.weight(1f).heightIn(min = 58.dp),
                                contentPadding = PaddingValues(6.dp)) { Text("Receive", style = MaterialTheme.typography.titleMedium) }
                            Button(onClick = { raw = ""; sendAmount = ""; go("Scan") }, enabled = !locked, shape = WalletShape,
                                colors = filledButton(), modifier = Modifier.weight(1f).heightIn(min = 58.dp),
                                contentPadding = PaddingValues(6.dp)) {
                                Icon(Icons.Outlined.QrCodeScanner, null, Modifier.size(20.dp))
                                Text(" Send", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                    }
                } else if (tab == "Scan") {
                    key(owner, binding) {
                        WalletScanner(onManual = { go("Send") }) { input ->
                            if (!locked && tab == "Scan" && model.account.value == owner && model.storage.get(owner, "wallet") == binding) {
                                go("Send")
                                raw = input
                                sendAmount = ""
                                if ('@' !in input) reviewInvoice(input)
                            }
                        }
                    }
                } else key(tab) {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
                        if (state.message.isNotBlank() && tab == "Amount") Text(state.message, color = Palette.fg2)
                        if (tab == "History") {
                            key(owner, binding) { TransactionHistory(model, owner, binding) }
                        } else if (tab == "Send") {
                            TextButton(onClick = { go("Scan") }, enabled = !locked) {
                                Icon(Icons.Outlined.QrCodeScanner, null)
                                Text(" Scan QR code")
                            }
                            val isAddress = '@' in raw
                            OutlinedTextField(raw, { raw = it.take(8050); error = "" },
                                label = { Text("Lightning invoice or address") }, enabled = !locked,
                                modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4)
                            if (isAddress) {
                                OutlinedTextField(sendAmount, { sendAmount = it.filter(Char::isDigit).take(16); error = "" },
                                    label = { Text("Amount in sats") }, enabled = !locked, modifier = Modifier.fillMaxWidth(),
                                    singleLine = true, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                            } else if (raw.isBlank()) Text("Paste a Lightning invoice or enter name@example.com.", color = Palette.fg2)
                            Button(
                                colors = filledButton(), modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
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
                        } else if (tab == "Amount") {
                            OutlinedTextField(amount, { amount = it.filter(Char::isDigit).take(16); error = "" },
                                label = { Text("Amount in sats") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !locked,
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                            OutlinedTextField(note, { note = it.take(140) }, label = { Text("Note (optional)") },
                                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !locked)
                            Button(colors = filledButton(), modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp),
                                enabled = amount.isNotBlank() && !locked, onClick = {
                                    val sats = amount.toLongOrNull()
                                    if (sats == null || sats !in 1..2_100_000_000_000_000L) error = "Enter a positive whole number of sats."
                                    else { error = ""; model.wallet.clearInvoice(); model.wallet.receive(owner, sats, note) }
                                }) { Text("Create invoice") }
                        } else {
                            val bill = state.invoice
                            if (bill == null || bill.expires <= now()) {
                                if (bill != null) Text("Invoice expired", color = Palette.fg2)
                                AddressPanel(model.wallet, owner, binding)
                                OutlinedButton(onClick = { go("Amount") }) {
                                    Icon(Icons.Outlined.Edit, null, Modifier.size(18.dp))
                                    Text(" Amount / Note")
                                }
                            } else {
                                ReceiveCode(bill.invoice, "${bill.sats} sats", true)
                                Text("Expires ${expiresAt(bill)}", color = Palette.fg2)
                                TextButton(onClick = { amount = ""; note = ""; model.wallet.clearInvoice() }) { Text("Back to address") }
                            }
                        }
                    }
                }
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
                    balance = null
                    go("Wallet")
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
    if (label != "Lightning Address" || result?.isFailure == true) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.fg)
        TextButton(onClick = { attempt++ }, enabled = result != null) { Text("Reload") }
    }
    val response = result
    if (response == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (response.isFailure) {
        val message = (response.exceptionOrNull() as? WalletDenied)?.message
        Text(message ?: "Couldn’t load $label. Check the wallet and its relays.", color = Palette.fg2)
    } else {
        content(response.getOrThrow())
    }
}

@Composable
private fun ReceiveCode(value: String, label: String, invoice: Boolean) {
    val context = LocalContext.current
    val qr = remember(value) {
        runCatching { qrBitmap(if (invoice) value.uppercase() else "lightning:$value").asImageBitmap() }.getOrNull()
    }
    if (qr != null) Image(qr, if (invoice) "Lightning invoice QR code" else "Lightning Address QR code",
        Modifier.widthIn(max = 310.dp).fillMaxWidth(.88f).aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp))
    Text(label, style = MaterialTheme.typography.titleMedium, color = Palette.lilac, textAlign = TextAlign.Center)
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedButton(onClick = { copy(context, value) }) {
            Icon(Icons.Outlined.ContentCopy, null, Modifier.size(18.dp))
            Text(" Copy")
        }
        OutlinedButton(onClick = { share(context, value) }) {
            Icon(Icons.Outlined.Share, null, Modifier.size(18.dp))
            Text(" Share")
        }
    }
}

@Composable
private fun AddressPanel(wallet: WalletController, owner: String, binding: String) {
    WalletRead("Lightning Address", { wallet.address(owner, binding) }) { address ->
        if (address == null) Text("No address available. Create an invoice below.", color = Palette.fg2)
        else ReceiveCode(address, address, false)
    }
}

@Composable
private fun SnapshotTime(updated: Long, refreshing: Boolean) {
    val date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(updated * 1000))
    Text((if (refreshing) "Refreshing… · " else "") + "Last updated $date",
        style = MaterialTheme.typography.bodySmall, color = Palette.fg2, textAlign = TextAlign.Center)
}

@Composable
private fun TransactionHistory(model: CanopyModel, owner: String, binding: String) {
    var snapshot by remember { mutableStateOf<WalletSnapshot<List<WalletTransaction>>?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var loading by remember(attempt) { mutableStateOf(true) }
    var error by remember(attempt) { mutableStateOf("") }
    LaunchedEffect(attempt) {
        try {
            if (snapshot == null) snapshot = model.storage.cachedPanel(owner, binding, WalletPanel.History)
            val current = WalletSnapshot(model.wallet.history(owner, binding))
            snapshot = current
            model.storage.savePanel(owner, binding, WalletPanel.History, current)
        } catch (e: Exception) {
            ensureActive()
            error = if (snapshot != null) "Couldn’t refresh. Showing the last known history."
                else (e as? WalletDenied)?.message ?: "Couldn’t load history. Check the wallet and its relays."
        } finally {
            loading = false
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("Recent transactions", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Palette.fg)
        TextButton(onClick = { attempt++ }, enabled = !loading) { Text("Reload") }
    }
    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error.isNotEmpty()) Text(error, color = Palette.fg2)
    snapshot?.let {
        SnapshotTime(it.updated, loading)
        val transactions = it.value
        if (transactions.isEmpty()) Text("No transactions returned by your wallet.", color = Palette.fg2)
        else Text("Up to $HISTORY_LIMIT recent transactions from your wallet", color = Palette.fg2)
        val formatter = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        transactions.forEach { tx ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val direction = if (tx.incoming) "Incoming" else "Outgoing"
                Text("$direction · ${satText(tx.amountMsat)} sats", color = if (tx.incoming) Palette.lilac else Palette.fg, style = MaterialTheme.typography.titleMedium)
                Text("${tx.status} · ${formatter.format(Date(tx.created * 1000))}", color = Palette.fg2)
                tx.feesMsat?.takeIf { it > 0 }?.let { Text("Fee · ${satText(it)} sats", color = Palette.fg2) }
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
