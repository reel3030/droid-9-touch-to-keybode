package com.touch2key

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class KeyMapping(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var keyCode: Int = 0,
    var scanCode: Int = 0,
    var x: Int = 0,
    var y: Int = 0,
    var enabled: Boolean = true
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("name", name)
            put("keyCode", keyCode)
            put("scanCode", scanCode)
            put("x", x)
            put("y", y)
            put("enabled", enabled)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): KeyMapping {
            return KeyMapping(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = obj.optString("name", ""),
                keyCode = obj.optInt("keyCode", 0),
                scanCode = obj.optInt("scanCode", 0),
                x = obj.optInt("x", 0),
                y = obj.optInt("y", 0),
                enabled = obj.optBoolean("enabled", true)
            )
        }
    }
}

data class PresetConfig(
    var version: Int = 1,
    var targetPackage: String = "com.nae3.N3tRally",
    var screenWidth: Int = 1920,
    var screenHeight: Int = 1200,
    var mappings: MutableList<KeyMapping> = mutableListOf()
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        mappings.forEach { arr.put(it.toJson()) }
        return JSONObject().apply {
            put("version", version)
            put("targetPackage", targetPackage)
            put("screenWidth", screenWidth)
            put("screenHeight", screenHeight)
            put("mappings", arr)
        }
    }

    companion object {
        fun fromJson(obj: JSONObject): PresetConfig {
            val mappings = mutableListOf<KeyMapping>()
            val arr = obj.optJSONArray("mappings") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val m = arr.optJSONObject(i) ?: continue
                mappings.add(KeyMapping.fromJson(m))
            }
            return PresetConfig(
                version = obj.optInt("version", 1),
                targetPackage = obj.optString("targetPackage", "com.nae3.N3tRally"),
                screenWidth = obj.optInt("screenWidth", 1920),
                screenHeight = obj.optInt("screenHeight", 1200),
                mappings = mappings
            )
        }

        fun default(): PresetConfig {
            return PresetConfig(
                targetPackage = "com.nae3.N3tRally",
                screenWidth = 1920,
                screenHeight = 1200,
                mappings = mutableListOf()
            )
        }
    }
}
