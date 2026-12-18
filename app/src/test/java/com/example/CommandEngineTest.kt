package com.example

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import com.example.command.AdjustDirection
import com.example.command.AppAndContactResolver
import com.example.command.CommandParser
import com.example.command.ConfirmableAction
import com.example.command.ContactMatch
import com.example.command.DeviceActionExecutor
import com.example.command.ExecutionResult
import com.example.command.InstalledAppInfo
import com.example.command.IntentAction
import com.example.command.MediaControlType
import com.example.command.ParsedCommand
import com.example.command.SettingTarget
import com.example.data.LocalKeyStore
import com.example.data.SunmixOptions
import com.example.data.SunmixTab
import com.example.ui.theme.OrbPresets
import com.example.ui.theme.SunmixThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CommandEngineTest {

    private val sampleInstalledApps = listOf(
        InstalledAppInfo("WhatsApp", "com.whatsapp", "com.whatsapp.Main"),
        InstalledAppInfo("YouTube", "com.google.android.youtube", "com.google.android.youtube.HomeActivity"),
        InstalledAppInfo("Spotify", "com.spotify.music", "com.spotify.music.MainActivity"),
        InstalledAppInfo("Instagram", "com.instagram.android", "com.instagram.android.Main"),
        InstalledAppInfo("Telegram", "org.telegram.messenger", "org.telegram.ui.LaunchActivity"),
        InstalledAppInfo("Maps", "com.google.android.apps.maps", "com.google.android.maps.MapsActivity"),
    )

    // --- 1. WhatsApp Open vs Messaging Bug Regression ---

    @Test
    fun `whatsapp open karo opens WhatsApp and never triggers SMS`() {
        val cases = listOf(
            "WhatsApp open karo",
            "whatsapp kholo",
            "open WhatsApp",
            "please launch WhatsApp",
            "WhatsApp khol do",
            "whats app open karo",
        )
        for (input in cases) {
            val parsed = CommandParser.parseFastPath(input, sampleInstalledApps)
            assertEquals("Failed for '$input'", IntentAction.OPEN_APP, parsed?.action)
            assertEquals("Failed app for '$input'", "WhatsApp", parsed?.appQuery)
            assertNull("messageBody must be null for '$input'", parsed?.messageBody)
        }
    }

    @Test
    fun `sanitizer rescues misclassified SEND_MESSAGE with open karo body back to OPEN_APP`() {
        val badModelOutput = ParsedCommand(
            action = IntentAction.SEND_MESSAGE,
            rawText = "WhatsApp open karo",
            appQuery = "WhatsApp",
            messageBody = "open karo",
            confidence = 0.6f,
            parserSource = "gemini_nlu",
        )
        val fixed = CommandParser.sanitizeCommand("WhatsApp open karo", badModelOutput, sampleInstalledApps)
        assertEquals(IntentAction.OPEN_APP, fixed.action)
        assertEquals("WhatsApp", fixed.appQuery)
        assertNull(fixed.messageBody)
    }

    @Test
    fun `uninstalled app open command still classifies as OPEN_APP not SMS`() {
        val parsed = CommandParser.parseFastPath("Signal open karo", sampleInstalledApps)
        assertEquals(IntentAction.OPEN_APP, parsed?.action)
        assertEquals("signal", parsed?.appQuery?.lowercase())
    }

    // --- 2. YouTube / Media Play & Search (English, Hinglish, Devanagari) ---

    @Test
    fun `youtube play and search commands strip command words and preserve song titles`() {
        val playCases = listOf(
            Triple("YouTube pe Alpha Beta song chalao", "YouTube", "Alpha Beta"),
            Triple("play Midnight Rain on YouTube", "YouTube", "Midnight Rain"),
            Triple("YouTube open karo aur Tum Aur Main chalao", "YouTube", "Tum Aur Main"),
            Triple("River Flow Spotify pe lagao", "Spotify", "River Flow"),
            Triple("play Starlight on Spotify", "Spotify", "Starlight"),
        )
        for ((input, expectedApp, expectedQuery) in playCases) {
            val parsed = CommandParser.parseFastPath(input, sampleInstalledApps)
            assertEquals("Wrong action for '$input'", IntentAction.MEDIA_PLAY, parsed?.action)
            assertEquals("Wrong app for '$input'", expectedApp, parsed?.appQuery)
            assertEquals("Wrong query for '$input'", expectedQuery, parsed?.query)
        }

        val searchCases = listOf(
            Triple("search Kotlin Compose tutorial on YouTube", "YouTube", "Kotlin Compose tutorial"),
            Triple("YouTube par street food search karo", "YouTube", "street food"),
        )
        for ((input, expectedApp, expectedQuery) in searchCases) {
            val parsed = CommandParser.parseFastPath(input, sampleInstalledApps)
            assertEquals("Wrong action for '$input'", IntentAction.MEDIA_SEARCH, parsed?.action)
            assertEquals("Wrong app for '$input'", expectedApp, parsed?.appQuery)
            assertEquals("Wrong query for '$input'", expectedQuery, parsed?.query)
        }
    }

    @Test
    fun `speech candidate ranker recovers hypothesis preserving installed app name`() {
        val hypotheses = listOf(
            "pe ocean waves chalao",
            "YouTube pe ocean waves chalao",
            "ocean waves",
        )
        val best = CommandParser.selectBestCandidate(hypotheses, sampleInstalledApps)
        assertEquals("YouTube pe ocean waves chalao", best)
    }

    @Test
    fun `fuzzy installed app detection handles split words and typos`() {
        val youTube = AppAndContactResolver.findMentionedApps("you tube pe acoustic guitar chalao", sampleInstalledApps)
        assertEquals("YouTube", youTube.firstOrNull()?.first?.label)

        val insta = AppAndContactResolver.findBestApp("instgram", sampleInstalledApps)
        assertTrue(insta is AppAndContactResolver.AppMatchResult.Unique)
        assertEquals("Instagram", (insta as AppAndContactResolver.AppMatchResult.Unique).app.label)
    }

    // --- 3. Messaging & Calling ---

    @Test
    fun `messaging extracts recipient app and clean body without command words`() {
        val p1 = CommandParser.parseFastPath("Rahul ko WhatsApp pe message bhejo hello kaise ho", sampleInstalledApps)
        assertEquals(IntentAction.SEND_MESSAGE, p1?.action)
        assertEquals("rahul", p1?.contactQuery?.lowercase())
        assertEquals("WhatsApp", p1?.appQuery)
        assertEquals("hello kaise ho", p1?.messageBody)

        val p2 = CommandParser.parseFastPath("send message to Ananya on WhatsApp saying reaching in 10 minutes", sampleInstalledApps)
        assertEquals(IntentAction.SEND_MESSAGE, p2?.action)
        assertEquals("Ananya", p2?.contactQuery)
        assertEquals("WhatsApp", p2?.appQuery)
        assertEquals("reaching in 10 minutes", p2?.messageBody)

        val p3 = CommandParser.parseFastPath("WhatsApp par Kabir ko hi bhejo", sampleInstalledApps)
        assertEquals(IntentAction.SEND_MESSAGE, p3?.action)
        assertEquals("kabir", p3?.contactQuery?.lowercase())
        assertEquals("WhatsApp", p3?.appQuery)
        assertEquals("hi", p3?.messageBody)

        val incomplete = CommandParser.parseFastPath("message bhejo", sampleInstalledApps)
        assertEquals(IntentAction.CLARIFY, incomplete?.action)
    }

    @Test
    fun `calling recognizes contact names and phone digits in English and Hinglish`() {
        val byNameEn = CommandParser.parseFastPath("call Priya", sampleInstalledApps)
        assertEquals(IntentAction.CALL_CONTACT, byNameEn?.action)
        assertEquals("priya", byNameEn?.contactQuery?.lowercase())

        val byNameHi = CommandParser.parseFastPath("Mummy ko phone lagao", sampleInstalledApps)
        assertEquals(IntentAction.CALL_CONTACT, byNameHi?.action)
        assertEquals("mummy", byNameHi?.contactQuery?.lowercase())

        val byNumber = CommandParser.parseFastPath("dial 9876543210", sampleInstalledApps)
        assertEquals(IntentAction.CALL_CONTACT, byNumber?.action)
        assertEquals("9876543210", byNumber?.phoneNumber)
    }

    // --- 4. Alarms, Timers, Volume, Brightness, Media Controls, Settings ---

    @Test
    fun `alarms and timers parse correctly and clarify when missing time`() {
        val morning = CommandParser.parseFastPath("subah 6:30 ka alarm lagao", sampleInstalledApps)
        assertEquals(IntentAction.SET_ALARM, morning?.action)
        assertEquals(6, morning?.hour)
        assertEquals(30, morning?.minute)

        val evening = CommandParser.parseFastPath("shaam 7 baje alarm lagao", sampleInstalledApps)
        assertEquals(IntentAction.SET_ALARM, evening?.action)
        assertEquals(19, evening?.hour)
        assertEquals(0, evening?.minute)

        val missingAlarm = CommandParser.parseFastPath("alarm lagao", sampleInstalledApps)
        assertEquals(IntentAction.CLARIFY, missingAlarm?.action)

        val timer = CommandParser.parseFastPath("5 minute ka timer lagao", sampleInstalledApps)
        assertEquals(IntentAction.SET_TIMER, timer?.action)
        assertEquals(300, timer?.durationSeconds)

        val secTimer = CommandParser.parseFastPath("set a timer for 30 seconds", sampleInstalledApps)
        assertEquals(IntentAction.SET_TIMER, secTimer?.action)
        assertEquals(30, secTimer?.durationSeconds)
    }

    @Test
    fun `volume brightness media controls and settings parse accurately`() {
        val volUp = CommandParser.parseFastPath("awaz badhao", sampleInstalledApps)
        assertEquals(IntentAction.ADJUST_VOLUME, volUp?.action)
        assertEquals(AdjustDirection.UP, volUp?.adjustDirection)

        val volSet = CommandParser.parseFastPath("volume 60 percent karo", sampleInstalledApps)
        assertEquals(IntentAction.ADJUST_VOLUME, volSet?.action)
        assertEquals(AdjustDirection.SET, volSet?.adjustDirection)
        assertEquals(60, volSet?.levelPercent)

        val brightDown = CommandParser.parseFastPath("brightness kam karo", sampleInstalledApps)
        assertEquals(IntentAction.ADJUST_BRIGHTNESS, brightDown?.action)
        assertEquals(AdjustDirection.DOWN, brightDown?.adjustDirection)

        val pause = CommandParser.parseFastPath("please stop music", sampleInstalledApps)
        assertEquals(IntentAction.MEDIA_CONTROL, pause?.action)
        assertEquals(MediaControlType.STOP, pause?.mediaControl)

        val next = CommandParser.parseFastPath("agla gaana", sampleInstalledApps)
        assertEquals(IntentAction.MEDIA_CONTROL, next?.action)
        assertEquals(MediaControlType.NEXT, next?.mediaControl)

        val wifi = CommandParser.parseFastPath("wifi settings kholo", sampleInstalledApps)
        assertEquals(IntentAction.OPEN_SETTINGS, wifi?.action)
        assertEquals(SettingTarget.WIFI, wifi?.settingTarget)

        val bt = CommandParser.parseFastPath("bluetooth on karo", sampleInstalledApps)
        assertEquals(IntentAction.OPEN_SETTINGS, bt?.action)
        assertEquals(SettingTarget.BLUETOOTH, bt?.settingTarget)
    }

    @Test
    fun `navigation maps web search and chat stay distinct`() {
        val maps = CommandParser.parseFastPath("Jaipur ka rasta dikhao", sampleInstalledApps)
        assertEquals(IntentAction.NAVIGATE_MAPS, maps?.action)
        assertEquals("Jaipur", maps?.query)

        val web = CommandParser.parseFastPath("Google pe Android Compose search karo", sampleInstalledApps)
        assertEquals(IntentAction.WEB_SEARCH, web?.action)
        assertEquals("Android Compose", web?.query)

        val chat = CommandParser.parseStructural("What is the speed of light?", sampleInstalledApps)
        assertEquals(IntentAction.CHAT, chat?.action)

        val tab = CommandParser.parseFastPath("open chat screen", sampleInstalledApps)
        assertEquals(IntentAction.NAVIGATE_TAB, tab?.action)
        assertEquals(SunmixTab.CHAT, tab?.targetTab)
    }

    // --- 5. Hindi Devanagari Transliteration ---

    @Test
    fun `devanagari app names and commands transliterate cleanly for matching`() {
        val norm = AppAndContactResolver.normalizeText("व्हाट्सएप खोलो")
        assertTrue("Expected transliterated output, got '$norm'", norm.contains("kholo"))
    }

    // --- 6. Real DeviceActionExecutor Verification Tests (Robolectric) ---

    @Test
    fun `executor verifies volume change on real AudioManager`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = AppAndContactResolver(context)
        val executor = DeviceActionExecutor(context, resolver)
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)

        val res = executor.execute(
            ParsedCommand(
                action = IntentAction.ADJUST_VOLUME,
                rawText = "volume 50 percent",
                adjustDirection = AdjustDirection.SET,
                levelPercent = 50,
            )
        )
        assertTrue("Expected Executed result, got $res", res is ExecutionResult.Executed)
        val after = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        assertNotEquals("Volume should have changed from 0 (max=$max)", 0, after)
    }

    @Test
    fun `executor never launches unrelated app when requested app is missing`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = AppAndContactResolver(context)
        val executor = DeviceActionExecutor(context, resolver)

        val res = executor.execute(
            ParsedCommand(
                action = IntentAction.OPEN_APP,
                rawText = "NonExistentAppXYZ open karo",
                appQuery = "NonExistentAppXYZ",
            )
        )
        assertTrue("Expected honest failure for uninstalled app, got $res", res is ExecutionResult.Failed)
        assertNull(Shadows.shadowOf(context as android.app.Application).nextStartedActivity)
    }

    @Test
    fun `executor requires confirmation before calling explicit number and permission for contact name`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val resolver = AppAndContactResolver(context)
        val executor = DeviceActionExecutor(context, resolver)

        val confirmRes = executor.execute(
            ParsedCommand(
                action = IntentAction.CALL_CONTACT,
                rawText = "call 9876543210",
                phoneNumber = "9876543210",
            )
        )
        assertTrue(confirmRes is ExecutionResult.NeedsConfirmation)
        val confirm = (confirmRes as ExecutionResult.NeedsConfirmation).action
        assertTrue(confirm is ConfirmableAction.PlaceCall)

        val permRes = executor.execute(
            ParsedCommand(
                action = IntentAction.CALL_CONTACT,
                rawText = "call Aarav",
                contactQuery = "Aarav",
            )
        )
        assertTrue(permRes is ExecutionResult.PermissionRequired)
        assertEquals(Manifest.permission.READ_CONTACTS, (permRes as ExecutionResult.PermissionRequired).permission)
    }

    @Test
    fun `executor resolves and launches installed app intent`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = Shadows.shadowOf(context.packageManager)
        val launchIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage("com.fake.testapp")
            setClassName("com.fake.testapp", "com.fake.testapp.MainActivity")
        }
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = "com.fake.testapp"
                name = "com.fake.testapp.MainActivity"
                nonLocalizedLabel = "TestMessenger"
            }
        }
        pm.addResolveInfoForIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), resolveInfo)
        pm.addResolveInfoForIntent(launchIntent, resolveInfo)

        val resolver = AppAndContactResolver(context)
        val executor = DeviceActionExecutor(context, resolver)
        val res = executor.execute(
            ParsedCommand(
                action = IntentAction.OPEN_APP,
                rawText = "TestMessenger open karo",
                appQuery = "TestMessenger",
            )
        )
        assertTrue("Expected Executed result, got $res", res is ExecutionResult.Executed)
        val started = Shadows.shadowOf(context as android.app.Application).nextStartedActivity
        assertEquals("com.fake.testapp", started?.`package` ?: started?.component?.packageName)
    }

    // --- 7. Final Update Regression Tests ---

    @Test
    fun `hindi contact matching returns only Nepali and excludes unrelated contacts`() {
        val contacts = listOf(
            ContactMatch("Nepali", "9876543210"),
            ContactMatch("nepali", "+91 9876543210"),
            ContactMatch("VASHU", "9123456789"),
            ContactMatch("PRIYA", "9988776655"),
        )

        val hindiQueryMatches = AppAndContactResolver.filterAndRankContacts("नेपाली", contacts)
        assertEquals("Expected exactly 1 deduplicated match for नेपाली, got $hindiQueryMatches", 1, hindiQueryMatches.size)
        assertEquals("Nepali", hindiQueryMatches.first().displayName)

        val englishQueryMatches = AppAndContactResolver.filterAndRankContacts("Nepali", contacts)
        assertEquals(1, englishQueryMatches.size)
        assertEquals("Nepali", englishQueryMatches.first().displayName)

        val ambiguousContacts = listOf(
            ContactMatch("Rahul Sharma", "9000000001"),
            ContactMatch("Rahul Verma", "9000000002"),
            ContactMatch("VASHU", "9123456789"),
        )
        val tieMatches = AppAndContactResolver.filterAndRankContacts("Rahul", ambiguousContacts)
        assertEquals(2, tieMatches.size)
        assertTrue(tieMatches.none { it.displayName == "VASHU" })
    }

    @Test
    fun `devanagari whatsapp command preserves recipient and Hi message body`() {
        val parsed = CommandParser.parseFastPath(
            "WhatsApp पर नेपाली को Hi message भेजो.",
            sampleInstalledApps,
        )
        assertEquals(IntentAction.SEND_MESSAGE, parsed?.action)
        assertEquals("WhatsApp", parsed?.appQuery)
        assertEquals("Hi", parsed?.messageBody)
        assertTrue("Recipient should contain नेपाली/nepali, got ${parsed?.contactQuery}", !parsed?.contactQuery.isNullOrBlank())
        val match = AppAndContactResolver.filterAndRankContacts(
            parsed?.contactQuery.orEmpty(),
            listOf(
                ContactMatch("Nepali", "9876543210"),
                ContactMatch("VASHU", "9123456789"),
                ContactMatch("PRIYA", "9988776655"),
            ),
        )
        assertEquals(1, match.size)
        assertEquals("Nepali", match.first().displayName)
    }

    @Test
    fun `youtube video id extractor finds valid playable id`() {
        val html = """{"contents":{"videoRenderer":{"videoId":"dQw4w9WgXcQ","title":{"runs":[{"text":"Test"}]}}}}"""
        assertEquals("dQw4w9WgXcQ", DeviceActionExecutor.extractFirstYouTubeVideoId(html))
        assertNull(DeviceActionExecutor.extractFirstYouTubeVideoId("<html><body>no videos</body></html>"))
    }

    @Test
    fun `conversation styles default to Adaptive and migrate legacy values`() {
        assertEquals("Adaptive", SunmixOptions.DEFAULT_CONVERSATION_STYLE)
        assertEquals(
            listOf("Adaptive", "Natural", "Warm", "Friendly", "Playful", "Professional", "Calm", "Direct"),
            SunmixOptions.emotions,
        )
        assertEquals("Natural", SunmixOptions.normalizeConversationStyle("Neutral"))
        assertEquals("Warm", SunmixOptions.normalizeConversationStyle("Pyaar se (Warm)"))
        assertEquals("Playful", SunmixOptions.normalizeConversationStyle("Hasi-Muskan"))
        assertEquals("Playful", SunmixOptions.normalizeConversationStyle("Jalan (Tease)"))
        assertEquals("Direct", SunmixOptions.normalizeConversationStyle("Gussa (Firm)"))
        assertEquals("Adaptive", SunmixOptions.normalizeConversationStyle(null))
        assertEquals("Adaptive", SunmixOptions.normalizeConversationStyle("unknown_legacy"))
    }

    @Test
    fun `white and gold theme and solar_gold orb are defaults and persist synchronously`() {
        assertEquals(SunmixThemeMode.WHITE, SunmixThemeMode.fromStored(null))
        assertEquals(SunmixThemeMode.WHITE, SunmixThemeMode.fromStored(""))
        assertEquals(SunmixThemeMode.BLACK, SunmixThemeMode.fromStored("BLACK"))
        assertEquals("solar_gold", OrbPresets.default.id)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = LocalKeyStore(context)
        assertEquals("WHITE", store.getThemeMode())
        assertEquals("solar_gold", store.getOrbId())
        assertEquals("Adaptive", store.getConversationStyle())

        store.saveThemeMode("BLACK")
        store.saveOrbId("cyber_cyan")
        store.saveConversationStyle("Warm")

        val reloaded = LocalKeyStore(context)
        assertEquals("BLACK", reloaded.getThemeMode())
        assertEquals("cyber_cyan", reloaded.getOrbId())
        assertEquals("Warm", reloaded.getConversationStyle())
    }
}
