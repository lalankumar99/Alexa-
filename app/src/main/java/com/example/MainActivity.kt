package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var store: CommandStore
    private lateinit var voiceEngine: VoiceEngine

    // Core UI
    private lateinit var rootContainer: LinearLayout
    private lateinit var contentContainer: LinearLayout
    private lateinit var tvEngineBadge: TextView
    private lateinit var btnLangHi: TextView
    private lateinit var btnLangEn: TextView
    private lateinit var voiceOrbView: VoiceOrbView
    private lateinit var tvVoiceStatus: TextView
    private lateinit var tvTranscript: TextView
    private lateinit var tvAssistantReply: TextView
    private lateinit var tvWakeSubtitle: TextView
    private lateinit var tvWakeBadge: TextView
    private lateinit var btnToggleWakeWord: Button

    // Collapsible Voice Studio Card
    private lateinit var voiceStudioHeader: LinearLayout
    private lateinit var voiceStudioBody: LinearLayout
    private lateinit var ivVoiceStudioChevron: ImageView
    private lateinit var tvActiveVoiceName: TextView
    private lateinit var voicePresetsContainer: LinearLayout
    private lateinit var btnCycleVoice: Button
    private lateinit var btnTestVoice: Button
    private lateinit var seekPitch: SeekBar
    private lateinit var seekSpeed: SeekBar
    private lateinit var tvPitchValue: TextView
    private lateinit var tvSpeedValue: TextView
    private lateinit var rowContinuousMode: LinearLayout
    private lateinit var tvContinuousBadge: TextView

    // Quick Chips & Manual Input
    private lateinit var quickChipsContainer: LinearLayout
    private lateinit var etManualCommand: EditText
    private lateinit var btnSendCommand: ImageButton

    // Collapsible Setup, Permissions, Default Assistant & API Key Drawer
    private lateinit var setupHeader: LinearLayout
    private lateinit var setupBody: LinearLayout
    private lateinit var ivSetupChevron: ImageView
    private lateinit var tvSetupSummary: TextView
    private lateinit var tvSetupPill: TextView
    private lateinit var tvPermBadge: TextView
    private lateinit var tvAccessibilityBadge: TextView
    private lateinit var tvWriteSettingsBadge: TextView
    private lateinit var tvDefaultAssistantBadge: TextView
    private lateinit var btnGrantPermissions: Button
    private lateinit var btnOpenAccessibility: Button
    private lateinit var btnOpenWriteSettings: Button
    private lateinit var btnSetDefaultAssistant: Button
    private lateinit var etApiKey: EditText
    private lateinit var btnSaveApiKey: Button
    private lateinit var btnClearApiKey: Button
    private lateinit var tvApiKeyNote: TextView

    // Bottom Tabs: History / Favorites / Live Log
    private lateinit var tabHistory: TextView
    private lateinit var tabFavorites: TextView
    private lateinit var tabLog: TextView
    private lateinit var paneHistory: LinearLayout
    private lateinit var paneFavorites: LinearLayout
    private lateinit var paneLog: LinearLayout
    private lateinit var historyHeaderBar: LinearLayout
    private lateinit var tvHistoryCount: TextView
    private lateinit var btnClearHistory: TextView
    private lateinit var favoritesHeaderBar: LinearLayout
    private lateinit var tvFavoritesCount: TextView
    private lateinit var btnClearFavorites: TextView
    private lateinit var historyItemsContainer: LinearLayout
    private lateinit var favoritesItemsContainer: LinearLayout
    private lateinit var emptyHistoryView: LinearLayout
    private lateinit var emptyFavoritesView: LinearLayout
    private lateinit var tvActivityLog: TextView
    private lateinit var btnClearLog: TextView

    // Runtime State
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListening: Boolean = false
    private var isSetupExpanded: Boolean = false
    private var isVoiceStudioExpanded: Boolean = false
    private var pendingStartWakeAfterPerm: Boolean = false
    private var activeTab: Int = TAB_HISTORY

    private val logLines = ArrayDeque<String>()
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val grantedCount = results.values.count { it }
        appendLog("Runtime permissions updated ($grantedCount/${results.size} granted).")
        refreshStatusBadges()
        if (pendingStartWakeAfterPerm &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartWakeAfterPerm = false
            WakeWordService.start(this)
        } else {
            pendingStartWakeAfterPerm = false
        }
    }

    private val defaultAssistantLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        refreshStatusBadges()
        val isDef = SettingsHelper.isDefaultAssistant(this)
        appendLog(
            if (isDef) "Alexa is now set as the Default Digital Assistant!"
            else "Returned from Default Assistant selection."
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        store = CommandStore(this)
        bindViews()
        applyWindowInsets()
        initVoiceAndSpeech()
        setupListeners()

        etApiKey.setText(store.getApiKey())
        applyLocaleUi(store.getLocaleTag())
        syncVoiceStudioUi()
        selectTab(TAB_HISTORY)
        renderHistoryAndFavorites()
        refreshStatusBadges()
        refreshWakeWordCard()

        AssistantService.onLogCallback = { message -> appendLog("[Service] $message") }
        AssistantService.onConnectionChanged = { connected ->
            appendLog(if (connected) "Accessibility Service active." else "Accessibility Service disconnected.")
            refreshStatusBadges()
        }
        WakeWordService.onLogCallback = { message ->
            appendLog(message)
            renderHistoryAndFavorites()
        }
        WakeWordService.onStatusChanged = { _, _ -> refreshWakeWordCard() }

        appendLog("Alexa v1.3 ready (${if (store.getApiKey().isNotEmpty()) "Gemini + Offline" else "100% Offline"}). Natural HD Voice active.")
        handleAssistLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAssistLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshStatusBadges()
        refreshWakeWordCard()
        renderHistoryAndFavorites()
    }

    override fun onDestroy() {
        super.onDestroy()
        AssistantService.onLogCallback = null
        AssistantService.onConnectionChanged = null
        WakeWordService.onLogCallback = null
        WakeWordService.onStatusChanged = null
        speechRecognizer?.destroy()
        speechRecognizer = null
        voiceEngine.shutdown()
    }

    private fun handleAssistLaunchIntent(launchIntent: Intent?) {
        val action = launchIntent?.action
        val autoListen = launchIntent?.getBooleanExtra(EXTRA_AUTO_LISTEN, false) == true ||
            action == Intent.ACTION_ASSIST ||
            action == Intent.ACTION_VOICE_COMMAND ||
            action == Intent.ACTION_SEARCH_LONG_PRESS
        if (autoListen) {
            appendLog("Invoked as Default Voice Assistant — listening…")
            voiceOrbView.postDelayed({
                if (!isListening) startVoiceListening()
            }, 350L)
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        contentContainer = findViewById(R.id.contentContainer)
        tvEngineBadge = findViewById(R.id.tvEngineBadge)
        btnLangHi = findViewById(R.id.btnLangHi)
        btnLangEn = findViewById(R.id.btnLangEn)
        voiceOrbView = findViewById(R.id.voiceOrbView)
        tvVoiceStatus = findViewById(R.id.tvVoiceStatus)
        tvTranscript = findViewById(R.id.tvTranscript)
        tvAssistantReply = findViewById(R.id.tvAssistantReply)
        tvWakeSubtitle = findViewById(R.id.tvWakeSubtitle)
        tvWakeBadge = findViewById(R.id.tvWakeBadge)
        btnToggleWakeWord = findViewById(R.id.btnToggleWakeWord)

        voiceStudioHeader = findViewById(R.id.voiceStudioHeader)
        voiceStudioBody = findViewById(R.id.voiceStudioBody)
        ivVoiceStudioChevron = findViewById(R.id.ivVoiceStudioChevron)
        tvActiveVoiceName = findViewById(R.id.tvActiveVoiceName)
        voicePresetsContainer = findViewById(R.id.voicePresetsContainer)
        btnCycleVoice = findViewById(R.id.btnCycleVoice)
        btnTestVoice = findViewById(R.id.btnTestVoice)
        seekPitch = findViewById(R.id.seekPitch)
        seekSpeed = findViewById(R.id.seekSpeed)
        tvPitchValue = findViewById(R.id.tvPitchValue)
        tvSpeedValue = findViewById(R.id.tvSpeedValue)
        rowContinuousMode = findViewById(R.id.rowContinuousMode)
        tvContinuousBadge = findViewById(R.id.tvContinuousBadge)

        quickChipsContainer = findViewById(R.id.quickChipsContainer)
        etManualCommand = findViewById(R.id.etManualCommand)
        btnSendCommand = findViewById(R.id.btnSendCommand)

        setupHeader = findViewById(R.id.setupHeader)
        setupBody = findViewById(R.id.setupBody)
        ivSetupChevron = findViewById(R.id.ivSetupChevron)
        tvSetupSummary = findViewById(R.id.tvSetupSummary)
        tvSetupPill = findViewById(R.id.tvSetupPill)
        tvPermBadge = findViewById(R.id.tvPermBadge)
        tvAccessibilityBadge = findViewById(R.id.tvAccessibilityBadge)
        tvWriteSettingsBadge = findViewById(R.id.tvWriteSettingsBadge)
        tvDefaultAssistantBadge = findViewById(R.id.tvDefaultAssistantBadge)
        btnGrantPermissions = findViewById(R.id.btnGrantPermissions)
        btnOpenAccessibility = findViewById(R.id.btnOpenAccessibility)
        btnOpenWriteSettings = findViewById(R.id.btnOpenWriteSettings)
        btnSetDefaultAssistant = findViewById(R.id.btnSetDefaultAssistant)
        etApiKey = findViewById(R.id.etApiKey)
        btnSaveApiKey = findViewById(R.id.btnSaveApiKey)
        btnClearApiKey = findViewById(R.id.btnClearApiKey)
        tvApiKeyNote = findViewById(R.id.tvApiKeyNote)

        tabHistory = findViewById(R.id.tabHistory)
        tabFavorites = findViewById(R.id.tabFavorites)
        tabLog = findViewById(R.id.tabLog)
        paneHistory = findViewById(R.id.paneHistory)
        paneFavorites = findViewById(R.id.paneFavorites)
        paneLog = findViewById(R.id.paneLog)
        historyHeaderBar = findViewById(R.id.historyHeaderBar)
        tvHistoryCount = findViewById(R.id.tvHistoryCount)
        btnClearHistory = findViewById(R.id.btnClearHistory)
        favoritesHeaderBar = findViewById(R.id.favoritesHeaderBar)
        tvFavoritesCount = findViewById(R.id.tvFavoritesCount)
        btnClearFavorites = findViewById(R.id.btnClearFavorites)
        historyItemsContainer = findViewById(R.id.historyItemsContainer)
        favoritesItemsContainer = findViewById(R.id.favoritesItemsContainer)
        emptyHistoryView = findViewById(R.id.emptyHistoryView)
        emptyFavoritesView = findViewById(R.id.emptyFavoritesView)
        tvActivityLog = findViewById(R.id.tvActivityLog)
        btnClearLog = findViewById(R.id.btnClearLog)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime()
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            windowInsets
        }
    }

    private fun initVoiceAndSpeech() {
        voiceEngine = VoiceEngine(
            context = this,
            store = store,
            onStartSpeaking = {
                voiceOrbView.setMode(VoiceOrbView.Mode.SPEAKING)
                tvVoiceStatus.text = getString(R.string.status_speaking)
            },
            onFinishedSpeaking = {
                if (!isListening) {
                    resetOrbToIdle()
                    if (store.isContinuousMode() && !isFinishing && !isDestroyed) {
                        voiceOrbView.postDelayed({
                            if (!isListening && !voiceEngine.isSpeaking && store.isContinuousMode()) {
                                startVoiceListening()
                            }
                        }, 550L)
                    }
                }
            }
        )
        voiceEngine.setOnReadyListener {
            syncVoiceStudioUi()
            appendLog("VoiceEngine ready: ${voiceEngine.activeVoiceDisplayName}")
        }

        if (SpeechRecognizer.isRecognitionAvailable(this)) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        isListening = true
                        voiceOrbView.setMode(VoiceOrbView.Mode.LISTENING)
                        tvVoiceStatus.text = getString(
                            if (isHindiLocale()) R.string.status_listening_hi else R.string.status_listening_en
                        )
                    }

                    override fun onBeginningOfSpeech() {}

                    override fun onRmsChanged(rmsdB: Float) {
                        voiceOrbView.updateRmsDb(rmsdB)
                    }

                    override fun onBufferReceived(buffer: ByteArray?) {}

                    override fun onEndOfSpeech() {
                        isListening = false
                        voiceOrbView.setMode(VoiceOrbView.Mode.PROCESSING)
                        tvVoiceStatus.text = getString(R.string.status_processing)
                    }

                    override fun onError(error: Int) {
                        isListening = false
                        voiceOrbView.setMode(VoiceOrbView.Mode.ERROR)
                        val desc = speechErrorMessage(error)
                        tvVoiceStatus.text = desc
                        appendLog("SpeechRecognizer error: $desc")
                        WakeWordService.resumeAfterForegroundMic(this@MainActivity)
                        voiceOrbView.postDelayed({
                            if (!isListening) resetOrbToIdle()
                        }, 1600L)
                    }

                    override fun onResults(results: Bundle?) {
                        isListening = false
                        WakeWordService.resumeAfterForegroundMic(this@MainActivity)
                        val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        val spoken = matches?.firstOrNull()?.trim().orEmpty()
                        if (spoken.isNotEmpty()) {
                            runCommand(spoken, sourceLabel = "voice")
                        } else {
                            resetOrbToIdle()
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        if (partial.isNotEmpty()) {
                            tvTranscript.text = "\"$partial\""
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
        } else {
            appendLog("On-device SpeechRecognizer unavailable; manual text & quick chips ready.")
        }
    }

    private fun setupListeners() {
        btnLangHi.setOnClickListener {
            store.setLocaleTag("hi-IN")
            applyLocaleUi("hi-IN")
            syncVoiceStudioUi()
            appendLog("Language switched to Hindi / Hinglish (hi-IN).")
        }
        btnLangEn.setOnClickListener {
            store.setLocaleTag("en-IN")
            applyLocaleUi("en-IN")
            syncVoiceStudioUi()
            appendLog("Language switched to English (en-IN).")
        }

        voiceOrbView.setOnClickListener {
            if (isListening) stopVoiceListening() else startVoiceListening()
        }

        btnToggleWakeWord.setOnClickListener { toggleBackgroundWakeWord() }

        // Voice Studio listeners
        voiceStudioHeader.setOnClickListener { toggleVoiceStudioPanel() }

        btnCycleVoice.setOnClickListener {
            val nextLabel = voiceEngine.cycleNextVoice(store.getLocaleTag())
            syncVoiceStudioUi()
            appendLog("Switched Alexa voice to: $nextLabel")
            val preview = if (isHindiLocale()) {
                "नमस्ते! मैं एलेक्सा हूँ। क्या यह नई आवाज़ आपको पसंद आई?"
            } else {
                "Hello! I'm Alexa. How does this voice sound to you?"
            }
            speakReply(preview)
        }

        btnTestVoice.setOnClickListener {
            val preview = if (isHindiLocale()) {
                "नमस्ते! मैं आपकी असिस्टेंट एलेक्सा हूँ। बताइए, आज मैं आपकी क्या मदद कर सकती हूँ?"
            } else {
                "Hi there! I'm Alexa, your personal voice assistant. How can I help you today?"
            }
            speakReply(preview)
        }

        seekPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pitch = 0.75f + (progress / 100f)
                tvPitchValue.text = String.format(Locale.US, "%.2fx", pitch)
                if (fromUser) {
                    store.setVoicePitch(pitch)
                    store.setVoicePreset("custom")
                    voiceEngine.applySettings(store.getLocaleTag())
                    renderVoicePresetChips()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val rate = 0.75f + (progress / 100f)
                tvSpeedValue.text = String.format(Locale.US, "%.2fx", rate)
                if (fromUser) {
                    store.setVoiceRate(rate)
                    store.setVoicePreset("custom")
                    voiceEngine.applySettings(store.getLocaleTag())
                    renderVoicePresetChips()
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        rowContinuousMode.setOnClickListener {
            val updated = !store.isContinuousMode()
            store.setContinuousMode(updated)
            syncVoiceStudioUi()
            appendLog(
                if (updated) "Continuous hands-free conversation enabled."
                else "Continuous conversation turned off."
            )
        }

        btnSendCommand.setOnClickListener { submitManualCommand() }
        etManualCommand.setOnEditorActionListener { _, actionId, event ->
            val isEnter = actionId == EditorInfo.IME_ACTION_SEND ||
                (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
            if (isEnter) {
                submitManualCommand()
                true
            } else {
                false
            }
        }

        setupHeader.setOnClickListener { toggleSetupPanel() }

        btnGrantPermissions.setOnClickListener {
            permissionLauncher.launch(requiredRuntimePermissions())
        }
        btnOpenAccessibility.setOnClickListener {
            appendLog("Opening Android Accessibility Settings…")
            SettingsHelper.openAccessibilitySettings(this)
        }
        btnOpenWriteSettings.setOnClickListener {
            appendLog("Opening Modify System Settings permission…")
            SettingsHelper.openWriteSettingsPermission(this)
        }
        btnSetDefaultAssistant.setOnClickListener {
            openDefaultAssistantFlow()
        }

        btnSaveApiKey.setOnClickListener {
            val key = etApiKey.text.toString().trim()
            store.setApiKey(key)
            refreshStatusBadges()
            val msg = if (key.isNotEmpty()) {
                "Gemini API key saved locally (gemini-2.5-flash active)."
            } else {
                "Key empty — running 100% offline engine."
            }
            appendLog(msg)
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        btnClearApiKey.setOnClickListener {
            etApiKey.setText("")
            store.setApiKey("")
            refreshStatusBadges()
            appendLog("Gemini API key cleared. Switched to 100% Offline Engine.")
            Toast.makeText(this, "API key cleared (Offline mode)", Toast.LENGTH_SHORT).show()
        }

        tabHistory.setOnClickListener { selectTab(TAB_HISTORY) }
        tabFavorites.setOnClickListener { selectTab(TAB_FAVORITES) }
        tabLog.setOnClickListener { selectTab(TAB_LOG) }

        btnClearHistory.setOnClickListener {
            store.clearHistory()
            renderHistoryAndFavorites()
            appendLog("Cleared all command history.")
            Toast.makeText(this, "History cleared", Toast.LENGTH_SHORT).show()
        }

        btnClearFavorites.setOnClickListener {
            store.clearFavorites()
            renderHistoryAndFavorites()
            appendLog("Cleared all favorite commands.")
            Toast.makeText(this, "Favorites cleared", Toast.LENGTH_SHORT).show()
        }

        btnClearLog.setOnClickListener {
            logLines.clear()
            tvActivityLog.text = ""
        }
    }

    private fun openDefaultAssistantFlow() {
        val roleIntent = SettingsHelper.createDefaultAssistantRoleIntent(this)
        if (roleIntent != null) {
            appendLog("Opening system Default Digital Assistant picker…")
            try {
                defaultAssistantLauncher.launch(roleIntent)
                return
            } catch (_: Exception) {
            }
        }
        appendLog("Opening Default Voice Assistant settings…")
        SettingsHelper.openDefaultAssistantSettings(this)
    }

    private fun syncVoiceStudioUi() {
        tvActiveVoiceName.text = voiceEngine.activeVoiceDisplayName
        val pitch = store.getVoicePitch()
        val rate = store.getVoiceRate()
        seekPitch.progress = ((pitch - 0.75f) * 100f).toInt().coerceIn(0, 60)
        seekSpeed.progress = ((rate - 0.75f) * 100f).toInt().coerceIn(0, 60)
        tvPitchValue.text = String.format(Locale.US, "%.2fx", pitch)
        tvSpeedValue.text = String.format(Locale.US, "%.2fx", rate)
        applyBadgeStyle(tvContinuousBadge, store.isContinuousMode(), R.string.badge_active, R.string.badge_off)
        renderVoicePresetChips()
    }

    private fun renderVoicePresetChips() {
        voicePresetsContainer.removeAllViews()
        val activePreset = store.getVoicePreset()
        val density = resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val marginEnd = (8 * density).toInt()
        val minHeightPx = (40 * density).toInt()
        val font = ResourcesCompat.getFont(this, R.font.plus_jakarta_sans)

        for (preset in VoiceEngine.PRESETS) {
            val selected = preset.id == activePreset
            val chip = TextView(this).apply {
                text = preset.label
                textSize = 12f
                typeface = font
                gravity = Gravity.CENTER
                minHeight = minHeightPx
                setPadding(padH, 0, padH, 0)
                if (selected) {
                    setBackgroundResource(R.drawable.bg_segment_active)
                    setTextColor(getColor(R.color.cyan_text_dark))
                } else {
                    setBackgroundResource(R.drawable.bg_chip_command)
                    setTextColor(getColor(R.color.text_primary))
                }
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    minHeightPx
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener {
                    voiceEngine.applyPreset(preset.id)
                    syncVoiceStudioUi()
                    appendLog("Voice style set to ${preset.label}.")
                    val sample = if (isHindiLocale()) {
                        "यह ${preset.label} स्टाइल की आवाज़ है।"
                    } else {
                        "This is the ${preset.label} voice style."
                    }
                    speakReply(sample)
                }
            }
            voicePresetsContainer.addView(chip)
        }
    }

    private fun speakReply(text: String) {
        if (text.isBlank()) return
        tvAssistantReply.visibility = View.VISIBLE
        tvAssistantReply.text = text
        voiceEngine.speak(text)
    }

    private fun startVoiceListening() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(requiredRuntimePermissions())
            appendLog("Microphone permission required before listening.")
            return
        }

        val recognizer = speechRecognizer
        if (recognizer == null) {
            Toast.makeText(this, "Speech recognizer not available on this device.", Toast.LENGTH_SHORT).show()
            return
        }

        voiceEngine.stop()
        WakeWordService.pauseForForegroundMic(this)
        val localeTag = store.getLocaleTag()
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        try {
            recognizer.startListening(intent)
            isListening = true
            voiceOrbView.setMode(VoiceOrbView.Mode.LISTENING)
            tvVoiceStatus.text = getString(
                if (isHindiLocale()) R.string.status_listening_hi else R.string.status_listening_en
            )
            appendLog("Listening ($localeTag)…")
        } catch (e: Exception) {
            isListening = false
            WakeWordService.resumeAfterForegroundMic(this)
            appendLog("Could not start SpeechRecognizer: ${e.localizedMessage}")
            resetOrbToIdle()
        }
    }

    private fun stopVoiceListening() {
        isListening = false
        speechRecognizer?.stopListening()
        WakeWordService.resumeAfterForegroundMic(this)
        resetOrbToIdle()
    }

    private fun toggleBackgroundWakeWord() {
        if (WakeWordService.isRunning) {
            WakeWordService.stop(this)
            refreshWakeWordCard()
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            pendingStartWakeAfterPerm = true
            permissionLauncher.launch(requiredRuntimePermissions())
            appendLog("Grant microphone permission to enable Background Alexa.")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingStartWakeAfterPerm = true
            permissionLauncher.launch(requiredRuntimePermissions())
            return
        }
        WakeWordService.start(this)
        refreshWakeWordCard()
    }

    private fun refreshWakeWordCard() {
        val active = WakeWordService.isRunning
        applyBadgeStyle(tvWakeBadge, active, R.string.badge_active, R.string.badge_off)
        if (active) {
            tvWakeSubtitle.text = WakeWordService.currentStateLabel
            btnToggleWakeWord.text = getString(R.string.btn_wake_stop)
            btnToggleWakeWord.setBackgroundResource(R.drawable.bg_cyan_outline_button)
            btnToggleWakeWord.setTextColor(getColor(R.color.cyan_accent))
        } else {
            tvWakeSubtitle.text = getString(R.string.wake_card_subtitle_off)
            btnToggleWakeWord.text = getString(R.string.btn_wake_start)
            btnToggleWakeWord.setBackgroundResource(R.drawable.bg_cyan_button)
            btnToggleWakeWord.setTextColor(getColor(R.color.cyan_text_dark))
        }
    }

    private fun resetOrbToIdle() {
        voiceOrbView.setMode(VoiceOrbView.Mode.IDLE)
        tvVoiceStatus.text = getString(
            if (isHindiLocale()) R.string.status_idle_hi else R.string.status_idle_en
        )
    }

    private fun submitManualCommand() {
        val text = etManualCommand.text.toString().trim()
        if (text.isEmpty()) return
        etManualCommand.setText("")
        runCommand(text, sourceLabel = "typed")
    }

    private fun runCommand(command: String, sourceLabel: String) {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return

        tvTranscript.text = "\"$trimmed\""
        voiceOrbView.setMode(VoiceOrbView.Mode.PROCESSING)
        tvVoiceStatus.text = getString(R.string.status_processing)
        appendLog("Command ($sourceLabel): $trimmed")

        val localeTag = store.getLocaleTag()
        val apiKey = store.getApiKey()

        lifecycleScope.launch {
            val plan = CommandBrain.process(trimmed, apiKey, localeTag)
            val isHistoryClear = plan.actions.any { it.type == "CLEAR_HISTORY" }
            if (!isHistoryClear) {
                store.addHistory(trimmed, plan.source, timeFormat.format(Date()))
                renderHistoryAndFavorites()
            }

            appendLog("Plan [${plan.source.uppercase(Locale.ROOT)}]: ${plan.actions.size} action(s) — \"${plan.speak}\"")

            val handledSpeech = dispatchActions(plan.actions)
            if (!handledSpeech && plan.speak.isNotBlank()) {
                speakReply(plan.speak)
            } else if (!voiceEngine.isSpeaking) {
                voiceOrbView.postDelayed({ if (!isListening) resetOrbToIdle() }, 900L)
            }
        }
    }

    private fun dispatchActions(actions: List<AssistantAction>): Boolean {
        if (actions.isEmpty()) return false
        var handledSpeech = false
        val remaining = mutableListOf<AssistantAction>()

        for (action in actions) {
            when (action.type.uppercase(Locale.ROOT)) {
                "CLEAR_HISTORY" -> {
                    store.clearHistory()
                    renderHistoryAndFavorites()
                    appendLog("Cleared all command history.")
                }
                "CLEAR_FAVORITES" -> {
                    store.clearFavorites()
                    renderHistoryAndFavorites()
                    appendLog("Cleared all favorite commands.")
                }
                "REPEAT_LAST" -> {
                    voiceEngine.repeatLast(isHindiLocale())
                    handledSpeech = true
                }
                "STOP_SPEAKING" -> {
                    voiceEngine.stop()
                    handledSpeech = true
                }
                "VOICE_CONTROL" -> {
                    when (action.value.uppercase(Locale.ROOT)) {
                        "NEXT_VOICE" -> {
                            val label = voiceEngine.cycleNextVoice(store.getLocaleTag())
                            appendLog("Switched voice to: $label")
                        }
                        "SLOWER" -> voiceEngine.adjustRate(-0.10f)
                        "FASTER" -> voiceEngine.adjustRate(+0.10f)
                    }
                    syncVoiceStudioUi()
                }
                "DEVICE_SETTING" -> {
                    if (action.value.equals("DEFAULT_ASSISTANT", ignoreCase = true)) {
                        openDefaultAssistantFlow()
                    } else {
                        remaining.add(action)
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
                    appendLog(res.message)
                }
                "OPEN_APP" -> {
                    val (_, msg) = AssistantService.openAppFromContext(this, action.value)
                    appendLog(msg)
                }
                "OPEN_URL" -> {
                    val (_, msg) = AssistantService.openUrlFromContext(this, action.value)
                    appendLog(msg)
                }
                "CALL_CONTACT" -> {
                    val (_, msg) = CallHelper.callContactOrNumber(this, action.value)
                    appendLog(msg)
                }
                "ANSWER_CALL" -> {
                    val (_, msg) = CallHelper.answerIncomingCall(this)
                    appendLog(msg)
                }
                else -> {
                    appendLog("Action ${action.type} needs Accessibility Service. Open Setup above to enable it.")
                    if (!isSetupExpanded) toggleSetupPanel()
                }
            }
        }
        return handledSpeech
    }

    private fun applyLocaleUi(localeTag: String) {
        val hindi = localeTag.lowercase(Locale.ROOT).startsWith("hi")
        voiceEngine.applySettings(localeTag)

        if (hindi) {
            btnLangHi.setBackgroundResource(R.drawable.bg_segment_active)
            btnLangHi.setTextColor(getColor(R.color.cyan_text_dark))
            btnLangEn.background = null
            btnLangEn.setTextColor(getColor(R.color.text_secondary))
        } else {
            btnLangEn.setBackgroundResource(R.drawable.bg_segment_active)
            btnLangEn.setTextColor(getColor(R.color.cyan_text_dark))
            btnLangHi.background = null
            btnLangHi.setTextColor(getColor(R.color.text_secondary))
        }

        if (!isListening) {
            tvVoiceStatus.text = getString(if (hindi) R.string.status_idle_hi else R.string.status_idle_en)
            if (tvAssistantReply.visibility != View.VISIBLE) {
                tvTranscript.text = getString(
                    if (hindi) R.string.transcript_placeholder_hi else R.string.transcript_placeholder_en
                )
            }
        }

        populateQuickChips(hindi)
    }

    private fun populateQuickChips(hindi: Boolean) {
        quickChipsContainer.removeAllViews()
        val chips = if (hindi) {
            listOf(
                "Torch On" to "Torch on karo",
                "Torch Off" to "Torch band karo",
                "Phone Silent" to "Phone silent karo",
                "Volume Full" to "Sound full karo",
                "6 AM Alarm" to "Subah 6 baje ka alarm lagao",
                "5 Min Timer" to "5 minute ka timer lagao",
                "YouTube Lo-Fi" to "YouTube par Lo-Fi music search karo",
                "Wi-Fi" to "Wi-Fi on karo",
                "Default Assistant" to "Default assistant settings kholo",
                "Clear History" to "Purani history delete karo",
                "Screenshot" to "Screenshot lo"
            )
        } else {
            listOf(
                "Torch On" to "Turn on flashlight",
                "Torch Off" to "Turn off flashlight",
                "Silent Mode" to "Set phone silent",
                "Volume Max" to "Set volume full",
                "6 AM Alarm" to "Set alarm for 6 am",
                "5 Min Timer" to "Set 5 minute timer",
                "YouTube Lo-Fi" to "Search YouTube for Lo-Fi music",
                "Wi-Fi" to "Open Wi-Fi settings",
                "Default Assistant" to "Open default assistant settings",
                "Clear History" to "Clear all history",
                "Screenshot" to "Take screenshot"
            )
        }

        val density = resources.displayMetrics.density
        val padH = (16 * density).toInt()
        val marginEnd = (8 * density).toInt()
        val minHeightPx = (48 * density).toInt()
        val font = ResourcesCompat.getFont(this, R.font.plus_jakarta_sans)

        for ((label, command) in chips) {
            val chip = TextView(this).apply {
                text = label
                textSize = 13f
                typeface = font
                setTextColor(getColor(R.color.text_primary))
                setBackgroundResource(R.drawable.bg_chip_command)
                gravity = Gravity.CENTER
                minHeight = minHeightPx
                setPadding(padH, 0, padH, 0)
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    minHeightPx
                ).apply { setMargins(0, 0, marginEnd, 0) }
                setOnClickListener { runCommand(command, sourceLabel = "chip") }
            }
            quickChipsContainer.addView(chip)
        }
    }

    private fun toggleVoiceStudioPanel() {
        TransitionManager.beginDelayedTransition(contentContainer, AutoTransition().apply {
            duration = 200L
        })
        isVoiceStudioExpanded = !isVoiceStudioExpanded
        voiceStudioBody.visibility = if (isVoiceStudioExpanded) View.VISIBLE else View.GONE
        ivVoiceStudioChevron.animate().rotation(if (isVoiceStudioExpanded) 180f else 0f).setDuration(200L).start()
    }

    private fun toggleSetupPanel() {
        TransitionManager.beginDelayedTransition(contentContainer, AutoTransition().apply {
            duration = 200L
        })
        isSetupExpanded = !isSetupExpanded
        setupBody.visibility = if (isSetupExpanded) View.VISIBLE else View.GONE
        ivSetupChevron.animate().rotation(if (isSetupExpanded) 180f else 0f).setDuration(200L).start()
    }

    private fun refreshStatusBadges() {
        val permsGranted = areCorePermissionsGranted()
        val accessibilityActive = AssistantService.isConnected()
        val writeSettingsActive = SettingsHelper.canWriteSettings(this)
        val defaultAssistantActive = SettingsHelper.isDefaultAssistant(this)
        val hasApiKey = store.getApiKey().isNotEmpty()

        applyBadgeStyle(tvPermBadge, permsGranted, R.string.badge_ready, R.string.badge_needed)
        applyBadgeStyle(tvAccessibilityBadge, accessibilityActive, R.string.badge_active, R.string.badge_off)
        applyBadgeStyle(tvWriteSettingsBadge, writeSettingsActive, R.string.badge_active, R.string.badge_off)
        applyBadgeStyle(tvDefaultAssistantBadge, defaultAssistantActive, R.string.badge_active, R.string.badge_off)

        val readyCount = listOf(permsGranted, accessibilityActive, writeSettingsActive, defaultAssistantActive).count { it }
        val allReady = readyCount == 4
        tvSetupSummary.text = "$readyCount/4 ready • ${if (hasApiKey) "Gemini Key Set" else "Offline Mode"}"
        applyBadgeStyle(tvSetupPill, allReady, R.string.badge_ready, R.string.badge_needed)

        tvEngineBadge.text = getString(if (hasApiKey) R.string.engine_hybrid else R.string.engine_offline)
        tvApiKeyNote.text = getString(
            if (hasApiKey) R.string.api_key_saved_note else R.string.api_key_offline_note
        )
    }

    private fun applyBadgeStyle(view: TextView, ok: Boolean, okTextRes: Int, warnTextRes: Int) {
        view.text = getString(if (ok) okTextRes else warnTextRes)
        view.setBackgroundResource(if (ok) R.drawable.bg_badge_ok else R.drawable.bg_badge_warn)
        view.setTextColor(getColor(if (ok) R.color.status_ok else R.color.status_warn))
    }

    private fun selectTab(tab: Int) {
        activeTab = tab
        val tabs = listOf(tabHistory, tabFavorites, tabLog)
        tabs.forEachIndexed { index, tv ->
            val selected = index == tab
            if (selected) {
                tv.setBackgroundResource(R.drawable.bg_segment_active)
                tv.setTextColor(getColor(R.color.cyan_text_dark))
            } else {
                tv.background = null
                tv.setTextColor(getColor(R.color.text_secondary))
            }
        }
        paneHistory.visibility = if (tab == TAB_HISTORY) View.VISIBLE else View.GONE
        paneFavorites.visibility = if (tab == TAB_FAVORITES) View.VISIBLE else View.GONE
        paneLog.visibility = if (tab == TAB_LOG) View.VISIBLE else View.GONE
    }

    private fun renderHistoryAndFavorites() {
        val inflater = LayoutInflater.from(this)

        val history = store.getHistory()
        historyItemsContainer.removeAllViews()
        historyHeaderBar.visibility = if (history.isEmpty()) View.GONE else View.VISIBLE
        tvHistoryCount.text = "${history.size} saved command(s)"
        emptyHistoryView.visibility = if (history.isEmpty()) View.VISIBLE else View.GONE
        for (item in history) {
            val row = inflater.inflate(R.layout.item_command_row, historyItemsContainer, false)
            bindCommandRow(
                row = row,
                command = item.command,
                meta = "${item.timestamp} • ${item.source.uppercase(Locale.ROOT)}"
            )
            historyItemsContainer.addView(row)
        }

        val favorites = store.getFavorites()
        favoritesItemsContainer.removeAllViews()
        favoritesHeaderBar.visibility = if (favorites.isEmpty()) View.GONE else View.VISIBLE
        tvFavoritesCount.text = "${favorites.size} pinned favorite(s)"
        emptyFavoritesView.visibility = if (favorites.isEmpty()) View.VISIBLE else View.GONE
        for (favCommand in favorites) {
            val row = inflater.inflate(R.layout.item_command_row, favoritesItemsContainer, false)
            bindCommandRow(
                row = row,
                command = favCommand,
                meta = "Pinned Favorite • Tap to replay"
            )
            favoritesItemsContainer.addView(row)
        }
    }

    private fun bindCommandRow(row: View, command: String, meta: String) {
        val tvText = row.findViewById<TextView>(R.id.tvCommandText)
        val tvMeta = row.findViewById<TextView>(R.id.tvCommandMeta)
        val btnReplay = row.findViewById<ImageButton>(R.id.btnReplay)
        val btnFavorite = row.findViewById<ImageButton>(R.id.btnFavorite)

        tvText.text = command
        tvMeta.text = meta

        val starred = store.isFavorite(command)
        btnFavorite.setImageResource(if (starred) R.drawable.ic_star_filled else R.drawable.ic_star_outline)

        val replayAction = View.OnClickListener { runCommand(command, sourceLabel = "replay") }
        row.setOnClickListener(replayAction)
        btnReplay.setOnClickListener(replayAction)

        btnFavorite.setOnClickListener {
            val nowFav = store.toggleFavorite(command)
            appendLog(if (nowFav) "Pinned favorite: \"$command\"" else "Removed favorite: \"$command\"")
            renderHistoryAndFavorites()
        }
    }

    private fun appendLog(message: String) {
        val line = "[${timeFormat.format(Date())}] $message"
        logLines.addFirst(line)
        while (logLines.size > MAX_LOG_LINES) {
            logLines.removeLast()
        }
        tvActivityLog.text = logLines.joinToString("\n")
    }

    private fun requiredRuntimePermissions(): Array<String> {
        val list = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_CONTACTS,
            Manifest.permission.CALL_PHONE,
            Manifest.permission.ANSWER_PHONE_CALLS,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list.toTypedArray()
    }

    private fun areCorePermissionsGranted(): Boolean = requiredRuntimePermissions().all { perm ->
        ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED
    }

    private fun isHindiLocale(): Boolean =
        store.getLocaleTag().lowercase(Locale.ROOT).startsWith("hi")

    private fun speechErrorMessage(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error"
        SpeechRecognizer.ERROR_CLIENT -> "Speech client error"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission needed"
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech network error"
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech matched — try again"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Recognizer busy"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard"
        else -> "Recognition error ($code)"
    }

    companion object {
        const val EXTRA_AUTO_LISTEN = "extra_auto_listen"
        private const val TAB_HISTORY = 0
        private const val TAB_FAVORITES = 1
        private const val TAB_LOG = 2
        private const val MAX_LOG_LINES = 80
    }
}
