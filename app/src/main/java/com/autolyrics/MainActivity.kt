package com.autolyrics

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.autolyrics.lyrics.LanguageConfig
import com.autolyrics.media.MediaListenerService
import com.autolyrics.media.MediaTracker
import com.autolyrics.model.LyricsState
import com.autolyrics.model.LyricsStatus
import com.autolyrics.util.BitmapBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var mediaTracker: MediaTracker
    private lateinit var prefs: SharedPreferences
    private val handler = Handler(Looper.getMainLooper())

    // Background & top bar
    private lateinit var ivBgBlurred: ImageView
    private lateinit var tvSource: TextView
    private lateinit var layoutPermissionBanner: LinearLayout
    private lateinit var btnPermission: Button

    // Band 1: Lyrics
    private lateinit var scrollView: ScrollView
    private lateinit var tvLyrics: TextView
    private lateinit var btnJumpToCurrent: Button

    // Band 2: Dedicated Translation strip
    private lateinit var layoutTranslationStrip: LinearLayout
    private lateinit var tvTranslationBadge: TextView
    private lateinit var tvTranslation: TextView

    // Band 3: Bottom player bar
    private lateinit var ivAlbumArt: ImageView
    private lateinit var tvTrackTitle: TextView
    private lateinit var tvTrackArtist: TextView
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnNext: ImageButton

    // Centralized Settings Sheet
    private lateinit var settingsScrim: FrameLayout
    private lateinit var tvTargetLangValue: TextView
    private lateinit var tvExcludedLangsValue: TextView
    private lateinit var tvFontSize: TextView
    private lateinit var switchTranslation: SwitchCompat
    private lateinit var switchAaKaraoke: SwitchCompat
    private lateinit var tvAaDelay: TextView
    private lateinit var tvDelay: TextView
    private lateinit var btnTapSync: Button
    private lateinit var tvSyncStatus: TextView
    private lateinit var tvSettingsPermStatus: TextView
    private val fontButtons = mutableMapOf<String, Button>()

    // State tracking
    private var lyricsFontSizeSp = 16
    private var lyricsFontFamily = "sans-serif"
    private var karaokeEnabled = true
    private var translationEnabled = true
    private var targetLanguage = "en"
    private var aaOffsetMs = 0L
    private var updatingSwitchFromPrefs = false

    private var lastScrolledIndex = -1
    private var lineCharOffsets = IntArray(0)
    private var userScrolling = false
    private var userTouching = false

    private var lastArtRef: Bitmap? = null
    private var blurJob: Job? = null

    private var plainScrollAnimator: ValueAnimator? = null
    private var lastPlainTrackTitle: String? = null

    private var tapSyncActive = false
    private var tapSyncTargetLineIndex = -1
    private val tapSyncOffsets = mutableListOf<Long>()

    // Sync changes initiated from Android Auto (e.g. quick Translate toggle) back to phone UI
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "translation_enabled") {
            val enabled = prefs.getBoolean("translation_enabled", true)
            if (enabled != translationEnabled) {
                translationEnabled = enabled
                updatingSwitchFromPrefs = true
                switchTranslation.isChecked = enabled
                updatingSwitchFromPrefs = false
                renderState(mediaTracker.state.value)
            }
        }
    }

    private val scrollResetRunnable = Runnable {
        userScrolling = false
        btnJumpToCurrent.visibility = View.GONE
    }

    private val hideSyncStatusRunnable = Runnable {
        if (!tapSyncActive) {
            tvSyncStatus.visibility = View.GONE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        mediaTracker = MediaTracker.getInstance(this)
        prefs = getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)

        bindViews()
        loadPrefs()
        setupPlayerControls()
        setupSettingsSheet()
        setupScrollDetection()
        applyFontSettings()
        updateLanguageDisplays()
        updatePermissionUi()

        prefs.registerOnSharedPreferenceChangeListener(prefsListener)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                mediaTracker.state.collect { state ->
                    renderState(state)
                }
            }
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    val st = mediaTracker.state.value
                    if (st.status == LyricsStatus.NO_MEDIA || !st.isPlaying) {
                        mediaTracker.refreshActiveSession()
                    }
                    delay(2000)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        updatePermissionUi()
        mediaTracker.refreshActiveSession()
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        blurJob?.cancel()
        stopPlainScroll()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun bindViews() {
        ivBgBlurred = findViewById(R.id.iv_bg_blurred)
        ivBgBlurred.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.16f) })

        tvSource = findViewById(R.id.tv_source)
        layoutPermissionBanner = findViewById(R.id.layout_permission_banner)
        btnPermission = findViewById(R.id.btn_permission)

        scrollView = findViewById(R.id.scroll_lyrics)
        tvLyrics = findViewById(R.id.tv_lyrics)
        btnJumpToCurrent = findViewById(R.id.btn_jump_to_current)

        layoutTranslationStrip = findViewById(R.id.layout_translation_strip)
        tvTranslationBadge = findViewById(R.id.tv_translation_badge)
        tvTranslation = findViewById(R.id.tv_translation)

        ivAlbumArt = findViewById(R.id.iv_album_art)
        ivAlbumArt.clipToOutline = true
        tvTrackTitle = findViewById(R.id.tv_track_title)
        tvTrackArtist = findViewById(R.id.tv_track_artist)
        btnPrev = findViewById(R.id.btn_prev)
        btnPlayPause = findViewById(R.id.btn_play_pause)
        btnNext = findViewById(R.id.btn_next)

        settingsScrim = findViewById(R.id.settings_scrim)
        tvTargetLangValue = findViewById(R.id.tv_target_language_value)
        tvExcludedLangsValue = findViewById(R.id.tv_excluded_languages_value)
        tvFontSize = findViewById(R.id.tv_font_size)
        switchTranslation = findViewById(R.id.switch_translation)
        switchAaKaraoke = findViewById(R.id.switch_aa_karaoke)
        tvAaDelay = findViewById(R.id.tv_aa_delay)
        tvDelay = findViewById(R.id.tv_delay)
        btnTapSync = findViewById(R.id.btn_tap_sync)
        tvSyncStatus = findViewById(R.id.tv_sync_status)
        tvSettingsPermStatus = findViewById(R.id.tv_settings_perm_status)
    }

    private fun loadPrefs() {
        lyricsFontSizeSp = prefs.getInt("lyrics_font_size", 16)
        lyricsFontFamily = prefs.getString("lyrics_font_family", "sans-serif") ?: "sans-serif"
        karaokeEnabled = prefs.getBoolean("aa_karaoke_enabled", true)
        translationEnabled = prefs.getBoolean("translation_enabled", true)
        targetLanguage = LanguageConfig.getTargetLanguage(prefs)
        aaOffsetMs = prefs.getLong("aa_offset_ms", 0L)
    }

    private fun setupPlayerControls() {
        btnPrev.setOnClickListener { mediaTracker.skipToPrevious() }
        btnPlayPause.setOnClickListener { mediaTracker.togglePlayPause() }
        btnNext.setOnClickListener { mediaTracker.skipToNext() }

        findViewById<ImageButton>(R.id.btn_performance_mode).setOnClickListener {
            startActivity(Intent(this, PerformanceActivity::class.java))
        }

        val openNotifSettings = View.OnClickListener {
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
        btnPermission.setOnClickListener(openNotifSettings)
        findViewById<Button>(R.id.btn_settings_perm).setOnClickListener(openNotifSettings)
    }

    private fun setupSettingsSheet() {
        findViewById<ImageButton>(R.id.btn_settings_toggle).setOnClickListener {
            settingsScrim.visibility =
                if (settingsScrim.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        findViewById<Button>(R.id.btn_settings_close).setOnClickListener {
            settingsScrim.visibility = View.GONE
        }
        settingsScrim.setOnClickListener {
            settingsScrim.visibility = View.GONE
        }

        // Language pickers
        findViewById<LinearLayout>(R.id.row_target_language).setOnClickListener {
            showTargetLanguageDialog()
        }
        findViewById<LinearLayout>(R.id.row_excluded_languages).setOnClickListener {
            showExcludedLanguagesDialog()
        }

        // Font Size
        findViewById<Button>(R.id.btn_font_size_minus).setOnClickListener {
            if (lyricsFontSizeSp > 12) {
                lyricsFontSizeSp -= 2
                saveFontSettings()
                applyFontSettings()
            }
        }
        findViewById<Button>(R.id.btn_font_size_plus).setOnClickListener {
            if (lyricsFontSizeSp < 28) {
                lyricsFontSizeSp += 2
                saveFontSettings()
                applyFontSettings()
            }
        }

        // Font Family
        fontButtons["sans-serif"] = findViewById(R.id.btn_font_sans)
        fontButtons["serif"] = findViewById(R.id.btn_font_serif)
        fontButtons["monospace"] = findViewById(R.id.btn_font_mono)
        fontButtons["cursive"] = findViewById(R.id.btn_font_cursive)
        fontButtons.forEach { (family, btn) ->
            btn.setOnClickListener { selectFont(family) }
        }
        updateFontButtonHighlights()

        // Translation toggle
        switchTranslation.isChecked = translationEnabled
        switchTranslation.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSwitchFromPrefs) return@setOnCheckedChangeListener
            translationEnabled = isChecked
            prefs.edit().putBoolean("translation_enabled", isChecked).apply()
            mediaTracker.onTranslationSettingChanged(isChecked)
            renderState(mediaTracker.state.value)
        }

        // Karaoke toggle
        switchAaKaraoke.isChecked = karaokeEnabled
        switchAaKaraoke.setOnCheckedChangeListener { _, isChecked ->
            karaokeEnabled = isChecked
            prefs.edit().putBoolean("aa_karaoke_enabled", isChecked).apply()
            renderState(mediaTracker.state.value)
        }

        // Android Auto Sync Offset
        updateAaDelayDisplay()
        findViewById<Button>(R.id.btn_aa_delay_minus_big).setOnClickListener { adjustAaOffset(-500) }
        findViewById<Button>(R.id.btn_aa_delay_minus).setOnClickListener { adjustAaOffset(-100) }
        findViewById<Button>(R.id.btn_aa_delay_plus).setOnClickListener { adjustAaOffset(100) }
        findViewById<Button>(R.id.btn_aa_delay_plus_big).setOnClickListener { adjustAaOffset(500) }
        findViewById<Button>(R.id.btn_aa_delay_reset).setOnClickListener {
            aaOffsetMs = 0L
            prefs.edit().putLong("aa_offset_ms", 0L).apply()
            updateAaDelayDisplay()
        }

        // Phone Sync Offset
        findViewById<Button>(R.id.btn_quick_minus_1s).setOnClickListener {
            mediaTracker.adjustOffset(-1000)
            showSyncStatus(getString(R.string.offset_display, formatOffset(mediaTracker.state.value.offsetMs)))
        }
        findViewById<Button>(R.id.btn_delay_minus).setOnClickListener { mediaTracker.adjustOffset(-100) }
        findViewById<Button>(R.id.btn_delay_plus).setOnClickListener { mediaTracker.adjustOffset(100) }
        findViewById<Button>(R.id.btn_quick_plus_1s).setOnClickListener {
            mediaTracker.adjustOffset(1000)
            showSyncStatus(getString(R.string.offset_display, formatOffset(mediaTracker.state.value.offsetMs)))
        }
        findViewById<Button>(R.id.btn_delay_reset).setOnClickListener { mediaTracker.resetOffset() }

        // Tap to Sync
        btnTapSync.setOnClickListener { onTapSyncPressed() }
    }

    private fun showTargetLanguageDialog() {
        val languages = LanguageConfig.SUPPORTED_LANGUAGES
        val labels = languages.map { it.displayLabel() }.toTypedArray()
        val currentIdx = languages.indexOfFirst { it.code == targetLanguage }.coerceAtLeast(0)

        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(R.string.settings_language_dialog_title)
            .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                val chosen = languages[which]
                if (chosen.code != targetLanguage) {
                    targetLanguage = chosen.code
                    LanguageConfig.setTargetLanguage(prefs, chosen.code)
                    updateLanguageDisplays()
                    mediaTracker.onLanguageSettingsChanged()
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(chosen.code))
                }
                dialog.dismiss()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun showExcludedLanguagesDialog() {
        // Exclude the user's own target language from the checklist since it is always skipped
        val options = LanguageConfig.SUPPORTED_LANGUAGES.filter { it.code != targetLanguage }
        val labels = options.map { it.displayLabel() }.toTypedArray()
        val currentExcluded = LanguageConfig.getExcludedLanguages(prefs)
        val checked = BooleanArray(options.size) { i -> options[i].code in currentExcluded }

        AlertDialog.Builder(this, androidx.appcompat.R.style.Theme_AppCompat_Dialog_Alert)
            .setTitle(R.string.settings_excluded_dialog_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.dialog_ok) { _, _ ->
                val selectedCodes = options.indices
                    .filter { checked[it] }
                    .map { options[it].code }
                    .toSet()
                LanguageConfig.setExcludedLanguages(prefs, selectedCodes)
                updateLanguageDisplays()
                mediaTracker.onLanguageSettingsChanged()
            }
            .setNegativeButton(R.string.dialog_cancel, null)
            .show()
    }

    private fun updateLanguageDisplays() {
        val currentLang = LanguageConfig.findByCode(targetLanguage)
        tvTargetLangValue.text = currentLang?.displayLabel() ?: targetLanguage.uppercase(Locale.ROOT)

        val excluded = LanguageConfig.getExcludedLanguages(prefs)
        if (excluded.isEmpty()) {
            tvExcludedLangsValue.text = getString(R.string.settings_excluded_none)
        } else {
            val summary = LanguageConfig.SUPPORTED_LANGUAGES
                .filter { it.code in excluded }
                .joinToString(", ") { it.nativeName }
            tvExcludedLangsValue.text = summary
        }
    }

    private fun adjustAaOffset(deltaMs: Long) {
        aaOffsetMs += deltaMs
        prefs.edit().putLong("aa_offset_ms", aaOffsetMs).apply()
        updateAaDelayDisplay()
    }

    private fun renderState(state: LyricsState) {
        updatePermissionUi()
        tvDelay.text = formatOffset(state.offsetMs)
        updateAlbumArtAndBackground(state.albumArt)

        if (state.track != null) {
            tvTrackTitle.text = state.track.title.ifBlank { getString(R.string.app_name) }
            tvTrackArtist.text = state.track.artist.ifBlank { getString(R.string.unknown_artist) }
        } else {
            tvTrackTitle.text = getString(R.string.no_track)
            tvTrackArtist.text = getString(R.string.open_spotify)
        }

        btnPlayPause.setImageResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )

        if (state.source.isNotBlank()) {
            val tgt = state.targetLanguage ?: targetLanguage
            tvSource.text = if (state.detectedLanguage != null) {
                "${state.source} · ${state.detectedLanguage}→$tgt"
            } else {
                state.source
            }
            tvSource.visibility = View.VISIBLE
        } else {
            tvSource.visibility = View.GONE
        }

        if (state.status != LyricsStatus.PLAIN_ONLY) {
            stopPlainScroll()
        } else {
            plainScrollAnimator?.let { anim ->
                if (state.isPlaying && anim.isPaused) anim.resume()
                else if (!state.isPlaying && anim.isRunning) anim.pause()
            }
        }

        when (state.status) {
            LyricsStatus.NO_MEDIA -> {
                lineCharOffsets = IntArray(0)
                tvLyrics.text = getString(R.string.status_no_media_phone)
                hideTranslationStrip()
            }
            LyricsStatus.LOADING -> {
                lineCharOffsets = IntArray(0)
                tvLyrics.text = getString(R.string.status_loading)
                hideTranslationStrip()
            }
            LyricsStatus.NOT_FOUND -> {
                lineCharOffsets = IntArray(0)
                tvLyrics.text = getString(R.string.status_not_found_subtitle)
                hideTranslationStrip()
            }
            LyricsStatus.ERROR -> {
                lineCharOffsets = IntArray(0)
                tvLyrics.text = getString(R.string.status_error_phone)
                hideTranslationStrip()
            }
            LyricsStatus.FOUND -> {
                renderSyncedLyrics(state)
                updateTranslationStrip(state, state.currentIndex)
            }
            LyricsStatus.PLAIN_ONLY -> {
                renderPlainLyrics(state)
                val estIdx = estimatePlainIndex(state)
                updateTranslationStrip(state, estIdx)
            }
        }
    }

    private fun updateAlbumArtAndBackground(art: Bitmap?) {
        if (art === lastArtRef) return
        lastArtRef = art

        if (art != null && !art.isRecycled) {
            ivAlbumArt.setImageBitmap(art)
            ivAlbumArt.setPadding(0, 0, 0, 0)
            blurJob?.cancel()
            blurJob = lifecycleScope.launch {
                val blurred = withContext(Dispatchers.Default) {
                    try {
                        // Lighter blur preserves artwork silhouette & vibrant colors
                        BitmapBlur.blur(art, targetSize = 240, radius = 5)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (blurred != null && lastArtRef === art) {
                    ivBgBlurred.setImageBitmap(blurred)
                }
            }
        } else {
            blurJob?.cancel()
            ivBgBlurred.setImageDrawable(null)
            ivAlbumArt.setImageResource(R.drawable.ic_lyrics)
            val pad = (12 * resources.displayMetrics.density).toInt()
            ivAlbumArt.setPadding(pad, pad, pad, pad)
        }
    }

    private fun renderSyncedLyrics(state: LyricsState) {
        val ssb = SpannableStringBuilder()
        val offsets = IntArray(state.lines.size)
        val hasKaraoke = karaokeEnabled && state.lines.any { it.words.isNotEmpty() }

        state.lines.forEachIndexed { i, line ->
            offsets[i] = ssb.length
            val isCurrentLine = i == state.currentIndex
            val lineStart = ssb.length

            if (isCurrentLine && hasKaraoke && line.words.isNotEmpty() && state.currentWordIndex >= 0) {
                line.words.forEachIndexed { wi, word ->
                    val wStart = ssb.length
                    ssb.append(word.text)
                    val wEnd = ssb.length
                    val color = if (wi <= state.currentWordIndex) Color.WHITE else COLOR_KARAOKE_UNSUNG
                    ssb.setSpan(ForegroundColorSpan(color), wStart, wEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (wi < line.words.size - 1) ssb.append(" ")
                }
                ssb.setSpan(StyleSpan(Typeface.BOLD), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                ssb.setSpan(RelativeSizeSpan(1.22f), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            } else {
                ssb.append(line.text.ifBlank { "♪" })
                ssb.setSpan(StyleSpan(Typeface.BOLD), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (isCurrentLine) {
                    ssb.setSpan(ForegroundColorSpan(Color.WHITE), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    ssb.setSpan(RelativeSizeSpan(1.22f), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else {
                    val color = if (i < state.currentIndex) COLOR_PAST_LINE else COLOR_UPCOMING_LINE
                    ssb.setSpan(ForegroundColorSpan(color), lineStart, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }

            if (i < state.lines.size - 1) {
                ssb.append("\n\n")
            }
        }

        lineCharOffsets = offsets
        tvLyrics.text = ssb

        if (state.currentIndex != lastScrolledIndex && state.currentIndex >= 0) {
            lastScrolledIndex = state.currentIndex
            if (!userScrolling) {
                autoScrollToCurrentLine(state.currentIndex, state.lines.size)
            }
        }
    }

    private fun renderPlainLyrics(state: LyricsState) {
        stopPlainScroll()
        val ssb = SpannableStringBuilder()
        state.lines.forEachIndexed { i, line ->
            val start = ssb.length
            ssb.append(line.text)
            ssb.setSpan(StyleSpan(Typeface.BOLD), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            ssb.setSpan(ForegroundColorSpan(COLOR_UPCOMING_LINE), start, ssb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (i < state.lines.size - 1) ssb.append("\n\n")
        }
        lineCharOffsets = IntArray(0)
        tvLyrics.text = ssb
        startPlainScroll(state)
    }

    private fun updateTranslationStrip(state: LyricsState, lineIndex: Int) {
        if (!translationEnabled || state.translatedLines == null || lineIndex !in state.translatedLines.indices) {
            hideTranslationStrip()
            return
        }
        val translated = state.translatedLines[lineIndex].trim()
        if (translated.isBlank() || translated == "♪") {
            hideTranslationStrip()
            return
        }
        val badgeCode = (state.targetLanguage ?: targetLanguage).uppercase(Locale.ROOT)
        tvTranslationBadge.text = badgeCode
        tvTranslation.text = translated
        layoutTranslationStrip.visibility = View.VISIBLE
    }

    private fun hideTranslationStrip() {
        layoutTranslationStrip.visibility = View.GONE
    }

    private fun estimatePlainIndex(state: LyricsState): Int {
        val durationMs = state.track?.durationMs ?: 0L
        if (durationMs <= 0L || state.lines.isEmpty()) return 0
        val posMs = mediaTracker.getCurrentPositionMs().coerceAtLeast(0L)
        return ((posMs.toFloat() / durationMs) * state.lines.size).toInt()
            .coerceIn(0, state.lines.size - 1)
    }

    private fun autoScrollToCurrentLine(currentIndex: Int, totalLines: Int) {
        if (totalLines == 0) return
        scrollView.post {
            val layout = tvLyrics.layout
            val targetY = if (layout != null && currentIndex in lineCharOffsets.indices) {
                val charPos = lineCharOffsets[currentIndex].coerceIn(0, tvLyrics.length())
                val textLine = layout.getLineForOffset(charPos)
                tvLyrics.paddingTop + layout.getLineTop(textLine)
            } else {
                (currentIndex.toFloat() / totalLines * tvLyrics.height).toInt()
            }
            val anchorOffset = (scrollView.height * 0.34f).toInt()
            scrollView.smoothScrollTo(0, maxOf(0, targetY - anchorOffset))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupScrollDetection() {
        scrollView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    userTouching = true
                    handler.removeCallbacks(scrollResetRunnable)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    userTouching = false
                    if (userScrolling) {
                        handler.removeCallbacks(scrollResetRunnable)
                        handler.postDelayed(scrollResetRunnable, 8000)
                    }
                }
            }
            false
        }

        scrollView.setOnScrollChangeListener { _, _, _, _, _ ->
            if (userTouching && !userScrolling) {
                userScrolling = true
                btnJumpToCurrent.visibility = View.VISIBLE
            }
        }

        btnJumpToCurrent.setOnClickListener {
            userScrolling = false
            btnJumpToCurrent.visibility = View.GONE
            handler.removeCallbacks(scrollResetRunnable)
            val state = mediaTracker.state.value
            if (state.currentIndex >= 0) {
                lastScrolledIndex = state.currentIndex
                autoScrollToCurrentLine(state.currentIndex, state.lines.size)
            }
        }
    }

    private fun updatePermissionUi() {
        val enabled = isNotificationListenerEnabled()
        layoutPermissionBanner.visibility = if (enabled) View.GONE else View.VISIBLE
        if (enabled) {
            tvSettingsPermStatus.text = getString(R.string.perm_active)
            tvSettingsPermStatus.setTextColor(Color.parseColor("#1DB954"))
        } else {
            tvSettingsPermStatus.text = getString(R.string.perm_inactive)
            tvSettingsPermStatus.setTextColor(Color.parseColor("#FF7070"))
        }
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val component = ComponentName(this, MediaListenerService::class.java)
        return flat?.contains(component.flattenToString()) == true
    }

    private fun selectFont(family: String) {
        lyricsFontFamily = family
        saveFontSettings()
        applyFontSettings()
        updateFontButtonHighlights()
    }

    private fun saveFontSettings() {
        prefs.edit()
            .putInt("lyrics_font_size", lyricsFontSizeSp)
            .putString("lyrics_font_family", lyricsFontFamily)
            .apply()
    }

    private fun applyFontSettings() {
        tvLyrics.textSize = (lyricsFontSizeSp + 4).toFloat()
        tvLyrics.typeface = Typeface.create(lyricsFontFamily, Typeface.BOLD)
        tvTranslation.typeface = Typeface.create(lyricsFontFamily, Typeface.NORMAL)
        tvFontSize.text = "${lyricsFontSizeSp}sp"
    }

    private fun updateFontButtonHighlights() {
        val selectedTint = Color.parseColor("#545464")
        val normalTint = Color.parseColor("#2C2C35")
        fontButtons.forEach { (family, button) ->
            button.backgroundTintList = ColorStateList.valueOf(
                if (family == lyricsFontFamily) selectedTint else normalTint
            )
        }
    }

    private fun updateAaDelayDisplay() {
        tvAaDelay.text = formatOffset(aaOffsetMs)
    }

    private fun onTapSyncPressed() {
        val state = mediaTracker.state.value
        if (state.status != LyricsStatus.FOUND || !state.isPlaying) {
            showSyncStatus(getString(R.string.tap_sync_play_first))
            return
        }

        if (!tapSyncActive) {
            tapSyncActive = true
            tapSyncOffsets.clear()
            val nextIdx = (state.currentIndex + 1).coerceAtMost(state.lines.size - 1)
            tapSyncTargetLineIndex = nextIdx
            setTapSyncActiveStyle(true)
            btnTapSync.text = getString(R.string.tap_sync_prompt, 1)
            val lineText = state.lines.getOrNull(nextIdx)?.text?.take(60) ?: "…"
            showSyncStatus(getString(R.string.tap_sync_listen, lineText))
        } else {
            val targetLine = state.lines.getOrNull(tapSyncTargetLineIndex)
            if (targetLine != null && targetLine.timeMs > 0) {
                val rawPos = mediaTracker.getCurrentPositionMs() - state.offsetMs
                tapSyncOffsets.add(rawPos - targetLine.timeMs)
            }

            if (tapSyncOffsets.size >= 3) {
                val avgOffset = tapSyncOffsets.average().toLong()
                mediaTracker.setOffset(avgOffset)
                showSyncStatus(getString(R.string.tap_sync_done, formatOffset(avgOffset)))
                tapSyncActive = false
                setTapSyncActiveStyle(false)
                btnTapSync.text = getString(R.string.tap_sync_button)
            } else {
                tapSyncTargetLineIndex = (tapSyncTargetLineIndex + 1).coerceAtMost(state.lines.size - 1)
                btnTapSync.text = getString(R.string.tap_sync_prompt, tapSyncOffsets.size + 1)
                val lineText = state.lines.getOrNull(tapSyncTargetLineIndex)?.text?.take(60) ?: "…"
                showSyncStatus(getString(R.string.tap_sync_listen, lineText))
            }
        }
    }

    private fun setTapSyncActiveStyle(active: Boolean) {
        if (active) {
            btnTapSync.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#1DB954"))
            btnTapSync.setTextColor(Color.BLACK)
        } else {
            btnTapSync.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#2C2C35"))
            btnTapSync.setTextColor(Color.WHITE)
        }
    }

    private fun showSyncStatus(text: String) {
        tvSyncStatus.text = text
        tvSyncStatus.visibility = View.VISIBLE
        handler.removeCallbacks(hideSyncStatusRunnable)
        handler.postDelayed(hideSyncStatusRunnable, 8000)
    }

    private fun formatOffset(ms: Long): String {
        val sign = if (ms > 0) "+" else ""
        return "${sign}${ms}ms"
    }

    private fun startPlainScroll(state: LyricsState) {
        val durationMs = state.track?.durationMs ?: 0L
        if (durationMs <= 0L || state.lines.isEmpty()) {
            scrollView.scrollTo(0, 0)
            return
        }

        val trackTitle = state.track?.title
        val isNewTrack = trackTitle != lastPlainTrackTitle
        lastPlainTrackTitle = trackTitle

        tvLyrics.post {
            val maxScroll = tvLyrics.height - scrollView.height
            if (maxScroll <= 0) return@post

            val posMs = mediaTracker.getCurrentPositionMs().coerceAtLeast(0L)
            val remainingMs = (durationMs - posMs).coerceAtLeast(0L)
            val startFraction = posMs.toFloat() / durationMs
            val startScrollY = (startFraction * maxScroll).toInt().coerceIn(0, maxScroll)

            if (isNewTrack || !userScrolling) {
                scrollView.scrollTo(0, startScrollY)
            }

            plainScrollAnimator?.cancel()
            plainScrollAnimator = ValueAnimator.ofInt(startScrollY, maxScroll).apply {
                duration = remainingMs
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    if (!userScrolling) {
                        scrollView.scrollTo(0, anim.animatedValue as Int)
                    }
                }
                start()
                if (!state.isPlaying) pause()
            }
        }
    }

    private fun stopPlainScroll() {
        plainScrollAnimator?.cancel()
        plainScrollAnimator = null
        lastPlainTrackTitle = null
    }

    companion object {
        private val COLOR_PAST_LINE = Color.argb(150, 236, 236, 240)
        private val COLOR_UPCOMING_LINE = Color.argb(188, 236, 236, 240)
        private val COLOR_KARAOKE_UNSUNG = Color.argb(150, 255, 255, 255)
    }
}
