package com.autolyrics.lyrics

import com.autolyrics.model.LyricLine
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine

data class TranslationResult(
    val translatedLines: List<String>,
    val detectedLanguage: String,
    val targetLanguage: String
)

object LyricsTranslator {

    suspend fun translateLines(
        lines: List<LyricLine>,
        targetLangCode: String,
        excludedLangCodes: Set<String>
    ): TranslationResult? {
        val sampleText = lines
            .map { it.text }
            .filter { it.isNotBlank() && it != "♪" }
            .take(5)
            .joinToString("\n")

        if (sampleText.isBlank()) return null

        val rawDetected = detectLanguage(sampleText) ?: return null
        val detected = rawDetected.lowercase(Locale.ROOT).substringBefore("-")
        val target = targetLangCode.lowercase(Locale.ROOT).substringBefore("-")

        if (detected == "und" || detected == target || detected in excludedLangCodes) {
            return null
        }

        val sourceMlLang = TranslateLanguage.fromLanguageTag(detected) ?: return null
        val targetMlLang = LanguageConfig.findByCode(target)?.mlKitCode
            ?: TranslateLanguage.fromLanguageTag(target)
            ?: return null

        if (sourceMlLang == targetMlLang) return null

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(sourceMlLang)
            .setTargetLanguage(targetMlLang)
            .build()
        val translator = Translation.getClient(options)

        try {
            val modelReady = suspendCoroutine { cont ->
                translator.downloadModelIfNeeded(DownloadConditions.Builder().build())
                    .addOnSuccessListener { cont.resume(true) }
                    .addOnFailureListener { cont.resume(false) }
            }
            if (!modelReady) return null

            val translated = lines.map { line ->
                val text = line.text.trim()
                if (text.isBlank() || text == "♪") {
                    ""
                } else {
                    suspendCoroutine { cont ->
                        translator.translate(text)
                            .addOnSuccessListener { cont.resume(it) }
                            .addOnFailureListener { cont.resume(text) }
                    }
                }
            }

            return TranslationResult(
                translatedLines = translated,
                detectedLanguage = detected,
                targetLanguage = target
            )
        } finally {
            translator.close()
        }
    }

    private suspend fun detectLanguage(text: String): String? {
        val identifier = LanguageIdentification.getClient()
        return try {
            suspendCoroutine { cont ->
                identifier.identifyLanguage(text)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
            }
        } finally {
            identifier.close()
        }
    }
}
