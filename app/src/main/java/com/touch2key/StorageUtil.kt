package com.touch2key

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.Environment
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

object StorageUtil {
    const val PRESET_FILE_NAME = "keymap_preset.json"

    fun rootDirs(context: Context): List<File> {
        val dirs = mutableListOf<File>()
        // Primary: /sdcard (internal storage top level) - easy for USB/ADB transfer.
        val sdcard = Environment.getExternalStorageDirectory()
        if (sdcard != null) dirs.add(sdcard)
        // Secondary: app external files dir root (also accessible via USB on many setups).
        val appExt = context.getExternalFilesDir(null)
        if (appExt != null && dirs.none { it.absolutePath == appExt.absolutePath }) {
            dirs.add(appExt)
        }
        return dirs
    }

    fun findPresetFiles(context: Context): List<File> {
        val result = mutableListOf<File>()
        for (dir in rootDirs(context)) {
            val exact = File(dir, PRESET_FILE_NAME)
            if (exact.exists() && exact.isFile) result.add(exact)
            // Also detect other json files placed at root for convenience.
            val children = dir.listFiles() ?: continue
            for (f in children) {
                if (f.isFile && f.name.lowercase().endsWith(".json") && f.absolutePath != exact.absolutePath) {
                    result.add(f)
                }
            }
        }
        // Deduplicate by absolute path.
        return result.distinctBy { it.absolutePath }
    }

    fun findImageFiles(context: Context): List<File> {
        val exts = setOf("png", "jpg", "jpeg", "webp")
        val result = mutableListOf<File>()
        for (dir in rootDirs(context)) {
            val children = dir.listFiles() ?: continue
            for (f in children) {
                if (f.isFile && exts.contains(f.extension.lowercase())) {
                    result.add(f)
                }
            }
        }
        return result.distinctBy { it.absolutePath }.sortedByDescending { it.lastModified() }
    }

    fun exportToRoot(context: Context, config: PresetConfig): List<File> {
        val written = mutableListOf<File>()
        val json = config.toJson().toString(2)
        for (dir in rootDirs(context)) {
            try {
                if (!dir.exists()) dir.mkdirs()
                val out = File(dir, PRESET_FILE_NAME)
                out.writeText(json)
                written.add(out)
            } catch (_: Throwable) {
                // Try next location (e.g. /sdcard may fail without permission).
            }
        }
        if (written.isEmpty()) {
            // Last resort: internal app storage.
            val fallback = File(context.filesDir, PRESET_FILE_NAME)
            fallback.writeText(json)
            written.add(fallback)
        }
        return written
    }

    fun importFromFile(file: File): PresetConfig {
        val text = file.readText()
        return parsePresetJson(text)
    }

    fun importFromUri(contentResolver: ContentResolver, uri: Uri): PresetConfig {
        val text = contentResolver.openInputStream(uri)?.use { input ->
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).readText()
        } ?: throw IllegalArgumentException("Cannot open URI")
        return parsePresetJson(text)
    }

    fun parsePresetJson(text: String): PresetConfig {
        val obj = JSONObject(text)
        // Support our native format directly.
        if (obj.has("mappings")) {
            return PresetConfig.fromJson(obj)
        }
        // Also accept a Key Mapper export (keymap_list) for convenience.
        if (obj.has("keymap_list")) {
            return importFromKeyMapperExport(obj)
        }
        // Fallback: try parsing as our format anyway.
        return PresetConfig.fromJson(obj)
    }

    /**
     * Best-effort import from Key Mapper (io.github.sds100.keymapper) export format.
     * This is a convenience for the provided reference data.
     */
    private fun importFromKeyMapperExport(obj: JSONObject): PresetConfig {
        val config = PresetConfig.default()
        val list = obj.optJSONArray("keymap_list") ?: return config
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            val enabled = item.optBoolean("isEnabled", true)
            val name = item.optString("name", "mapping_$i")

            // Extract target package from constraints (first one wins).
            val constraints = item.optJSONArray("constraintList")
            if (constraints != null) {
                for (c in 0 until constraints.length()) {
                    val cObj = constraints.optJSONObject(c) ?: continue
                    val extras = cObj.optJSONArray("extras") ?: continue
                    for (e in 0 until extras.length()) {
                        val ex = extras.optJSONObject(e) ?: continue
                        if (ex.optString("id") == "extra_package_name") {
                            val pkg = ex.optString("data", "")
                            if (pkg.isNotBlank()) config.targetPackage = pkg
                        }
                    }
                }
            }

            val trigger = item.optJSONObject("trigger")
            val keys = trigger?.optJSONArray("keys")
            val keyObj = keys?.optJSONObject(0)
            val keyCode = keyObj?.optInt("keyCode", 0) ?: 0
            val scanCode = keyObj?.optInt("scanCode", 0) ?: 0

            val actionList = item.optJSONArray("actionList")
            val action = actionList?.optJSONObject(0)
            val data = action?.optString("data", "0,0") ?: "0,0"
            val parts = data.split(",")
            val x = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 0
            val y = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0

            // Screen resolution from extras if present.
            val actionExtras = action?.optJSONArray("extras")
            if (actionExtras != null) {
                for (e in 0 until actionExtras.length()) {
                    val ex = actionExtras.optJSONObject(e) ?: continue
                    if (ex.optString("id") == "extra_screen_resolution") {
                        val res = ex.optString("data", "")
                        val rp = res.split(",")
                        val w = rp.getOrNull(0)?.trim()?.toIntOrNull()
                        val h = rp.getOrNull(1)?.trim()?.toIntOrNull()
                        if (w != null && h != null && w > 0 && h > 0) {
                            config.screenWidth = w
                            config.screenHeight = h
                        }
                    }
                }
            }

            config.mappings.add(
                KeyMapping(
                    name = name,
                    keyCode = keyCode,
                    scanCode = scanCode,
                    x = x,
                    y = y,
                    enabled = enabled
                )
            )
        }
        return config
    }

    fun exportToUri(contentResolver: ContentResolver, uri: Uri, config: PresetConfig) {
        contentResolver.openOutputStream(uri, "wt")?.use { out ->
            out.write(config.toJson().toString(2).toByteArray(Charsets.UTF_8))
            out.flush()
        } ?: throw IllegalArgumentException("Cannot open URI for write")
    }
}
