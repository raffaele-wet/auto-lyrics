package com.autolyrics

import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.autolyrics.lyrics.LanguageConfig
import com.autolyrics.media.MediaTracker
import com.autolyrics.model.LyricLine
import com.autolyrics.model.LyricsState
import com.autolyrics.model.LyricsStatus
import com.autolyrics.util.BitmapBlur
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class PerformanceActivity : AppCompatActivity() {

    private lateinit var mediaTracker: MediaTracker
    private lateinit var prefs: SharedPreferences
    private lateinit var albumBg: ImageView
    private lateinit var albumArt: ImageView
    private lateinit var trackTitle: TextView
    private lateinit var trackArtist: TextView
    private lateinit var prevLine: TextView
    private lateinit var currentLine: TextView
    private lateinit var nextLine: TextView
    private lateinit var next2Line: TextView
    private lateinit var translationStrip: LinearLayout
    private lateinit var tvTranslationBadge: TextView
    private lateinit var tvTranslation: TextView
    private lateinit var btnPlayPause: ImageButton
    private lateinit var exitHint: TextView

    private var lastArtRef: Bitmap? = null
    private var blurJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_performance)

        enterImmersiveMode()

        mediaTracker = MediaTracker.getInstance(this)
        prefs = getSharedPreferences("auto_lyrics_prefs", MODE_PRIVATE)

        albumBg = findViewById(R.id.perf_album_bg)
        albumBg.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.16f) })
        albumArt = findViewById(R.id.perf_album_art)
        albumArt.clipToOutline = true
        trackTitle = findViewById(R.id.perf_track_title)
        trackArtist = findViewById(R.id.perf_track_artist)
        prevLine = findViewById(R.id.perf_prev_line)
        currentLine = findViewById(R.id.perf_current_line)
        nextLine = findViewById(R.id.perf_next_line)
        next2Line = findViewById(R.id.perf_next2_line)
        translationStrip = findViewById(R.id.perf_translation_strip)
        tvTranslationBadge = findViewById(R.id.perf_translation_badge)
        tvTranslation = findViewById(R.id.perf_translation)
        btnPlayPause = findViewById(R.id.perf_btn_play_pause)
        exitHint = findViewById(R.id.perf_exit_hint)

        applyFontFromPrefs()

        findViewById<LinearLayout>(R.id.perf_lyrics_area).setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.perf_btn_prev).setOnClickListener { mediaTracker.skipToPrevious() }
        btnPlayPause.setOnClickListener { mediaTracker.togglePlayPause() }
        findViewById<ImageButton>(R.id.perf_btn_next).setOnClickListener { mediaTracker.skipToNext() }

        exitHint.animate().alpha(0f).setStartDelay(2500).setDuration(800).start()

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                mediaTracker.state.collect { state -> render(state) }
            }
        }
    }

    override fun onDestroy() {
        blurJob?.cancel()
        super.onDestroy()
    }

    private fun applyFontFromPrefs() {
        val family = prefs.getString("lyrics_font_family", "sans-serif") ?: "sans-serif"
        val sizeSp = prefs.getInt("lyrics_font_size", 16)
        val scale = sizeSp / 16f
        val boldTf = Typeface.create(family, Typeface.BOLD)
        val normalTf = Typeface.create(family, Typeface.NORMAL)

        currentLine.typeface = boldTf
        prevLine.typeface = boldTf
        nextLine.typeface = boldTf
        next2Line.typeface = boldTf
        tvTranslation.typeface = normalTf

        currentLine.textSize = (32f * scale).coerceIn(24f, 48f)
        prevLine.textSize = (22f * scale).coerceIn(16f, 34f)
        nextLine.textSize = (24f * scale).coerceIn(18f, 36f)
        next2Line.textSize = (20f * scale).coerceIn(15f, 30f)
    }

    private fun enterImmersiveMode() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(window, window.decorView).let { ctrl ->
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
            ctrl.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun render(state: LyricsState) {
        trackTitle.text = state.track?.title?.ifBlank { getString(R.string.app_name) } ?: getString(R.string.no_track)
        trackArtist.text = state.track?.artist?.ifBlank { "" } ?: getString(R.string.open_spotify)
        btnPlayPause.setImageResource(
            if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        )

        updateArt(state.albumArt)

        val karaokeEnabled = prefs.getBoolean("aa_karaoke_enabled", true)
        val translationEnabled = prefs.getBoolean("translation_enabled", true)

        when (state.status) {
            LyricsStatus.NO_MEDIA -> showMessage(getString(R.string.status_no_media_title))
            LyricsStatus.LOADING -> showMessage(getString(R.string.status_loading))
            LyricsStatus.NOT_FOUND -> showMessage(getString(R.string.status_not_found_title))
            LyricsStatus.ERROR -> showMessage(getString(R.string.status_error_title))
            LyricsStatus.PLAIN_ONLY -> {
                val lines = state.lines
                if (lines.isEmpty()) {
                    showMessage("♪")
                    return
                }
                val durationMs = state.track?.durationMs ?: 0L
                val posMs = mediaTracker.getCurrentPositionMs().coerceAtLeast(0L)
                val idx = if (durationMs > 0L) {
                    ((posMs.toFloat() / durationMs) * lines.size).toInt().coerceIn(0, lines.size - 1)
                } else 0
                prevLine.text = lines.getOrNull(idx - 1)?.text ?: ""
                currentLine.text = lines[idx].text.ifBlank { "♪" }
                nextLine.text = lines.getOrNull(idx + 1)?.text ?: ""
                next2Line.text = lines.getOrNull(idx + 2)?.text ?: ""
                updateTranslation(state, idx, translationEnabled)
            }
            LyricsStatus.FOUND -> {
                val lines = state.lines
                val idx = state.currentIndex
                if (idx < 0 || idx >= lines.size) {
                    prevLine.text = ""
                    currentLine.text = lines.firstOrNull()?.text ?: "♪"
                    nextLine.text = lines.getOrNull(1)?.text ?: ""
                    next2Line.text = lines.getOrNull(2)?.text ?: ""
                    translationStrip.visibility = View.GONE
                    return
                }
                prevLine.text = lines.getOrNull(idx - 1)?.text ?: ""
                nextLine.text = lines.getOrNull(idx + 1)?.text ?: ""
                next2Line.text = lines.getOrNull(idx + 2)?.text ?: ""

                val line = lines[idx]
                if (karaokeEnabled && line.words.isNotEmpty() && state.currentWordIndex >= 0) {
                    currentLine.text = buildKaraokeText(line, state.currentWordIndex)
                } else {
                    currentLine.text = line.text.ifBlank { "♪" }
                }
                updateTranslation(state, idx, translationEnabled)
            }
        }
    }

    private fun showMessage(msg: String) {
        prevLine.text = ""
        currentLine.text = msg
        nextLine.text = ""
        next2Line.text = ""
        translationStrip.visibility = View.GONE
    }

    private fun updateTranslation(state: LyricsState, idx: Int, enabled: Boolean) {
        val text = if (enabled && state.translatedLines != null && idx in state.translatedLines.indices) {
            state.translatedLines[idx].trim()
        } else ""
        if (text.isNotBlank() && text != "♪") {
            val badgeCode = (state.targetLanguage ?: LanguageConfig.getTargetLanguage(prefs))
                .uppercase(Locale.ROOT)
            tvTranslationBadge.text = badgeCode
            tvTranslation.text = text
            translationStrip.visibility = View.VISIBLE
        } else {
            translationStrip.visibility = View.GONE
        }
    }

    private fun buildKaraokeText(line: LyricLine, activeWordIdx: Int): CharSequence {
        val ssb = SpannableStringBuilder()
        val unsung = Color.argb(150, 255, 255, 255)
        line.words.forEachIndexed { wi, word ->
            val start = ssb.length
            ssb.append(word.text)
            val end = ssb.length
            ssb.setSpan(
                ForegroundColorSpan(if (wi <= activeWordIdx) Color.WHITE else unsung),
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            if (wi < line.words.size - 1) ssb.append(" ")
        }
        return ssb
    }

    private fun updateArt(art: Bitmap?) {
        if (art === lastArtRef) return
        lastArtRef = art

        if (art != null && !art.isRecycled) {
            albumArt.setImageBitmap(art)
            albumArt.setPadding(0, 0, 0, 0)
            blurJob?.cancel()
            blurJob = lifecycleScope.launch {
                val blurred = withContext(Dispatchers.Default) {
                    try {
                        BitmapBlur.blur(art, targetSize = 240, radius = 5)
                    } catch (_: Exception) {
                        null
                    }
                }
                if (blurred != null && lastArtRef === art) {
                    albumBg.setImageBitmap(blurred)
                }
            }
        } else {
            blurJob?.cancel()
            albumBg.setImageDrawable(null)
            albumArt.setImageResource(R.drawable.ic_lyrics)
            val pad = (12 * resources.displayMetrics.density).toInt()
            albumArt.setPadding(pad, pad, pad, pad)
        }
    }
}
