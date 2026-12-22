@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.wingman.canopy

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*

import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.media3.common.MediaItem
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import androidx.navigation.compose.*
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter

fun qrBitmap(uri: String): Bitmap {
    val matrix = MultiFormatWriter().encode(uri, BarcodeFormat.QR_CODE, 512, 512)
    return Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888).apply {
        for (y in 0 until 512) for (x in 0 until 512) setPixel(
            x,
            y,
            if (matrix[x, y]) android.graphics.Color.BLACK
            else android.graphics.Color.WHITE,
        )
    }
}

@Composable
fun ShareProfile(model: CanopyModel, key: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val uri = "nostr:${npub(key)}"
    val bitmap = remember(key) { qrBitmap(uri) }
    FullDialog("Share ${model.name(key)}", onClose) {
        Image(
            bitmap.asImageBitmap(),
            "Profile QR code",
            Modifier.fillMaxWidth().aspectRatio(1f).background(Color.White).padding(16.dp),
        )
        Text(npub(key))
        Button(colors = filledButton(), onClick = { share(context, profileUrl(key)) }) { Text("Share public profile link") }
        OutlinedButton(onClick = { copy(context, profileUrl(key)) }) { Text("Copy profile link") }
        OutlinedButton(onClick = { copy(context, uri) }) { Text("Copy Nostr reference") }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun MediaViewer(url: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val video =
        Regex("\\.(mp4|webm|mov|m3u8)(\\?.*)?$", RegexOption.IGNORE_CASE).containsMatchIn(url)

    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    val player =
        remember(url, lifecycle) {
            if (video && safeHttps(url))
                ExoPlayer.Builder(context)
                    .setMediaSourceFactory(
                        androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                            androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(
                                (context.applicationContext as CanopyApplication)
                                    .dependencies
                                    .http
                                    .newBuilder()
                                    .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
                                    .build()
                            )
                        )
                    )
                    .build()
                    .apply {
                        setMediaItem(MediaItem.fromUri(url))
                        prepare()
                        playWhenReady = true
                    }
            else null
        }
    var playbackError by remember(url) { mutableStateOf<String?>(null) }
    var firstFrame by remember(url) { mutableStateOf(false) }
    DisposableEffect(player, lifecycle) {
        val observer =
            androidx.lifecycle.LifecycleEventObserver { _, event ->
                if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) player?.pause()
            }
        val listener =
            object : androidx.media3.common.Player.Listener {
                override fun onRenderedFirstFrame() {
                    firstFrame = true
                }

                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    playbackError = "Video could not be played. Check the source or connection."
                }
            }
        lifecycle.addObserver(observer)
        player?.addListener(listener)
        onDispose {
            lifecycle.removeObserver(observer)
            player?.removeListener(listener)
            player?.release()
        }
    }
    Lightbox(onClose) {
        if (!safeHttps(url)) Text("Untrusted media URL was rejected.", color = Color.White)
        else {
            if (player != null) {
                AndroidView(
                    factory = { PlayerView(it) },
                    update = { it.player = player },
                    modifier = Modifier.fillMaxSize(),
                    onRelease = { it.player = null },
                )
                if (!firstFrame && playbackError == null) Text("Loading video…", color = Color.White)
                playbackError?.let {
                    TextButton(onClick = {
                        playbackError = null
                        player.prepare()
                        player.play()
                    }) { Text("$it Retry video", color = Color.White) }
                }
            } else {
                var failed by remember(url) { mutableStateOf(false) }
                NoteImage(url, "Full-size image", Modifier.fillMaxSize(), onError = { failed = true })
                if (failed) Text("Image could not load.", color = Color.White)
            }
            TextButton(
                onClick = { external(context, url) {} },
                modifier = Modifier.align(Alignment.TopStart).safeDrawingPadding().background(Color.Black.copy(alpha = .55f)),
            ) { Text("Open source in browser", color = Color.White) }
        }
    }
}

@Composable
internal fun Lightbox(onClose: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val view = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(view) {
            val window = (view.parent as androidx.compose.ui.window.DialogWindowProvider).window
            val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
            bars.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            onDispose { /* The dialog owns this window. */ }
        }
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            content()
            IconButton(
                onClick = onClose,
                modifier = Modifier.align(Alignment.TopEnd).safeDrawingPadding().background(Color.Black.copy(alpha = .55f)),
            ) { Icon(Icons.Outlined.Close, "Close viewer", tint = Color.White) }
        }
    }
}
