package com.touch2key

import android.accessibilityservice.AccessibilityService
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent

class KeyMappingAccessibilityService : AccessibilityService() {

    companion object {
        private const val TAG = "KeyMappingService"

        @Volatile
        var instance: KeyMappingAccessibilityService? = null
            private set
    }

    private lateinit var gestureEngine: GestureEngine

    @Volatile
    private var config: PresetConfig = PresetConfig.default()

    @Volatile
    private var currentForegroundPackage: String = ""

    // keyId -> mapping (for currently pressed keys, so up matches the same mapping)
    private val activeKeyMappings = HashMap<Int, KeyMapping>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        gestureEngine = GestureEngine(this)
        config = Prefs.loadConfig(this)
        Log.i(TAG, "Service connected. mappings=${config.mappings.size} target=${config.targetPackage}")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        cleanup()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        cleanup()
        instance = null
        super.onDestroy()
    }

    private fun cleanup() {
        if (::gestureEngine.isInitialized) {
            gestureEngine.cancelAll()
        }
        activeKeyMappings.clear()
    }

    fun reloadConfig(newConfig: PresetConfig) {
        config = newConfig
        // If target app is not foreground anymore or mappings changed, cancel held touches.
        if (!isTargetForeground()) {
            if (::gestureEngine.isInitialized) gestureEngine.cancelAll()
            activeKeyMappings.clear()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString() ?: return
            // Update foreground package. Ignore null/empty.
            if (pkg.isBlank()) return
            val previous = currentForegroundPackage
            currentForegroundPackage = pkg
            if (previous != pkg && !isTargetForeground()) {
                // Left target app: release any held touches to avoid stuck state.
                if (::gestureEngine.isInitialized) gestureEngine.cancelAll()
                activeKeyMappings.clear()
            }
        }
    }

    override fun onInterrupt() {
        if (::gestureEngine.isInitialized) gestureEngine.cancelAll()
        activeKeyMappings.clear()
    }

    private fun isTargetForeground(): Boolean {
        val target = config.targetPackage.trim()
        if (target.isEmpty()) return false
        return currentForegroundPackage == target
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (!::gestureEngine.isInitialized) return false
        if (!isTargetForeground()) return false

        val mapping = findMappingForEvent(event) ?: return false

        val action = event.action
        val keyId = mappingKeyId(event, mapping)

        when (action) {
            KeyEvent.ACTION_DOWN -> {
                if (event.repeatCount > 0) {
                    // Key is being held down by keyboard auto-repeat; consume but don't re-dispatch.
                    return activeKeyMappings.containsKey(keyId)
                }
                if (activeKeyMappings.containsKey(keyId)) {
                    return true
                }
                activeKeyMappings[keyId] = mapping
                val (x, y) = resolvePoint(mapping)
                gestureEngine.onKeyDown(keyId, x, y)
                return true
            }
            KeyEvent.ACTION_UP -> {
                if (!activeKeyMappings.containsKey(keyId)) {
                    // Not tracked (maybe was pressed before service/config active) - consume anyway.
                    return true
                }
                activeKeyMappings.remove(keyId)
                gestureEngine.onKeyUp(keyId)
                return true
            }
            else -> {
                // Consume other actions for mapped keys while target is foreground.
                return activeKeyMappings.containsKey(keyId)
            }
        }
    }

    private fun mappingKeyId(event: KeyEvent, mapping: KeyMapping): Int {
        // Prefer keyCode as identity; if keyCode is 0 use scanCode.
        return if (mapping.keyCode != 0) mapping.keyCode else mapping.scanCode
    }

    private fun findMappingForEvent(event: KeyEvent): KeyMapping? {
        val keyCode = event.keyCode
        val scanCode = event.scanCode
        // First try exact keyCode match (most common). Then scanCode match.
        val mappings = config.mappings
        for (m in mappings) {
            if (!m.enabled) continue
            if (m.keyCode != 0 && keyCode != 0 && m.keyCode == keyCode) {
                return m
            }
        }
        for (m in mappings) {
            if (!m.enabled) continue
            if (m.scanCode != 0 && scanCode != 0 && m.scanCode == scanCode) {
                return m
            }
        }
        return null
    }

    private fun resolvePoint(mapping: KeyMapping): Pair<Float, Float> {
        // Coordinates are stored as pixels in the configured reference screen size.
        // Use them directly. Clamp minimally to >= 0.
        val x = mapping.x.coerceAtLeast(0).toFloat()
        val y = mapping.y.coerceAtLeast(0).toFloat()
        return Pair(x, y)
    }
}
