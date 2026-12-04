# Alexa — Standalone Native Android AI Voice Assistant

A 100% standalone native Kotlin Android voice assistant (`com.lalan.alexa.standalone`) with **no Python server, no Termux, and no external backend required**.

## Highlights

- **Built-in Hybrid Brain (`CommandBrain.kt`)**:
  - **100% Offline Hindi (Devanagari), Hinglish & English Engine** for Flashlight, Volume/Ringer, Brightness, Alarms/Timers, all Android Settings panels, Calls & Answer Call, YouTube/Google deep-link searches, App launching, and UI Click/Type automation.
  - **Optional Gemini REST Mode (`gemini-2.5-flash`)**: Save your own Gemini API key inside the collapsible **Setup & Gemini AI** card to unlock complex multi-step JSON action plans via direct `HttpURLConnection` (automatically falls back to the offline engine if blank, offline, or on error).
- **Native Device Controllers (`SettingsHelper.kt`, `CallHelper.kt`, `AssistantService.kt`)**:
  - Direct hardware APIs (`CameraManager`, `AudioManager`, `Settings.System`, `AlarmClock`, `ContactsContract`, `TelecomManager.acceptRingingCall()`).
  - Full `AccessibilityService` executor supporting 19 sequential actions with clickable-parent traversal, `dispatchGesture` tap fallback, and automatic switch-toggling on Android 10+ Settings panels.
- **Dark Navy & Electric Cyan Console (`activity_main.xml`, `VoiceOrbView.kt`)**:
  - Custom audio-reactive animated Voice Orb, `HI` / `EN` language switch, one-tap Quick Command Chips, collapsible Setup/Permissions/API Key panel with live badges, and persisted History / Favorites / Live Log tabs.

---

## Build APK Steps

### Option 1: Android Studio / CLI
1. Export the project ZIP from AI Studio (or open this folder in Android Studio).
2. Let Gradle sync automatically (standard AndroidX + Kotlin Coroutines only).
3. Build the debug APK:
   ```bash
   ./gradlew :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### Option 2: AndroidIDE / CodeAssist (On-Device Build)
1. Extract the exported project ZIP into your local projects directory.
2. Open the project folder in **AndroidIDE** or **CodeAssist**.
3. Run **Build → Build Debug APK** and install the generated APK.

---

## Unlocking Restricted Accessibility Settings on Android 13–15

When installing a sideloaded APK on Android 13, 14, or 15, Android blocks Accessibility Services by default with a *"Restricted setting — For your security, this setting is currently unavailable"* prompt. Follow these steps once:

1. Open **Settings → Accessibility → Downloaded apps → Alexa Voice Automation**.
2. Tap the toggle once so Android displays the **"Restricted setting"** notice, then tap **OK**.
3. Go to **Settings → Apps → See all apps → Alexa**.
4. Tap the **three-dot menu (`⋮`)** in the top-right corner and select **Allow restricted settings** (authenticate with PIN/fingerprint).
   - *Android 15 note*: On some Android 15 devices, scroll down inside **App info → Alexa** to find the **Allow restricted settings** toggle directly.
5. Return to **Settings → Accessibility → Downloaded apps → Alexa Voice Automation** and switch **Use Alexa Voice Automation** to **ON**.

## Recommended First-Launch Setup

1. Expand **Setup, Permissions & Gemini AI** at the center of the app.
2. Tap **Grant Runtime Permissions** (Microphone, Contacts, Phone, Camera, Bluetooth).
3. Tap **Enable Accessibility Service** to turn on UI automation, screenshots, lock screen, and Android 10+ auto-toggles.
4. Tap **Allow Modify System Settings** to enable direct screen brightness adjustments.
5. *(Optional)* Paste your Gemini API key and tap **Save Key** for multi-step AI planning, or leave it empty for 100% offline operation.
