package com.shiftlens.data

import android.content.Context
import android.content.SharedPreferences
import com.shiftlens.core.BadgePosition
import com.shiftlens.core.ShiftOverride
import com.shiftlens.core.ShiftSchedule
import com.shiftlens.core.ShiftType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDate

data class Settings(
    val enabled: Boolean = true,
    val schedule: ShiftSchedule = ShiftSchedule(),
    val badgeScale: Float = 1.0f,
    val badgeOpacity: Float = 0.95f,
    val position: BadgePosition = BadgePosition.BESIDE,
    val allowYearless: Boolean = true,
    val dayFirst: Boolean = true,
    val excludedPackages: Set<String> = emptySet(),
)

/** Small, synchronous settings store (SharedPreferences). Nothing about screen content is ever stored. */
class SettingsRepository private constructor(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences("shiftlens", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<Settings> = _state
    val current: Settings get() = _state.value

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> _state.value = read() }

    init {
        prefs.registerOnSharedPreferenceChangeListener(listener)
        // Exceptions are temporary: forget the ones that are over.
        val pruned = current.schedule.pruned(LocalDate.now())
        if (pruned.overrides.size != current.schedule.overrides.size) setOverrides(pruned.overrides)
    }

    private fun read(): Settings {
        val pattern = ShiftSchedule.patternFromString(prefs.getString(K_PATTERN, null)) ?: ShiftSchedule.DEFAULT_PATTERN
        val refDate = prefs.getString(K_REF_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            ?: ShiftSchedule.DEFAULT_REFERENCE_DATE
        val refDay = prefs.getInt(K_REF_DAY, 1).coerceIn(1, pattern.size)
        val overrides = ShiftSchedule.overridesFromString(prefs.getString(K_OVERRIDES, null))
        return Settings(
            enabled = prefs.getBoolean(K_ENABLED, true),
            schedule = ShiftSchedule(pattern, refDate, refDay, overrides),
            badgeScale = prefs.getFloat(K_SCALE, 1.0f).coerceIn(0.7f, 1.6f),
            badgeOpacity = prefs.getFloat(K_OPACITY, 0.95f).coerceIn(0.4f, 1.0f),
            position = runCatching { BadgePosition.valueOf(prefs.getString(K_POSITION, null) ?: "") }
                .getOrDefault(BadgePosition.BESIDE),
            allowYearless = prefs.getBoolean(K_YEARLESS, true),
            dayFirst = prefs.getBoolean(K_DAY_FIRST, true),
            excludedPackages = prefs.getStringSet(K_EXCLUDED, emptySet())!!.toSet(),
        )
    }

    private inline fun edit(block: SharedPreferences.Editor.() -> Unit) {
        prefs.edit().apply(block).apply()
        _state.value = read()
    }

    fun setEnabled(v: Boolean) = edit { putBoolean(K_ENABLED, v) }
    fun setBadgeScale(v: Float) = edit { putFloat(K_SCALE, v) }
    fun setBadgeOpacity(v: Float) = edit { putFloat(K_OPACITY, v) }
    fun setPosition(v: BadgePosition) = edit { putString(K_POSITION, v.name) }
    fun setAllowYearless(v: Boolean) = edit { putBoolean(K_YEARLESS, v) }
    fun setDayFirst(v: Boolean) = edit { putBoolean(K_DAY_FIRST, v) }

    fun setReference(date: LocalDate, day: Int) = edit {
        putString(K_REF_DATE, date.toString())
        putInt(K_REF_DAY, day)
    }

    /** Changes the cycle, keeping the reference day valid. */
    fun setPattern(pattern: List<ShiftType>) = edit {
        putString(K_PATTERN, ShiftSchedule.patternToString(pattern))
        putInt(K_REF_DAY, current.schedule.referenceDay.coerceIn(1, pattern.size))
    }

    fun resetSchedule() = edit {
        remove(K_PATTERN); remove(K_REF_DATE); remove(K_REF_DAY)
    }

    fun setOverrides(map: Map<LocalDate, ShiftOverride>) = edit {
        putString(K_OVERRIDES, ShiftSchedule.overridesToString(map))
    }

    fun addOverride(from: LocalDate, to: LocalDate, override: ShiftOverride) {
        val map = current.schedule.overrides.toMutableMap()
        var d = from
        while (!d.isAfter(to)) { map[d] = override; d = d.plusDays(1) }
        setOverrides(map)
    }

    fun removeOverride(date: LocalDate) = setOverrides(current.schedule.overrides - date)

    fun setExcluded(pkg: String, excluded: Boolean) = edit {
        val set = current.excludedPackages.toMutableSet()
        if (excluded) set += pkg else set -= pkg
        putStringSet(K_EXCLUDED, set)
    }

    companion object {
        private const val K_ENABLED = "enabled"
        private const val K_PATTERN = "pattern"
        private const val K_REF_DATE = "ref_date"
        private const val K_REF_DAY = "ref_day"
        private const val K_OVERRIDES = "overrides"
        private const val K_SCALE = "badge_scale"
        private const val K_OPACITY = "badge_opacity"
        private const val K_POSITION = "badge_position"
        private const val K_YEARLESS = "yearless"
        private const val K_DAY_FIRST = "day_first"
        private const val K_EXCLUDED = "excluded"

        @Volatile private var instance: SettingsRepository? = null
        fun get(context: Context): SettingsRepository =
            instance ?: synchronized(this) { instance ?: SettingsRepository(context).also { instance = it } }
    }
}
