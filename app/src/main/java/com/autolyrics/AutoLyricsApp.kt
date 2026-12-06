package com.autolyrics

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import com.autolyrics.lyrics.LanguageConfig
import com.autolyrics.media.MediaTracker

class AutoLyricsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val prefs = getSharedPreferences("auto_lyrics_prefs", Context.MODE_PRIVATE)
        val savedLang = prefs.getString(LanguageConfig.KEY_TARGET_LANGUAGE, null)
        if (!savedLang.isNullOrBlank()) {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(savedLang))
        }
        MediaTracker.init(this)
    }
}
