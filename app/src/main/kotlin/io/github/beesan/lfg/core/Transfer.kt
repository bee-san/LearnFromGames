// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.beesan.lfg.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The settings both LearnFromGames apps have and use the same way, as they travel in a
 * transfer file beside her wheels. Anything missing or unknown reads as the usual value.
 * [wheelSounds] is the wheel's and lookup's sounds (LFG's game sounds).
 */
data class SharedSettings(
    /** One of [Palette.SCHEMES]'s ids. */
    val colours: String = Palette.PINK,
    /** [Palette.THEME_SYSTEM], [Palette.THEME_LIGHT] or [Palette.THEME_DARK]. */
    val theme: String = Palette.THEME_SYSTEM,
    /** The AI model OpenRouter is asked. No key ever travels. */
    val model: String = DEFAULT_MODEL,
    /** The language answers are in. */
    val language: String = DEFAULT_LANGUAGE,
    /** How large the wheel is: one of [WHEEL_SIZES]. */
    val wheelSize: Int = DEFAULT_WHEEL_SIZE,
    val buttonSounds: Boolean = true,
    val wheelSounds: Boolean = true,
    /** How loud the app's own sounds are: one of [SOUND_VOLUMES]. */
    val soundVolume: Int = DEFAULT_SOUND_VOLUME,
) {
    fun json(): JsonObject = buildJsonObject {
        put("colours", colours)
        put("theme", theme)
        put("model", model)
        put("language", language)
        put("wheelSize", wheelSize)
        put("buttonSounds", buttonSounds)
        put("wheelSounds", wheelSounds)
        put("soundVolume", soundVolume)
    }

    companion object {
        const val DEFAULT_MODEL = "~deepseek/deepseek-flash-latest"
        const val DEFAULT_LANGUAGE = "English"
        const val DEFAULT_WHEEL_SIZE = 100
        const val DEFAULT_SOUND_VOLUME = 100
        val WHEEL_SIZES = listOf(80, 100, 120)
        val SOUND_VOLUMES = listOf(50, 100, 180)

        private val THEMES = setOf(Palette.THEME_SYSTEM, Palette.THEME_LIGHT, Palette.THEME_DARK)

        /** The settings [settings] says; what is missing, of another type or not known here is its usual value. */
        fun of(settings: JsonObject?): SharedSettings {
            if (settings == null) return SharedSettings()
            fun plain(key: String) = settings[key] as? JsonPrimitive
            fun text(key: String) = plain(key)?.takeIf { it.isString }?.content
            fun number(key: String) = plain(key)?.takeIf { !it.isString }?.content?.toIntOrNull()
            fun flag(key: String) = plain(key)?.takeIf { !it.isString }?.content?.toBooleanStrictOrNull()
            val usual = SharedSettings()
            return SharedSettings(
                colours = text("colours")?.takeIf { id -> Palette.SCHEMES.any { it.first == id } } ?: usual.colours,
                theme = text("theme")?.takeIf { it in THEMES } ?: usual.theme,
                model = text("model")?.trim()?.takeIf { it.isNotEmpty() } ?: usual.model,
                language = text("language")?.trim()?.takeIf { it.isNotEmpty() } ?: usual.language,
                wheelSize = number("wheelSize")?.takeIf { it in WHEEL_SIZES } ?: usual.wheelSize,
                buttonSounds = flag("buttonSounds") ?: usual.buttonSounds,
                wheelSounds = flag("wheelSounds") ?: usual.wheelSounds,
                soundVolume = number("soundVolume")?.takeIf { it in SOUND_VOLUMES } ?: usual.soundVolume,
            )
        }
    }
}

/** What reading a transfer file came to. */
sealed interface TransferRead {
    data class Ok(val transfer: Transfer) : TransferRead
    /** A file from a newer version of either app: refused. */
    data object TooNew : TransferRead
    /** Not a transfer file, or a version neither app reads. */
    data object NotAFile : TransferRead
}

/**
 * Her wheels and the settings both apps share, as one file from one app to the other:
 * `{"v":1,"wheels":{…},"settings":{…}}`. The wheels are [WheelSet]'s saved form and
 * `settings` is [SharedSettings]'s. A file with no `v` is read as version 1, and every
 * setting missing or unknown reads as its usual one. [read] refuses a version it does
 * not know, so a file from a newer app never half-loads.
 */
data class Transfer(
    val wheels: WheelSet,
    val settings: SharedSettings = SharedSettings(),
) {
    fun encode(): String = buildJsonObject {
        put("v", VERSION)
        put("wheels", Json.parseToJsonElement(wheels.encode()).jsonObject.getValue("wheels"))
        put("settings", settings.json())
    }.toString()

    companion object {
        /** The form this app writes and the newest one it reads. */
        const val VERSION = 1

        fun read(text: String): TransferRead {
            val root = try {
                Json.parseToJsonElement(text).jsonObject
            } catch (_: Exception) {
                return TransferRead.NotAFile
            }
            val version = root["v"] ?: JsonPrimitive(VERSION)
            val number = (version as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toIntOrNull()
                ?: return TransferRead.NotAFile
            if (number > VERSION) return TransferRead.TooNew
            if (number != VERSION) return TransferRead.NotAFile
            val wheels = WheelSet.decode(text) ?: return TransferRead.NotAFile
            return TransferRead.Ok(Transfer(wheels, SharedSettings.of(root["settings"] as? JsonObject)))
        }

        /** The transfer [text] holds, or null when this version does not read it. */
        fun decode(text: String): Transfer? = (read(text) as? TransferRead.Ok)?.transfer
    }
}
