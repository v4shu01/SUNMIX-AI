package com.example.command

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlin.math.min

private const val TAG = "SunmixResolver"

/**
 * Dynamically resolves installed launchable applications and device contacts
 * without any hardcoded app lists or contact names.
 */
class AppAndContactResolver(private val context: Context) {

    @Volatile
    private var cachedApps: List<InstalledAppInfo>? = null

    @Volatile
    private var cacheTimestampMs: Long = 0L

    fun getInstalledApps(forceRefresh: Boolean = false): List<InstalledAppInfo> {
        val now = System.currentTimeMillis()
        val existing = cachedApps
        if (!forceRefresh && existing != null && (now - cacheTimestampMs) < 30_000L) {
            return existing
        }
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolved = runCatching {
            pm.queryIntentActivities(launcherIntent, 0)
        }.getOrElse { e ->
            Log.w(TAG, "Unable to query launchable apps", e)
            emptyList()
        }

        val apps = resolved.mapNotNull { info ->
            val activityInfo = info.activityInfo ?: return@mapNotNull null
            val pkg = activityInfo.packageName ?: return@mapNotNull null
            if (pkg == context.packageName) return@mapNotNull null
            val label = runCatching { info.loadLabel(pm).toString().trim() }
                .getOrDefault("")
            if (label.isBlank()) return@mapNotNull null
            InstalledAppInfo(
                label = label,
                packageName = pkg,
                activityName = activityInfo.name,
            )
        }
            .distinctBy { "${it.packageName}:${it.label.lowercase(Locale.ROOT)}" }
            .sortedBy { it.label.lowercase(Locale.ROOT) }

        cachedApps = apps
        cacheTimestampMs = now
        Log.d(TAG, "Discovered ${apps.size} installed launchable apps")
        return apps
    }

    sealed interface AppMatchResult {
        data class Unique(val app: InstalledAppInfo, val score: Double) : AppMatchResult
        data class Ambiguous(val candidates: List<InstalledAppInfo>) : AppMatchResult
        data object NotFound : AppMatchResult
    }

    fun findBestApp(
        appQuery: String,
        apps: List<InstalledAppInfo> = getInstalledApps(),
    ): AppMatchResult = Companion.findBestApp(appQuery, apps)

