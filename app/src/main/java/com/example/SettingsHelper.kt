package com.example

import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import java.util.Locale

data class SettingExecutionResult(
    val success: Boolean,
    val message: String,
    val openedPanelOrScreen: Boolean = false,
    val toggleKeyword: String? = null,
    val desiredState: Boolean? = null
)

object SettingsHelper {

    fun canWriteSettings(context: Context): Boolean = Settings.System.canWrite(context)

    fun openWriteSettingsPermission(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_WRITE_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        safeStartActivity(context, intent)
    }

    fun openAccessibilitySettings(context: Context) {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        safeStartActivity(context, intent)
    }

    fun isDefaultAssistant(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT)) {
                return rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)
            }
        }
        val current = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
        return current.contains(context.packageName)
    }

    fun createDefaultAssistantRoleIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                return rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
            }
        }
        return null
    }

    fun openDefaultAssistantSettings(context: Context): Boolean {
        return safeStartActivity(
            context,
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) || safeStartActivity(
            context,
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) || safeStartActivity(
            context,
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun executeSetting(
        context: Context,
        settingKey: String,
        extra: String = ""
    ): SettingExecutionResult {
        val key = settingKey.trim().uppercase(Locale.ROOT)
        val desiredToggle: Boolean? = when (extra.trim().uppercase(Locale.ROOT)) {
            "ON", "TRUE", "ENABLE" -> true
            "OFF", "FALSE", "DISABLE" -> false
            else -> null
        }

        return when (key) {
            "FLASHLIGHT_ON" -> toggleFlashlight(context, true)
            "FLASHLIGHT_OFF" -> toggleFlashlight(context, false)

            "VOLUME_UP" -> adjustVolume(context, AudioManager.ADJUST_RAISE, "Volume increased.")
            "VOLUME_DOWN" -> adjustVolume(context, AudioManager.ADJUST_LOWER, "Volume decreased.")
            "VOLUME_MAX" -> setVolumeMax(context)
            "VOLUME_MUTE" -> setVolumeMute(context)
            "VOLUME_SILENT" -> setRingerMode(context, AudioManager.RINGER_MODE_SILENT, "Silent mode enabled.")
            "VOLUME_VIBRATE" -> setRingerMode(context, AudioManager.RINGER_MODE_VIBRATE, "Vibrate mode enabled.")
            "VOLUME_RING" -> setRingerMode(context, AudioManager.RINGER_MODE_NORMAL, "Normal ring mode enabled.")

            "BRIGHTNESS_UP" -> adjustBrightness(context, +55)
            "BRIGHTNESS_DOWN" -> adjustBrightness(context, -55)
            "BRIGHTNESS_MAX" -> setBrightnessAbsolute(context, 255)
            "BRIGHTNESS_MIN" -> setBrightnessAbsolute(context, 15)
            "BRIGHTNESS_AUTO" -> setBrightnessAuto(context)

            "ALARM" -> setAlarm(context, extra)
            "TIMER" -> setTimer(context, extra)

            "WIFI" -> openWifiPanel(context, desiredToggle)
            "INTERNET" -> openInternetPanel(context, desiredToggle)
            "VOLUME_PANEL" -> openVolumePanel(context)
            "BLUETOOTH" -> openSettingsScreen(
                context,
                Settings.ACTION_BLUETOOTH_SETTINGS,
                "Opened Bluetooth settings.",
                toggleKeyword = "Bluetooth",
                desiredState = desiredToggle
            )
            "MOBILE_DATA" -> openMobileDataSettings(context, desiredToggle)
            "HOTSPOT" -> openHotspotSettings(context, desiredToggle)
            "AIRPLANE_MODE" -> openSettingsScreen(
                context,
                Settings.ACTION_AIRPLANE_MODE_SETTINGS,
                "Opened Airplane Mode settings.",
                toggleKeyword = "Airplane",
                desiredState = desiredToggle
            )
            "LOCATION" -> openSettingsScreen(
                context,
                Settings.ACTION_LOCATION_SOURCE_SETTINGS,
                "Opened Location settings.",
                toggleKeyword = "Location",
                desiredState = desiredToggle
            )
            "BATTERY_SAVER" -> openSettingsScreen(
                context,
                Settings.ACTION_BATTERY_SAVER_SETTINGS,
                "Opened Battery Saver settings.",
                toggleKeyword = "Battery Saver",
                desiredState = desiredToggle
            )
            "DARK_MODE" -> openSettingsScreen(
                context,
                Settings.ACTION_DISPLAY_SETTINGS,
                "Opened Display & Dark Mode settings.",
                toggleKeyword = "Dark",
                desiredState = desiredToggle
            )
            "DISPLAY" -> openSettingsScreen(context, Settings.ACTION_DISPLAY_SETTINGS, "Opened Display settings.")
            "SOUND" -> openSettingsScreen(context, Settings.ACTION_SOUND_SETTINGS, "Opened Sound settings.")
            "STORAGE" -> openSettingsScreen(context, Settings.ACTION_INTERNAL_STORAGE_SETTINGS, "Opened Storage settings.")
            "APPS" -> openSettingsScreen(context, Settings.ACTION_APPLICATION_SETTINGS, "Opened Application settings.")
            "SECURITY" -> openSettingsScreen(context, Settings.ACTION_SECURITY_SETTINGS, "Opened Security settings.")
            "DATE_TIME" -> openSettingsScreen(context, Settings.ACTION_DATE_SETTINGS, "Opened Date & Time settings.")
            "LANGUAGE" -> openSettingsScreen(context, Settings.ACTION_LOCALE_SETTINGS, "Opened Language settings.")
            "ABOUT_PHONE" -> openSettingsScreen(context, Settings.ACTION_DEVICE_INFO_SETTINGS, "Opened About Phone.")
            "MAIN_SETTINGS" -> openSettingsScreen(context, Settings.ACTION_SETTINGS, "Opened Android Settings.")
            "DEFAULT_ASSISTANT" -> {
                val ok = openDefaultAssistantSettings(context)
                SettingExecutionResult(
                    ok,
                    if (ok) "Opened Default Voice Assistant settings." else "Could not open Default Assistant settings."
                )
            }

            else -> SettingExecutionResult(false, "Unknown device setting: $key")
        }
    }

    private fun toggleFlashlight(context: Context, enable: Boolean): SettingExecutionResult {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val isBack = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
                hasFlash && isBack
            } ?: cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }

            if (cameraId == null) {
                SettingExecutionResult(false, "No flashlight hardware found on this device.")
            } else {
                cameraManager.setTorchMode(cameraId, enable)
                SettingExecutionResult(true, if (enable) "Flashlight turned ON." else "Flashlight turned OFF.")
            }
        } catch (e: Exception) {
            SettingExecutionResult(false, "Flashlight error: ${e.localizedMessage ?: "unavailable"}")
        }
    }

    private fun adjustVolume(context: Context, direction: Int, label: String): SettingExecutionResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
            SettingExecutionResult(true, label)
        } catch (e: Exception) {
            SettingExecutionResult(false, "Volume adjust error: ${e.localizedMessage}")
        }
    }

    private fun setVolumeMax(context: Context): SettingExecutionResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, max, AudioManager.FLAG_SHOW_UI)
            SettingExecutionResult(true, "Media volume set to maximum ($max).")
        } catch (e: Exception) {
            SettingExecutionResult(false, "Volume max error: ${e.localizedMessage}")
        }
    }

    private fun setVolumeMute(context: Context): SettingExecutionResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
            SettingExecutionResult(true, "Media volume muted.")
        } catch (e: Exception) {
            SettingExecutionResult(false, "Volume mute error: ${e.localizedMessage}")
        }
    }

    private fun setRingerMode(context: Context, mode: Int, label: String): SettingExecutionResult {
        return try {
            val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val notificationManager =
                context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (mode == AudioManager.RINGER_MODE_SILENT &&
                !notificationManager.isNotificationPolicyAccessGranted
            ) {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 0, AudioManager.FLAG_SHOW_UI)
                safeStartActivity(
                    context,
                    Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                return SettingExecutionResult(
                    true,
                    "Muted media; grant Do Not Disturb access for full Silent mode."
                )
            }
            audio.ringerMode = mode
            SettingExecutionResult(true, label)
        } catch (e: Exception) {
            SettingExecutionResult(false, "Ringer mode error: ${e.localizedMessage}")
        }
    }

    private fun adjustBrightness(context: Context, delta: Int): SettingExecutionResult {
        if (!canWriteSettings(context)) {
            openWriteSettingsPermission(context)
            return SettingExecutionResult(
                false,
                "Modify System Settings permission required. Opened permission screen."
            )
        }
        return try {
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val current = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
            val updated = (current + delta).coerceIn(15, 255)
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, updated)
            val pct = (updated * 100) / 255
            SettingExecutionResult(true, "Brightness set to $pct%.")
        } catch (e: Exception) {
            SettingExecutionResult(false, "Brightness error: ${e.localizedMessage}")
        }
    }

    private fun setBrightnessAbsolute(context: Context, value: Int): SettingExecutionResult {
        if (!canWriteSettings(context)) {
            openWriteSettingsPermission(context)
            return SettingExecutionResult(
                false,
                "Modify System Settings permission required. Opened permission screen."
            )
        }
        return try {
            val resolver = context.contentResolver
            Settings.System.putInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            val clamped = value.coerceIn(10, 255)
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, clamped)
            SettingExecutionResult(true, "Brightness set to ${(clamped * 100) / 255}%.")
        } catch (e: Exception) {
            SettingExecutionResult(false, "Brightness error: ${e.localizedMessage}")
        }
    }

    private fun setBrightnessAuto(context: Context): SettingExecutionResult {
        if (!canWriteSettings(context)) {
            openWriteSettingsPermission(context)
            return SettingExecutionResult(
                false,
                "Modify System Settings permission required. Opened permission screen."
            )
        }
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
            )
            SettingExecutionResult(true, "Automatic brightness enabled.")
        } catch (e: Exception) {
            SettingExecutionResult(false, "Auto brightness error: ${e.localizedMessage}")
        }
    }

    private fun setAlarm(context: Context, timeSpec: String): SettingExecutionResult {
        val parts = timeSpec.split(":")
        val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
        val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour)
            putExtra(AlarmClock.EXTRA_MINUTES, minute)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Alexa Alarm")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = safeStartActivity(context, intent)
        return if (launched) {
            SettingExecutionResult(
                true,
                "Alarm requested for ${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}."
            )
        } else {
            SettingExecutionResult(false, "No Clock app found to set an alarm.")
        }
    }

    private fun setTimer(context: Context, secondsSpec: String): SettingExecutionResult {
        val seconds = secondsSpec.toIntOrNull()?.coerceAtLeast(5) ?: 60
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            putExtra(AlarmClock.EXTRA_MESSAGE, "Alexa Timer")
            putExtra(AlarmClock.EXTRA_SKIP_UI, false)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = safeStartActivity(context, intent)
        return if (launched) {
            SettingExecutionResult(true, "Timer requested for ${seconds}s.")
        } else {
            SettingExecutionResult(false, "No Clock app found to start a timer.")
        }
    }

    private fun openWifiPanel(context: Context, desiredToggle: Boolean?): SettingExecutionResult {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Settings.Panel.ACTION_WIFI
        } else {
            Settings.ACTION_WIFI_SETTINGS
        }
        val ok = safeStartActivity(context, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            || safeStartActivity(
                context,
                Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        return SettingExecutionResult(
            success = ok,
            message = if (ok) "Opened Wi-Fi panel." else "Could not open Wi-Fi panel.",
            openedPanelOrScreen = ok,
            toggleKeyword = "Wi-Fi",
            desiredState = desiredToggle
        )
    }

    private fun openInternetPanel(context: Context, desiredToggle: Boolean?): SettingExecutionResult {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Settings.Panel.ACTION_INTERNET_CONNECTIVITY
        } else {
            Settings.ACTION_WIRELESS_SETTINGS
        }
        val ok = safeStartActivity(context, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return SettingExecutionResult(
            success = ok,
            message = if (ok) "Opened Internet Connectivity panel." else "Could not open Internet panel.",
            openedPanelOrScreen = ok,
            toggleKeyword = "Internet",
            desiredState = desiredToggle
        )
    }

    private fun openVolumePanel(context: Context): SettingExecutionResult {
        val action = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            Settings.Panel.ACTION_VOLUME
        } else {
            Settings.ACTION_SOUND_SETTINGS
        }
        val ok = safeStartActivity(context, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return SettingExecutionResult(ok, if (ok) "Opened Volume panel." else "Could not open Volume panel.")
    }

    private fun openMobileDataSettings(context: Context, desiredToggle: Boolean?): SettingExecutionResult {
        val ok = safeStartActivity(
            context,
            Intent(Settings.ACTION_DATA_ROAMING_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && safeStartActivity(
            context,
            Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ))
        return SettingExecutionResult(
            success = ok,
            message = if (ok) "Opened Mobile Data settings." else "Could not open Mobile Data settings.",
            openedPanelOrScreen = ok,
            toggleKeyword = "Mobile data",
            desiredState = desiredToggle
        )
    }

    private fun openHotspotSettings(context: Context, desiredToggle: Boolean?): SettingExecutionResult {
        val tetherIntent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val ok = safeStartActivity(context, tetherIntent) || safeStartActivity(
            context,
            Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return SettingExecutionResult(
            success = ok,
            message = if (ok) "Opened Hotspot & Tethering settings." else "Could not open Hotspot settings.",
            openedPanelOrScreen = ok,
            toggleKeyword = "Hotspot",
            desiredState = desiredToggle
        )
    }

    private fun openSettingsScreen(
        context: Context,
        action: String,
        successMessage: String,
        toggleKeyword: String? = null,
        desiredState: Boolean? = null
    ): SettingExecutionResult {
        val ok = safeStartActivity(context, Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return SettingExecutionResult(
            success = ok,
            message = if (ok) successMessage else "Could not open settings screen ($action).",
            openedPanelOrScreen = ok,
            toggleKeyword = toggleKeyword,
            desiredState = desiredState
        )
    }

    private fun safeStartActivity(context: Context, intent: Intent): Boolean {
        return try {
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
