package com.touch2key

import android.content.Context
import org.json.JSONObject
import java.io.File

object Prefs {
    private const val FILE_NAME = "keymap_preset.json"
    private const val SP_NAME = "touch2key_prefs"
    private const val KEY_SCREENSHOT_URI = "screenshot_uri"

    @Volatile
    var cachedConfig: PresetConfig = PresetConfig.default()

    fun configFile(context: Context): File {
        return File(context.filesDir, FILE_NAME)
    }

    @Synchronized
    fun loadConfig(context: Context): PresetConfig {
        val file = configFile(context)
        val config = if (file.exists()) {
            try {
                val text = file.readText()
                PresetConfig.fromJson(JSONObject(text))
            } catch (_: Throwable) {
                PresetConfig.default()
            }
        } else {
            PresetConfig.default()
        }
        cachedConfig = config
        return config
    }

    @Synchronized
    fun saveConfig(context: Context, config: PresetConfig) {
        cachedConfig = config
        configFile(context).writeText(config.toJson().toString(2))
        // Notify running service to reload.
        KeyMappingAccessibilityService.instance?.reloadConfig(config)
    }

    fun setScreenshotUri(context: Context, uri: String?) {
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_SCREENSHOT_URI, uri)
            .apply()
    }

    fun getScreenshotUri(context: Context): String? {
        return context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SCREENSHOT_URI, null)
    }

    fun setLastOverlayPoint(context: Context, x: Int, y: Int) {
        context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("overlay_last_x", x)
            .putInt("overlay_last_y", y)
            .putBoolean("overlay_last_pending", true)
            .apply()
    }

    fun consumeLastOverlayPoint(context: Context): Pair<Int, Int>? {
        val sp = context.getSharedPreferences(SP_NAME, Context.MODE_PRIVATE)
        if (!sp.getBoolean("overlay_last_pending", false)) return null
        val x = sp.getInt("overlay_last_x", 0)
        val y = sp.getInt("overlay_last_y", 0)
        sp.edit().putBoolean("overlay_last_pending", false).apply()
        return Pair(x, y)
    }
}
