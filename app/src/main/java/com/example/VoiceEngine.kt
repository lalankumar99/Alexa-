package com.example

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

data class VoicePreset(
    val id: String,
    val label: String,
    val pitch: Float,
    val rate: Float
)

data class VoiceOption(
    val name: String,
    val displayLabel: String,
    val qualityScore: Int
)

/**
 * Upgraded natural speech engine for Alexa.
 * Automatically selects the highest-quality Neural/HD voice installed on the device,
 * splits sentences into conversational clauses with micro-pauses, applies warm prosody,
 * and handles Android Assistant audio focus ducking cleanly.
 */
class VoiceEngine(
    private val context: Context,
    private val store: CommandStore,
    private val onStartSpeaking: () -> Unit = {},
    private val onFinishedSpeaking: () -> Unit = {}
) : TextToSpeech.OnInitListener {

    companion object {
        val PRESETS = listOf(
            VoicePreset("warm", "Natural Warm", 1.05f, 0.95f),
            VoicePreset("sweet", "Sweet & Lively", 1.14f, 0.98f),
            VoicePreset("calm", "Calm & Deep", 0.91f, 0.91f),
            VoicePreset("crisp", "Fast & Crisp", 1.02f, 1.12f)
        )
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var tts: TextToSpeech? = null

    var isReady: Boolean = false
        private set
    var isSpeaking: Boolean = false
        private set
    var lastSpokenText: String = ""
        private set
    var activeVoiceDisplayName: String = "System Default"
        private set

    private var activeLocaleTag: String = store.getLocaleTag()
    private var finalUtteranceId: String? = null
    private var onReadyCallback: (() -> Unit)? = null

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    fun setOnReadyListener(listener: () -> Unit) {
        onReadyCallback = listener
        if (isReady) mainHandler.post { listener() }
    }

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        isReady = true
        val engine = tts ?: return

        engine.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                if (!isSpeaking) {
                    isSpeaking = true
                    mainHandler.post { onStartSpeaking() }
                }
            }

            override fun onDone(utteranceId: String?) {
                if (utteranceId == finalUtteranceId) {
                    isSpeaking = false
                    abandonAudioFocus()
                    mainHandler.post { onFinishedSpeaking() }
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                isSpeaking = false
                abandonAudioFocus()
                mainHandler.post { onFinishedSpeaking() }
            }
        })

        applySettings(store.getLocaleTag())
        onReadyCallback?.let { cb -> mainHandler.post { cb() } }
    }

    fun applySettings(localeTag: String) {
        activeLocaleTag = localeTag
        val engine = tts ?: return
        if (!isReady) return

        val locale = Locale.forLanguageTag(localeTag)
        val langRes = engine.setLanguage(locale)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            engine.setLanguage(Locale("en", "IN"))
        }

        // Select saved preferred voice OR auto-pick the highest-quality Neural/HD voice
        val available = getVoicesForLocale(localeTag)
        val savedName = store.getPreferredVoiceName(localeTag)
        val chosen = available.firstOrNull { it.name == savedName } ?: available.firstOrNull()

        if (chosen != null) {
            val matchedVoice = engine.voices?.firstOrNull { it.name == chosen.name }
            if (matchedVoice != null) {
                engine.voice = matchedVoice
                activeVoiceDisplayName = chosen.displayLabel
            }
        } else {
            activeVoiceDisplayName = "Default ($localeTag)"
        }

        engine.setPitch(store.getVoicePitch().coerceIn(0.75f, 1.35f))
        engine.setSpeechRate(store.getVoiceRate().coerceIn(0.75f, 1.35f))
    }

    fun getVoicesForLocale(localeTag: String): List<VoiceOption> {
        val engine = tts ?: return emptyList()
        if (!isReady) return emptyList()
        val voices = try {
            engine.voices?.toList().orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
        val targetLang = localeTag.lowercase(Locale.ROOT).substringBefore("-")

        val filtered = voices.filter { v ->
            !v.isNetworkConnectionRequired.let { false } && // Keep both HD offline & neural network voices!
                v.locale?.language?.lowercase(Locale.ROOT) == targetLang
        }.ifEmpty {
            voices.filter { it.locale?.language?.lowercase(Locale.ROOT) == "en" }
        }

        return filtered
            .map { voice ->
                val score = scoreVoice(voice, localeTag)
                VoiceOption(
                    name = voice.name,
                    displayLabel = formatVoiceLabel(voice, score),
                    qualityScore = score
                )
            }
            .sortedByDescending { it.qualityScore }
    }

    fun cycleNextVoice(localeTag: String): String {
        val options = getVoicesForLocale(localeTag)
        if (options.isEmpty()) return activeVoiceDisplayName
        val current = store.getPreferredVoiceName(localeTag)
        val idx = options.indexOfFirst { it.name == current }
        val next = options[(idx + 1) % options.size]
        store.setPreferredVoiceName(localeTag, next.name)
        applySettings(localeTag)
        return next.displayLabel
    }

    fun applyPreset(presetId: String) {
        val preset = PRESETS.firstOrNull { it.id == presetId } ?: PRESETS.first()
        store.setVoicePreset(preset.id)
        store.setVoicePitch(preset.pitch)
        store.setVoiceRate(preset.rate)
        applySettings(activeLocaleTag)
    }

    fun adjustRate(delta: Float): Float {
        val updated = (store.getVoiceRate() + delta).coerceIn(0.75f, 1.35f)
        store.setVoiceRate(updated)
        store.setVoicePreset("custom")
        applySettings(activeLocaleTag)
        return updated
    }

    /**
     * Speaks with natural conversational phrasing by breaking long replies into clauses
     * separated by subtle micro-pauses so it feels warm and human instead of flat text reading.
     */
    fun speak(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        lastSpokenText = cleaned

        val engine = tts ?: return
        if (!isReady) return

        applySettings(activeLocaleTag)
        requestAudioFocus()

        val clauses = splitIntoNaturalClauses(cleaned)
        if (clauses.isEmpty()) return

        val baseId = "alexa_${System.currentTimeMillis()}"
        val params = Bundle().apply {
            putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
        }

        finalUtteranceId = "${baseId}_${clauses.lastIndex}"
        clauses.forEachIndexed { index, clause ->
            val queueMode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val uttId = "${baseId}_$index"
            engine.speak(clause, queueMode, params, uttId)
            if (index < clauses.lastIndex) {
                val pauseMs = if (clause.endsWith("?") || clause.endsWith("!")) 220L else 150L
                engine.playSilentUtterance(pauseMs, TextToSpeech.QUEUE_ADD, "${baseId}_pause_$index")
            }
        }
    }

    fun repeatLast(hindiFallback: Boolean): Boolean {
        if (lastSpokenText.isBlank()) {
            speak(
                if (hindiFallback) "अभी तक मैंने कुछ कहा नहीं है।"
                else "I haven't spoken anything yet."
            )
            return false
        }
        speak(lastSpokenText)
        return true
    }

    fun stop() {
        tts?.stop()
        isSpeaking = false
        abandonAudioFocus()
        mainHandler.post { onFinishedSpeaking() }
    }

    fun shutdown() {
        stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }

    private fun splitIntoNaturalClauses(text: String): List<String> {
        val parts = text
            .split(Regex("(?<=[।.?!—])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.isEmpty()) listOf(text) else parts
    }

    private fun scoreVoice(voice: Voice, localeTag: String): Int {
        var score = 0
        val nameLower = voice.name.lowercase(Locale.ROOT)
        val country = voice.locale?.country?.uppercase(Locale.ROOT).orEmpty()
        val desiredCountry = localeTag.substringAfter("-", "IN").uppercase(Locale.ROOT)

        if (country == desiredCountry) score += 40
        when {
            voice.quality >= Voice.QUALITY_VERY_HIGH -> score += 60
            voice.quality >= Voice.QUALITY_HIGH -> score += 45
            voice.quality >= Voice.QUALITY_NORMAL -> score += 20
            else -> score -= 20
        }
        // Prefer Google Neural / Network / HD expressive voices (e.g., hi-in-x-hie-network, hid, hif, sfg)
        if (nameLower.contains("neural") || nameLower.contains("wavenet")) score += 45
        if (nameLower.contains("network")) score += 30
        if (nameLower.contains("hd") || nameLower.contains("hifi") || nameLower.contains("enhanced")) score += 25
        // Indian Hindi/English Google TTS natural female voice identifiers
        if (nameLower.contains("-hie-") || nameLower.contains("-hia-") || nameLower.contains("-hid-") ||
            nameLower.contains("-ene-") || nameLower.contains("-ena-") || nameLower.contains("-sfg-")
        ) {
            score += 20
        }
        if (voice.latency <= Voice.LATENCY_NORMAL) score += 10
        if (nameLower.contains("compact") || nameLower.contains("legacy")) score -= 25
        return score
    }

    private fun formatVoiceLabel(voice: Voice, score: Int): String {
        val name = voice.name
        val shortCode = name.substringAfter("-x-", name).replace("-", " ").uppercase(Locale.ROOT)
        val tier = when {
            score >= 120 -> "Neural HD"
            score >= 95 -> "HD"
            else -> "Standard"
        }
        val tag = voice.locale?.toLanguageTag() ?: ""
        return "$tier • $shortCode ($tag)".take(38)
    }

    private fun requestAudioFocus() {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setWillPauseWhenDucked(false)
            .build()
        focusRequest = req
        audioManager.requestAudioFocus(req)
    }

    private fun abandonAudioFocus() {
        focusRequest?.let { req ->
            audioManager.abandonAudioFocusRequest(req)
        }
        focusRequest = null
    }
}
