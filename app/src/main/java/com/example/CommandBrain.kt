package com.example

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

data class AssistantAction(
    val type: String,
    val value: String = "",
    val extra: String = ""
)

data class CommandPlan(
    val speak: String,
    val actions: List<AssistantAction>,
    val source: String = "offline"
)

object CommandBrain {

    private const val GEMINI_ENDPOINT =
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent"

    private const val SYSTEM_PROMPT = """
You are Alexa (एलेक्सा), a friendly, self-aware native Android AI voice assistant for Hindi, Hinglish, and English users.
You always know your name is Alexa (एलेक्सा) and can run in the background to respond when called by name.
Return ONLY valid JSON matching this exact schema (no markdown, no explanation):
{
  "speak": "short natural confirmation in the user's language (Hindi/Hinglish/English)",
  "actions": [
    {"type": "ACTION_TYPE", "value": "primary argument", "extra": "optional extra"}
  ]
}

Allowed ACTION_TYPE values:
- OPEN_APP (value: app name like "YouTube", "WhatsApp", "Chrome", "Camera", "Settings")
- OPEN_URL (value: full https:// URL)
- CLICK_TEXT (value: visible text on screen)
- CLICK_DESC (value: content description of icon/button)
- TYPE_TEXT (value: text to type into focused field)
- PRESS_ENTER (value: "")
- SCROLL_DOWN (value: "")
- SCROLL_UP (value: "")
- BACK (value: "")
- HOME (value: "")
- RECENTS (value: "")
- NOTIFICATIONS (value: "")
- QUICK_SETTINGS (value: "")
- LOCK_SCREEN (value: "")
- SCREENSHOT (value: "")
- WAIT (value: milliseconds like "1200")
- CALL_CONTACT (value: contact name or phone number)
- ANSWER_CALL (value: "")
- CLEAR_HISTORY (value: "")
- CLEAR_FAVORITES (value: "")
- REPEAT_LAST (value: "")
- STOP_SPEAKING (value: "")
- VOICE_CONTROL (value: one of NEXT_VOICE, SLOWER, FASTER)
- DEVICE_SETTING (value: one of FLASHLIGHT_ON, FLASHLIGHT_OFF, VOLUME_UP, VOLUME_DOWN, VOLUME_MAX, VOLUME_MUTE, VOLUME_SILENT, VOLUME_VIBRATE, VOLUME_RING, BRIGHTNESS_UP, BRIGHTNESS_DOWN, BRIGHTNESS_MAX, BRIGHTNESS_MIN, BRIGHTNESS_AUTO, WIFI, BLUETOOTH, MOBILE_DATA, HOTSPOT, AIRPLANE_MODE, LOCATION, BATTERY_SAVER, DARK_MODE, DISPLAY, SOUND, STORAGE, APPS, SECURITY, DATE_TIME, LANGUAGE, ABOUT_PHONE, MAIN_SETTINGS, DEFAULT_ASSISTANT, ALARM, TIMER; extra: optional "ON"/"OFF" for toggles, "HH:MM" for ALARM, or seconds like "300" for TIMER)
"""

    suspend fun process(
        rawCommand: String,
        apiKey: String?,
        localeTag: String = "hi-IN"
    ): CommandPlan {
        val cleaned = rawCommand.trim()
        if (cleaned.isEmpty()) {
            return CommandPlan(
                speak = if (isHindi(localeTag)) "कोई कमांड नहीं मिला।" else "No command received.",
                actions = emptyList(),
                source = "offline"
            )
        }

        val trimmedKey = apiKey?.trim().orEmpty()
        if (trimmedKey.isNotEmpty()) {
            val geminiPlan = callGeminiRest(cleaned, trimmedKey)
            if (geminiPlan != null) {
                return geminiPlan
            }
        }

        return parseOffline(cleaned, localeTag)
    }

    private suspend fun callGeminiRest(command: String, apiKey: String): CommandPlan? =
        withContext(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                val url = URL("$GEMINI_ENDPOINT?key=${URLEncoder.encode(apiKey, "UTF-8")}")
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 18_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                }

