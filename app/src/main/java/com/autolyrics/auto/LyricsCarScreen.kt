package com.autolyrics.auto

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.Surface
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.autolyrics.R
import com.autolyrics.lyrics.LanguageConfig
import com.autolyrics.media.MediaTracker
import com.autolyrics.model.LyricsStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Single full-screen Android Auto screen rendering Spotify-style lyrics on a 2D Canvas
 * inside a NavigationTemplate surface, with live settings sync from the phone app.
 */
class LyricsCarScreen(carContext: CarContext) : Screen(carContext), DefaultLifecycleObserver, SurfaceCallback {

    private val mediaTracker: MediaTracker = MediaTracker.getInstance(carContext)
    private val prefs: SharedPreferences =
        carContext.getSharedPreferences("auto_lyrics_prefs", Context.MODE_PRIVATE)
    private val renderer = SpotifyLyricsRenderer()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    private val surfaceLock = Any()
    private var surface: Surface? = null
    private var surfaceWidth: Int = 0
    private var surfaceHeight: Int = 0
    private var visibleArea: Rect? = null

    @Volatile
    private var renderConfig: SpotifyLyricsRenderer.RenderConfig = readConfig()
    private var frameScheduled: Boolean = false
    private var stateCollectJob: Job? = null
    private var sessionPollJob: Job? = null
    private var playbackTickJob: Job? = null

