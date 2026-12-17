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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.*

@Composable
fun SettingsPage(model: CanopyModel) {
    val accountUi by model.account.collectAsStateWithLifecycle()
    val key = accountUi ?: return
    key(key) { AccountSettingsPage(model, key) }
}

@Composable
private fun AccountSettingsPage(model: CanopyModel, key: String) {
    val busyUi by model.busy.collectAsStateWithLifecycle()
    val settings by model.settings.collectAsStateWithLifecycle()
    val status by model.transport.status.collectAsStateWithLifecycle()
    var primal by rememberSaveable(settings) { mutableStateOf(settings.primal) }
    var suggestions by remember { mutableStateOf(emptyList<Suggestion>()) }
    LaunchedEffect(settings, key) {
        suggestions = model.cache.suggestions(model.followed(), (settings.read + settings.write).toSet())
    }
    var read by rememberSaveable(settings) { mutableStateOf(settings.read.joinToString("\n")) }
    var write by rememberSaveable(settings) { mutableStateOf(settings.write.joinToString("\n")) }
    var blossom by
        rememberSaveable(settings) { mutableStateOf(settings.blossom.joinToString("\n")) }
    var nwc by remember { mutableStateOf("") }
    var wallet by remember {
        mutableStateOf(runCatching { model.storage.secret(key).isNotBlank() }.getOrDefault(false))
    }
    var amount by rememberSaveable { mutableStateOf(model.storage.get(key, "zapAmount", "21")) }
    var zapMessage by rememberSaveable { mutableStateOf(model.storage.get(key, "zapMessage")) }
    var error by remember { mutableStateOf<String?>(null) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp, 20.dp, 20.dp, 88.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Heading("Settings", "Saved separately for your public account on this device")
        ZapDiagnostics(model, key)
        Field("Read relays", read, { read = it }, 3)
        Field("Write relays", write, { write = it }, 3)
        Row {
            Text("Use Primal for missing notes and profiles", Modifier.weight(1f))
            Switch(checked = primal, onCheckedChange = { primal = it })
        }
        Text("Temporary public relays can see your IP and requested IDs. If enabled, Primal also receives unresolved public note IDs and profile keys and can infer reading interests.", color = Muted)
        Text("Suggested relays", style = MaterialTheme.typography.titleMedium)
        if (suggestions.isEmpty()) Text("No new relays from follows or successful lookups yet.")
        suggestions.forEach { s ->
            val stats = s.stats
            Text(s.url)
            Text("${s.count} followed · ${s.gain} new · ${s.count - s.gain} overlapping · ${stats.unique} unique recoveries")
            Text(if (stats.tries == 0) "No connection history" else
                "${stats.matches}/${stats.tries} matched · ${stats.completed} completed · ${stats.latency} ms average · last tried ${(now()-stats.last).coerceAtLeast(0)/60} min ago")
            Row {
                listOf("Read", "Write", "Both").forEach { mode ->
                    TextButton(onClick = {
                        if (mode != "Write") read = (read.lines() + s.url).distinct().joinToString("\n")
                        if (mode != "Read") write = (write.lines() + s.url).distinct().joinToString("\n")
                    }) { Text("Add $mode") }
                }
            }
        }
        Field("Blossom upload servers (local override)", blossom, { blossom = it }, 2)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = model::resetSettings) { Text("Reset to profile") }
            Button(colors = filledButton(),
                onClick = {
                    runCatching {
                        model.saveSettings(NetworkSettings.parse(read, write, blossom).copy(primal = primal))
                        error = null
                    }
                        .onFailure { error = it.message }
                }
            ) {
                Text("Save settings")
            }
        }
        BlossomListEditor(model, key)
        status.forEach { (url, online) ->
            Text(
                "${if(online) "●" else "○"} $url · ${if(online) "connected" else "retrying/offline"}",
                color = Muted,
            )
        }
        HorizontalDivider()
        Text("One-tap zaps", style = MaterialTheme.typography.headlineMedium)
        Field("Default amount (sats)", amount, { amount = it })
        Field("Default zap message", zapMessage, { zapMessage = it.take(280) })
        Text(
            "A normal Zap tap uses your saved amount and message. Long-press Zap for a one-off choice. A connected NWC wallet pays after Amber approves the zap request.",
            color = Muted,
        )
        Button(colors = filledButton(),
            onClick = {
                runCatching {
                    val sats = amount.toLongOrNull()
                    require(sats != null && sats in 1..1000000) {
                        "Choose a whole amount from 1 to 1,000,000 sats."
                    }
                    model.storage.put(key, "zapAmount", sats.toString())
                    model.storage.put(key, "zapMessage", zapMessage)
                    model.message.value = "Zap defaults saved."
                }
                    .onFailure { error = it.message }
            }
        ) {
            Text("Save zap defaults")
        }
        HorizontalDivider()
        Text("Nostr Wallet Connect", style = MaterialTheme.typography.headlineMedium)
        Text(
            "The wallet connection authorizes spending. It is encrypted with Android Keystore and is never part of the public cache or backup.",
            color = Muted,
        )
        if (wallet) {
            Text("Wallet connected")
            OutlinedButton(
                onClick = {
                    model.storage.secret(key, "")
                    model.wallet.reset()
                    wallet = false
                }
            ) {
                Text("Remove wallet")
            }
        } else {
            Field("NWC connection URI", nwc, { nwc = it }, secret = true)
            Button(colors = filledButton(),
                onClick = {
                    runCatching {
                        val parsed = WalletConnection.parse(nwc)
                        parsed.secret.fill(0)
                        model.storage.secret(key, nwc)
                        nwc = ""
                        model.wallet.reset()
                        wallet = true
                    }
                        .onFailure { error = it.message }
                },
                enabled = nwc.isNotBlank(),
            ) {
                Text("Connect wallet")
            }
        }
        HorizontalDivider()
        Text("Settings backup", style = MaterialTheme.typography.headlineMedium)
        Text(
            "NStack backup is available on the website through its browser bridge. Native Canopy has no supported NStack authority; network preferences, drafts and wallet connections stay on this device.",
            color = Muted,
        )
        HorizontalDivider()
        Text("Storage", style = MaterialTheme.typography.headlineMedium)
        Text(
            "${model.cache.bytes()/1024} KB public event cache. Clearing it removes offline search data.",
            color = Muted,
        )
        OutlinedButton(onClick = model::clearCache, enabled = !busyUi) {
            Text("Clear public cache")
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Text(
            "Canopy ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · Native Kotlin",
            color = Muted,
        )
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
private fun ZapDiagnostics(model: CanopyModel, key: String) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var result by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    fun report(): String {
        val log = model.storage.get(key, ZAP_LOG)
        return "Canopy ${BuildConfig.VERSION_NAME} | Android ${android.os.Build.VERSION.SDK_INT} | Zap attempts (UTC)\n" +
            log.ifBlank { "No attempts recorded." }
    }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (uri != null && model.account.value == key) {
            val text = report()
            scope.launch {
                result = withContext(Dispatchers.IO) {
                    runCatching {
                        checkNotNull(context.contentResolver.openOutputStream(uri)).bufferedWriter().use {
                            it.write(text)
                        }
                        "Diagnostics saved."
                    }.getOrDefault("Could not save diagnostics.")
                }
            }
        }
    }
    Text("Zap diagnostics", style = MaterialTheme.typography.titleMedium)
    Text("Last 50 attempts on this device. Includes time, build and last stage or outcome. Excludes addresses, amounts, invoices, keys and messages.")
    FlowRow {
        TextButton(onClick = {
            try {
                save.launch("canopy-zaps.txt")
            } catch (_: android.content.ActivityNotFoundException) {
                result = "No file picker available. Use Copy log."
            }
        }) { Text("Export diagnostics") }
        TextButton(onClick = {
            copy(context, report())
            result = "Diagnostics copied."
        }) { Text("Copy log") }
        TextButton(onClick = {
            result = runCatching {
                model.storage.put(key, ZAP_LOG, "")
                "Zap log cleared."
            }.getOrDefault("Could not clear log.")
        }) { Text("Clear log") }
    }
    if (result.isNotEmpty()) Text(result)
}