                val payload = JSONObject().apply {
                    put("system_instruction", JSONObject().apply {
                        put("parts", JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT.trim())))
                    })
                    put("contents", JSONArray().put(JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", command)))
                    }))
                    put("generationConfig", JSONObject().apply {
                        put("temperature", 0.2)
                        put("responseMimeType", "application/json")
                    })
                }

                OutputStreamWriter(connection.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }

                if (connection.responseCode !in 200..299) {
                    return@withContext null
                }

                val responseText = BufferedReader(
                    InputStreamReader(connection.inputStream, Charsets.UTF_8)
                ).use { it.readText() }

                val root = JSONObject(responseText)
                val candidates = root.optJSONArray("candidates") ?: return@withContext null
                if (candidates.length() == 0) return@withContext null

                val rawJson = candidates.getJSONObject(0)
                    .optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.trim()
                    ?: return@withContext null

                val cleanJson = stripMarkdownCodeFence(rawJson)
                val parsed = JSONObject(cleanJson)
                val speak = parsed.optString("speak", "Done.")
                val actionsJson = parsed.optJSONArray("actions") ?: JSONArray()
                val actions = buildList {
                    for (i in 0 until actionsJson.length()) {
                        val obj = actionsJson.optJSONObject(i) ?: continue
                        val type = obj.optString("type").trim().uppercase(Locale.ROOT)
                        if (type.isNotEmpty()) {
                            add(
                                AssistantAction(
                                    type = type,
                                    value = obj.optString("value", "").trim(),
                                    extra = obj.optString("extra", "").trim()
                                )
                            )
                        }
                    }
                }
                CommandPlan(speak = speak, actions = actions, source = "gemini")
            } catch (_: Exception) {
                null
            } finally {
                connection?.disconnect()
            }
        }

    private fun stripMarkdownCodeFence(raw: String): String {
        val trimmed = raw.trim()
        if (!trimmed.startsWith("```")) return trimmed
        val firstNewline = trimmed.indexOf('\n')
        val lastFence = trimmed.lastIndexOf("```")
        return if (firstNewline > 0 && lastFence > firstNewline) {
            trimmed.substring(firstNewline + 1, lastFence).trim()
        } else {
            trimmed
        }
    }

    private val WAKE_WORD_REGEX = Regex(
        "(?i)(?:^|\\s)(?:hey\\s+|ok\\s+|okay\\s+|hi\\s+|hello\\s+|arey\\s+|are\\s+|suno\\s+|अरे\\s+|सुनो\\s+|हेलो\\s+|हाय\\s+|ओके\\s+)?(alexa|alexaa|alex|aleksa|eleksa|एलेक्सा|अलेक्सा|एलैक्सा|एलेक्स|अलेक्स)(?:[,.:!?\\s]+(.*))?$"
    )

    /**
     * Checks if the spoken text calls Alexa by name (English, Hinglish, or Hindi Devanagari).
     * Returns Pair(triggered = true/false, remainingCommandAfterWakeWord).
     */
    fun extractWakeWordCommand(rawSpeech: String): Pair<Boolean, String> {
        val cleaned = rawSpeech.trim()
        if (cleaned.isEmpty()) return Pair(false, "")
        val match = WAKE_WORD_REGEX.find(cleaned) ?: return Pair(false, "")
        val after = match.groupValues.getOrNull(2)?.trim().orEmpty()
        return Pair(true, after)
    }

    fun parseOffline(rawInput: String, localeTag: String = "hi-IN"): CommandPlan {
        val normalizedRaw = normalizeDevanagariDigits(rawInput.trim())
        val wakeCheck = extractWakeWordCommand(normalizedRaw)
        val rawLower = normalizedRaw.lowercase(Locale.ROOT)
        val hindiHint = isHindi(localeTag) || containsDevanagari(normalizedRaw) || looksHinglish(rawLower)

        // 0. Self-Awareness, Identity & Greetings ("tumhara naam kya hai", "who are you", "Alexa")
        if (matchesAny(
                rawLower,
                "what is your name", "what's your name", "whats your name", "your name",
                "who are you", "introduce yourself", "tumhara naam", "tera naam", "aapka naam",
                "tum kaun ho", "aap kaun ho", "apna naam", "तुम्हारा नाम", "आपका नाम",
                "तुम कौन हो", "आप कौन हो", "अपना नाम बताओ", "तेरा नाम"
            )
        ) {
            val reply = if (hindiHint) {
                "मेरा नाम एलेक्सा है। मैं आपकी असिस्टेंट हूँ — मुझे बैकग्राउंड में भी एलेक्सा कहकर बुला सकते हैं, मैं आपका हर काम कर दूँगी।"
            } else {
                "My name is Alexa. I'm your standalone Android voice assistant—call me anytime, even in the background, and I'll handle your tasks."
            }
            return CommandPlan(speak = reply, actions = emptyList())
        }

        // Pure wake-word call or greeting with no extra command ("Alexa", "Hey Alexa", "Hello Alexa", "एलेक्सा")
        if (wakeCheck.first && wakeCheck.second.isEmpty()) {
            val reply = if (hindiHint) {
                "जी, मैं एलेक्सा बोल रही हूँ। बताइए क्या करना है?"
            } else {
                "Yes, I'm Alexa. How can I help you?"
            }
            return CommandPlan(speak = reply, actions = emptyList())
        }

        if (matchesAny(rawLower, "hello", "namaste", "namaskar", "good morning", "good evening", "नमस्ते", "नमस्कार", "हेलो") &&
            rawLower.split(Regex("\\s+")).size <= 3
        ) {
            val reply = if (hindiHint) {
                "नमस्ते! मैं एलेक्सा हूँ। बताइए क्या मदद करूँ?"
            } else {
                "Hello! I'm Alexa. What would you like me to do?"
            }
            return CommandPlan(speak = reply, actions = emptyList())
        }

        // If the user prefixed a real command with "Alexa ..." (e.g. "Alexa torch on karo"), strip the wake word
        // unless the remaining text is only a trailing verb (e.g. "Hello Alexa type karo")
        val trailingOnlyVerb = wakeCheck.second.lowercase(Locale.ROOT)
            .matches(Regex("^(?:par\\s+|pe\\s+|पर\\s+)?(?:type\\s+karo|type|likho|click\\s+karo|tap\\s+karo|टाइप\\s*करो|लिखो|क्लिक\\s*करो)$"))
        val original = if (wakeCheck.first && wakeCheck.second.isNotEmpty() && !trailingOnlyVerb) {
            wakeCheck.second
        } else {
            normalizedRaw
        }
        val lower = original.lowercase(Locale.ROOT)
        val hindi = hindiHint || containsDevanagari(original) || looksHinglish(lower)

        // 0b. Speech & Assistant Management Commands (History Clear, Voice Tuning, Repeat, Stop, Default Assistant)
        if (matchesAny(lower, "history", "हिस्ट्री", "itihas", "इतिहास") &&
            matchesAny(lower, "delete", "clear", "hatao", "saaf", "saf", "mita", "डिलीट", "साफ", "हटाओ", "मिटा")
        ) {
            val reply = if (hindi) {
                "ठीक है, मैंने आपकी सारी पुरानी हिस्ट्री डिलीट कर दी है।"
            } else {
                "All done. I've cleared your entire command history."
            }
            return CommandPlan(reply, listOf(AssistantAction("CLEAR_HISTORY")))
        }

        if (matchesAny(lower, "favorite", "favourite", "फेवरेट") &&
            matchesAny(lower, "delete", "clear", "hatao", "saaf", "डिलीट", "साफ", "हटाओ")
        ) {
            val reply = if (hindi) {
                "जी, मैंने सारे फेवरेट कमांड हटा दिए हैं।"
            } else {
                "Done. All favorite commands have been cleared."
            }
            return CommandPlan(reply, listOf(AssistantAction("CLEAR_FAVORITES")))
        }

        if (matchesAny(
                lower,
                "default assistant", "default voice", "default app", "digital assistant",
                "डिफ़ॉल्ट असिस्टेंट", "डिफॉल्ट असिस्टेंट", "डिफ़ॉल्ट वॉइस", "डिफॉल्ट वॉइस", "डिफ़ॉल्ट ऐप"
            )
        ) {
            val reply = if (hindi) {
                "डिफ़ॉल्ट वॉइस असिस्टेंट सेटिंग खोल रही हूँ — वहाँ एलेक्सा को चुन लें।"
            } else {
                "Opening Default Voice Assistant settings so you can choose Alexa."
            }
            return CommandPlan(reply, listOf(AssistantAction("DEVICE_SETTING", "DEFAULT_ASSISTANT")))
        }

        if (matchesAny(lower, "dobara bolo", "phir se bolo", "repeat", "say that again", "दोबारा बोलो", "फिर से बोलो")) {
            return CommandPlan("", listOf(AssistantAction("REPEAT_LAST")))
        }

        if (matchesAny(lower, "chup ho jao", "chup raho", "stop speaking", "quiet", "चुप हो जाओ", "बोलना बंद")) {
            return CommandPlan("", listOf(AssistantAction("STOP_SPEAKING")))
        }

        if (matchesAny(lower, "awaz badlo", "aawaz badlo", "voice badlo", "change voice", "next voice", "आवाज बदलो", "आवाज़ बदलो")) {
            val reply = if (hindi) "ठीक है, मैं अपनी आवाज़ बदल रही हूँ।" else "Switching to the next voice now."
            return CommandPlan(reply, listOf(AssistantAction("VOICE_CONTROL", "NEXT_VOICE")))
        }

        if (matchesAny(lower, "dheere bolo", "dhire bolo", "speak slow", "slower", "धीरे बोलो")) {
            val reply = if (hindi) "जी, अब मैं थोड़ा धीरे और आराम से बोलूँगी।" else "Sure, I'll speak a little more slowly."
            return CommandPlan(reply, listOf(AssistantAction("VOICE_CONTROL", "SLOWER")))
        }

        if (matchesAny(lower, "tez bolo", "jaldi bolo", "speak fast", "faster", "तेज बोलो", "तेज़ बोलो")) {
            val reply = if (hindi) "जी, अब मैं थोड़ा तेज़ बोलूँगी।" else "Sure, I'll speak a bit faster."
            return CommandPlan(reply, listOf(AssistantAction("VOICE_CONTROL", "FASTER")))
        }

        // 1. Answer Incoming Call
        if (matchesAny(
                lower,
                "call uthao", "phone uthao", "call utha", "answer call", "answer the call",
                "pick up call", "pickup call", "receive call", "कॉल उठाओ", "फोन उठाओ", "कॉल रिसीव"
            )
        ) {
            return CommandPlan(
                speak = if (hindi) "कॉल उठा रही हूँ।" else "Answering the incoming call.",
                actions = listOf(AssistantAction("ANSWER_CALL"))
            )
        }

        // 2. Flashlight / Torch
        if (matchesAny(lower, "torch", "flashlight", "flash light", "टॉर्च", "फ्लैशलाइट", "फ्लैश")) {
            val turnOff = isOffCommand(lower)
            val setting = if (turnOff) "FLASHLIGHT_OFF" else "FLASHLIGHT_ON"
            val reply = when {
                turnOff && hindi -> "टॉर्च बंद कर दी है।"
                turnOff -> "Flashlight turned off."
                hindi -> "टॉर्च चालू कर दी है।"
                else -> "Flashlight turned on."
            }
            return CommandPlan(reply, listOf(AssistantAction("DEVICE_SETTING", setting)))
        }

        // 3. Volume & Ringer Controls
        if (matchesAny(lower, "silent", "साइलेंट")) {
            return CommandPlan(
                speak = if (hindi) "फोन साइलेंट मोड पर कर दिया है।" else "Phone set to silent mode.",
                actions = listOf(AssistantAction("DEVICE_SETTING", "VOLUME_SILENT"))
            )
        }
        if (matchesAny(lower, "vibrate", "वाइब्रेट", "वाइब्रेशन")) {
            return CommandPlan(
                speak = if (hindi) "फोन वाइब्रेट मोड पर कर दिया है।" else "Phone set to vibrate mode.",
                actions = listOf(AssistantAction("DEVICE_SETTING", "VOLUME_VIBRATE"))
            )
        }
        if (matchesAny(lower, "unmute", "ring mode", "normal mode", "रिंग मोड", "साउंड ऑन")) {
            return CommandPlan(
                speak = if (hindi) "फोन रिंग मोड पर कर दिया है।" else "Phone set to normal ring mode.",
                actions = listOf(AssistantAction("DEVICE_SETTING", "VOLUME_RING"))
            )
        }
        if (matchesAny(lower, "mute", "म्यूट", "awaz band", "आवाज बंद", "आवाज़ बंद")) {
            return CommandPlan(
                speak = if (hindi) "वॉल्यूम म्यूट कर दिया है।" else "Audio muted.",
                actions = listOf(AssistantAction("DEVICE_SETTING", "VOLUME_MUTE"))
            )
        }
        if (matchesAny(lower, "volume", "sound", "awaz", "aawaz", "वॉल्यूम", "साउंड", "आवाज", "आवाज़")) {
            val actionValue = when {
                matchesAny(lower, "setting", "सेटिंग") -> "SOUND"
                matchesAny(lower, "full", "max", "100", "पूरा", "फुल") -> "VOLUME_MAX"
                matchesAny(lower, "kam", "down", "low", "decrease", "ghatao", "कम", "घटाओ", "नीचे") -> "VOLUME_DOWN"
                matchesAny(lower, "band", "zero", "mute", "बंद") -> "VOLUME_MUTE"
                else -> "VOLUME_UP"
            }
            val reply = when (actionValue) {
                "SOUND" -> if (hindi) "साउंड सेटिंग्स खोल रही हूँ।" else "Opening sound settings."
                "VOLUME_MAX" -> if (hindi) "वॉल्यूम फुल कर दिया है।" else "Volume set to maximum."
                "VOLUME_DOWN" -> if (hindi) "वॉल्यूम कम कर दिया है।" else "Lowering volume."
                "VOLUME_MUTE" -> if (hindi) "वॉल्यूम म्यूट कर दिया है।" else "Muting audio."
                else -> if (hindi) "वॉल्यूम बढ़ा दिया है।" else "Increasing volume."
            }
            return CommandPlan(reply, listOf(AssistantAction("DEVICE_SETTING", actionValue)))
        }

        // 4. Brightness Controls
        if (matchesAny(lower, "brightness", "ब्राइटनेस", "roshni", "रोशनी")) {
            val actionValue = when {
                matchesAny(lower, "auto", "ऑटो", "automatic") -> "BRIGHTNESS_AUTO"
                matchesAny(lower, "full", "max", "100", "फुल", "ज्यादा") -> "BRIGHTNESS_MAX"
                matchesAny(lower, "min", "minimum", "zero", "सबसे कम") -> "BRIGHTNESS_MIN"
                matchesAny(lower, "kam", "down", "low", "decrease", "ghatao", "कम", "घटाओ") -> "BRIGHTNESS_DOWN"
                else -> "BRIGHTNESS_UP"
            }
            val reply = when (actionValue) {
                "BRIGHTNESS_AUTO" -> if (hindi) "ऑटो ब्राइटनेस चालू कर दी है।" else "Auto brightness enabled."
                "BRIGHTNESS_MAX" -> if (hindi) "ब्राइटनेस फुल कर दी है।" else "Brightness set to maximum."
                "BRIGHTNESS_MIN" -> if (hindi) "ब्राइटनेस सबसे कम कर दी है।" else "Brightness set to minimum."
                "BRIGHTNESS_DOWN" -> if (hindi) "ब्राइटनेस कम कर दी है।" else "Lowering screen brightness."
                else -> if (hindi) "ब्राइटनेस बढ़ा दी है।" else "Increasing screen brightness."
            }
            return CommandPlan(reply, listOf(AssistantAction("DEVICE_SETTING", actionValue)))
        }

        // 5. Alarms & Timers
        if (matchesAny(lower, "alarm", "अलार्म")) {
            val time = extractAlarmTime(lower)
            val reply = if (hindi) {
                "${time.first}:${time.second.toString().padStart(2, '0')} का अलार्म सेट कर रही हूँ।"
            } else {
                "Setting alarm for ${time.first}:${time.second.toString().padStart(2, '0')}."
            }
            val formatted = "${time.first}:${time.second.toString().padStart(2, '0')}"
            return CommandPlan(reply, listOf(AssistantAction("DEVICE_SETTING", "ALARM", formatted)))
        }

        if (matchesAny(lower, "timer", "टाइमर")) {
            val seconds = extractTimerSeconds(lower)
            val reply = if (hindi) {
                "${formatDurationHi(seconds)} का टाइमर शुरू कर रही हूँ।"
            } else {
                "Starting a ${formatDurationEn(seconds)} timer."
            }
            return CommandPlan(
                reply,
                listOf(AssistantAction("DEVICE_SETTING", "TIMER", seconds.toString()))
            )
        }

        // 6. System & Quick Actions
        if (matchesAny(lower, "screenshot", "screen shot", "स्क्रीनशॉट")) {
            return CommandPlan(
                speak = if (hindi) "स्क्रीनशॉट ले रही हूँ।" else "Taking a screenshot.",
                actions = listOf(AssistantAction("SCREENSHOT"))
            )
        }
        if (matchesAny(lower, "lock screen", "screen lock", "phone lock", "लॉक स्क्रीन", "स्क्रीन लॉक", "फोन लॉक")) {
            return CommandPlan(
                speak = if (hindi) "स्क्रीन लॉक कर रही हूँ।" else "Locking the screen.",
                actions = listOf(AssistantAction("LOCK_SCREEN"))
            )
        }
        if (matchesAny(lower, "quick settings", "quick setting", "control center", "क्विक सेटिंग")) {
            return CommandPlan(
                speak = if (hindi) "क्विक सेटिंग्स खोल रही हूँ।" else "Opening quick settings.",
                actions = listOf(AssistantAction("QUICK_SETTINGS"))
            )
        }
        if (matchesAny(lower, "notification", "notifications", "नोटिफिकेशन")) {
            return CommandPlan(
                speak = if (hindi) "नोटिफिकेशन पैनल खोल रही हूँ।" else "Opening notifications.",
                actions = listOf(AssistantAction("NOTIFICATIONS"))
            )
        }
        if (matchesAny(lower, "recent app", "recents", "recent apps", "रीसेंट")) {
            return CommandPlan(
                speak = if (hindi) "रीसेंट ऐप्स दिखा रही हूँ।" else "Showing recent apps.",
                actions = listOf(AssistantAction("RECENTS"))
            )
        }
        if (matchesAny(lower, "scroll down", "niche scroll", "नीचे स्क्रॉल", "neeche scroll")) {
            return CommandPlan(
                speak = if (hindi) "नीचे स्क्रॉल कर रही हूँ।" else "Scrolling down.",
                actions = listOf(AssistantAction("SCROLL_DOWN"))
            )
        }
        if (matchesAny(lower, "scroll up", "upar scroll", "ऊपर स्क्रॉल")) {
            return CommandPlan(
                speak = if (hindi) "ऊपर स्क्रॉल कर रही हूँ।" else "Scrolling up.",
                actions = listOf(AssistantAction("SCROLL_UP"))
            )
        }
        if (lower == "back" || matchesAny(lower, "go back", "back jao", "piche jao", "पीछे जाओ", "बैक जाओ")) {
            return CommandPlan(
                speak = if (hindi) "पीछे जा रही हूँ।" else "Going back.",
                actions = listOf(AssistantAction("BACK"))
            )
        }
        if (lower == "home" || matchesAny(lower, "go home", "home screen", "होम स्क्रीन", "होम जाओ")) {
            return CommandPlan(
                speak = if (hindi) "होम स्क्रीन पर जा रही हूँ।" else "Going to home screen.",
                actions = listOf(AssistantAction("HOME"))
            )
        }

        // 7. All Android Settings & Connectivity Controls
        val settingCommand = matchDeviceSetting(lower, hindi)
        if (settingCommand != null) return settingCommand

        // 8. YouTube & Google Deep-Link Search
        val searchCommand = matchSearchCommand(original, lower, hindi)
        if (searchCommand != null) return searchCommand

        // 9. Call Contact / Dial Number
        val callTarget = extractCallTarget(original, lower)
        if (callTarget != null) {
            val reply = if (hindi) "$callTarget को कॉल कर रही हूँ।" else "Calling $callTarget."
            return CommandPlan(reply, listOf(AssistantAction("CALL_CONTACT", callTarget)))
        }

        // 10. UI Automation: Click / Tap & Type
        val clickTarget = extractClickTarget(original, lower)
        if (clickTarget != null) {
            val reply = if (hindi) "$clickTarget पर क्लिक कर रही हूँ।" else "Tapping $clickTarget."
            return CommandPlan(reply, listOf(AssistantAction("CLICK_TEXT", clickTarget)))
        }
        val typeTarget = extractTypeTarget(original, lower)
        if (typeTarget != null) {
            val reply = if (hindi) "$typeTarget टाइप कर रही हूँ।" else "Typing $typeTarget."
            return CommandPlan(reply, listOf(AssistantAction("TYPE_TEXT", typeTarget)))
        }

        // 11. Open Installed App
        val appTarget = extractAppTarget(original, lower)
        if (appTarget != null) {
            val reply = if (hindi) "$appTarget खोल रही हूँ।" else "Opening $appTarget."
            return CommandPlan(reply, listOf(AssistantAction("OPEN_APP", appTarget)))
        }

        // 12. General Question -> Google Search fallback
        if (matchesAny(
                lower,
                "what is", "who is", "where is", "when is", "how to", "weather", "news",
                "kya hai", "kaun hai", "kaise", "mausam", "मौसम", "खबर", "समाचार"
            )
        ) {
            val url = "https://www.google.com/search?q=${URLEncoder.encode(original, "UTF-8")}"
            val reply = if (hindi) "गूगल पर जानकारी खोज रही हूँ।" else "Searching Google for that."
            return CommandPlan(reply, listOf(AssistantAction("OPEN_URL", url)))
        }

        val fallbackSpeak = if (hindi) {
            "कमांड समझ नहीं आया। बोलें: टॉर्च ऑन करो, फोन साइलेंट करो, यूट्यूब खोलो, या सेटिंग्स में Gemini की जोड़ें।"
        } else {
            "I didn't recognize that command offline. Try flashlight, volume, alarm, calling a contact, or add a Gemini key for complex requests."
        }
        return CommandPlan(speak = fallbackSpeak, actions = emptyList())
    }

    private fun matchDeviceSetting(lower: String, hindi: Boolean): CommandPlan? {
        val toggleExtra = when {
            isOnCommand(lower) -> "ON"
            isOffCommand(lower) -> "OFF"
            else -> ""
        }

        val mapping: Triple<String, String, String> = when {
            matchesAny(lower, "wi-fi", "wifi", "वाईफाई", "वाई-फाई") ->
                Triple("WIFI", "वाई-फाई सेटिंग्स खोल रही हूँ।", "Opening Wi-Fi controls.")
            matchesAny(lower, "bluetooth", "ब्लूटूथ") ->
                Triple("BLUETOOTH", "ब्लूटूथ सेटिंग्स खोल रही हूँ।", "Opening Bluetooth settings.")
            matchesAny(lower, "hotspot", "tethering", "हॉटस्पॉट") ->
                Triple("HOTSPOT", "हॉटस्पॉट सेटिंग्स खोल रही हूँ।", "Opening hotspot settings.")
            matchesAny(lower, "mobile data", "cellular data", "data roaming", "मोबाइल डेटा", "डेटा ऑन", "डेटा बंद", "नेट ऑन", "नेट बंद") ->
                Triple("MOBILE_DATA", "मोबाइल डेटा सेटिंग्स खोल रही हूँ।", "Opening mobile data settings.")
            matchesAny(lower, "airplane", "flight mode", "aeroplane", "एयरप्लेन", "फ्लाइट मोड") ->
                Triple("AIRPLANE_MODE", "एयरप्लेन मोड सेटिंग्स खोल रही हूँ।", "Opening airplane mode settings.")
            matchesAny(lower, "location", "gps", "लोकेशन", "जीपीएस") ->
                Triple("LOCATION", "लोकेशन सेटिंग्स खोल रही हूँ।", "Opening location settings.")
            matchesAny(lower, "battery saver", "power saver", "battery", "बैटरी सेवर", "बैटरी") ->
                Triple("BATTERY_SAVER", "बैटरी सेवर सेटिंग्स खोल रही हूँ।", "Opening battery saver settings.")
            matchesAny(lower, "dark mode", "dark theme", "night mode", "डार्क मोड") ->
                Triple("DARK_MODE", "डार्क मोड और डिस्प्ले सेटिंग्स खोल रही हूँ।", "Opening dark mode and display settings.")
            matchesAny(lower, "display setting", "display", "डिस्प्ले") ->
                Triple("DISPLAY", "डिस्प्ले सेटिंग्स खोल रही हूँ।", "Opening display settings.")
            matchesAny(lower, "storage", "स्टोरेज") ->
                Triple("STORAGE", "स्टोरेज सेटिंग्स खोल रही हूँ।", "Opening storage settings.")
            matchesAny(lower, "app settings", "manage apps", "application settings", "ऐप्स सेटिंग") ->
                Triple("APPS", "ऐप सेटिंग्स खोल रही हूँ।", "Opening application settings.")
            matchesAny(lower, "security", "सिक्योरिटी", "fingerprint", "lock settings") ->
                Triple("SECURITY", "सिक्योरिटी सेटिंग्स खोल रही हूँ।", "Opening security settings.")
            matchesAny(lower, "date and time", "date & time", "date time", "समय सेटिंग", "तारीख") ->
                Triple("DATE_TIME", "तारीख और समय सेटिंग्स खोल रही हूँ।", "Opening date and time settings.")
            matchesAny(lower, "language", "locale", "भाषा सेटिंग", "language settings") ->
                Triple("LANGUAGE", "भाषा सेटिंग्स खोल रही हूँ।", "Opening language settings.")
            matchesAny(lower, "about phone", "device info", "अबाउट फोन", "फोन की जानकारी") ->
                Triple("ABOUT_PHONE", "अबाउट फोन खोल रही हूँ।", "Opening about phone.")
            lower == "settings" || lower == "setting" || matchesAny(
                lower,
                "open settings", "settings kholo", "setting kholo", "सेटिंग्स खोलो", "सेटिंग खोलो"
            ) ->
                Triple("MAIN_SETTINGS", "सेटिंग्स खोल रही हूँ।", "Opening Android settings.")
            else -> null
        } ?: return null

        return CommandPlan(
            speak = if (hindi) mapping.second else mapping.third,
            actions = listOf(AssistantAction("DEVICE_SETTING", mapping.first, toggleExtra))
        )
    }

    private fun matchSearchCommand(original: String, lower: String, hindi: Boolean): CommandPlan? {
        val isYoutube = matchesAny(lower, "youtube", "यूट्यूब")
        val isGoogle = matchesAny(lower, "google", "गूगल")
        val hasSearchIntent = matchesAny(
            lower, "search", "play", "dhundo", "khojo", "सर्च", "खोजो", "चलाओ", "par ", "पर ", "for "
        )

        if (isYoutube && hasSearchIntent) {
            val query = original
                .replace(Regex("(?i)\\b(youtube|yt|par|pe|on|search|karo|kar|do|for|play|chalao|video|in)\\b"), " ")
                .replace(Regex("(यूट्यूब|पर|सर्च|करो|खोजो|चलाओ)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (query.isNotEmpty()) {
                val url = "https://www.youtube.com/results?search_query=${URLEncoder.encode(query, "UTF-8")}"
                val reply = if (hindi) "यूट्यूब पर $query सर्च कर रही हूँ।" else "Searching YouTube for $query."
                return CommandPlan(reply, listOf(AssistantAction("OPEN_URL", url)))
            }
        }

        if (isGoogle && hasSearchIntent) {
            val query = original
                .replace(Regex("(?i)\\b(google|par|pe|on|search|karo|kar|do|for|in)\\b"), " ")
                .replace(Regex("(गूगल|पर|सर्च|करो|खोजो)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (query.isNotEmpty()) {
                val url = "https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}"
                val reply = if (hindi) "गूगल पर $query सर्च कर रही हूँ।" else "Searching Google for $query."
                return CommandPlan(reply, listOf(AssistantAction("OPEN_URL", url)))
            }
        }

        if (lower.startsWith("search ") || lower.endsWith(" search karo") || lower.endsWith(" सर्च करो")) {
            val query = original
                .replace(Regex("(?i)^search\\s+(for\\s+)?"), "")
                .replace(Regex("(?i)\\s+(search\\s+karo|search)$"), "")
                .replace(Regex("\\s*(सर्च\\s*करो|खोजो)$"), "")
                .trim()
            if (query.isNotEmpty()) {
                val url = "https://www.google.com/search?q=${URLEncoder.encode(query, "UTF-8")}"
                val reply = if (hindi) "गूगल पर $query सर्च कर रही हूँ।" else "Searching Google for $query."
                return CommandPlan(reply, listOf(AssistantAction("OPEN_URL", url)))
            }
        }

        return null
    }

    private fun extractCallTarget(original: String, lower: String): String? {
        if (!matchesAny(lower, "call", "phone lagao", "dial", "कॉल", "फोन लगाओ")) return null
        if (matchesAny(lower, "setting", "uthao", "answer", "receive")) return null

        // Pattern: "Rahul ko call karo" / "Mummy ko phone lagao" / "राहुल को कॉल करो"
        val hindiOrder = Regex("(?i)^(.+?)\\s+(?:ko|को)\\s+(?:call|phone|कॉल|फोन).*$").find(original)
        if (hindiOrder != null) {
            val name = hindiOrder.groupValues[1].trim()
            if (name.isNotEmpty()) return name
        }

        // Pattern: "call Rahul" / "dial 9876543210"
        val englishOrder = Regex("(?i)^(?:please\\s+)?(?:call|dial|phone)\\s+(?:to\\s+)?(.+)$").find(original)
        if (englishOrder != null) {
            val name = englishOrder.groupValues[1]
                .replace(Regex("(?i)\\b(karo|lagao|please|now)\\b"), "")
                .trim()
            if (name.isNotEmpty()) return name
        }

        return null
    }

    private fun extractClickTarget(original: String, lower: String): String? {
        if (!matchesAny(lower, "click", "tap", "क्लिक", "टैप")) return null
        val hindiClick = Regex("(?i)^(.+?)\\s+(?:par|pe|पर)\\s+(?:click|tap|क्लिक|टैप).*$").find(original)
        if (hindiClick != null) return hindiClick.groupValues[1].trim().takeIf { it.isNotEmpty() }

        val englishClick = Regex("(?i)^(?:click|tap)\\s+(?:on\\s+)?(.+)$").find(original)
        if (englishClick != null) {
            return englishClick.groupValues[1]
                .replace(Regex("(?i)\\b(karo|do|please)\\b"), "")
                .trim()
                .takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun extractTypeTarget(original: String, lower: String): String? {
        if (!matchesAny(lower, "type", "likho", "टाइप", "लिखो")) return null
        val suffixType = Regex("(?i)^(.+?)\\s+(?:type\\s+karo|type|likho|टाइप\\s*करो|लिखो)$").find(original)
        if (suffixType != null) return suffixType.groupValues[1].trim().takeIf { it.isNotEmpty() }

        val prefixType = Regex("(?i)^(?:type|likho|टाइप|लिखो)\\s+(.+)$").find(original)
        if (prefixType != null) return prefixType.groupValues[1].trim().takeIf { it.isNotEmpty() }
        return null
    }

    private fun extractAppTarget(original: String, lower: String): String? {
        val knownApps = mapOf(
            "youtube" to "YouTube", "यूट्यूब" to "YouTube",
            "whatsapp" to "WhatsApp", "व्हाट्सएप" to "WhatsApp", "वाट्सऐप" to "WhatsApp",
            "instagram" to "Instagram", "इंस्टाग्राम" to "Instagram",
            "facebook" to "Facebook", "फेसबुक" to "Facebook",
            "chrome" to "Chrome", "क्रोम" to "Chrome",
            "camera" to "Camera", "कैमरा" to "Camera",
            "gallery" to "Gallery", "photos" to "Photos", "गैलरी" to "Gallery",
            "gmail" to "Gmail", "जीमेल" to "Gmail",
            "maps" to "Maps", "मैप्स" to "Maps",
            "telegram" to "Telegram", "टेलीग्राम" to "Telegram",
            "spotify" to "Spotify",
            "calculator" to "Calculator", "कैलकुलेटर" to "Calculator",
            "clock" to "Clock", "घड़ी" to "Clock",
            "play store" to "Play Store", "प्ले स्टोर" to "Play Store",
            "messages" to "Messages", "मैसेज" to "Messages",
            "contacts" to "Contacts", "कॉन्टैक्ट्स" to "Contacts",
            "calendar" to "Calendar", "कैलेंडर" to "Calendar",
            "phone" to "Phone", "dialer" to "Phone"
        )

        val hasOpenVerb = matchesAny(
            lower, "open", "launch", "start", "kholo", "khol", "chalao", "chalu", "खोलो", "चलाओ"
        )

        if (hasOpenVerb) {
            val cleaned = original
                .replace(Regex("(?i)\\b(open|launch|start|app|the|please|kholo|khol|do|karo|chalao|chalu)\\b"), " ")
                .replace(Regex("(खोलो|चलाओ|ऐप|एप्प|को)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.isNotEmpty()) {
                val matchedKnown = knownApps.entries.firstOrNull {
                    cleaned.lowercase(Locale.ROOT).contains(it.key)
                }
                return matchedKnown?.value ?: cleaned
            }
        }

        // Exact known app name alone (e.g. "YouTube" or "WhatsApp")
        knownApps.entries.firstOrNull { lower == it.key }?.let { return it.value }
        return null
    }

    private fun extractAlarmTime(lower: String): Pair<Int, Int> {
        val isPm = matchesAny(lower, "pm", "p.m", "shaam", "sham", "raat", "rat", "evening", "night", "शाम", "रात", "दोपहर")
        val isAm = matchesAny(lower, "am", "a.m", "subah", "morning", "सुबह")

        val match = Regex("(\\d{1,2})(?:[:.](\\d{1,2}))?").find(lower)
        var hour = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 7
        val minute = match?.groupValues?.getOrNull(2)?.toIntOrNull()?.coerceIn(0, 59) ?: 0

        if (isPm && hour in 1..11) {
            hour += 12
        } else if (isAm && hour == 12) {
            hour = 0
        }
        return Pair(hour.coerceIn(0, 23), minute)
    }

    private fun extractTimerSeconds(lower: String): Int {
        val match = Regex("(\\d+)").find(lower)
        val count = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        return when {
            matchesAny(lower, "hour", "hr", "ghanta", "ghante", "घंटा", "घंटे") -> (count * 3600).coerceAtLeast(60)
            matchesAny(lower, "sec", "second", "सेकंड") -> count.coerceAtLeast(5)
            else -> (count * 60).coerceAtLeast(60)
        }
    }

    private fun formatDurationHi(seconds: Int): String = when {
        seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} घंटे"
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} मिनट"
        else -> "$seconds सेकंड"
    }

    private fun formatDurationEn(seconds: Int): String = when {
        seconds >= 3600 && seconds % 3600 == 0 -> "${seconds / 3600} hour"
        seconds >= 60 && seconds % 60 == 0 -> "${seconds / 60} minute"
        else -> "$seconds second"
    }

    private fun isOnCommand(lower: String): Boolean =
        matchesAny(lower, " on", "turn on", "enable", "chalu", "chalao", "jalao", "चालू", "ऑन")

    private fun isOffCommand(lower: String): Boolean =
        matchesAny(lower, " off", "turn off", "disable", "band", "bujhao", "बंद", "ऑफ")

    private fun matchesAny(text: String, vararg keywords: String): Boolean =
        keywords.any { text.contains(it) }

    private fun isHindi(localeTag: String): Boolean =
        localeTag.lowercase(Locale.ROOT).startsWith("hi")

    private fun containsDevanagari(text: String): Boolean =
        text.any { it in '\u0900'..'\u097F' }

    private fun looksHinglish(lower: String): Boolean = matchesAny(
        lower, "karo", "kholo", "lagao", "badhao", "kam", "band", "chalu", "uthao", "dikhao", "par ", "ko ", "baje"
    )

    private fun normalizeDevanagariDigits(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch in '\u0966'..'\u096F') {
                sb.append(('0'.code + (ch.code - '\u0966'.code)).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