    // Keep strong reference: SharedPreferences stores listeners weakly
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key in WATCHED_PREF_KEYS) {
            renderConfig = readConfig()
            if (key == "translation_enabled") {
                mainHandler.post { invalidate() }
            }
            requestRender()
        }
    }

    private val renderRunnable = Runnable {
        frameScheduled = false
        drawFrame()
    }

    init {
        lifecycle.addObserver(this)
    }

    override fun onCreate(owner: LifecycleOwner) {
        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        renderConfig = readConfig()

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(this)
        } catch (_: Exception) { }

        mediaTracker.refreshActiveSession()

        stateCollectJob = scope.launch {
            mediaTracker.state.collectLatest {
                requestRender()
            }
        }

        playbackTickJob = scope.launch {
            while (isActive) {
                val st = mediaTracker.state.value
                if (st.isPlaying && (st.status == LyricsStatus.FOUND || st.status == LyricsStatus.PLAIN_ONLY)) {
                    requestRender()
                    delay(100)
                } else {
                    delay(400)
                }
            }
        }

        sessionPollJob = scope.launch {
            while (isActive) {
                val st = mediaTracker.state.value
                if (st.status == LyricsStatus.NO_MEDIA || !st.isPlaying) {
                    mediaTracker.refreshActiveSession()
                }
                delay(2500)
            }
        }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        mainHandler.removeCallbacks(renderRunnable)
        frameScheduled = false
        stateCollectJob?.cancel()
        sessionPollJob?.cancel()
        playbackTickJob?.cancel()
        scope.cancel()

        try {
            carContext.getCarService(AppManager::class.java).setSurfaceCallback(null)
        } catch (_: Exception) { }

        synchronized(surfaceLock) {
            surface = null
            surfaceWidth = 0
            surfaceHeight = 0
        }
        renderer.release()
    }

    override fun onGetTemplate(): Template {
        // NavigationTemplate API strictly requires >= 1 Action in ActionStrip.
        // Use that single slot for a clean, genuinely useful quick Translation ON/OFF toggle.
        val transOn = prefs.getBoolean("translation_enabled", true)
        val iconRes = if (transOn) R.drawable.ic_translate else R.drawable.ic_translate_off

        val translateIcon = CarIcon.Builder(
            IconCompat.createWithResource(carContext, iconRes)
        ).build()

        val translateAction = Action.Builder()
            .setIcon(translateIcon)
            .setOnClickListener {
                mediaTracker.toggleTranslation()
                renderConfig = readConfig()
                invalidate()
                requestRender()
            }
            .build()

        val actionStrip = ActionStrip.Builder()
            .addAction(translateAction)
            .build()

        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }

    // --- SurfaceCallback ---

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        synchronized(surfaceLock) {
            surface = surfaceContainer.surface
            surfaceWidth = surfaceContainer.width
            surfaceHeight = surfaceContainer.height
        }
        mediaTracker.refreshActiveSession()
        requestRender()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        synchronized(surfaceLock) {
            this.visibleArea = Rect(visibleArea)
        }
        requestRender()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        synchronized(surfaceLock) {
            if (visibleArea == null || visibleArea!!.isEmpty) {
                visibleArea = Rect(stableArea)
            }
        }
        requestRender()
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        synchronized(surfaceLock) {
            if (surface == surfaceContainer.surface) {
                surface = null
                surfaceWidth = 0
                surfaceHeight = 0
            }
        }
    }

    override fun onClick(x: Float, y: Float) {
        val action = renderer.hitTest(x, y) ?: return
        renderer.notifyActionPressed(action)
        when (action) {
            SpotifyLyricsRenderer.PlayerAction.PREVIOUS -> mediaTracker.skipToPrevious()
            SpotifyLyricsRenderer.PlayerAction.PLAY_PAUSE -> mediaTracker.togglePlayPause()
            SpotifyLyricsRenderer.PlayerAction.NEXT -> mediaTracker.skipToNext()
        }
        requestRender()
    }

    // --- Rendering ---

    private fun readConfig(): SpotifyLyricsRenderer.RenderConfig {
        val targetLang = LanguageConfig.getTargetLanguage(prefs)
        val locCtx = LanguageConfig.localizedContext(carContext, targetLang)
        val strings = SpotifyLyricsRenderer.UiStrings(
            noMediaTitle = locCtx.getString(R.string.status_no_media_title),
            noMediaSubtitle = locCtx.getString(R.string.status_no_media_subtitle),
            loading = locCtx.getString(R.string.status_loading),
            notFoundTitle = locCtx.getString(R.string.status_not_found_title),
            notFoundSubtitle = locCtx.getString(R.string.status_not_found_subtitle),
            errorTitle = locCtx.getString(R.string.status_error_title),
            errorSubtitle = locCtx.getString(R.string.status_error_subtitle),
            noTrack = locCtx.getString(R.string.no_track),
            openSpotify = locCtx.getString(R.string.open_spotify)
        )
        return SpotifyLyricsRenderer.RenderConfig(
            fontSizeSp = prefs.getInt("lyrics_font_size", 16),
            fontFamily = prefs.getString("lyrics_font_family", "sans-serif") ?: "sans-serif",
            karaokeEnabled = prefs.getBoolean("aa_karaoke_enabled", true),
            translationEnabled = prefs.getBoolean("translation_enabled", true),
            aaOffsetMs = prefs.getLong("aa_offset_ms", 0L),
            targetLanguage = targetLang,
            strings = strings
        )
    }

    private fun requestRender(delayMs: Long = 0L) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { requestRender(delayMs) }
            return
        }
        if (delayMs == 0L) {
            mainHandler.removeCallbacks(renderRunnable)
            frameScheduled = true
            mainHandler.post(renderRunnable)
        } else if (!frameScheduled) {
            frameScheduled = true
            mainHandler.postDelayed(renderRunnable, delayMs)
        }
    }

    private fun drawFrame() {
        var needsNextFrame = false
        synchronized(surfaceLock) {
            val s = surface ?: return
            if (!s.isValid || surfaceWidth <= 0 || surfaceHeight <= 0) return

            val canvas = try {
                s.lockCanvas(null)
            } catch (_: Exception) {
                return
            }

            try {
                val state = mediaTracker.state.value
                val posMs = mediaTracker.getCurrentPositionMs()
                needsNextFrame = renderer.draw(
                    canvas = canvas,
                    width = surfaceWidth,
                    height = surfaceHeight,
                    visibleArea = visibleArea,
                    state = state,
                    mediaPositionMs = posMs,
                    config = renderConfig
                )
            } finally {
                try {
                    s.unlockCanvasAndPost(canvas)
                } catch (_: Exception) { }
            }
        }

        if (needsNextFrame) {
            requestRender(32L)
        }
    }

    companion object {
        private val WATCHED_PREF_KEYS = setOf(
            "lyrics_font_size",
            "lyrics_font_family",
            "aa_karaoke_enabled",
            "translation_enabled",
            "aa_offset_ms",
            "lyrics_offset_ms",
            LanguageConfig.KEY_TARGET_LANGUAGE,
            LanguageConfig.KEY_EXCLUDED_LANGUAGES
        )
    }
}
