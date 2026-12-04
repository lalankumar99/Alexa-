package com.example

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class WakeWordService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.WAKE_START"
        const val ACTION_STOP = "com.example.action.WAKE_STOP"
        const val ACTION_PAUSE = "com.example.action.WAKE_PAUSE"
        const val ACTION_RESUME = "com.example.action.WAKE_RESUME"

        private const val CHANNEL_ID = "alexa_wake_word_channel"
        private const val NOTIFICATION_ID = 4041
        private const val AWAKE_WINDOW_MS = 12_000L

        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        var currentStateLabel: String = "Off"
            private set

        @Volatile
        var onStatusChanged: ((Boolean, String) -> Unit)? = null

        @Volatile
        var onLogCallback: ((String) -> Unit)? = null

        private val mainHandler = Handler(Looper.getMainLooper())

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        fun pauseForForegroundMic(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_PAUSE)
            context.startService(intent)
        }

        fun resumeAfterForegroundMic(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, WakeWordService::class.java).setAction(ACTION_RESUME)
            context.startService(intent)
        }
    }

    private lateinit var store: CommandStore
    private lateinit var voiceEngine: VoiceEngine
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private var speechRecognizer: SpeechRecognizer? = null
    private var isPaused: Boolean = false
    private var isRecognizerActive: Boolean = false
    private var awakeUntilMs: Long = 0L

    private val restartRunnable = Runnable { startListeningLoop() }

    override fun onCreate() {
        super.onCreate()
        store = CommandStore(this)
        createNotificationChannel()
        voiceEngine = VoiceEngine(
            context = this,
            store = store,
            onStartSpeaking = {},
            onFinishedSpeaking = {
                if (isRunning && !isPaused) {
                    scheduleRestart(350L)
                }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                store.setWakeWordEnabled(false)
                emitLog("Background Alexa listener stopped.")
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                isPaused = true
                cancelRecognizer()
                updateState("Paused (App Mic Active)")
                return START_STICKY
            }
            ACTION_RESUME -> {
                isPaused = false
                voiceEngine.applySettings(store.getLocaleTag())
                updateState("Standby — Say \"Alexa\"")
                scheduleRestart(450L)
                return START_STICKY
            }
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            emitLog("RECORD_AUDIO permission required to run Alexa in background.")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification("Listening in background — Say \"Alexa\" or \"एलेक्सा\"")
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)

        isRunning = true
        isPaused = false
        store.setWakeWordEnabled(true)
        voiceEngine.applySettings(store.getLocaleTag())
        updateState("Standby — Say \"Alexa\"")
        emitLog("Background Alexa wake-word listener started.")
        scheduleRestart(300L)
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        mainHandler.removeCallbacks(restartRunnable)
        cancelRecognizer()
        speechRecognizer?.destroy()
        speechRecognizer = null
        voiceEngine.shutdown()
        serviceScope.cancel()
        currentStateLabel = "Off"
        mainHandler.post { onStatusChanged?.invoke(false, "Off") }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!isRunning || isPaused || voiceEngine.isSpeaking) return
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun cancelRecognizer() {
        mainHandler.removeCallbacks(restartRunnable)
        isRecognizerActive = false
        try {
            speechRecognizer?.cancel()
        } catch (_: Exception) {
        }
    }

    private fun ensureRecognizer(): SpeechRecognizer? {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) return null
        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isRecognizerActive = true
                    }

                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        isRecognizerActive = false
                    }

                    override fun onError(error: Int) {
                        isRecognizerActive = false
                        val backoff = when (error) {
                            SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1500L
                            SpeechRecognizer.ERROR_NO_MATCH,
                            SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 450L
                            else -> 1200L
                        }
                        if (System.currentTimeMillis() > awakeUntilMs && !isPaused && isRunning) {
                            updateState("Standby — Say \"Alexa\"")
                        }
                        scheduleRestart(backoff)
                    }

                    override fun onResults(results: Bundle?) {
                        isRecognizerActive = false
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                        handleRecognizedHypotheses(matches)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (partial.isNotEmpty() && CommandBrain.extractWakeWordCommand(partial).first) {
                            updateState("Heard \"Alexa\"…")
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        }
        return speechRecognizer
    }

    private fun startListeningLoop() {
        if (!isRunning || isPaused || voiceEngine.isSpeaking || isRecognizerActive) return
        val recognizer = ensureRecognizer()
        if (recognizer == null) {
            emitLog("SpeechRecognizer unavailable for background wake word.")
            stopSelf()
            return
        }

        val localeTag = store.getLocaleTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1000L)
        }

        try {
            recognizer.startListening(intent)
            isRecognizerActive = true
        } catch (_: Exception) {
            isRecognizerActive = false
            scheduleRestart(1500L)
        }
    }

    private fun handleRecognizedHypotheses(matches: List<String>) {
        if (matches.isEmpty()) {
            scheduleRestart(400L)
            return
        }

        val now = System.currentTimeMillis()
        val isAwakeWindow = now <= awakeUntilMs

        var wakeTriggered = false
        var extractedCommand = ""
        for (candidate in matches) {
            val (matched, remaining) = CommandBrain.extractWakeWordCommand(candidate)
            if (matched) {
                wakeTriggered = true
                extractedCommand = remaining
                break
            }
        }

        if (wakeTriggered && extractedCommand.isEmpty()) {
            awakeUntilMs = now + AWAKE_WINDOW_MS
            val hindi = store.getLocaleTag().lowercase(Locale.ROOT).startsWith("hi")
            val prompt = if (hindi) "जी बोलिए, मैं सुन रही हूँ।" else "Yes, I'm listening."
            emitLog("[Wake] Called Alexa — awaiting command…")
            updateState("Awake — Listening for command…")
            speakInBackground(prompt)
            return
        }

        val commandToExecute = when {
            wakeTriggered && extractedCommand.isNotEmpty() -> {
                awakeUntilMs = 0L
                extractedCommand
            }
            isAwakeWindow -> {
                awakeUntilMs = 0L
                matches.first().trim()
            }
            else -> ""
        }

        if (commandToExecute.isEmpty()) {
            scheduleRestart(400L)
            return
        }

        executeBackgroundCommand(commandToExecute)
    }

    private fun executeBackgroundCommand(command: String) {
        emitLog("[Background Alexa] Command: $command")
        updateState("Running: $command")

        val localeTag = store.getLocaleTag()
        val apiKey = store.getApiKey()
        val hindi = localeTag.lowercase(Locale.ROOT).startsWith("hi")

        serviceScope.launch {
            val plan = CommandBrain.process(command, apiKey, localeTag)
            val isHistoryClear = plan.actions.any { it.type == "CLEAR_HISTORY" }
            if (!isHistoryClear) {
                store.addHistory(command, "wake/${plan.source}", timeFormat.format(Date()))
            }
            emitLog("[Background Alexa] Plan: ${plan.actions.size} action(s) — \"${plan.speak}\"")

            val speechHandled = dispatchActions(plan.actions, hindi)
            if (!speechHandled && plan.speak.isNotBlank()) {
                speakInBackground(plan.speak)
            } else if (!voiceEngine.isSpeaking) {
                scheduleRestart(500L)
            }

            updateState("Standby — Say \"Alexa\"")
        }
    }

    private fun dispatchActions(actions: List<AssistantAction>, hindi: Boolean): Boolean {
        if (actions.isEmpty()) return false
        var handledSpeech = false
        val remaining = mutableListOf<AssistantAction>()

        for (action in actions) {
            when (action.type.uppercase(Locale.ROOT)) {
                "CLEAR_HISTORY" -> {
                    store.clearHistory()
                    emitLog("[Background] Cleared all command history.")
                }
                "CLEAR_FAVORITES" -> {
                    store.clearFavorites()
                    emitLog("[Background] Cleared all favorite commands.")
                }
                "REPEAT_LAST" -> {
                    voiceEngine.repeatLast(hindi)
                    handledSpeech = true
                }
                "STOP_SPEAKING" -> {
                    voiceEngine.stop()
                    handledSpeech = true
                }
                "VOICE_CONTROL" -> {
                    when (action.value.uppercase(Locale.ROOT)) {
                        "NEXT_VOICE" -> voiceEngine.cycleNextVoice(store.getLocaleTag())
                        "SLOWER" -> voiceEngine.adjustRate(-0.10f)
                        "FASTER" -> voiceEngine.adjustRate(+0.10f)
                    }
                }
                else -> remaining.add(action)
            }
        }

        if (remaining.isEmpty()) return handledSpeech

        val service = AssistantService.instance
        if (service != null) {
            service.executeActions(remaining)
            return handledSpeech
        }

        for (action in remaining) {
            when (action.type.uppercase(Locale.ROOT)) {
                "DEVICE_SETTING" -> {
                    val res = SettingsHelper.executeSetting(this, action.value, action.extra)
                    emitLog("[Background] ${res.message}")
                }
                "OPEN_APP" -> {
                    val (_, msg) = AssistantService.openAppFromContext(this, action.value)
                    emitLog("[Background] $msg")
                }
                "OPEN_URL" -> {
                    val (_, msg) = AssistantService.openUrlFromContext(this, action.value)
                    emitLog("[Background] $msg")
                }
                "CALL_CONTACT" -> {
                    val (_, msg) = CallHelper.callContactOrNumber(this, action.value)
                    emitLog("[Background] $msg")
                }
                "ANSWER_CALL" -> {
                    val (_, msg) = CallHelper.answerIncomingCall(this)
                    emitLog("[Background] $msg")
                }
                else -> emitLog("[Background] ${action.type} requires Accessibility Service to be ON.")
            }
        }
        return handledSpeech
    }

    private fun speakInBackground(text: String) {
        if (text.isBlank()) {
            scheduleRestart(400L)
            return
        }
        voiceEngine.applySettings(store.getLocaleTag())
        if (voiceEngine.isReady) {
            voiceEngine.speak(text)
        } else {
            scheduleRestart(600L)
        }
    }

    private fun updateState(statusText: String) {
        currentStateLabel = statusText
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(statusText))
        mainHandler.post { onStatusChanged?.invoke(isRunning, statusText) }
    }

    private fun emitLog(message: String) {
        mainHandler.post { onLogCallback?.invoke(message) }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Alexa Background Voice Listener",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps Alexa listening for the 'Alexa' wake word in the background."
            setShowBadge(false)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, WakeWordService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Alexa Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
