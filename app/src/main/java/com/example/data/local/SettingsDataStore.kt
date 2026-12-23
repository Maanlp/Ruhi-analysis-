package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.AnalysisMode
import com.example.domain.ProcessingPreset
import com.example.domain.QualityCategory
import com.example.domain.ReportLanguage
import com.example.domain.WeightedScoringEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.io.IOException

private val Context.studioDataStore by preferencesDataStore(name = "ruhi_noir_settings")

data class StudioSettings(
    val darkTheme: Boolean = true,
    val defaultLanguage: ReportLanguage = ReportLanguage.ROMAN_HINGLISH,
    val defaultMode: AnalysisMode = AnalysisMode.DEEP_PRO,
    val processingPreset: ProcessingPreset = ProcessingPreset.BALANCED,
    val ruhiNoirMode: Boolean = true,
    val affiliateMode: Boolean = false,
    val minAcceptableScore: Double = 9.5,
    val customWeights: Map<String, Double> = WeightedScoringEngine.defaultWeights()
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val LANGUAGE = stringPreferencesKey("default_language")
        val MODE = stringPreferencesKey("default_mode")
        val PRESET = stringPreferencesKey("processing_preset")
        val RUHI_NOIR = booleanPreferencesKey("ruhi_noir_mode")
        val AFFILIATE = booleanPreferencesKey("affiliate_mode")
        val MIN_SCORE = doublePreferencesKey("min_acceptable_score")
        val WEIGHTS_JSON = stringPreferencesKey("custom_weights_json")
    }

    val settings: Flow<StudioSettings> = context.studioDataStore.data
        .catch { err ->
            if (err is IOException) emit(emptyPreferences()) else throw err
        }
        .map { prefs ->
        val lang = prefs[Keys.LANGUAGE]?.let { code ->
            ReportLanguage.entries.firstOrNull { it.code == code }
        } ?: ReportLanguage.ROMAN_HINGLISH
        val mode = prefs[Keys.MODE]?.let { name ->
            runCatching { AnalysisMode.valueOf(name) }.getOrNull()
        } ?: AnalysisMode.DEEP_PRO
        val preset = prefs[Keys.PRESET]?.let { name ->
            runCatching { ProcessingPreset.valueOf(name) }.getOrNull()
        } ?: ProcessingPreset.BALANCED
        val weights = parseWeights(prefs[Keys.WEIGHTS_JSON])

        StudioSettings(
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            defaultLanguage = lang,
            defaultMode = mode,
            processingPreset = preset,
            ruhiNoirMode = prefs[Keys.RUHI_NOIR] ?: true,
            affiliateMode = prefs[Keys.AFFILIATE] ?: false,
            minAcceptableScore = prefs[Keys.MIN_SCORE] ?: 9.5,
            customWeights = weights
        )
    }

    suspend fun update(transform: (StudioSettings) -> StudioSettings) {
        context.studioDataStore.edit { prefs ->
            val currentLang = prefs[Keys.LANGUAGE]?.let { c -> ReportLanguage.entries.firstOrNull { it.code == c } }
                ?: ReportLanguage.ROMAN_HINGLISH
            val currentMode = prefs[Keys.MODE]?.let { n -> runCatching { AnalysisMode.valueOf(n) }.getOrNull() }
                ?: AnalysisMode.DEEP_PRO
            val currentPreset = prefs[Keys.PRESET]?.let { n -> runCatching { ProcessingPreset.valueOf(n) }.getOrNull() }
                ?: ProcessingPreset.BALANCED
            val current = StudioSettings(
                darkTheme = prefs[Keys.DARK_THEME] ?: true,
                defaultLanguage = currentLang,
                defaultMode = currentMode,
                processingPreset = currentPreset,
                ruhiNoirMode = prefs[Keys.RUHI_NOIR] ?: true,
                affiliateMode = prefs[Keys.AFFILIATE] ?: false,
                minAcceptableScore = prefs[Keys.MIN_SCORE] ?: 9.5,
                customWeights = parseWeights(prefs[Keys.WEIGHTS_JSON])
            )
            val updated = transform(current)
            prefs[Keys.DARK_THEME] = updated.darkTheme
            prefs[Keys.LANGUAGE] = updated.defaultLanguage.code
            prefs[Keys.MODE] = updated.defaultMode.name
            prefs[Keys.PRESET] = updated.processingPreset.name
            prefs[Keys.RUHI_NOIR] = updated.ruhiNoirMode
            prefs[Keys.AFFILIATE] = updated.affiliateMode
            prefs[Keys.MIN_SCORE] = updated.minAcceptableScore.takeIf { it.isFinite() }?.coerceIn(5.0, 10.0) ?: 9.5
            val obj = JSONObject()
            updated.customWeights.forEach { (k, v) ->
                if (v.isFinite()) obj.put(k, v.coerceIn(0.0, 60.0))
            }
            prefs[Keys.WEIGHTS_JSON] = obj.toString()
        }
    }

    suspend fun clearAll() {
        context.studioDataStore.edit { it.clear() }
    }

    private fun parseWeights(json: String?): Map<String, Double> {
        val defaults = WeightedScoringEngine.defaultWeights().toMutableMap()
        if (json.isNullOrBlank()) return defaults
        return runCatching {
            val obj = JSONObject(json)
            QualityCategory.entries.forEach { cat ->
                if (obj.has(cat.key)) {
                    val parsed = obj.optDouble(cat.key, cat.defaultWeight)
                    if (parsed.isFinite()) {
                        defaults[cat.key] = parsed.coerceIn(0.0, 60.0)
                    }
                }
            }
            defaults
        }.getOrDefault(defaults)
    }
}
