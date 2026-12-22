package com.wingman.canopy

import android.content.*
import android.graphics.Bitmap
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntSize
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import coil3.imageLoader
import coil3.request.*
import coil3.toBitmap
import java.io.File
import kotlinx.coroutines.*

class ImageClipboardProvider : FileProvider()

@Composable
fun NoteImage(url: String, description: String, modifier: Modifier, open: (() -> Unit)? = null, onError: () -> Unit = {}) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember(url) { mutableStateOf(false) }
    var busy by remember(url) { mutableStateOf(false) }
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        val next = (scale * zoom).coerceIn(1f, 6f)
        val moved = offset * (next / scale) + pan
        val x = size.width * (next - 1) / 2
        val y = size.height * (next - 1) / 2
        offset = Offset(moved.x.coerceIn(-x, x), moved.y.coerceIn(-y, y))
        scale = next
    }
    val viewport = if (open != null) modifier else modifier.clipToBounds()
        .onSizeChanged { size = it }
        .transformable(state = transform, canPan = { scale > 1f })
        .semantics { stateDescription = "Zoom ${(scale * 100).toInt()}%" }

    AsyncImage(
        url, description,
        viewport.combinedClickable(
            onClick = { open?.invoke() ?: run { scale = 1f; offset = Offset.Zero } },
            onClickLabel = if (open == null) "Reset zoom" else "View image",
            onLongClickLabel = "Image options",
            onLongClick = { if (!busy) menu = true },
        ).graphicsLayer {
            scaleX = scale
            scaleY = scale
            translationX = offset.x
            translationY = offset.y
        },
        contentScale = if (open == null) ContentScale.Fit else ContentScale.Crop,
        onError = { onError() },
    )

    fun export(save: Boolean) {
        menu = false
        busy = true
        scope.launch(Dispatchers.Main.immediate) {
            val message = try {
                exportImage(context, url, save)
                if (save) "Saved to Pictures/Canopy" else "Image copied"
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (save) "Could not save image" else "Could not copy image"
            } finally {
                busy = false
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    if (menu) AlertDialog(
        onDismissRequest = { menu = false },
        title = { Text("Image options") },
        confirmButton = { TextButton(onClick = { export(true) }) { Text("Save to Photos") } },
        dismissButton = { TextButton(onClick = { export(false) }) { Text("Copy image") } },
    )
}

private suspend fun exportImage(context: Context, url: String, save: Boolean) {
    val resolver = context.contentResolver
    val clipboardUri = withContext(Dispatchers.IO) {
        // Export a still frame without the viewer crop or overlays, using the app's image loader.
        val request = ImageRequest.Builder(context).data(url).allowHardware(false).size(3072, 3072)
            .precision(coil3.size.Precision.INEXACT).build()
        val bitmap = (context.imageLoader.execute(request) as SuccessResult).image.toBitmap()
        fun write(stream: java.io.OutputStream) = stream.use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        if (save) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "Canopy-${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Canopy")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = checkNotNull(resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values))
            try {
                write(checkNotNull(resolver.openOutputStream(uri)))
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                check(resolver.update(uri, values, null, null) == 1)
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
            null
        } else {
            val dir = File(context.cacheDir, "clipboard").apply { mkdirs() }
            dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }?.forEach { it.delete() }
            val file = File.createTempFile("image-", ".png", dir)
            write(file.outputStream())
            FileProvider.getUriForFile(context, "${context.packageName}.images", file)
        }
    }
    if (clipboardUri != null) context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newUri(resolver, "Canopy image", clipboardUri))
}
