package com.wingman.canopy

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions

// Keep arbitrary QR content (including wallet credentials and URLs) out of the payment form.
internal fun scannedInvoice(contents: String, at: Long = now()): String? =
    runCatching { LightningInvoice.parse(contents, at).invoice }.getOrNull()

@Composable
fun ScanInvoiceButton(enabled: Boolean, onInvoice: (String) -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val contents = result.contents ?: return@rememberLauncherForActivityResult
        if (!enabled) return@rememberLauncherForActivityResult
        val invoice = scannedInvoice(contents)
        if (invoice == null) {
            error = "Scan an unexpired Bitcoin Lightning invoice with a whole-sat amount."
        } else {
            onInvoice(invoice)
        }
    }
    OutlinedButton(
        enabled = enabled,
        onClick = {
            error = null
            scanner.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setPrompt("Scan a Lightning invoice to review it")
                    .setOrientationLocked(false)
                    .setBarcodeImageEnabled(false)
                    .setBeepEnabled(false)
            )
        },
    ) {
        Text("Scan invoice")
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}
