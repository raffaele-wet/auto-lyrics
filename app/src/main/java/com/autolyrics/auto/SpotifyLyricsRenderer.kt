package com.autolyrics.auto

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import com.autolyrics.model.LyricLine
import com.autolyrics.model.LyricsState
import com.autolyrics.model.LyricsStatus
import com.autolyrics.util.BitmapBlur
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

class SpotifyLyricsRenderer {

    enum class PlayerAction {
        PREVIOUS,
        PLAY_PAUSE,
        NEXT
    }

    data class UiStrings(
        val noMediaTitle: String = "Play a song",
        val noMediaSubtitle: String = "Synced lyrics will appear here",
        val loading: String = "Loading lyrics…",
        val notFoundTitle: String = "Lyrics unavailable",
        val notFoundSubtitle: String = "No lyrics found for this track",
        val errorTitle: String = "Connection error",
        val errorSubtitle: String = "Unable to load lyrics",
        val noTrack: String = "No track playing",
        val openSpotify: String = "Open Spotify"
    )

    data class RenderConfig(
        val fontSizeSp: Int = 16,
        val fontFamily: String = "sans-serif",
        val karaokeEnabled: Boolean = true,
        val translationEnabled: Boolean = true,
        val aaOffsetMs: Long = 0L,
        val targetLanguage: String = "en",
        val strings: UiStrings = UiStrings()
    )

    // Hitboxes updated on every draw
    private val prevHitRect = RectF()
    private val playPauseHitRect = RectF()
    private val nextHitRect = RectF()

    // Brief visual feedback for touch presses
    private var pressedAction: PlayerAction? = null
    private var pressedUntilMs: Long = 0L

    // Cached blurred background bitmap (recomputed only when album art changes)
    private var cachedSourceArt: Bitmap? = null
    private var cachedBlurredArt: Bitmap? = null

    // Smooth vertical scroll state
    private var lastTrackKey: String? = null
    private var currentScrollY: Float = 0f
    private var scrollInitialized: Boolean = false
    private var lastFrameTimeMs: Long = 0L

