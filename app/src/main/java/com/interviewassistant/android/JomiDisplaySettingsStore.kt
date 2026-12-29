package com.interviewassistant.android

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reactive snapshot of the four persisted display preferences.
 * Every screen that renders theme, answer typography, live focus background or scroll
 * following reads this single source of truth so changes apply immediately.
 */
internal data class JomiDisplaySettings(
    val appearance: String = JomiDisplayPrefs.APPEARANCE_LIGHT,
    val font: String = JomiDisplayPrefs.FONT_STANDARD,
    val darkLive: Boolean = true,
    val followScroll: Boolean = true,
)

/**
 * Process-wide display preference store backed by SharedPreferences.
 * Writes update the StateFlow synchronously for immediate recomposition and persist to
 * [JomiDisplayPrefs.PREFS_NAME]; a SharedPreferences listener mirrors external changes.
 */
internal object JomiDisplaySettingsStore {
    private val _state = MutableStateFlow(JomiDisplaySettings())
    val state: StateFlow<JomiDisplaySettings> = _state.asStateFlow()

    private var prefs: SharedPreferences? = null
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    fun bind(context: Context) {
        val appContext = context.applicationContext ?: context
        val resolved = appContext.getSharedPreferences(JomiDisplayPrefs.PREFS_NAME, Context.MODE_PRIVATE)
        if (listener == null) {
            val changeListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPrefs, key ->
                if (key == null || key in JomiDisplayPrefs.KEYS) {
                    _state.value = JomiDisplayPrefs.read(sharedPrefs)
                }
            }
            resolved.registerOnSharedPreferenceChangeListener(changeListener)
            listener = changeListener
        }
        prefs = resolved
        _state.value = JomiDisplayPrefs.read(resolved)
    }

    fun setAppearance(value: String) {
        update { it.copy(appearance = JomiDisplayPrefs.normalizeAppearance(value)) }
    }

    fun setFont(value: String) {
        update { it.copy(font = JomiDisplayPrefs.normalizeFont(value)) }
    }

    fun setDarkLive(value: Boolean) {
        update { it.copy(darkLive = value) }
    }

    fun setFollowScroll(value: Boolean) {
        update { it.copy(followScroll = value) }
    }

    private fun update(transform: (JomiDisplaySettings) -> JomiDisplaySettings) {
        val next = transform(_state.value)
        _state.value = next
        prefs?.edit()
            ?.putString(JomiDisplayPrefs.KEY_APPEARANCE, next.appearance)
            ?.putString(JomiDisplayPrefs.KEY_FONT, next.font)
            ?.putBoolean(JomiDisplayPrefs.KEY_DARK_LIVE, next.darkLive)
            ?.putBoolean(JomiDisplayPrefs.KEY_FOLLOW_SCROLL, next.followScroll)
            ?.apply()
    }

    internal fun resetForTest() {
        _state.value = JomiDisplaySettings()
        prefs = null
        listener = null
    }
}

@Composable
internal fun jomiDisplaySettings(): JomiDisplaySettings {
    val state by JomiDisplaySettingsStore.state.collectAsState()
    return state
}