    fun hasContactsPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CONTACTS,
    ) == PackageManager.PERMISSION_GRANTED

    fun searchContacts(query: String): List<ContactMatch> {
        if (!hasContactsPermission()) return emptyList()
        if (query.isBlank()) return emptyList()

        val allContacts = mutableListOf<ContactMatch>()
        runCatching {
            val projection = arrayOf(
                ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            )
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty().trim() else ""
                    val rawNumber = if (numIdx >= 0) cursor.getString(numIdx).orEmpty().trim() else ""
                    if (name.isBlank() || rawNumber.isBlank()) continue
                    val cleanDigits = rawNumber.filter { it.isDigit() || it == '+' }
                    if (cleanDigits.isBlank()) continue
                    allContacts.add(ContactMatch(displayName = name, phoneNumber = cleanDigits))
                }
            }
        }.onFailure { e ->
            Log.w(TAG, "Contact query failed", e)
        }

        val ranked = filterAndRankContacts(query, allContacts)
        Log.d(TAG, "Contact lookup for '$query' scanned=${allContacts.size} matched=${ranked.size}: ${ranked.map { it.displayName }}")
        return ranked
    }

    companion object {
        /**
         * Strict tiered contact matcher supporting Hindi (Devanagari), Hinglish, and English:
         * - Tier 1: Exact normalized / phonetic full name match (never mixed with unrelated contacts)
         * - Tier 2: Exact normalized / phonetic word-token match (e.g., first name)
         * - Tier 3: Prefix match (min 3 chars)
         * - Tier 4: Strict fuzzy match (similarity >= 0.85, min 4 chars) only if Tiers 1-3 are empty
         * Deduplicates identical contacts & phone numbers cleanly.
         */
        fun filterAndRankContacts(
            query: String,
            contacts: List<ContactMatch>,
        ): List<ContactMatch> {
            val normQuery = normalizeText(query)
            val phoneQuery = phoneticKey(normQuery)
            if (normQuery.isBlank() || contacts.isEmpty()) return emptyList()

            // Deduplicate across Google/SIM/device/WhatsApp entries sharing the same canonical phone number,
            // preferring an exact name/phonetic match to the user's query when labels differ.
            val uniqueContacts = contacts
                .filter { it.displayName.isNotBlank() && it.phoneNumber.isNotBlank() }
                .groupBy { canonicalPhoneKey(it.phoneNumber) }
                .values
                .map { group ->
                    group.maxByOrNull { c ->
                        val normName = normalizeText(c.displayName)
                        val pName = phoneticKey(normName)
                        var score = 0
                        if (normName == normQuery || (phoneQuery.length >= 2 && pName == phoneQuery)) score += 100
                        if (c.displayName.any { it.isUpperCase() }) score += 5
                        if (c.phoneNumber.startsWith("+")) score += 2
                        score
                    } ?: group.first()
                }

            val tier1Exact = uniqueContacts.filter { c ->
                val normName = normalizeText(c.displayName)
                val phoneName = phoneticKey(normName)
                normName == normQuery || (phoneQuery.length >= 2 && phoneName == phoneQuery)
            }
            if (tier1Exact.isNotEmpty()) return dedupeSamePersonNumbers(tier1Exact)

            val tier2Token = uniqueContacts.filter { c ->
                val tokens = normalizeText(c.displayName).split(" ").filter { it.isNotBlank() }
                tokens.any { tok ->
                    tok == normQuery || (phoneQuery.length >= 3 && phoneticKey(tok) == phoneQuery)
                }
            }
            if (tier2Token.isNotEmpty()) return dedupeSamePersonNumbers(tier2Token)

            if (phoneQuery.length >= 3) {
                val tier3Prefix = uniqueContacts.filter { c ->
                    val normName = normalizeText(c.displayName)
                    val phoneName = phoneticKey(normName)
                    normName.startsWith(normQuery) || phoneName.startsWith(phoneQuery) ||
                        normName.split(" ").any { it.startsWith(normQuery) || phoneticKey(it).startsWith(phoneQuery) }
                }
                if (tier3Prefix.isNotEmpty()) return dedupeSamePersonNumbers(tier3Prefix)
            }

            if (phoneQuery.length >= 4) {
                val tier4Fuzzy = uniqueContacts.mapNotNull { c ->
                    val normName = normalizeText(c.displayName)
                    val fullSim = similarity(phoneQuery, phoneticKey(normName))
                    val tokenSim = normName.split(" ")
                        .filter { it.length >= 3 }
                        .maxOfOrNull { similarity(phoneQuery, phoneticKey(it)) } ?: 0.0
                    val best = maxOf(fullSim, tokenSim)
                    if (best >= 0.85) c to best else null
                }
                    .sortedByDescending { it.second }
                if (tier4Fuzzy.isNotEmpty()) {
                    val topScore = tier4Fuzzy.first().second
                    val winners = tier4Fuzzy
                        .filter { (topScore - it.second) <= 0.03 }
                        .map { it.first }
                    return dedupeSamePersonNumbers(winners)
                }
            }

            return emptyList()
        }

        /**
         * Produces a canonical phone key so "+91 98765 43210", "0091-9876543210",
         * "09876543210", and "9876543210" collapse to the exact same recipient across
         * Google, SIM, device, and WhatsApp contact records.
         */
        fun canonicalPhoneKey(rawNumber: String): String {
            var digits = rawNumber.filter { it.isDigit() }
            if (digits.startsWith("0091") && digits.length >= 14) {
                digits = digits.removePrefix("0091")
            } else if (digits.startsWith("91") && digits.length == 12) {
                digits = digits.removePrefix("91")
            } else if (digits.startsWith("0") && digits.length == 11) {
                digits = digits.removePrefix("0")
            }
            return if (digits.length >= 10) digits.takeLast(10) else digits
        }

        private fun dedupeSamePersonNumbers(matches: List<ContactMatch>): List<ContactMatch> =
            matches.distinctBy { c -> canonicalPhoneKey(c.phoneNumber) }

        /**
         * Collapses Hindi/English transliteration spelling differences:
         * e.g. "नेपाली" -> "nepalee" -> "nepali", matching "Nepali" -> "nepali" exactly!
         */
        fun phoneticKey(normalized: String): String = normalized
            .replace(" ", "")
            .replace("ee", "i")
            .replace("oo", "u")
            .replace("aa", "a")
            .replace("ph", "f")
            .replace("bh", "b")
            .replace("sh", "s")
            .replace("v", "w")
            .replace(Regex("(.)\\1+"), "$1")

        fun findBestApp(
            appQuery: String,
            apps: List<InstalledAppInfo>,
        ): AppMatchResult {
            val rawQuery = appQuery.trim()
            if (rawQuery.isBlank() || apps.isEmpty()) return AppMatchResult.NotFound

            val normQuery = normalizeText(rawQuery)
            val compactQuery = normQuery.replace(" ", "")
            if (compactQuery.length < 2) return AppMatchResult.NotFound

            val scored = apps.mapNotNull { app ->
                val normLabel = normalizeText(app.label)
                val compactLabel = normLabel.replace(" ", "")
                val score = when {
                    normLabel == normQuery || compactLabel == compactQuery -> 1.0
                    normLabel.startsWith(normQuery) && normQuery.length >= 3 -> 0.92
                    normLabel.split(" ").any { it == normQuery } && normQuery.length >= 3 -> 0.88
                    compactLabel.startsWith(compactQuery) && compactQuery.length >= 4 -> 0.86
                    else -> {
                        val sim = similarity(compactQuery, compactLabel)
                        val tokenSim = normLabel.split(" ").maxOfOrNull { similarity(compactQuery, it) } ?: 0.0
                        maxOf(sim, tokenSim * 0.95)
                    }
                }
                if (score >= 0.74) app to score else null
            }
                .distinctBy { it.first.packageName }
                .sortedByDescending { it.second }

            if (scored.isEmpty()) return AppMatchResult.NotFound

            val top = scored.first()
            if (top.second >= 0.98) {
                return AppMatchResult.Unique(top.first, top.second)
            }
            val closeRunners = scored.filter { (top.second - it.second) <= 0.05 }.take(4)
            return if (closeRunners.size > 1) {
                AppMatchResult.Ambiguous(closeRunners.map { it.first })
            } else {
                AppMatchResult.Unique(top.first, top.second)
            }
        }

        /**
         * Detects if any installed app label appears inside a normalized utterance.
         * Prefers longer, more specific app labels so multi-word app names aren't shadowed.
         */
        fun findMentionedApps(
            utterance: String,
            apps: List<InstalledAppInfo>,
        ): List<Pair<InstalledAppInfo, String>> {
            val normUtterance = normalizeText(utterance)
            val compactUtterance = normUtterance.replace(" ", "")
            if (normUtterance.isBlank() || apps.isEmpty()) return emptyList()

            val tokens = normUtterance.split(" ").filter { it.isNotBlank() }
            val matches = mutableListOf<Pair<InstalledAppInfo, String>>()

            for (app in apps.sortedByDescending { normalizeText(it.label).length }) {
                val normLabel = normalizeText(app.label)
                val compactLabel = normLabel.replace(" ", "")
                if (compactLabel.length < 3) continue

                // Exact phrase match with word boundaries
                val boundaryRegex = Regex("(^|\\s)${Regex.escape(normLabel)}(\\s|$)")
                if (boundaryRegex.containsMatchIn(normUtterance)) {
                    matches.add(app to normLabel)
                    continue
                }

                // Multi-word split STT fix: e.g. "whats app" for "WhatsApp", "you tube" for "YouTube"
                for (windowSize in 2..3) {
                    if (tokens.size < windowSize) continue
                    var found = false
                    for (i in 0..tokens.size - windowSize) {
                        val slice = tokens.subList(i, i + windowSize).joinToString(" ")
                        val compactSlice = slice.replace(" ", "")
                        if (compactSlice == compactLabel) {
                            matches.add(app to slice)
                            found = true
                            break
                        }
                    }
                    if (found) break
                }
                if (matches.any { it.first.packageName == app.packageName }) continue

                // Single token fuzzy match for minor STT glitches (only for words >= 5 chars)
                if (compactLabel.length >= 5) {
                    val fuzzyToken = tokens.firstOrNull { tok ->
                        tok.length >= 5 && similarity(tok, compactLabel) >= 0.84
                    }
                    if (fuzzyToken != null) {
                        matches.add(app to fuzzyToken)
                    }
                }
            }

            // Deduplicate overlapping matches by keeping longest matched span first
            val chosen = mutableListOf<Pair<InstalledAppInfo, String>>()
            val seenSpans = mutableListOf<String>()
            for (entry in matches.sortedByDescending { it.second.length }) {
                if (seenSpans.none { it.contains(entry.second) }) {
                    chosen.add(entry)
                    seenSpans.add(entry.second)
                }
            }
            return chosen
        }

        fun normalizeText(raw: String): String {
            val transliterated = transliterateDevanagari(raw)
            return transliterated
                .lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9\\s+]"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun scoreMatch(query: String, candidate: String): Double {
            val q = query.replace(" ", "")
            val c = candidate.replace(" ", "")
            if (q.isEmpty() || c.isEmpty()) return 0.0
            if (q == c) return 1.0
            if (c.startsWith(q)) return 0.9
            if (candidate.split(" ").any { it == query }) return 0.88
            return similarity(q, c)
        }

        fun similarity(a: String, b: String): Double {
            if (a == b) return 1.0
            val maxLen = maxOf(a.length, b.length)
            if (maxLen == 0) return 1.0
            val dist = levenshtein(a, b)
            return 1.0 - (dist.toDouble() / maxLen.toDouble())
        }

        private fun levenshtein(a: String, b: String): Int {
            val dp = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                var prev = dp[0]
                dp[0] = i
                for (j in 1..b.length) {
                    val temp = dp[j]
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    dp[j] = min(
                        min(dp[j] + 1, dp[j - 1] + 1),
                        prev + cost,
                    )
                    prev = temp
                }
            }
            return dp[b.length]
        }

        /**
         * Generic character-level Devanagari -> Latin transliterator so Hindi voice input
         * can match ANY dynamically installed app name or command verb without hardcoding entities.
         */
        fun transliterateDevanagari(input: String): String {
            if (input.none { it in '\u0900'..'\u097F' }) return input
            val out = StringBuilder(input.length * 2)
            for (ch in input) {
                if (ch == '\u093C') continue // Skip combining nukta modifier
                out.append(DEVANAGARI_MAP[ch] ?: ch)
            }
            return out.toString()
        }

        private val DEVANAGARI_MAP: Map<Char, String> = mapOf(
            // Independent vowels
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
            'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऋ' to "ri",
            // Consonants
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "w", 'श' to "sh",
            'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l",
            // Precomposed nukta codepoints
            '\u0958' to "q", '\u0959' to "kh", '\u095A' to "gh", '\u095B' to "z",
            '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f",
            // Matras & signs
            'ा' to "a", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo",
            'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ृ' to "ri",
            'ं' to "n", 'ँ' to "n", 'ः' to "h", '्' to "", 'ॉ' to "o", 'ॅ' to "e",
            // Digits
            '०' to "0", '१' to "1", '२' to "2", '३' to "3", '४' to "4",
            '५' to "5", '६' to "6", '७' to "7", '८' to "8", '९' to "9",
        )
    }
}
