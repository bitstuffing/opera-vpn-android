package com.github.bitstuffing.operavpn

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * High-detail geographic vector world map indicator built from real (lon, lat)
 * coordinates projected onto an equirectangular-style graticule, highlighting
 * AM, EU, and AS with touch-and-drag vector region marking, tunnel arc,
 * and animated beacon.
 */
class WorldMapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var activeRegion: String = "EU"
    private var pressedRegion: String? = null
    private var isTouching: Boolean = false
    private var touchX: Float = 0f
    private var touchY: Float = 0f
    private var phase: VpnState.Phase = VpnState.Phase.DISCONNECTED
    private var pulseFraction: Float = 0f
    private var onRegionTap: ((String) -> Unit)? = null

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2200L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { animation ->
            pulseFraction = animation.animatedValue as Float
            invalidate()
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#192234")
        strokeWidth = dp(0.85f)
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(dp(3.5f), dp(4.5f)), 0f)
    }

    private val equatorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#23314A")
        strokeWidth = dp(0.95f)
        style = Paint.Style.STROKE
    }

    private val continentFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val continentStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#485B7E")
        strokeWidth = dp(1.1f)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val activeContinentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val activeContinentStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1.65f)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val fingerHighlightFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val fingerHighlightStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(2.2f)
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    private val fingerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val fingerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }

    private val fingerCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    private val pulseRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val nodeCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val nodeHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(0xD8, 0x0D, 0x13, 0x20)
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = sp(11f)
        isFakeBoldText = true
        letterSpacing = 0.06f
    }

    private val americasGroupPath = Path()
    private val europeGroupPath = Path()
    private val africaGroupPath = Path()
    private val asiaGroupPath = Path()
    private val oceaniaGroupPath = Path()
    private val arcPath = Path()

    private val americasRegion = Region()
    private val europeRegion = Region()
    private val asiaRegion = Region()

    private var lastWidth = -1
    private var lastHeight = -1

    internal fun setConnectionState(region: String, newPhase: VpnState.Phase) {
        val normalized = region.trim().uppercase().takeIf { it in setOf("AM", "EU", "AS") } ?: "EU"
        val changed = activeRegion != normalized || phase != newPhase
        activeRegion = normalized
        phase = newPhase
        updateAnimationState()
        if (changed) invalidate()
    }

    fun setOnRegionTapListener(listener: ((String) -> Unit)?) {
        onRegionTap = listener
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimationState()
    }

    private fun updateAnimationState() {
        val shouldAnimate = isAttachedToWindow &&
            (phase == VpnState.Phase.CONNECTED || phase == VpnState.Phase.CONNECTING)
        if (shouldAnimate) {
            if (!animator.isStarted) animator.start()
        } else {
            if (animator.isStarted) animator.cancel()
            pulseFraction = 0f
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = dp(192f).toInt()
        val mode = MeasureSpec.getMode(heightMeasureSpec)
        val size = MeasureSpec.getSize(heightMeasureSpec)
        val finalHeight = when (mode) {
            MeasureSpec.EXACTLY -> size
            MeasureSpec.AT_MOST -> min(desiredHeight, size)
            else -> desiredHeight
        }
        val widthSize = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(widthSize, finalHeight)
    }

    private fun resolveRegionAt(x: Float, y: Float, w: Float, h: Float): String? {
        val ix = x.roundToInt()
        val iy = y.roundToInt()
        if (americasRegion.contains(ix, iy)) return "AM"
        if (europeRegion.contains(ix, iy)) return "EU"
        if (asiaRegion.contains(ix, iy)) return "AS"

        val candidates = listOf(
            "AM" to nodePoint("AM", w, h),
            "EU" to nodePoint("EU", w, h),
            "AS" to nodePoint("AS", w, h)
        )
        val hitThreshold = dp(34f)
        return candidates
            .map { (code, pt) -> code to hypot(x - pt.first, y - pt.second) }
            .filter { it.second <= hitThreshold }
            .minByOrNull { it.second }
            ?.first
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val (w, h) = mapBounds()
        rebuildPathsIfNeeded(w, h)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                isTouching = true
                touchX = event.x
                touchY = event.y
                pressedRegion = resolveRegionAt(touchX, touchY, w, h)
                if (pressedRegion != null) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                touchX = event.x
                touchY = event.y
                val candidate = resolveRegionAt(touchX, touchY, w, h)
                if (candidate != null) {
                    pressedRegion = candidate
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                touchX = event.x
                touchY = event.y
                val chosen = resolveRegionAt(touchX, touchY, w, h) ?: pressedRegion
                isTouching = false
                pressedRegion = null
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                if (chosen != null) {
                    performClick()
                    onRegionTap?.invoke(chosen)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isTouching = false
                pressedRegion = null
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun mapBounds(): Pair<Float, Float> {
        val w = max(1f, width.toFloat())
        val h = max(1f, height.toFloat())
        return w to h
    }

    private fun geoToXY(lon: Double, lat: Double, w: Float, h: Float): Pair<Float, Float> {
        val minLon = -170.0
        val maxLon = 180.0
        val maxLat = 84.0
        val minLat = -58.0

        val padX = w * 0.02f
        val padY = h * 0.04f
        val usableW = max(1f, w - padX * 2f)
        val usableH = max(1f, h - padY * 2f)

        val x = padX + (((lon - minLon) / (maxLon - minLon)).toFloat() * usableW)
        val y = padY + (((maxLat - lat) / (maxLat - minLat)).toFloat() * usableH)
        return x to y
    }

    private fun addGeoPolygon(target: Path, coords: List<Pair<Double, Double>>, w: Float, h: Float) {
        if (coords.size < 3) return
        val (x0, y0) = geoToXY(coords[0].first, coords[0].second, w, h)
        target.moveTo(x0, y0)
        for (i in 1 until coords.size) {
            val (x, y) = geoToXY(coords[i].first, coords[i].second, w, h)
            target.lineTo(x, y)
        }
        target.close()
    }

    private fun buildRegionHitbox(path: Path, outRegion: Region, w: Float, h: Float) {
        val bounds = RectF()
        path.computeBounds(bounds, true)
        if (bounds.isEmpty) {
            outRegion.setEmpty()
            return
        }
        val clip = Region(
            (bounds.left - dp(10f)).roundToInt().coerceAtLeast(0),
            (bounds.top - dp(10f)).roundToInt().coerceAtLeast(0),
            (bounds.right + dp(10f)).roundToInt().coerceAtMost(w.roundToInt()),
            (bounds.bottom + dp(10f)).roundToInt().coerceAtMost(h.roundToInt())
        )
        outRegion.setPath(path, clip)
    }

    private fun rebuildPathsIfNeeded(w: Float, h: Float) {
        if (w.toInt() == lastWidth && h.toInt() == lastHeight) return
        lastWidth = w.toInt()
        lastHeight = h.toInt()

        americasGroupPath.reset()
        europeGroupPath.reset()
        africaGroupPath.reset()
        asiaGroupPath.reset()
        oceaniaGroupPath.reset()

        // --- AMERICAS ---
        addGeoPolygon(
            americasGroupPath,
            listOf(
                -166.0 to 60.0, -162.0 to 67.0, -155.0 to 71.0, -135.0 to 69.0,
                -115.0 to 69.0, -95.0 to 68.0, -82.0 to 64.0, -78.0 to 54.0,
                -64.0 to 58.0, -55.0 to 51.0, -61.0 to 46.0, -67.0 to 44.0,
                -74.0 to 40.0, -80.0 to 32.0, -81.0 to 25.0, -83.0 to 29.0,
                -90.0 to 29.0, -97.0 to 26.0, -96.0 to 19.0, -88.0 to 21.0,
                -84.0 to 15.0, -83.0 to 9.5, -78.0 to 8.0, -84.0 to 10.0,
                -92.0 to 14.5, -105.0 to 20.0, -110.0 to 24.0, -115.0 to 31.0,
                -122.0 to 37.0, -124.5 to 46.0, -135.0 to 56.0, -150.0 to 60.0
            ),
            w, h
        )
        addGeoPolygon(
            americasGroupPath,
            listOf(
                -86.0 to 73.0, -72.0 to 73.5, -63.0 to 66.0, -76.0 to 63.0, -84.0 to 68.0
            ),
            w, h
        )
        addGeoPolygon(
            americasGroupPath,
            listOf(
                -78.0 to 8.0, -72.0 to 12.0, -62.0 to 10.5, -50.0 to 1.5,
                -35.0 to -6.0, -39.0 to -13.0, -41.0 to -22.0, -48.0 to -27.0,
                -54.0 to -34.0, -62.0 to -39.0, -65.0 to -45.0, -68.0 to -53.0,
                -74.0 to -53.0, -75.0 to -45.0, -73.0 to -36.0, -71.0 to -20.0,
                -77.0 to -12.0, -81.0 to -5.0, -79.0 to 2.0
            ),
            w, h
        )

        // --- EUROPE (plus Greenland & UK/Ireland) ---
        addGeoPolygon(
            europeGroupPath,
            listOf(
                -52.0 to 60.0, -56.0 to 68.0, -45.0 to 77.0, -22.0 to 82.0,
                -18.0 to 75.0, -25.0 to 68.0, -42.0 to 60.5
            ),
            w, h
        )
        addGeoPolygon(
            europeGroupPath,
            listOf(
                -24.0 to 64.0, -18.0 to 66.5, -13.5 to 65.0, -19.0 to 63.5
            ),
            w, h
        )
        addGeoPolygon(
            europeGroupPath,
            listOf(
                -10.0 to 52.0, -6.0 to 51.5, -6.0 to 54.5, -9.5 to 54.5
            ),
            w, h
        )
        addGeoPolygon(
            europeGroupPath,
            listOf(
                -6.0 to 50.0, 1.5 to 51.0, 1.5 to 53.0, -3.0 to 55.0,
                -5.5 to 58.5, -2.0 to 58.0, 1.0 to 53.5, -1.5 to 50.5
            ),
            w, h
        )
        addGeoPolygon(
            europeGroupPath,
            listOf(
                -9.5 to 37.0, -9.0 to 43.0, -2.0 to 43.5, -4.5 to 48.0,
                2.0 to 51.0, 8.5 to 54.0, 10.0 to 57.5, 5.5 to 59.0,
                10.0 to 64.0, 18.0 to 69.0, 28.0 to 71.0, 31.0 to 69.5,
                25.0 to 65.5, 29.0 to 60.0, 24.0 to 55.0, 19.0 to 54.0,
                14.0 to 54.0, 12.0 to 46.0, 16.5 to 41.0, 15.5 to 38.0,
                13.0 to 41.5, 9.0 to 44.0, 3.0 to 42.5, -5.5 to 36.0
            ),
            w, h
        )

        // --- AFRICA ---
        addGeoPolygon(
            africaGroupPath,
            listOf(
                -17.0 to 15.0, -13.0 to 28.0, -6.0 to 35.5, 10.0 to 37.0,
                11.5 to 33.5, 25.0 to 32.0, 32.5 to 31.0, 35.0 to 22.0,
                43.0 to 12.0, 51.0 to 11.5, 49.0 to 5.0, 41.0 to -2.0,
                40.5 to -11.0, 35.0 to -20.0, 32.5 to -26.5, 28.0 to -33.0,
                18.5 to -34.5, 16.5 to -28.0, 12.0 to -17.0, 12.0 to -6.0,
                9.0 to 1.0, 4.0 to 6.0, -7.5 to 5.0, -16.0 to 11.0
            ),
            w, h
        )
        addGeoPolygon(
            africaGroupPath,
            listOf(
                44.0 to -13.0, 49.5 to -15.5, 47.5 to -24.5, 44.0 to -24.0
            ),
            w, h
        )

        // --- ASIA ---
        addGeoPolygon(
            asiaGroupPath,
            listOf(
                31.0 to 69.5, 42.0 to 68.0, 60.0 to 70.0, 80.0 to 73.0,
                105.0 to 77.0, 135.0 to 72.0, 160.0 to 70.0, 170.0 to 65.5,
                162.0 to 59.5, 156.0 to 51.0, 142.0 to 53.0, 135.0 to 44.0,
                129.0 to 35.0, 122.0 to 40.0, 121.0 to 31.0, 118.0 to 24.0,
                109.0 to 21.0, 109.0 to 12.0, 103.5 to 2.0, 100.0 to 6.0,
                98.0 to 16.0, 92.0 to 21.5, 88.0 to 22.0, 80.0 to 13.0,
                77.0 to 8.0, 72.5 to 19.0, 68.0 to 24.0, 60.0 to 25.0,
                56.0 to 26.0, 59.5 to 22.0, 54.0 to 16.0, 43.5 to 13.0,
                39.0 to 21.0, 35.0 to 29.0, 36.0 to 36.0, 27.0 to 37.0,
                26.0 to 41.0, 36.0 to 42.0, 41.0 to 45.0, 39.0 to 47.0,
                48.0 to 46.0, 53.0 to 41.0, 50.0 to 54.0, 38.0 to 56.0
            ),
            w, h
        )
        addGeoPolygon(
            asiaGroupPath,
            listOf(
                130.5 to 31.5, 136.0 to 34.5, 141.0 to 38.5, 145.5 to 43.5,
                140.5 to 42.0, 136.5 to 36.0, 131.0 to 33.5
            ),
            w, h
        )
        addGeoPolygon(
            asiaGroupPath,
            listOf(
                95.5 to 5.0, 105.5 to -5.5, 114.5 to -8.0, 114.0 to -7.0,
                105.0 to -4.5, 97.0 to 3.5
            ),
            w, h
        )
        addGeoPolygon(
            asiaGroupPath,
            listOf(
                109.0 to 1.5, 115.0 to 6.5, 118.5 to 2.0, 116.5 to -3.5,
                111.0 to -3.0
            ),
            w, h
        )

        // --- OCEANIA ---
        addGeoPolygon(
            oceaniaGroupPath,
            listOf(
                114.0 to -22.0, 122.0 to -17.5, 131.0 to -12.0, 136.5 to -14.5,
                142.5 to -11.0, 146.5 to -18.0, 153.5 to -27.5, 150.0 to -37.0,
                140.0 to -38.0, 131.0 to -32.0, 115.0 to -34.0, 113.5 to -26.0
            ),
            w, h
        )
        addGeoPolygon(
            oceaniaGroupPath,
            listOf(
                167.0 to -46.0, 173.0 to -41.0, 178.0 to -37.5, 176.5 to -41.5,
                171.0 to -44.5
            ),
            w, h
        )

        buildRegionHitbox(americasGroupPath, americasRegion, w, h)
        buildRegionHitbox(europeGroupPath, europeRegion, w, h)
        buildRegionHitbox(asiaGroupPath, asiaRegion, w, h)

        bgPaint.shader = LinearGradient(
            0f, 0f, w, h,
            Color.parseColor("#0C111C"),
            Color.parseColor("#121928"),
            Shader.TileMode.CLAMP
        )

        continentFillPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.parseColor("#2A354B"),
            Color.parseColor("#1F283A"),
            Shader.TileMode.CLAMP
        )
    }

    private fun nodePoint(code: String, w: Float, h: Float): Pair<Float, Float> {
        return when (code) {
            "AM" -> geoToXY(-98.0, 39.0, w, h)
            "AS" -> geoToXY(103.85, 1.35, w, h)
            else -> geoToXY(12.0, 50.0, w, h)
        }
    }

    private fun regionPath(code: String): Path {
        return when (code) {
            "AM" -> americasGroupPath
            "AS" -> asiaGroupPath
            else -> europeGroupPath
        }
    }

    private fun accentColor(): Int {
        return when (phase) {
            VpnState.Phase.CONNECTED -> Color.parseColor("#22C55E")
            VpnState.Phase.CONNECTING -> Color.parseColor("#F59E0B")
            VpnState.Phase.ERROR -> Color.parseColor("#EF4444")
            VpnState.Phase.DISCONNECTED -> Color.parseColor("#38BDF8")
        }
    }

    private fun drawGroup(canvas: Canvas, path: Path, fill: Paint, stroke: Paint) {
        canvas.drawPath(path, fill)
        canvas.drawPath(path, stroke)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (w, h) = mapBounds()
        rebuildPathsIfNeeded(w, h)

        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val latStep = h / 4f
        for (i in 1..3) {
            val y = latStep * i
            if (i == 2) {
                canvas.drawLine(0f, y, w, y, equatorPaint)
            } else {
                canvas.drawLine(0f, y, w, y, gridPaint)
            }
        }
        val lonStep = w / 6f
        for (i in 1..5) {
            val x = lonStep * i
            canvas.drawLine(x, 0f, x, h, gridPaint)
        }

        drawGroup(canvas, americasGroupPath, continentFillPaint, continentStrokePaint)
        drawGroup(canvas, europeGroupPath, continentFillPaint, continentStrokePaint)
        drawGroup(canvas, africaGroupPath, continentFillPaint, continentStrokePaint)
        drawGroup(canvas, asiaGroupPath, continentFillPaint, continentStrokePaint)
        drawGroup(canvas, oceaniaGroupPath, continentFillPaint, continentStrokePaint)

        val accent = accentColor()
        val isActive = phase == VpnState.Phase.CONNECTED || phase == VpnState.Phase.CONNECTING
        activeContinentPaint.color = Color.argb(
            if (isActive) 0x46 else 0x26,
            Color.red(accent),
            Color.green(accent),
            Color.blue(accent)
        )
        activeContinentStrokePaint.color = Color.argb(
            if (isActive) 0xF0 else 0xA8,
            Color.red(accent),
            Color.green(accent),
            Color.blue(accent)
        )

        drawGroup(canvas, regionPath(activeRegion), activeContinentPaint, activeContinentStrokePaint)

        // Live vector highlight on the zone being touched/dragged with the finger
        val candidate = pressedRegion
        if (isTouching && candidate != null) {
            val touchAccent = Color.parseColor("#38BDF8")
            fingerHighlightFillPaint.color = Color.argb(0x52, Color.red(touchAccent), Color.green(touchAccent), Color.blue(touchAccent))
            fingerHighlightStrokePaint.color = Color.argb(0xFF, Color.red(touchAccent), Color.green(touchAccent), Color.blue(touchAccent))
            drawGroup(canvas, regionPath(candidate), fingerHighlightFillPaint, fingerHighlightStrokePaint)
        }

        // Tunnel arc from West Europe/Iberia origin to selected region node
        val (originX, originY) = geoToXY(-4.0, 40.5, w, h)
        val displayedRegion = if (isTouching && pressedRegion != null) pressedRegion!! else activeRegion
        val (targetX, targetY) = nodePoint(displayedRegion, w, h)
        if (hypot(targetX - originX, targetY - originY) > dp(10f)) {
            val midX = (originX + targetX) * 0.5f
            val midY = min(originY, targetY) - h * 0.16f
            arcPath.reset()
            arcPath.moveTo(originX, originY)
            arcPath.quadTo(midX, midY, targetX, targetY)
            arcPaint.color = Color.argb(
                if (isActive) 0xD0 else 0x5A,
                Color.red(accent),
                Color.green(accent),
                Color.blue(accent)
            )
            arcPaint.strokeWidth = dp(if (isActive) 2.0f else 1.3f)
            canvas.drawPath(arcPath, arcPaint)
        }

        // Interactive region nodes (AM, EU, AS)
        for (code in listOf("AM", "EU", "AS")) {
            val (nx, ny) = nodePoint(code, w, h)
            val selected = code == activeRegion
            val baseRadius = dp(if (selected) 5.5f else 3.8f)

            if (selected) {
                val haloRadius = dp(if (isActive) 20f + 5f * sin(pulseFraction * Math.PI).toFloat() else 15f)
                nodeHaloPaint.shader = RadialGradient(
                    nx, ny, haloRadius,
                    intArrayOf(
                        Color.argb(if (isActive) 0x8C else 0x4A, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
                canvas.drawCircle(nx, ny, haloRadius, nodeHaloPaint)

                if (isActive) {
                    val ringRadius = baseRadius + pulseFraction * dp(20f)
                    val ringAlpha = ((1f - pulseFraction) * 170f).toInt().coerceIn(0, 255)
                    pulseRingPaint.color = Color.argb(
                        ringAlpha,
                        Color.red(accent),
                        Color.green(accent),
                        Color.blue(accent)
                    )
                    pulseRingPaint.strokeWidth = dp(1.5f)
                    canvas.drawCircle(nx, ny, ringRadius, pulseRingPaint)
                }
            }

            nodeCorePaint.color = if (selected) accent else Color.parseColor("#64748B")
            canvas.drawCircle(nx, ny, baseRadius, nodeCorePaint)

            val labelX = nx + dp(9f)
            val labelY = ny + sp(3.5f)
            val textWidth = labelPaint.measureText(code)
            val padH = dp(5f)
            val padV = dp(2.5f)
            canvas.drawRoundRect(
                labelX - padH,
                labelY - sp(10f) - padV,
                labelX + textWidth + padH,
                labelY + padV,
                dp(5f),
                dp(5f),
                labelBgPaint
            )
            labelPaint.color = if (selected) Color.WHITE else Color.parseColor("#94A3B8")
            canvas.drawText(code, labelX, labelY, labelPaint)
        }

        // Direct finger-contact marker while touching/dragging on the map
        if (isTouching) {
            val markerColor = Color.parseColor("#38BDF8")
            val haloR = dp(26f)
            fingerHaloPaint.shader = RadialGradient(
                touchX, touchY, haloR,
                intArrayOf(
                    Color.argb(0x78, Color.red(markerColor), Color.green(markerColor), Color.blue(markerColor)),
                    Color.TRANSPARENT
                ),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(touchX, touchY, haloR, fingerHaloPaint)

            fingerRingPaint.color = Color.argb(0xE8, Color.red(markerColor), Color.green(markerColor), Color.blue(markerColor))
            canvas.drawCircle(touchX, touchY, dp(14f), fingerRingPaint)

            fingerCorePaint.color = Color.WHITE
            canvas.drawCircle(touchX, touchY, dp(3.5f), fingerCorePaint)
        }
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
    private fun sp(value: Float): Float = value * resources.displayMetrics.scaledDensity
}
