package com.wingman.canopy

import android.Manifest
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.*

internal fun scannedInvoice(contents: String, at: Long = now()): String? =
    runCatching { LightningInvoice.parse(contents, at).invoice }.getOrNull()

internal fun scannedPayment(value: String): String? {
    val text = value.trim()
    return scannedInvoice(text) ?: runCatching {
        addressEndpoint(text)
        text.substringAfter(':').lowercase()
    }.getOrNull()
}

@Composable
fun WalletScanner(onManual: () -> Unit, onPayment: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf("") }
    var granted by remember { mutableStateOf(context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var reading by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) permission.launch(Manifest.permission.CAMERA) }
    fun accept(text: String) {
        val value = scannedPayment(text)
        if (value == null) error = "Use a Lightning address or an unexpired invoice."
        else onPayment(value)
    }
    val photo = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            reading = true
            try {
                val result = withContext(Dispatchers.IO) {
                    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize((maxOf(info.size.width, info.size.height) + 1599) / 1600)
                    }
                    val pixels = IntArray(bitmap.width * bitmap.height)
                    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                    val source = RGBLuminanceSource(bitmap.width, bitmap.height, pixels)
                    com.google.zxing.qrcode.QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source))).text
                }
                accept(result)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Couldn’t read a QR code in that image." }
            finally { reading = false }
        }
    }
    val scannerAccent = Palette.lilac
    Box(Modifier.fillMaxSize().background(Palette.surface)) {
        if (granted && !reading) {
            val view = remember { BarcodeView(context).apply {
                decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            } }
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
            LifecycleResumeEffect(view) {
                view.decodeContinuous { result -> accept(result.text) }
                view.resume()
                onPauseOrDispose { view.stopDecoding(); view.pause() }
            }
            Canvas(Modifier.align(Alignment.Center).fillMaxWidth(.72f).aspectRatio(1f)) {
                val edge = size.minDimension
                val arm = edge * .2f
                for (x in listOf(0f, edge)) for (y in listOf(0f, edge)) {
                    val pt = androidx.compose.ui.geometry.Offset(x, y)
                    drawLine(scannerAccent, pt, pt.copy(x = if (x == 0f) arm else edge - arm), 5.dp.toPx())
                    drawLine(scannerAccent, pt, pt.copy(y = if (y == 0f) arm else edge - arm), 5.dp.toPx())
                }
            }
        } else if (reading) CircularProgressIndicator(Modifier.align(Alignment.Center), color = scannerAccent)
        else TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }, modifier = Modifier.align(Alignment.Center)) {
            Text("Allow camera to scan", color = scannerAccent)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(error.ifBlank { "Scan a Lightning invoice or address" },
                Modifier.background(Color.Black.copy(alpha = .7f), RoundedCornerShape(8.dp)).padding(8.dp), color = Color.White)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth().background(Palette.raised, RoundedCornerShape(12.dp)).padding(6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = onManual) { Icon(Icons.Outlined.Keyboard, "Type payment", tint = scannerAccent) }
                IconButton(onClick = {
                    val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                    accept(clip?.getItemAt(0)?.text?.toString().orEmpty())
                }) { Icon(Icons.Outlined.ContentPaste, "Paste payment", tint = scannerAccent) }
                IconButton(onClick = {
                    runCatching { photo.launch("image/*") }.onFailure { error = "Image picker unavailable." }
                }) { Icon(Icons.Outlined.Image, "Choose QR image", tint = scannerAccent) }
            }
        }
    }
}
