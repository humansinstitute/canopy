package com.wingman.canopy

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.provider.MediaStore
import android.widget.EditText
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

class ImageActionsTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @androidx.test.filters.SdkSuppress(minSdkVersion = 31)
    @Test fun zoomCopyPasteSaveAndBack() {
        val activity = ui.activity
        val file = File.createTempFile("fixture-", ".png", activity.cacheDir)
        val bitmap = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        for (x in 200 until 400) for (y in 0 until 400) bitmap.setPixel(x, y, android.graphics.Color.RED)
        // Give each run a distinct pixel signature outside the gesture sample area.
        val signature = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        signature.forEachIndexed { x, value ->
            bitmap.setPixel(x, 399, android.graphics.Color.rgb(value.toInt() and 255, 0, 0))
        }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val url = file.toURI().toString()
        ui.runOnUiThread {
            activity.setContent {
                var show by remember { mutableStateOf(false) }
                NoteImage(url, "Inline", Modifier.size(240.dp), open = { show = true })
                if (show) FullDialog("Image viewer", { show = false }) {
                    NoteImage(url, "Full-size image", Modifier.size(320.dp))
                }
            }
        }
        val clipboard = activity.getSystemService(android.content.ClipboardManager::class.java)
        ui.runOnIdle { clipboard.clearPrimaryClip() }
        val inline = ui.onNodeWithContentDescription("Inline")
        inline.performTouchInput { longClick() }
        ui.onNodeWithText("Copy image").performClick()
        val resolver = activity.contentResolver
        ui.waitUntil(10000) { clipboard.primaryClipDescription?.label == "Canopy image" }
        ui.runOnIdle {
            val editor = EditText(activity)
            var pasted = false
            editor.setOnReceiveContentListener(arrayOf("image/*")) { _, payload ->
                val uri = payload.clip.getItemAt(0).uri
                assertEquals("image/png", resolver.getType(uri))
                resolver.openInputStream(uri)!!.use {
                    assertEquals(android.graphics.Color.BLUE, BitmapFactory.decodeStream(it).getPixel(0, 0))
                }
                pasted = true
                null
            }
            editor.onTextContextMenuItem(android.R.id.paste)
            assertTrue(pasted)
        }
        inline.performTouchInput { click() }
        val viewer = ui.onNodeWithContentDescription("Full-size image")
        viewer.performTouchInput {
            pinch(centerLeft * 0.2f + center * 0.8f, centerRight * 0.2f + center * 0.8f,
                centerLeft, centerRight)
        }
        viewer.assert(!SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Zoom 100%"))
        viewer.performTouchInput { swipe(center, center + Offset(width * 0.42f, 0f)) }
        val frame = viewer.captureToImage().asAndroidBitmap()
        val sample = frame.getPixel(frame.width * 3 / 5, frame.height / 2)
        assertTrue(android.graphics.Color.blue(sample) > android.graphics.Color.red(sample))
        viewer.performTouchInput { click() }
        viewer.assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Zoom 100%"))
        val start = System.currentTimeMillis()
        viewer.performTouchInput { longClick() }
        ui.onNodeWithText("Save to Photos").performClick()
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        try {
            ui.waitUntil(10000) {
                resolver.query(collection, arrayOf("_id", "generation_modified"),
                    "relative_path=? AND is_pending=0 AND _display_name>=? AND owner_package_name=?",
                    arrayOf("Pictures/Canopy/", "Canopy-$start", activity.packageName), null)?.use { rows ->
                    var verified: Pair<android.net.Uri, Long>? = null
                    while (rows.moveToNext()) {
                        val uri = android.content.ContentUris.withAppendedId(collection, rows.getLong(0))
                        val generation = rows.getLong(1)
                        if (generation <= 0) continue
                        val matches = try {
                            resolver.openInputStream(uri)?.use { stream ->
                                bitmap.sameAs(BitmapFactory.decodeStream(stream))
                            }
                        } catch (_: java.io.IOException) {
                            null
                        }
                        if (matches != true) continue
                        if (verified != null) return@use false // Ambiguous copies.
                        verified = uri to generation
                    }
                    val (uri, generation) = verified ?: return@use false
                    // Leave the row alone if it changed during verification.
                    resolver.delete(uri, "generation_modified=? AND owner_package_name=?",
                        arrayOf(generation.toString(), activity.packageName))
                    true
                } ?: false
            }
        } finally {
            file.delete()
        }
        UiDevice.getInstance(InstrumentationRegistry.getInstrumentation()).pressBack()
        viewer.assertDoesNotExist()
        inline.assertExists()
    }
}
