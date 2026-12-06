package com.autolyrics.lyrics

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import com.google.mlkit.nl.translate.TranslateLanguage
import java.util.Locale

data class SupportedLanguage(
    val code: String,
    val nativeName: String,
    val mlKitCode: String
) {
    fun displayLabel(): String = "$nativeName (${code.uppercase(Locale.ROOT)})"
}

object LanguageConfig {

    const val KEY_TARGET_LANGUAGE = "target_language"
    const val KEY_EXCLUDED_LANGUAGES = "excluded_languages"

    val SUPPORTED_LANGUAGES: List<SupportedLanguage> = listOf(
        SupportedLanguage("en", "English", TranslateLanguage.ENGLISH),
        SupportedLanguage("it", "Italiano", TranslateLanguage.ITALIAN),
        SupportedLanguage("es", "Español", TranslateLanguage.SPANISH),
        SupportedLanguage("fr", "Français", TranslateLanguage.FRENCH),
        SupportedLanguage("de", "Deutsch", TranslateLanguage.GERMAN),
        SupportedLanguage("pt", "Português", TranslateLanguage.PORTUGUESE),
        SupportedLanguage("nl", "Nederlands", TranslateLanguage.DUTCH),
        SupportedLanguage("pl", "Polski", TranslateLanguage.POLISH),
        SupportedLanguage("ro", "Română", TranslateLanguage.ROMANIAN),
        SupportedLanguage("ru", "Русский", TranslateLanguage.RUSSIAN),
        SupportedLanguage("uk", "Українська", TranslateLanguage.UKRAINIAN),
        SupportedLanguage("tr", "Türkçe", TranslateLanguage.TURKISH),
        SupportedLanguage("sv", "Svenska", TranslateLanguage.SWEDISH),
        SupportedLanguage("cs", "Čeština", TranslateLanguage.CZECH),
        SupportedLanguage("el", "Ελληνικά", TranslateLanguage.GREEK),
        SupportedLanguage("ar", "العربية", TranslateLanguage.ARABIC),
        SupportedLanguage("hi", "हिन्दी", TranslateLanguage.HINDI),
        SupportedLanguage("ja", "日本語", TranslateLanguage.JAPANESE),
        SupportedLanguage("ko", "한국어", TranslateLanguage.KOREAN),
        SupportedLanguage("zh", "中文", TranslateLanguage.CHINESE)
    )

    private val byCode: Map<String, SupportedLanguage> = SUPPORTED_LANGUAGES.associateBy { it.code }

    fun findByCode(code: String): SupportedLanguage? = byCode[code.lowercase(Locale.ROOT)]

    fun defaultLanguageCode(): String {
        val sysLang = Locale.getDefault().language.lowercase(Locale.ROOT)
        return if (byCode.containsKey(sysLang)) sysLang else "en"
    }

    fun getTargetLanguage(prefs: SharedPreferences): String {
        val saved = prefs.getString(KEY_TARGET_LANGUAGE, null)?.lowercase(Locale.ROOT)
        return if (saved != null && byCode.containsKey(saved)) saved else defaultLanguageCode()
    }

    fun setTargetLanguage(prefs: SharedPreferences, code: String) {
        val normalized = code.lowercase(Locale.ROOT)
        if (!byCode.containsKey(normalized)) return
        val currentExcluded = getExcludedLanguages(prefs).toMutableSet()
        currentExcluded.remove(normalized)
        prefs.edit()
            .putString(KEY_TARGET_LANGUAGE, normalized)
            .putStringSet(KEY_EXCLUDED_LANGUAGES, currentExcluded)
            .apply()
    }

    fun getExcludedLanguages(prefs: SharedPreferences): Set<String> {
        val raw = prefs.getStringSet(KEY_EXCLUDED_LANGUAGES, emptySet()) ?: emptySet()
        return raw.map { it.lowercase(Locale.ROOT) }.filter { byCode.containsKey(it) }.toSet()
    }

    fun setExcludedLanguages(prefs: SharedPreferences, codes: Set<String>) {
        val target = getTargetLanguage(prefs)
        val clean = codes
            .map { it.lowercase(Locale.ROOT) }
            .filter { byCode.containsKey(it) && it != target }
            .toSet()
        prefs.edit().putStringSet(KEY_EXCLUDED_LANGUAGES, clean).apply()
    }

    fun localizedContext(base: Context, langCode: String): Context {
        val locale = Locale(langCode)
        val config = Configuration(base.resources.configuration)
        config.setLocale(locale)
        return base.createConfigurationContext(config)
    }
}
