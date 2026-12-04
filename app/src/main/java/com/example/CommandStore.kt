package com.example

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class CommandHistoryItem(
    val command: String,
    val source: String,
    val timestamp: String
)

class CommandStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getApiKey(): String = prefs.getString(KEY_GEMINI_API, "").orEmpty()

    fun setApiKey(apiKey: String) {
        prefs.edit().putString(KEY_GEMINI_API, apiKey.trim()).apply()
    }

    fun getLocaleTag(): String = prefs.getString(KEY_LOCALE, "hi-IN") ?: "hi-IN"

    fun setLocaleTag(localeTag: String) {
        prefs.edit().putString(KEY_LOCALE, localeTag).apply()
    }

    fun isWakeWordEnabled(): Boolean = prefs.getBoolean(KEY_WAKE_WORD_ENABLED, false)

    fun setWakeWordEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKE_WORD_ENABLED, enabled).apply()
    }

    fun getVoicePreset(): String = prefs.getString(KEY_VOICE_PRESET, "warm") ?: "warm"

    fun setVoicePreset(presetId: String) {
        prefs.edit().putString(KEY_VOICE_PRESET, presetId).apply()
    }

    fun getVoicePitch(): Float = prefs.getFloat(KEY_VOICE_PITCH, 1.05f)

    fun setVoicePitch(pitch: Float) {
        prefs.edit().putFloat(KEY_VOICE_PITCH, pitch.coerceIn(0.75f, 1.35f)).apply()
    }

    fun getVoiceRate(): Float = prefs.getFloat(KEY_VOICE_RATE, 0.95f)

    fun setVoiceRate(rate: Float) {
        prefs.edit().putFloat(KEY_VOICE_RATE, rate.coerceIn(0.75f, 1.35f)).apply()
    }

    fun getPreferredVoiceName(localeTag: String): String {
        val key = if (localeTag.startsWith("hi", ignoreCase = true)) KEY_VOICE_HI else KEY_VOICE_EN
        return prefs.getString(key, "").orEmpty()
    }

    fun setPreferredVoiceName(localeTag: String, voiceName: String) {
        val key = if (localeTag.startsWith("hi", ignoreCase = true)) KEY_VOICE_HI else KEY_VOICE_EN
        prefs.edit().putString(key, voiceName).apply()
    }

    fun isContinuousMode(): Boolean = prefs.getBoolean(KEY_CONTINUOUS_MODE, false)

    fun setContinuousMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CONTINUOUS_MODE, enabled).apply()
    }

    fun getHistory(): List<CommandHistoryItem> {
        val raw = prefs.getString(KEY_HISTORY, "[]").orEmpty()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val cmd = obj.optString("command").trim()
                    if (cmd.isNotEmpty()) {
                        add(
                            CommandHistoryItem(
                                command = cmd,
                                source = obj.optString("source", "offline"),
                                timestamp = obj.optString("timestamp", "")
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addHistory(command: String, source: String, timestamp: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return
        val existing = getHistory().toMutableList()
        existing.removeAll { it.command.equals(trimmed, ignoreCase = true) }
        existing.add(0, CommandHistoryItem(trimmed, source, timestamp))
        val capped = existing.take(MAX_HISTORY)

        val array = JSONArray()
        for (item in capped) {
            array.put(
                JSONObject().apply {
                    put("command", item.command)
                    put("source", item.source)
                    put("timestamp", item.timestamp)
                }
            )
        }
        prefs.edit().putString(KEY_HISTORY, array.toString()).apply()
    }

    fun clearHistory() {
        prefs.edit().putString(KEY_HISTORY, "[]").apply()
    }

    fun getFavorites(): List<String> {
        val raw = prefs.getString(KEY_FAVORITES, "[]").orEmpty()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optString(i).trim()
                    if (item.isNotEmpty()) add(item)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun isFavorite(command: String): Boolean =
        getFavorites().any { it.equals(command.trim(), ignoreCase = true) }

    fun toggleFavorite(command: String): Boolean {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return false
        val favs = getFavorites().toMutableList()
        val existed = favs.removeAll { it.equals(trimmed, ignoreCase = true) }
        val nowFavorited = !existed
        if (nowFavorited) {
            favs.add(0, trimmed)
        }
        val array = JSONArray()
        favs.forEach { array.put(it) }
        prefs.edit().putString(KEY_FAVORITES, array.toString()).apply()
        return nowFavorited
    }

    fun clearFavorites() {
        prefs.edit().putString(KEY_FAVORITES, "[]").apply()
    }

    companion object {
        private const val PREFS_NAME = "alexa_standalone_prefs"
        private const val KEY_GEMINI_API = "gemini_api_key"
        private const val KEY_LOCALE = "voice_locale"
        private const val KEY_HISTORY = "command_history"
        private const val KEY_FAVORITES = "favorite_commands"
        private const val KEY_WAKE_WORD_ENABLED = "wake_word_enabled"
        private const val KEY_VOICE_PRESET = "voice_preset"
        private const val KEY_VOICE_PITCH = "voice_pitch"
        private const val KEY_VOICE_RATE = "voice_rate"
        private const val KEY_VOICE_HI = "voice_name_hi"
        private const val KEY_VOICE_EN = "voice_name_en"
        private const val KEY_CONTINUOUS_MODE = "continuous_mode"
        private const val MAX_HISTORY = 30
    }
}
