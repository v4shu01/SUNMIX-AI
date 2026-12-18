package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.command.AppAndContactResolver
import com.example.command.ContactMatch
import com.example.command.DeviceActionExecutor
import com.example.command.ExecutionResult
import com.example.command.IntentAction
import com.example.command.ParsedCommand
import com.example.command.WakeWordDetector
import com.example.data.LocalKeyStore
import com.example.data.MemoryItem
import com.example.data.SunmixAiService
import com.example.data.SunmixOptions
import com.example.service.SunmixNotificationReplyService
import com.example.service.SunmixVoiceBridge
import com.example.viewmodel.ConfirmationDecision
import com.example.viewmodel.SunmixViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SunmixUpgradeTest {

    @Test
    fun `wake word detector requires explicit Sunmix wake word and rejects standalone greetings`() {
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("Hey Sunmix"))
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("Hello Sunmix"))
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("Wake Up Sunmix"))
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("Okay Sunmix"))
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("Sunmix"))
        assertEquals(WakeWordDetector.WakeMatch.WakeOnly, WakeWordDetector.detect("सनमिक्स"))

        // Standalone casual greetings must NOT false-trigger wake detection
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("Hi"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("Hii"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("Hey"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("Hello"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("हेलो"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("हाय"))
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, WakeWordDetector.detect("हे"))

        val embedded = WakeWordDetector.detect("WhatsApp open karo Sunmix")
        assertTrue(embedded is WakeWordDetector.WakeMatch.WakeWithCommand)
        assertEquals("WhatsApp open karo", (embedded as WakeWordDetector.WakeMatch.WakeWithCommand).command)

        val prefixed = WakeWordDetector.detect("SUNMIX, YouTube par Kesariya bajao")
        assertTrue(prefixed is WakeWordDetector.WakeMatch.WakeWithCommand)
        assertEquals("YouTube par Kesariya bajao", (prefixed as WakeWordDetector.WakeMatch.WakeWithCommand).command)

        val hindiCmd = WakeWordDetector.detect("सनमिक्स YouTube खोलो")
        assertTrue(hindiCmd is WakeWordDetector.WakeMatch.WakeWithCommand)
        assertEquals("YouTube खोलो", (hindiCmd as WakeWordDetector.WakeMatch.WakeWithCommand).command)

        val unrelated = WakeWordDetector.detect("Today is raining heavily outside")
        assertEquals(WakeWordDetector.WakeMatch.NoMatch, unrelated)
    }

    @Test
    fun `canonical phone key deduplicates Google SIM device and WhatsApp contact duplicates`() {
        assertEquals("9876543210", AppAndContactResolver.canonicalPhoneKey("+91 98765 43210"))
        assertEquals("9876543210", AppAndContactResolver.canonicalPhoneKey("0091-9876543210"))
        assertEquals("9876543210", AppAndContactResolver.canonicalPhoneKey("09876543210"))
        assertEquals("9876543210", AppAndContactResolver.canonicalPhoneKey("9876543210"))

        val duplicates = listOf(
            ContactMatch("nepali sim", "09876543210"),
            ContactMatch("Nepali", "+91 98765 43210"),
            ContactMatch("Nepali WA", "0091-9876543210"),
            ContactMatch("nepali", "9876543210"),
            ContactMatch("Priya", "+91 99999 88888"),
        )
        val matched = AppAndContactResolver.filterAndRankContacts("नेपाली", duplicates)
        assertEquals(1, matched.size)
        assertEquals("Nepali", matched.first().displayName)
    }

    @Test
    fun `default voice is expressive female Diya and persists synchronously`() {
        assertEquals("Diya (Calm)", SunmixOptions.DEFAULT_VOICE)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LocalKeyStore(context)
        assertEquals("Diya (Calm)", store.getVoiceProfile())

        store.saveVoiceProfile("Meera (Soft)")
        assertEquals("Meera (Soft)", LocalKeyStore(context).getVoiceProfile())
    }

    @Test
    fun `system prompt bans boilerplate supports Marathi and keeps creator identity`() {
        val service = SunmixAiService()
        val prompt = service.buildSystemPrompt(
            emotion = "Adaptive",
            voice = "Diya (Calm)",
            memories = listOf(MemoryItem(id = "seed", content = "Creator: Vishal Sahani")),
            voiceMode = true,
        )
        assertTrue(prompt.contains("Vishal Sahani"))
        assertTrue(prompt.contains("Marathi"))
        assertTrue(prompt.contains("Main aapki kya madad kar sakti hoon?"))
        assertTrue(prompt.contains("Aur kya madad chahiye?"))
        assertTrue(prompt.contains("How can I help you?"))
        assertTrue(prompt.contains("humor, sarcasm"))
        assertTrue(prompt.contains("Never pretend to be a human"))
    }

    @Test
    fun `whatsapp confirmation honestly states manual tap on Send is required`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = Shadows.shadowOf(context.packageManager)
        val waResolve = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.whatsapp"
                name = "com.whatsapp.Main"
                nonLocalizedLabel = "WhatsApp"
            }
        }
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), waResolve)

        val resolver = AppAndContactResolver(context)
        val executor = DeviceActionExecutor(context, resolver)
        val result = executor.execute(
            ParsedCommand(
                action = IntentAction.SEND_MESSAGE,
                rawText = "WhatsApp 9876543210 ko Hi bhejo",
                appQuery = "WhatsApp",
                phoneNumber = "9876543210",
                messageBody = "Hi",
            )
        )
        assertTrue(result is ExecutionResult.NeedsConfirmation)
        val spoken = (result as ExecutionResult.NeedsConfirmation).spokenPrompt
        assertTrue("Expected honest manual-Send wording, got: $spoken", spoken.contains("tap Send"))
    }

    @Test
    fun `spoken confirmation parses Hindi English Hinglish and Marathi approve and decline`() {
        assertEquals(ConfirmationDecision.APPROVE, SunmixViewModel.parseSpokenConfirmation("Haan, bhej do"))
        assertEquals(ConfirmationDecision.APPROVE, SunmixViewModel.parseSpokenConfirmation("Yes send it"))
        assertEquals(ConfirmationDecision.APPROVE, SunmixViewModel.parseSpokenConfirmation("पाठव"))
        assertEquals(ConfirmationDecision.APPROVE, SunmixViewModel.parseSpokenConfirmation("हाँ भेज दो"))

        assertEquals(ConfirmationDecision.DECLINE, SunmixViewModel.parseSpokenConfirmation("Nahi mat bhejo"))
        assertEquals(ConfirmationDecision.DECLINE, SunmixViewModel.parseSpokenConfirmation("Cancel"))
        assertEquals(ConfirmationDecision.DECLINE, SunmixViewModel.parseSpokenConfirmation("नको"))
        assertEquals(ConfirmationDecision.DECLINE, SunmixViewModel.parseSpokenConfirmation("No"))

        assertEquals(ConfirmationDecision.OTHER, SunmixViewModel.parseSpokenConfirmation("YouTube par Kesariya chalao"))
    }

    @Test
    fun `youtube best video matcher prefers matching full song over unrelated shorts`() {
        val fakeHtml = """
            {"videoRenderer":{"videoId":"SHORT000001","title":{"runs":[{"text":"Funny cat reaction #shorts"}]}}}
            {"videoRenderer":{"videoId":"KESARIYA123","title":{"runs":[{"text":"Kesariya - Official Audio Song | Brahmastra"}]}}}
            {"videoRenderer":{"videoId":"OTHER999999","title":{"runs":[{"text":"Random Guitar Cover"}]}}}
        """.trimIndent()
        assertEquals("KESARIYA123", DeviceActionExecutor.extractBestYouTubeVideoId(fakeHtml, "Kesariya song"))
    }

    @Test
    fun `screen vision routing handles visual queries beyond CHAT`() {
        assertTrue(SunmixViewModel.shouldUseScreenVision("Yeh button kya karta hai?", IntentAction.CHAT))
        assertTrue(SunmixViewModel.shouldUseScreenVision("Open this setting on screen", IntentAction.OPEN_SETTINGS))
        assertTrue(SunmixViewModel.shouldUseScreenVision("Fix error visible here", IntentAction.APP_ACTION))
        assertTrue(!SunmixViewModel.shouldUseScreenVision("Open WhatsApp", IntentAction.OPEN_APP))
    }

    @Test
    fun `screen share frame freshness rejects stale and protected frames`() {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val t0 = 100_000L
        SunmixVoiceBridge.storeScreenFrame(bitmap, isProtected = false, capturedAtMs = t0)
        assertNotNull(SunmixVoiceBridge.getLatestFreshScreenFrame(nowMs = t0 + 5_000L))
        assertNull(SunmixVoiceBridge.getLatestFreshScreenFrame(nowMs = t0 + 20_000L))

        SunmixVoiceBridge.storeScreenFrame(bitmap, isProtected = true, capturedAtMs = t0 + 25_000L)
        assertNull(SunmixVoiceBridge.getLatestFreshScreenFrame(nowMs = t0 + 26_000L))
        SunmixVoiceBridge.clearScreenFrame()
    }

    @Test
    fun `notification reply matcher selects exact or phonetic sender and ignores unrelated`() {
        val candidates = listOf(
            SunmixNotificationReplyService.ReplyTargetCandidate("k1", "Priya Sharma", "", 1000L),
            SunmixNotificationReplyService.ReplyTargetCandidate("k2", "Nepali", "", 1500L),
            SunmixNotificationReplyService.ReplyTargetCandidate("k3", "Rohan Verma", "", 2000L),
        )
        assertEquals("k2", SunmixNotificationReplyService.matchBestCandidate("Nepali", candidates)?.key)
        assertEquals("k2", SunmixNotificationReplyService.matchBestCandidate("नेपाली", candidates)?.key)
        assertNull(SunmixNotificationReplyService.matchBestCandidate("Vikram", candidates))
    }
}
