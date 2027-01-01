package com.interviewassistant.android

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.ui.graphics.Color
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Behavior coverage for the four persisted display preferences:
 * appearance -> global theme, font -> live/pair answer typography,
 * darkLive -> live/pair focus background, followScroll -> streaming auto-follow.
 */
class JomiDisplaySettingsBehaviorTest {
    private class InMemorySharedPreferences : SharedPreferences {
        val values = mutableMapOf<String, Any?>()
        private val listeners = mutableListOf<SharedPreferences.OnSharedPreferenceChangeListener>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue

        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues

        override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private val removed = mutableSetOf<String>()
            private var clearRequested = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = this

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                removed += key
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clearRequested = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearRequested) values.clear()
                removed.forEach(values::remove)
                pending.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {
            if (listener != null) listeners += listener
        }

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {
            listeners.remove(listener)
        }

        fun notifyChange(key: String) {
            listeners.toList().forEach { it.onSharedPreferenceChanged(this, key) }
        }
    }

    private class FakeContext(private val prefs: SharedPreferences) : ContextWrapper(Application()) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Before
    fun setUp() {
        JomiDisplaySettingsStore.resetForTest()
    }

    @After
    fun tearDown() {
        JomiDisplaySettingsStore.resetForTest()
    }

    @Test
    fun appearancePreferenceResolvesGlobalDarkThemeIncludingSystemFollow() {
        assertTrue(JomiDisplayPrefs.resolveDarkTheme(JomiDisplayPrefs.APPEARANCE_DARK, systemDark = false))
        assertFalse(JomiDisplayPrefs.resolveDarkTheme(JomiDisplayPrefs.APPEARANCE_LIGHT, systemDark = true))
        assertTrue(JomiDisplayPrefs.resolveDarkTheme(JomiDisplayPrefs.APPEARANCE_SYSTEM, systemDark = true))
        assertFalse(JomiDisplayPrefs.resolveDarkTheme(JomiDisplayPrefs.APPEARANCE_SYSTEM, systemDark = false))
        assertEquals(JomiDisplayPrefs.APPEARANCE_LIGHT, JomiDisplayPrefs.normalizeAppearance("bogus"))
        assertEquals(
            JomiDisplayPrefs.APPEARANCE_SYSTEM,
            JomiDisplayPrefs.normalizeAppearance(JomiDisplayPrefs.APPEARANCE_SYSTEM),
        )
    }

    @Test
    fun fontPreferenceScalesLiveQuestionAndReferenceAnswerTypography() {
        assertEquals(1f, JomiDisplayPrefs.answerFontScale(JomiDisplayPrefs.FONT_STANDARD), 0.0001f)
        assertEquals(21f / 18f, JomiDisplayPrefs.answerFontScale(JomiDisplayPrefs.FONT_LARGE), 0.0001f)
        assertEquals(24f / 18f, JomiDisplayPrefs.answerFontScale(JomiDisplayPrefs.FONT_XLARGE), 0.0001f)
        assertEquals(21f, JomiDisplayPrefs.answerFontSp(21f, JomiDisplayPrefs.FONT_STANDARD), 0.001f)
        assertEquals(24.5f, JomiDisplayPrefs.answerFontSp(21f, JomiDisplayPrefs.FONT_LARGE), 0.001f)
        assertEquals(28f, JomiDisplayPrefs.answerFontSp(21f, JomiDisplayPrefs.FONT_XLARGE), 0.001f)
        assertEquals(26f, JomiDisplayPrefs.answerFontSp(19.5f, JomiDisplayPrefs.FONT_XLARGE), 0.001f)
        assertEquals(JomiDisplayPrefs.FONT_STANDARD, JomiDisplayPrefs.normalizeFont("unknown"))
    }

    @Test
    fun darkLivePreferenceSwitchesLivePaperBetweenDarkFocusAndLightGlass() {
        val dark = livePaperFor(darkLive = true)
        val light = livePaperFor(darkLive = false)
        assertTrue(dark.isDark)
        assertFalse(light.isDark)
        assertEquals(Color(0xFF060B14), dark.paper)
        assertEquals(Color(0xFFEBF1F8), light.paper)
        assertEquals(Color(0xFFF4F9FF), dark.ink)
        assertEquals(Color(0xFF0B1220), light.ink)
        assertNotEquals(dark.ink, light.ink)
        assertNotEquals(dark.paper, light.paper)
    }

    @Test
    fun followScrollPreferenceControlsLiveAndPairAutoFollow() {
        assertTrue(liveAutoFollowEffective(userAtBottom = true, followScroll = true))
        assertFalse(liveAutoFollowEffective(userAtBottom = true, followScroll = false))
        assertFalse(liveAutoFollowEffective(userAtBottom = false, followScroll = true))
        assertEquals(
            LiveAnswerScrollAction.FOLLOW_LATEST,
            liveAnswerScrollAction(120, 100, liveAutoFollowEffective(true, true)),
        )
        assertEquals(
            LiveAnswerScrollAction.SHOW_JUMP_PILL,
            liveAnswerScrollAction(120, 100, liveAutoFollowEffective(true, false)),
        )
        assertFalse(pairShouldAutoFollowNewQuestion(followScroll = false, isFirstQuestion = true, nearTop = true))
        assertFalse(pairShouldAutoFollowNewQuestion(followScroll = false, isFirstQuestion = false, nearTop = true))
        assertTrue(pairShouldAutoFollowNewQuestion(followScroll = true, isFirstQuestion = true, nearTop = false))
        assertTrue(pairShouldAutoFollowNewQuestion(followScroll = true, isFirstQuestion = false, nearTop = true))
        assertFalse(pairShouldAutoFollowNewQuestion(followScroll = true, isFirstQuestion = false, nearTop = false))
    }

    @Test
    fun prefsParsingReadsPersistedValuesAndNormalizesUnknownValues() {
        val prefs = InMemorySharedPreferences()
        val defaults = JomiDisplayPrefs.read(prefs)
        assertEquals(JomiDisplayPrefs.APPEARANCE_LIGHT, defaults.appearance)
        assertEquals(JomiDisplayPrefs.FONT_STANDARD, defaults.font)
        assertTrue(defaults.darkLive)
        assertTrue(defaults.followScroll)

        prefs.values[JomiDisplayPrefs.KEY_APPEARANCE] = JomiDisplayPrefs.APPEARANCE_SYSTEM
        prefs.values[JomiDisplayPrefs.KEY_FONT] = JomiDisplayPrefs.FONT_XLARGE
        prefs.values[JomiDisplayPrefs.KEY_DARK_LIVE] = false
        prefs.values[JomiDisplayPrefs.KEY_FOLLOW_SCROLL] = false
        val parsed = JomiDisplayPrefs.read(prefs)
        assertEquals(JomiDisplayPrefs.APPEARANCE_SYSTEM, parsed.appearance)
        assertEquals(JomiDisplayPrefs.FONT_XLARGE, parsed.font)
        assertFalse(parsed.darkLive)
        assertFalse(parsed.followScroll)

        prefs.values[JomiDisplayPrefs.KEY_APPEARANCE] = "legacy"
        prefs.values[JomiDisplayPrefs.KEY_FONT] = "huge"
        val normalized = JomiDisplayPrefs.read(prefs)
        assertEquals(JomiDisplayPrefs.APPEARANCE_LIGHT, normalized.appearance)
        assertEquals(JomiDisplayPrefs.FONT_STANDARD, normalized.font)
    }

    @Test
    fun storeWritesPreferencesPersistAndReactiveStateDrivesAllFourBehaviors() {
        val prefs = InMemorySharedPreferences()
        val context = FakeContext(prefs)
        JomiDisplaySettingsStore.bind(context)

        JomiDisplaySettingsStore.setAppearance(JomiDisplayPrefs.APPEARANCE_DARK)
        JomiDisplaySettingsStore.setFont(JomiDisplayPrefs.FONT_LARGE)
        JomiDisplaySettingsStore.setDarkLive(false)
        JomiDisplaySettingsStore.setFollowScroll(false)

        val state = JomiDisplaySettingsStore.state.value
        assertTrue(JomiDisplayPrefs.resolveDarkTheme(state.appearance, systemDark = false))
        assertEquals(21f / 18f, JomiDisplayPrefs.answerFontScale(state.font), 0.0001f)
        assertFalse(livePaperFor(state.darkLive).isDark)
        assertFalse(liveAutoFollowEffective(userAtBottom = true, followScroll = state.followScroll))

        assertEquals(JomiDisplayPrefs.APPEARANCE_DARK, prefs.values[JomiDisplayPrefs.KEY_APPEARANCE])
        assertEquals(JomiDisplayPrefs.FONT_LARGE, prefs.values[JomiDisplayPrefs.KEY_FONT])
        assertEquals(false, prefs.values[JomiDisplayPrefs.KEY_DARK_LIVE])
        assertEquals(false, prefs.values[JomiDisplayPrefs.KEY_FOLLOW_SCROLL])

        // Simulate an external SharedPreferences change delivered to the registered listener.
        prefs.values[JomiDisplayPrefs.KEY_APPEARANCE] = JomiDisplayPrefs.APPEARANCE_SYSTEM
        prefs.values[JomiDisplayPrefs.KEY_FONT] = JomiDisplayPrefs.FONT_XLARGE
        prefs.values[JomiDisplayPrefs.KEY_DARK_LIVE] = true
        prefs.values[JomiDisplayPrefs.KEY_FOLLOW_SCROLL] = true
        prefs.notifyChange(JomiDisplayPrefs.KEY_FONT)
        val refreshed = JomiDisplaySettingsStore.state.value
        assertEquals(JomiDisplayPrefs.APPEARANCE_SYSTEM, refreshed.appearance)
        assertEquals(JomiDisplayPrefs.FONT_XLARGE, refreshed.font)
        assertTrue(refreshed.darkLive)
        assertTrue(refreshed.followScroll)
    }

    @Test
    fun settingsScreenAndRuntimeScreensReadReactiveDisplaySettings() {
        // Wiring assertions complement the behavior tests above: the real screens consume the
        // store and scale/follow/theme from the resolved values rather than local-only state.
        val settings = source("SchemeBSecondaryPages.kt")
        assertTrue(settings.contains("JomiDisplaySettingsStore.state.collectAsState()"))
        assertTrue(settings.contains("JomiDisplaySettingsStore.setAppearance("))
        assertTrue(settings.contains("JomiDisplaySettingsStore.setFont("))
        assertTrue(settings.contains("JomiDisplaySettingsStore.setDarkLive("))
        assertTrue(settings.contains("JomiDisplaySettingsStore.setFollowScroll("))
        assertTrue(settings.contains("R.string.jomi_display_system"))

        val theme = source("SchemeBTheme.kt")
        assertTrue(theme.contains("JomiDisplayPrefs.resolveDarkTheme("))
        assertTrue(theme.contains("livePaperFor(jomiDisplaySettings().darkLive)"))

        val liquid = source("JomiLiquidGlass.kt")
        assertTrue(liquid.contains("jomiDisplaySettings().appearance"))
        assertTrue(liquid.contains("jomiLightLiquidBackground()"))
        assertTrue(liquid.contains("jomiDarkLiquidBackground()"))

        val live = source("SchemeBInterviewScreen.kt")
        assertTrue(live.contains("JomiDisplayPrefs.answerFontScale(displaySettings.font)"))
        assertTrue(live.contains("liveAutoFollowEffective(autoFollowEnabled, followNewContent)"))
        assertTrue(live.contains("fontSize = 21.sp * answerFontScale"))
        assertTrue(live.contains("fontSize = 19.5.sp * answerFontScale"))

        val pair = source("JomiPairScreen.kt")
        assertTrue(pair.contains("pairShouldAutoFollowNewQuestion(followNewContent, isFirstQuestion, nearTop)"))
        assertTrue(pair.contains("JomiDisplayPrefs.answerFontScale(displaySettings.font)"))
        assertTrue(pair.contains("if (displaySettings.darkLive) SchemeBDarkPalette else SchemeBLightPalette"))
    }

    private fun source(path: String): String = listOf(
        File("src/main/java/com/interviewassistant/android/$path"),
        File("app/src/main/java/com/interviewassistant/android/$path"),
    ).firstOrNull { it.isFile }?.readText()?.replace("\r\n", "\n") ?: error("$path not found")
}
