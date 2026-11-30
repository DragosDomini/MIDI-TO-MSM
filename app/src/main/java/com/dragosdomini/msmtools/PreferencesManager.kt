package com.cyndyrfyrestudios.msmcmt

import android.content.Context
import android.content.SharedPreferences

/**
 * Preferences manager backed by SharedPreferences to persist volume settings,
 * UI sound effects, loop state, metronome state, haptics, and quantization resolution
 * across app restarts.
 */
object PreferencesManager {

    private const val PREF_NAME = "msmcmt_sanctum_prefs"

    private const val KEY_MASTER_VOLUME = "master_volume"
    private const val KEY_METRONOME_VOLUME = "metronome_volume"
    private const val KEY_UI_SFX = "ui_sfx_enabled"
    private const val KEY_LOOP = "loop_enabled"
    private const val KEY_METRONOME = "metronome_enabled"
    private const val KEY_HAPTICS = "haptics_enabled"
    private const val KEY_MIN_NOTE = "min_note"

    private fun prefs(context: Context): SharedPreferences {
        return context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    fun saveMasterVolume(context: Context, volume: Float) {
        prefs(context).edit().putFloat(KEY_MASTER_VOLUME, volume).apply()
    }

    fun getMasterVolume(context: Context, defaultVal: Float = 1.0f): Float {
        return prefs(context).getFloat(KEY_MASTER_VOLUME, defaultVal)
    }

    fun saveMetronomeVolume(context: Context, volume: Float) {
        prefs(context).edit().putFloat(KEY_METRONOME_VOLUME, volume).apply()
    }

    fun getMetronomeVolume(context: Context, defaultVal: Float = 0.6f): Float {
        return prefs(context).getFloat(KEY_METRONOME_VOLUME, defaultVal)
    }

    fun saveUiSfxEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_UI_SFX, enabled).apply()
    }

    fun isUiSfxEnabled(context: Context, defaultVal: Boolean = true): Boolean {
        return prefs(context).getBoolean(KEY_UI_SFX, defaultVal)
    }

    fun saveLoopEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_LOOP, enabled).apply()
    }

    fun isLoopEnabled(context: Context, defaultVal: Boolean = false): Boolean {
        return prefs(context).getBoolean(KEY_LOOP, defaultVal)
    }

    fun saveMetronomeEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_METRONOME, enabled).apply()
    }

    fun isMetronomeEnabled(context: Context, defaultVal: Boolean = false): Boolean {
        return prefs(context).getBoolean(KEY_METRONOME, defaultVal)
    }

    fun saveHapticsEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_HAPTICS, enabled).apply()
    }

    fun isHapticsEnabled(context: Context, defaultVal: Boolean = true): Boolean {
        return prefs(context).getBoolean(KEY_HAPTICS, defaultVal)
    }

    fun saveMinNote(context: Context, note: Int) {
        prefs(context).edit().putInt(KEY_MIN_NOTE, note).apply()
    }

    fun getMinNote(context: Context, defaultVal: Int = 8): Int {
        return prefs(context).getInt(KEY_MIN_NOTE, defaultVal)
    }
}
