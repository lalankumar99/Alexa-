package com.example

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

class AssistantService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AssistantService? = null
            private set

        @Volatile
        var onLogCallback: ((String) -> Unit)? = null

        @Volatile
        var onConnectionChanged: ((Boolean) -> Unit)? = null

        private val mainHandler = Handler(Looper.getMainLooper())

        fun isConnected(): Boolean = instance != null

        fun emitLog(message: String) {
            mainHandler.post {
                onLogCallback?.invoke(message)
            }
        }

        fun openAppFromContext(context: Context, appQuery: String): Pair<Boolean, String> {
            val cleaned = appQuery.trim()
            if (cleaned.isEmpty()) return Pair(false, "App name is empty.")
            val pm = context.packageManager
            val queryLower = cleaned.lowercase(Locale.ROOT)

            // 1. Dynamic lookup among installed launchable apps (<queries> ACTION_MAIN/CATEGORY_LAUNCHER)
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(mainIntent, 0)
                }
            } catch (_: Exception) {
                emptyList()
            }

            var startsWithPkg: String? = null
            var containsPkg: String? = null
            var matchedLabel: String? = null

            for (info in resolveInfos) {
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                val labelLower = label.lowercase(Locale.ROOT)
                val pkg = info.activityInfo?.packageName ?: continue
                if (labelLower == queryLower) {
                    return launchPackage(context, pkg, label)
                }
                if (startsWithPkg == null && labelLower.startsWith(queryLower)) {
                    startsWithPkg = pkg
                    matchedLabel = label
                } else if (containsPkg == null && (labelLower.contains(queryLower) || pkg.lowercase(Locale.ROOT).contains(queryLower))) {
                    containsPkg = pkg
                    if (matchedLabel == null) matchedLabel = label
                }
            }

            val resolvedPkg = startsWithPkg ?: containsPkg ?: knownPackageFallback(queryLower)
            if (resolvedPkg != null) {
                return launchPackage(context, resolvedPkg, matchedLabel ?: cleaned)
            }
            return Pair(false, "App \"$cleaned\" not found on device.")
        }

        fun openUrlFromContext(context: Context, rawUrl: String): Pair<Boolean, String> {
            val target = rawUrl.trim().let {
                if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it"
            }
            return try {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(target))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                Pair(true, "Opened URL: $target")
            } catch (e: Exception) {
                Pair(false, "Failed to open URL: ${e.localizedMessage}")
            }
        }

        private fun launchPackage(context: Context, packageName: String, label: String): Pair<Boolean, String> {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
                ?: return Pair(false, "Cannot launch $label ($packageName).")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(launchIntent)
                Pair(true, "Opened $label.")
            } catch (e: Exception) {
                Pair(false, "Failed launching $label: ${e.localizedMessage}")
            }
        }

        private fun knownPackageFallback(lowerName: String): String? = when {
            lowerName.contains("youtube") -> "com.google.android.youtube"
            lowerName.contains("whatsapp") -> "com.whatsapp"
            lowerName.contains("instagram") -> "com.instagram.android"
            lowerName.contains("facebook") -> "com.facebook.katana"
            lowerName.contains("chrome") -> "com.android.chrome"
            lowerName.contains("gmail") -> "com.google.android.gm"
            lowerName.contains("maps") -> "com.google.android.apps.maps"
            lowerName.contains("telegram") -> "org.telegram.messenger"
            lowerName.contains("spotify") -> "com.spotify.music"
            lowerName.contains("play store") -> "com.android.vending"
            lowerName.contains("photos") -> "com.google.android.apps.photos"
            lowerName.contains("settings") -> "com.android.settings"
            else -> null
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        emitLog("Accessibility Service connected & ready.")
        mainHandler.post { onConnectionChanged?.invoke(true) }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Real-time window content is queried on demand during action execution.
    }

    override fun onInterrupt() {
        emitLog("Accessibility Service interrupted.")
    }

    override fun onDestroy() {
        super.onDestroy()
        instance = null
        serviceScope.cancel()
        mainHandler.post { onConnectionChanged?.invoke(false) }
    }

    fun executeActions(actions: List<AssistantAction>) {
        if (actions.isEmpty()) return
        serviceScope.launch {
            for ((index, action) in actions.withIndex()) {
                emitLog("Step ${index + 1}/${actions.size}: ${action.type} ${action.value}".trim())
                executeSingleAction(action)
                if (index < actions.lastIndex && action.type != "WAIT") {
                    delay(450L)
                }
            }
        }
    }

    private suspend fun executeSingleAction(action: AssistantAction) {
        when (action.type.uppercase(Locale.ROOT)) {
            "OPEN_APP" -> {
                val (_, msg) = openAppFromContext(this, action.value)
                emitLog(msg)
            }
            "OPEN_URL" -> {
                val (_, msg) = openUrlFromContext(this, action.value)
                emitLog(msg)
            }
            "CLICK_TEXT" -> {
                val clicked = findAndClickNode(action.value, byDescription = false)
                emitLog(
                    if (clicked) "Clicked text \"${action.value}\"."
                    else "Could not find text \"${action.value}\" on screen."
                )
            }
            "CLICK_DESC" -> {
                val clicked = findAndClickNode(action.value, byDescription = true)
                emitLog(
                    if (clicked) "Clicked icon/desc \"${action.value}\"."
                    else "Could not find description \"${action.value}\" on screen."
                )
            }
            "TYPE_TEXT" -> {
                val ok = typeIntoFocusedOrEditableField(action.value)
                emitLog(
                    if (ok) "Typed text into active field."
                    else "No editable input field found on screen."
                )
            }
            "PRESS_ENTER" -> {
                val ok = performEnterKey()
                emitLog(if (ok) "Pressed Enter / Submit." else "Could not trigger Enter action.")
            }
            "SCROLL_DOWN" -> {
                val ok = performScroll(forward = true)
                emitLog(if (ok) "Scrolled down." else "Scroll down failed.")
            }
            "SCROLL_UP" -> {
                val ok = performScroll(forward = false)
                emitLog(if (ok) "Scrolled up." else "Scroll up failed.")
            }
            "BACK" -> {
                performGlobalAction(GLOBAL_ACTION_BACK)
                emitLog("Performed Back.")
            }
            "HOME" -> {
                performGlobalAction(GLOBAL_ACTION_HOME)
                emitLog("Navigated to Home.")
            }
            "RECENTS" -> {
                performGlobalAction(GLOBAL_ACTION_RECENTS)
                emitLog("Opened Recent Apps.")
            }
            "NOTIFICATIONS" -> {
                performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                emitLog("Expanded Notifications.")
            }
            "QUICK_SETTINGS" -> {
                performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                emitLog("Expanded Quick Settings.")
            }
            "LOCK_SCREEN" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                    emitLog("Locked screen.")
                } else {
                    emitLog("Lock screen requires Android 9 (API 28)+.")
                }
            }
            "SCREENSHOT" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT)
                    emitLog("Captured screenshot.")
                } else {
                    emitLog("Screenshot global action requires Android 9 (API 28)+.")
                }
            }
            "WAIT" -> {
                val ms = action.value.toLongOrNull()?.coerceIn(100L, 10_000L) ?: 800L
                emitLog("Waiting ${ms}ms…")
                delay(ms)
            }
            "CALL_CONTACT" -> {
                val (_, msg) = CallHelper.callContactOrNumber(this, action.value)
                emitLog(msg)
            }
            "ANSWER_CALL" -> {
                val (_, msg) = CallHelper.answerIncomingCall(this)
                emitLog(msg)
            }
            "DEVICE_SETTING" -> {
                val res = SettingsHelper.executeSetting(this, action.value, action.extra)
                emitLog(res.message)
                // Android 10+ restricts direct background toggles for Wi-Fi, Bluetooth, Hotspot, etc.
                // When a desired ON/OFF state was requested and a settings screen opened, auto-toggle via Accessibility.
                if (res.openedPanelOrScreen && res.desiredState != null) {
                    delay(950L)
                    val toggled = tryAutoToggleSettingSwitch(res.toggleKeyword, res.desiredState)
                    if (toggled) {
                        val stateLabel = if (res.desiredState) "ON" else "OFF"
                        emitLog("Auto-toggled ${res.toggleKeyword ?: action.value} switch to $stateLabel.")
                    }
                }
            }
            else -> emitLog("Unsupported action type: ${action.type}")
        }
    }

    private fun getAllWindowRoots(): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { window ->
                window.root?.let { roots.add(it) }
            }
        } catch (_: Exception) {
            // Fall through to rootInActiveWindow
        }
        rootInActiveWindow?.let { active ->
            if (roots.none { it == active }) {
                roots.add(0, active)
            }
        }
        return roots
    }

    private fun findAndClickNode(query: String, byDescription: Boolean): Boolean {
        val needle = query.trim().lowercase(Locale.ROOT)
        if (needle.isEmpty()) return false

        val roots = getAllWindowRoots()
        for (root in roots) {
            val match = findNodeRecursive(root) { node ->
                val targetText = if (byDescription) {
                    node.contentDescription?.toString().orEmpty()
                } else {
                    node.text?.toString().orEmpty()
                }
                val fallbackDesc = if (!byDescription) {
                    node.contentDescription?.toString().orEmpty()
                } else {
                    ""
                }
                targetText.lowercase(Locale.ROOT).contains(needle) ||
                    fallbackDesc.lowercase(Locale.ROOT).contains(needle)
            }
            if (match != null) {
                return clickNodeWithParentAndGestureFallback(match)
            }
        }
        return false
    }

    private fun clickNodeWithParentAndGestureFallback(node: AccessibilityNodeInfo): Boolean {
        // 1. Traverse up to nearest clickable parent
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 8) {
            if (current.isClickable && current.isEnabled) {
                if (current.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            current = current.parent
            depth++
        }

        // 2. Gesture tap fallback using screen bounds
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty && rect.centerX() > 0 && rect.centerY() > 0) {
            return dispatchTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat())
        }
        return false
    }

    private fun dispatchTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 80L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun typeIntoFocusedOrEditableField(text: String): Boolean {
        val roots = getAllWindowRoots()
        var target: AccessibilityNodeInfo? = null
        for (root in roots) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?: findNodeRecursive(root) { it.isEditable && it.isVisibleToUser }
            if (target != null) break
        }
        if (target == null) return false
        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun performEnterKey(): Boolean {
        val roots = getAllWindowRoots()
        for (root in roots) {
            val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                    return true
                }
            }
        }
        val candidates = listOf("Search", "Send", "Go", "Done", "Submit")
        for (label in candidates) {
            if (findAndClickNode(label, byDescription = false)) return true
        }
        return false
    }

    private fun performScroll(forward: Boolean): Boolean {
        val roots = getAllWindowRoots()
        val action = if (forward) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        for (root in roots) {
            val scrollable = findNodeRecursive(root) { it.isScrollable && it.isVisibleToUser }
            if (scrollable != null && scrollable.performAction(action)) {
                return true
            }
        }

        // Gesture swipe fallback
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val startY = if (forward) dm.heightPixels * 0.72f else dm.heightPixels * 0.28f
        val endY = if (forward) dm.heightPixels * 0.28f else dm.heightPixels * 0.72f
        val path = Path().apply {
            moveTo(x, startY)
            lineTo(x, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 280L)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun tryAutoToggleSettingSwitch(keyword: String?, desiredState: Boolean): Boolean {
        val roots = getAllWindowRoots()
        val keywordLower = keyword?.lowercase(Locale.ROOT).orEmpty()

        for (root in roots) {
            val switches = mutableListOf<AccessibilityNodeInfo>()
            collectNodesRecursive(root, switches) { node ->
                node.isCheckable && node.isVisibleToUser && node.isEnabled
            }
            if (switches.isEmpty()) continue

            // Prefer a switch whose text/desc or parent row contains the keyword; otherwise use the primary top switch
            val bestSwitch = switches.firstOrNull { sw ->
                if (keywordLower.isEmpty()) return@firstOrNull true
                val ownText = "${sw.text?.toString().orEmpty()} ${sw.contentDescription?.toString().orEmpty()}".lowercase(Locale.ROOT)
                if (ownText.contains(keywordLower)) return@firstOrNull true
                val parentText = collectRowText(sw.parent).lowercase(Locale.ROOT)
                parentText.contains(keywordLower)
            } ?: switches.first()

            if (bestSwitch.isChecked == desiredState) {
                return true
            }
            if (clickNodeWithParentAndGestureFallback(bestSwitch)) {
                return true
            }
        }
        return false
    }

    private fun collectRowText(node: AccessibilityNodeInfo?): String {
        if (node == null) return ""
        val sb = StringBuilder()
        sb.append(node.text?.toString().orEmpty()).append(' ').append(node.contentDescription?.toString().orEmpty()).append(' ')
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            sb.append(child.text?.toString().orEmpty()).append(' ').append(child.contentDescription?.toString().orEmpty()).append(' ')
        }
        return sb.toString()
    }

    private fun findNodeRecursive(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val result = findNodeRecursive(node.getChild(i), predicate)
            if (result != null) return result
        }
        return null
    }

    private fun collectNodesRecursive(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ) {
        if (node == null) return
        if (predicate(node)) out.add(node)
        for (i in 0 until node.childCount) {
            collectNodesRecursive(node.getChild(i), out, predicate)
        }
    }
}