    // Reusable paints — preserve vibrant album art colors instead of washing to grey
    private val bgBitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        val cm = ColorMatrix().apply { setSaturation(1.16f) }
        colorFilter = ColorMatrixColorFilter(cm)
    }
    private val bgScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fadeMaskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    }

    private val activeLyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(8f, 0f, 2f, Color.argb(125, 0, 0, 0))
    }
    private val inactiveLyricPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(5f, 0f, 1.5f, Color.argb(95, 0, 0, 0))
    }
    private val statusTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(6f, 0f, 2f, Color.argb(115, 0, 0, 0))
    }
    private val statusSubPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        setShadowLayer(4f, 0f, 1f, Color.argb(95, 0, 0, 0))
    }

    private val translationBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(118, 10, 10, 14)
    }
    private val translationBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(50, 255, 255, 255)
    }
    private val translationBadgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(60, 255, 255, 255)
    }
    private val translationBadgeTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(235, 255, 255, 255)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    private val translationTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(242, 245, 245, 250)
    }

    private val artPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val artPlaceholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(38, 38, 42)
    }
    private val artNotePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(130, 130, 140)
        textAlign = Paint.Align.CENTER
    }
    private val trackTitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setShadowLayer(4f, 0f, 1.5f, Color.argb(120, 0, 0, 0))
    }
    private val trackArtistPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(186, 186, 192)
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setShadowLayer(3f, 0f, 1f, Color.argb(100, 0, 0, 0))
    }

    private val controlGrayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(192, 192, 192)
        style = Paint.Style.FILL
    }
    private val controlWhiteCirclePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val controlBlackIconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val pressFeedbackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(65, 255, 255, 255)
        style = Paint.Style.FILL
    }

    private val artClipPath = Path()
    private val iconPath = Path()

    fun notifyActionPressed(action: PlayerAction) {
        pressedAction = action
        pressedUntilMs = SystemClock.uptimeMillis() + 180L
    }

    fun hitTest(x: Float, y: Float): PlayerAction? {
        return when {
            playPauseHitRect.contains(x, y) -> PlayerAction.PLAY_PAUSE
            prevHitRect.contains(x, y) -> PlayerAction.PREVIOUS
            nextHitRect.contains(x, y) -> PlayerAction.NEXT
            else -> null
        }
    }

    fun release() {
        cachedBlurredArt?.let { if (!it.isRecycled) it.recycle() }
        cachedBlurredArt = null
        cachedSourceArt = null
    }

    /**
     * Draws one complete frame onto [canvas].
     * @return true if an animation (scroll easing or button feedback) is still active and needs another frame soon.
     */
    fun draw(
        canvas: Canvas,
        width: Int,
        height: Int,
        visibleArea: Rect?,
        state: LyricsState,
        mediaPositionMs: Long,
        config: RenderConfig
    ): Boolean {
        if (width <= 0 || height <= 0) return false

        val nowMs = SystemClock.uptimeMillis()
        val dtSec = if (lastFrameTimeMs > 0L) {
            ((nowMs - lastFrameTimeMs).coerceIn(1L, 120L)) / 1000f
        } else {
            0.033f
        }
        lastFrameTimeMs = nowMs

        // Reset scroll when track changes
        val trackKey = state.track?.let { "${it.title}|${it.artist}" }
        if (trackKey != lastTrackKey) {
            lastTrackKey = trackKey
            scrollInitialized = false
            currentScrollY = 0f
        }

        // 1. Full-bleed lightly blurred & vibrant album art background + light scrim
        drawBackground(canvas, width, height, state.albumArt)

        // Safe content bounds (respecting Android Auto visibleArea / system bars)
        val safeLeft: Float
        val safeTop: Float
        val safeRight: Float
        val safeBottom: Float
        if (visibleArea != null && !visibleArea.isEmpty) {
            safeLeft = visibleArea.left.toFloat()
            safeTop = visibleArea.top.toFloat()
            safeRight = visibleArea.right.toFloat()
            safeBottom = visibleArea.bottom.toFloat()
        } else {
            safeLeft = 0f
            safeTop = 0f
            safeRight = width.toFloat()
            safeBottom = height.toFloat()
        }

        val safeW = (safeRight - safeLeft).coerceAtLeast(100f)
        val safeH = (safeBottom - safeTop).coerceAtLeast(100f)
        val horizPad = (safeW * 0.055f).coerceIn(22f, 72f)
        val vertPad = (safeH * 0.035f).coerceIn(12f, 34f)

        val contentLeft = safeLeft + horizPad
        val contentRight = safeRight - horizPad
        val contentTop = safeTop + vertPad
        val contentBottom = safeBottom - vertPad

        // Compute effective active line & word index using AA offset
        val effectivePosMs = mediaPositionMs + config.aaOffsetMs
        val (activeLineIdx, activeWordIdx) = resolveActiveIndices(state, effectivePosMs, config.karaokeEnabled)

        // Determine whether Band 2 (translation strip) should be shown
        val currentTranslation = if (
            config.translationEnabled &&
            state.translatedLines != null &&
            activeLineIdx in state.translatedLines.indices
        ) {
            state.translatedLines[activeLineIdx].trim().takeIf { it.isNotBlank() && it != "♪" }
        } else {
            null
        }

        // 2. Band 3 (Bottom Player Strip)
        val playerStripH = (safeH * 0.175f).coerceIn(66f, 124f)
        val playerTop = contentBottom - playerStripH
        val isCompactStrip = (contentRight - contentLeft) < (playerStripH * 4.6f) || safeW < (safeH * 0.85f)
        drawBottomPlayerStrip(
            canvas = canvas,
            left = contentLeft,
            top = playerTop,
            right = contentRight,
            bottom = contentBottom,
            compactMode = isCompactStrip,
            state = state,
            strings = config.strings,
            nowMs = nowMs
        )

        // 3. Band 2 (Optional Translation Strip right above Band 3)
        val bandGap = (safeH * 0.022f).coerceIn(8f, 18f)
        val lyricsBottom: Float
        if (currentTranslation != null) {
            val transHeight = (safeH * 0.125f).coerceIn(46f, 84f)
            val transBottom = playerTop - bandGap
            val transTop = transBottom - transHeight
            val badgeCode = (state.targetLanguage ?: config.targetLanguage).uppercase(Locale.ROOT)
            drawTranslationStrip(
                canvas = canvas,
                left = contentLeft,
                top = transTop,
                right = contentRight,
                bottom = transBottom,
                badgeCode = badgeCode,
                translation = currentTranslation,
                config = config
            )
            lyricsBottom = transTop - bandGap
        } else {
            lyricsBottom = playerTop - bandGap
        }

        // 4. Band 1 (Main Spotify Lyrics Area)
        val lyricsTop = contentTop
        val lyricsRect = RectF(
            contentLeft,
            lyricsTop,
            contentRight - (safeW * 0.03f).coerceIn(0f, 44f),
            max(lyricsTop + 40f, lyricsBottom)
        )

        val scrollAnimating = drawLyricsBand(
            canvas = canvas,
            bounds = lyricsRect,
            state = state,
            activeLineIdx = activeLineIdx,
            activeWordIdx = activeWordIdx,
            config = config,
            dtSec = dtSec
        )

        val pressAnimating = pressedAction != null && nowMs < pressedUntilMs
        if (!pressAnimating) {
            pressedAction = null
        }

        return scrollAnimating || pressAnimating
    }

    private fun resolveActiveIndices(
        state: LyricsState,
        effectivePosMs: Long,
        karaokeEnabled: Boolean
    ): Pair<Int, Int> {
        val lines = state.lines
        if (lines.isEmpty()) return -1 to -1

        return when (state.status) {
            LyricsStatus.FOUND -> {
                var lineIdx = -1
                for (i in lines.indices) {
                    if (lines[i].timeMs <= effectivePosMs) {
                        lineIdx = i
                    } else {
                        break
                    }
                }
                var wordIdx = -1
                if (karaokeEnabled && lineIdx >= 0) {
                    val words = lines[lineIdx].words
                    if (words.isNotEmpty()) {
                        for (i in words.indices) {
                            if (words[i].timeMs <= effectivePosMs) {
                                wordIdx = i
                            } else {
                                break
                            }
                        }
                    }
                }
                lineIdx to wordIdx
            }
            LyricsStatus.PLAIN_ONLY -> {
                val durationMs = state.track?.durationMs ?: 0L
                val idx = if (durationMs > 0L) {
                    ((effectivePosMs.coerceAtLeast(0L).toFloat() / durationMs.toFloat()) * lines.size)
                        .toInt()
                        .coerceIn(0, lines.size - 1)
                } else {
                    0
                }
                idx to -1
            }
            else -> -1 to -1
        }
    }

    private fun drawBackground(canvas: Canvas, width: Int, height: Int, albumArt: Bitmap?) {
        val blurred = getOrCreateBlurredArt(albumArt)
        if (blurred != null && !blurred.isRecycled) {
            val bw = blurred.width.toFloat()
            val bh = blurred.height.toFloat()
            val scale = max(width / bw, height / bh)
            val drawW = bw * scale
            val drawH = bh * scale
            val dx = (width - drawW) / 2f
            val dy = (height - drawH) / 2f
            val dst = RectF(dx, dy, dx + drawW, dy + drawH)
            canvas.drawBitmap(blurred, null, dst, bgBitmapPaint)

            // Lighter gradient scrim so album colors & artwork remain rich and recognizable
            bgScrimPaint.shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(
                    Color.argb(88, 10, 10, 14),
                    Color.argb(108, 10, 10, 14),
                    Color.argb(190, 8, 8, 12)
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgScrimPaint)
        } else {
            fallbackBgPaint.shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf(
                    Color.rgb(52, 55, 55),
                    Color.rgb(34, 36, 37),
                    Color.rgb(16, 17, 18)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fallbackBgPaint)
        }
    }

    private fun getOrCreateBlurredArt(art: Bitmap?): Bitmap? {
        if (art == null || art.isRecycled) {
            if (cachedSourceArt != null) {
                cachedBlurredArt?.let { if (!it.isRecycled) it.recycle() }
                cachedBlurredArt = null
                cachedSourceArt = null
            }
            return null
        }
        if (art === cachedSourceArt && cachedBlurredArt != null && !cachedBlurredArt!!.isRecycled) {
            return cachedBlurredArt
        }
        cachedBlurredArt?.let { if (!it.isRecycled) it.recycle() }
        cachedSourceArt = art
        cachedBlurredArt = try {
            // Higher resolution + gentler radius keeps artwork recognizable instead of muddy grey
            BitmapBlur.blur(art, targetSize = 240, radius = 5)
        } catch (_: Exception) {
            null
        }
        return cachedBlurredArt
    }

    private fun drawLyricsBand(
        canvas: Canvas,
        bounds: RectF,
        state: LyricsState,
        activeLineIdx: Int,
        activeWordIdx: Int,
        config: RenderConfig,
        dtSec: Float
    ): Boolean {
        val bandW = bounds.width().toInt().coerceAtLeast(60)
        val bandH = bounds.height()

        val userScale = (config.fontSizeSp.coerceIn(12, 28) / 16f)
        val baseActiveSize = (bandH * 0.115f * userScale).coerceIn(24f, 68f)
        val baseInactiveSize = (baseActiveSize * 0.80f).coerceIn(20f, 54f)

        val boldTypeface = resolveTypeface(config.fontFamily, Typeface.BOLD)
        activeLyricPaint.apply {
            typeface = boldTypeface
            textSize = baseActiveSize
            color = Color.WHITE
        }
        inactiveLyricPaint.apply {
            typeface = boldTypeface
            textSize = baseInactiveSize
            color = Color.argb(175, 232, 232, 236)
        }

        if (state.status != LyricsStatus.FOUND && state.status != LyricsStatus.PLAIN_ONLY) {
            drawStatusMessage(canvas, bounds, state, config.strings, boldTypeface, baseActiveSize)
            return false
        }
        val lines = state.lines
        if (lines.isEmpty()) {
            drawStatusMessage(canvas, bounds, state, config.strings, boldTypeface, baseActiveSize)
            return false
        }

        val focusIdx = if (activeLineIdx >= 0) activeLineIdx else 0
        val lineGap = (baseActiveSize * 0.56f).coerceIn(14f, 40f)

        val layouts = ArrayList<StaticLayout>(lines.size)
        val lineTops = FloatArray(lines.size)
        var cursorY = 0f

        for (i in lines.indices) {
            val isCurrent = i == activeLineIdx
            val line = lines[i]
            val displayText = line.text.ifBlank { "♪" }

            val layout = if (isCurrent) {
                val textSeq: CharSequence = if (
                    config.karaokeEnabled &&
                    line.words.isNotEmpty() &&
                    activeWordIdx >= 0
                ) {
                    buildKaraokeText(line, activeWordIdx)
                } else {
                    displayText
                }
                buildStaticLayout(textSeq, activeLyricPaint, bandW)
            } else {
                buildStaticLayout(displayText, inactiveLyricPaint, bandW)
            }

            lineTops[i] = cursorY
            layouts.add(layout)
            cursorY += layout.height + lineGap
        }

        val activeTop = lineTops[focusIdx]
        val activeHeight = layouts[focusIdx].height.toFloat()
        val anchorY = bandH * 0.34f
        val targetScrollY = (activeTop + activeHeight * 0.5f) - anchorY

        var isAnimating = false
        if (!scrollInitialized) {
            currentScrollY = targetScrollY
            scrollInitialized = true
        } else {
            val diff = targetScrollY - currentScrollY
            if (abs(diff) > 0.75f) {
                val factor = (1f - kotlin.math.exp(-10.5 * dtSec)).toFloat().coerceIn(0.08f, 0.85f)
                currentScrollY += diff * factor
                isAnimating = true
            } else {
                currentScrollY = targetScrollY
            }
        }

        val layerId = canvas.saveLayer(bounds, null)
        canvas.clipRect(bounds)

        for (i in lines.indices) {
            val drawY = bounds.top + lineTops[i] - currentScrollY
            val layout = layouts[i]
            val drawBottom = drawY + layout.height
            if (drawBottom < bounds.top - 20f || drawY > bounds.bottom + 20f) continue

            if (i != activeLineIdx) {
                val dist = abs(i - focusIdx)
                val alpha = when {
                    i < activeLineIdx -> (150 - dist * 14).coerceIn(85, 150)
                    else -> (188 - dist * 10).coerceIn(110, 188)
                }
                inactiveLyricPaint.color = Color.argb(alpha, 236, 236, 240)
            }

            canvas.save()
            canvas.translate(bounds.left, drawY)
            layout.draw(canvas)
            canvas.restore()
        }

        fadeMaskPaint.shader = LinearGradient(
            0f, bounds.top, 0f, bounds.bottom,
            intArrayOf(
                Color.argb(0, 0, 0, 0),
                Color.argb(255, 0, 0, 0),
                Color.argb(255, 0, 0, 0),
                Color.argb(0, 0, 0, 0)
            ),
            floatArrayOf(0f, 0.13f, 0.78f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(bounds, fadeMaskPaint)
        canvas.restoreToCount(layerId)

        return isAnimating
    }

    private fun buildKaraokeText(line: LyricLine, activeWordIdx: Int): CharSequence {
        val ssb = SpannableStringBuilder()
        val sungColor = Color.WHITE
        val unsungColor = Color.argb(150, 255, 255, 255)

        line.words.forEachIndexed { idx, word ->
            val start = ssb.length
            ssb.append(word.text)
            val end = ssb.length
            val color = if (idx <= activeWordIdx) sungColor else unsungColor
            ssb.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (idx < line.words.size - 1) {
                ssb.append(" ")
            }
        }
        return ssb
    }

    private fun drawStatusMessage(
        canvas: Canvas,
        bounds: RectF,
        state: LyricsState,
        strings: UiStrings,
        boldTypeface: Typeface,
        baseSize: Float
    ) {
        val (title, subtitle) = when (state.status) {
            LyricsStatus.NO_MEDIA -> strings.noMediaTitle to strings.noMediaSubtitle
            LyricsStatus.LOADING -> strings.loading to (state.track?.title ?: "")
            LyricsStatus.NOT_FOUND -> strings.notFoundTitle to strings.notFoundSubtitle
            LyricsStatus.ERROR -> strings.errorTitle to strings.errorSubtitle
            else -> "♪" to ""
        }

        statusTitlePaint.apply {
            typeface = boldTypeface
            textSize = (baseSize * 0.92f).coerceIn(22f, 54f)
            color = Color.WHITE
        }
        statusSubPaint.apply {
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            textSize = (baseSize * 0.52f).coerceIn(15f, 30f)
            color = Color.argb(190, 220, 220, 225)
        }

        val maxW = bounds.width().toInt().coerceAtLeast(60)
        val titleLayout = buildStaticLayout(title, statusTitlePaint, maxW)
        val subLayout = if (subtitle.isNotBlank()) buildStaticLayout(subtitle, statusSubPaint, maxW) else null

        val totalH = titleLayout.height + (subLayout?.let { it.height + 12f } ?: 0f)
        val startY = bounds.centerY() - totalH / 2f

        canvas.save()
        canvas.translate(bounds.left, startY)
        titleLayout.draw(canvas)
        if (subLayout != null) {
            canvas.translate(0f, titleLayout.height + 12f)
            subLayout.draw(canvas)
        }
        canvas.restore()
    }

    private fun drawTranslationStrip(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        badgeCode: String,
        translation: String,
        config: RenderConfig
    ) {
        val stripH = bottom - top
        val radius = (stripH * 0.24f).coerceIn(10f, 18f)
        val pillRect = RectF(left, top, right, bottom)

        canvas.drawRoundRect(pillRect, radius, radius, translationBgPaint)
        translationBorderPaint.strokeWidth = 1.2f
        canvas.drawRoundRect(pillRect, radius, radius, translationBorderPaint)

        val padH = (stripH * 0.28f).coerceIn(12f, 22f)

        val badgeTextSize = (stripH * 0.23f).coerceIn(11f, 17f)
        translationBadgeTextPaint.textSize = badgeTextSize
        val badgeTextW = translationBadgeTextPaint.measureText(badgeCode)
        val badgePadX = badgeTextSize * 0.55f
        val badgeW = badgeTextW + badgePadX * 2f
        val badgeH = badgeTextSize * 1.55f
        val badgeLeft = left + padH
        val badgeTop = top + (stripH - badgeH) / 2f
        val badgeRect = RectF(badgeLeft, badgeTop, badgeLeft + badgeW, badgeTop + badgeH)
        canvas.drawRoundRect(badgeRect, badgeH * 0.35f, badgeH * 0.35f, translationBadgeBgPaint)

        val badgeBaseline = badgeRect.centerY() - (translationBadgeTextPaint.descent() + translationBadgeTextPaint.ascent()) / 2f
        canvas.drawText(badgeCode, badgeLeft + badgePadX, badgeBaseline, translationBadgeTextPaint)

        val userScale = (config.fontSizeSp.coerceIn(12, 28) / 16f)
        val transTextSize = (stripH * 0.35f * (0.85f + 0.15f * userScale)).coerceIn(15f, 30f)
        translationTextPaint.apply {
            textSize = transTextSize
            typeface = resolveTypeface(config.fontFamily, Typeface.NORMAL)
        }

        val textLeft = badgeRect.right + padH * 0.85f
        val textMaxW = (right - padH - textLeft).toInt().coerceAtLeast(40)
        val layout = buildStaticLayout(
            text = translation,
            paint = translationTextPaint,
            width = textMaxW,
            maxLines = 2
        )

        val textTop = top + (stripH - layout.height) / 2f
        canvas.save()
        canvas.translate(textLeft, textTop)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun drawBottomPlayerStrip(
        canvas: Canvas,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        compactMode: Boolean,
        state: LyricsState,
        strings: UiStrings,
        nowMs: Long
    ) {
        val stripW = (right - left).coerceAtLeast(80f)
        val stripH = bottom - top
        val centerY = (top + bottom) / 2f

        val playCircleDiameter = (stripH * 0.72f).coerceIn(46f, 82f)
        val playCircleRadius = playCircleDiameter / 2f
        val skipIconSize = playCircleDiameter * 0.44f
        val controlSpacing = if (compactMode) {
            (playCircleDiameter * 0.56f).coerceAtMost((stripW - playCircleDiameter - skipIconSize * 2f) * 0.35f).coerceAtLeast(14f)
        } else {
            playCircleDiameter * 0.62f
        }

        val playCenterX: Float
        val prevCenterX: Float
        val nextCenterX: Float

        if (compactMode) {
            // Narrow split-screen card (~1/3 width): hide art/title/artist and center controls
            playCenterX = (left + right) / 2f
            prevCenterX = playCenterX - playCircleRadius - controlSpacing - skipIconSize * 0.5f
            nextCenterX = playCenterX + playCircleRadius + controlSpacing + skipIconSize * 0.5f
        } else {
            nextCenterX = right - skipIconSize * 0.65f
            playCenterX = nextCenterX - skipIconSize * 0.5f - controlSpacing - playCircleRadius
            prevCenterX = playCenterX - playCircleRadius - controlSpacing - skipIconSize * 0.5f
        }

        val hitHalfH = max(stripH * 0.55f, 40f)
        val skipHitHalfW = max(skipIconSize * 1.05f, 34f)
        val playHitHalfW = max(playCircleRadius * 1.25f, 38f)

        prevHitRect.set(
            prevCenterX - skipHitHalfW, centerY - hitHalfH,
            prevCenterX + skipHitHalfW, centerY + hitHalfH
        )
        playPauseHitRect.set(
            playCenterX - playHitHalfW, centerY - hitHalfH,
            playCenterX + playHitHalfW, centerY + hitHalfH
        )
        nextHitRect.set(
            nextCenterX - skipHitHalfW, centerY - hitHalfH,
            nextCenterX + skipHitHalfW, centerY + hitHalfH
        )

        if (pressedAction != null && nowMs < pressedUntilMs) {
            val fx = when (pressedAction) {
                PlayerAction.PREVIOUS -> prevCenterX
                PlayerAction.PLAY_PAUSE -> playCenterX
                PlayerAction.NEXT -> nextCenterX
                null -> 0f
            }
            canvas.drawCircle(fx, centerY, playCircleRadius * 1.22f, pressFeedbackPaint)
        }

        drawSkipIcon(canvas, prevCenterX, centerY, skipIconSize, isNext = false)

        canvas.drawCircle(playCenterX, centerY, playCircleRadius, controlWhiteCirclePaint)
        if (state.isPlaying) {
            drawPauseGlyph(canvas, playCenterX, centerY, playCircleRadius * 0.85f)
        } else {
            drawPlayGlyph(canvas, playCenterX, centerY, playCircleRadius * 0.85f)
        }

        drawSkipIcon(canvas, nextCenterX, centerY, skipIconSize, isNext = true)

        if (compactMode) return

        val artSize = (stripH * 0.82f).coerceIn(48f, 94f)
        val artTop = centerY - artSize / 2f
        val artRect = RectF(left, artTop, left + artSize, artTop + artSize)
        val artCorner = artSize * 0.14f

        val art = state.albumArt
        if (art != null && !art.isRecycled) {
            canvas.save()
            artClipPath.reset()
            artClipPath.addRoundRect(artRect, artCorner, artCorner, Path.Direction.CW)
            canvas.clipPath(artClipPath)

            val bw = art.width.toFloat()
            val bh = art.height.toFloat()
            val scale = max(artSize / bw, artSize / bh)
            val dw = bw * scale
            val dh = bh * scale
            val dst = RectF(
                artRect.centerX() - dw / 2f,
                artRect.centerY() - dh / 2f,
                artRect.centerX() + dw / 2f,
                artRect.centerY() + dh / 2f
            )
            canvas.drawBitmap(art, null, dst, artPaint)
            canvas.restore()
        } else {
            canvas.drawRoundRect(artRect, artCorner, artCorner, artPlaceholderPaint)
            artNotePaint.textSize = artSize * 0.45f
            val noteBase = artRect.centerY() - (artNotePaint.descent() + artNotePaint.ascent()) / 2f
            canvas.drawText("♪", artRect.centerX(), noteBase, artNotePaint)
        }

        val textLeft = artRect.right + (artSize * 0.24f).coerceIn(12f, 24f)
        val controlsLeftBoundary = prevCenterX - skipIconSize * 0.85f - 18f
        val availTextW = (controlsLeftBoundary - textLeft).coerceAtLeast(40f)

        val titleSize = (stripH * 0.30f).coerceIn(16f, 30f)
        val artistSize = (stripH * 0.23f).coerceIn(13f, 23f)
        trackTitlePaint.textSize = titleSize
        trackArtistPaint.textSize = artistSize

        val titleStr = state.track?.title?.ifBlank { "Auto Lyrics" } ?: strings.noTrack
        val artistStr = state.track?.artist?.ifBlank { "" } ?: strings.openSpotify

        val ellipsizedTitle = TextUtils.ellipsize(titleStr, trackTitlePaint, availTextW, TextUtils.TruncateAt.END).toString()
        val ellipsizedArtist = TextUtils.ellipsize(artistStr, trackArtistPaint, availTextW, TextUtils.TruncateAt.END).toString()

        val titleFm = trackTitlePaint.fontMetrics
        val artistFm = trackArtistPaint.fontMetrics
        val titleH = titleFm.descent - titleFm.ascent
        val artistH = artistFm.descent - artistFm.ascent
        val lineSpacing = stripH * 0.04f

        if (ellipsizedArtist.isNotBlank()) {
            val totalTextH = titleH + lineSpacing + artistH
            val titleBaseline = centerY - totalTextH / 2f - titleFm.ascent
            val artistBaseline = titleBaseline + titleFm.descent + lineSpacing - artistFm.ascent
            canvas.drawText(ellipsizedTitle, textLeft, titleBaseline, trackTitlePaint)
            canvas.drawText(ellipsizedArtist, textLeft, artistBaseline, trackArtistPaint)
        } else {
            val titleBaseline = centerY - (titleFm.descent + titleFm.ascent) / 2f
            canvas.drawText(ellipsizedTitle, textLeft, titleBaseline, trackTitlePaint)
        }
    }

    private fun drawPlayGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val halfH = size * 0.50f
        val halfW = size * 0.44f
        val offsetX = size * 0.07f

        iconPath.reset()
        iconPath.moveTo(cx - halfW + offsetX, cy - halfH)
        iconPath.lineTo(cx + halfW + offsetX, cy)
        iconPath.lineTo(cx - halfW + offsetX, cy + halfH)
        iconPath.close()
        canvas.drawPath(iconPath, controlBlackIconPaint)
    }

    private fun drawPauseGlyph(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val barW = size * 0.26f
        val barH = size * 0.92f
        val gap = size * 0.20f
        val corner = barW * 0.28f

        val leftBar = RectF(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f)
        val rightBar = RectF(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f)
        canvas.drawRoundRect(leftBar, corner, corner, controlBlackIconPaint)
        canvas.drawRoundRect(rightBar, corner, corner, controlBlackIconPaint)
    }

    private fun drawSkipIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, isNext: Boolean) {
        val halfH = size * 0.48f
        val barW = size * 0.19f
        val barCorner = barW * 0.35f
        val triW = size * 0.64f
        val totalW = barW + triW + size * 0.04f
        val startX = cx - totalW / 2f
        val endX = cx + totalW / 2f

        if (isNext) {
            iconPath.reset()
            iconPath.moveTo(startX, cy - halfH)
            iconPath.lineTo(startX + triW, cy)
            iconPath.lineTo(startX, cy + halfH)
            iconPath.close()
            canvas.drawPath(iconPath, controlGrayPaint)

            val barRect = RectF(endX - barW, cy - halfH, endX, cy + halfH)
            canvas.drawRoundRect(barRect, barCorner, barCorner, controlGrayPaint)
        } else {
            val barRect = RectF(startX, cy - halfH, startX + barW, cy + halfH)
            canvas.drawRoundRect(barRect, barCorner, barCorner, controlGrayPaint)

            iconPath.reset()
            iconPath.moveTo(endX, cy - halfH)
            iconPath.lineTo(endX - triW, cy)
            iconPath.lineTo(endX, cy + halfH)
            iconPath.close()
            canvas.drawPath(iconPath, controlGrayPaint)
        }
    }

    private fun resolveTypeface(family: String, style: Int): Typeface {
        return when (family) {
            "serif" -> Typeface.create(Typeface.SERIF, style)
            "monospace" -> Typeface.create(Typeface.MONOSPACE, style)
            "cursive" -> Typeface.create("cursive", style)
            else -> Typeface.create(Typeface.SANS_SERIF, style)
        }
    }

    private fun buildStaticLayout(
        text: CharSequence,
        paint: TextPaint,
        width: Int,
        maxLines: Int = Int.MAX_VALUE
    ): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.12f)
            .setIncludePad(false)
        if (maxLines < Int.MAX_VALUE) {
            builder.setMaxLines(maxLines)
            builder.setEllipsize(TextUtils.TruncateAt.END)
        }
        return builder.build()
    }
}
