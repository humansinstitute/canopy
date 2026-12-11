package com.wingman.canopy

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Grapheme handling uses the platform's ICU-backed BreakIterator, so check it on the device, not only the JVM. */
@RunWith(AndroidJUnit4::class)
class EmojiDeviceTest {
    @Test
    fun singleEmojiOnAndroid() {
        listOf("🔥", "❤️", "👍🏽", "👩‍👩‍👧‍👦", "🧑🏿‍🚀", "🏳️‍🌈", "🇦🇺", "🇯🇵", "🏴󠁧󠁢󠁳󠁣󠁴󠁿", "#️⃣", "1️⃣", "🫡", "☕", "🦩").forEach {
            assertTrue("expected one emoji on Android ${android.os.Build.VERSION.SDK_INT}: $it", isSingleEmoji(it))
        }
        listOf("", "a", "hi", "🔥🔥", "🇦🇺🇯🇵", "+", ":party:", "1", "👍 ok").forEach {
            assertFalse("expected rejection: $it", isSingleEmoji(it))
        }
        assertEquals(1, graphemeCount("👩‍👩‍👧‍👦"))
        assertEquals(2, graphemeCount("🇦🇺🇯🇵"))
    }
}
