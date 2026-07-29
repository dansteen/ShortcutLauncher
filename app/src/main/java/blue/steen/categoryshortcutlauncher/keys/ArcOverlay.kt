package blue.steen.categoryshortcutlauncher.keys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.compose.ui.graphics.asAndroidBitmap
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The launch-arc radial menu. Items sit at fixed compass slots so selection
 * paths are memorizable; opening from the left edge mirrors the slots
 * left-right. Two modes:
 *
 *  - Edge drag: the strip owns the pointer stream. Selection tracks the
 *    finger inside the ring, on the arc band, and on the pills; it freezes
 *    only beyond the pills' outer edge, so a flick-through keeps its
 *    target. Crossing the pills' inner edge outward through a container
 *    fires its shortcut (no lift) and recenters on its child arc, which
 *    zooms out from that point — graphics only, so a finger faster than
 *    the animation still selects against the final geometry. Lifting on a
 *    leaf fires it.
 *  - Float drag: the activation rim sits a small gap past the icon — the
 *    icon's ring, moved outward. Crossing it over a container activates
 *    that item right there; outside the icon+gap the hover tracks the
 *    finger's direction continuously, and leaves fire on lift. The arc
 *    mirrors when the icon sits on the left half of the screen.
 *  - Tap (SHOW_ARC action): the overlay is touchable; tapping items walks
 *    or fires, tapping elsewhere dismisses.
 */
class ArcOverlayController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val fireBinding: (KeyBindingEntity) -> Unit
) {

    var itemsByArc: Map<Long, List<KeyShortcutRepository.ArcSlotView>> = emptyMap()

    /** Arc entities by id — each arc carries its own size and start distance. */
    var arcsById: Map<Long, ArcEntity> = emptyMap()

    /** Short haptic tick whenever the hovered pill changes. */
    var vibrateOnSelection: Boolean = true

    /** Radius of the floating icon; the commit boundary in float mode. */
    var floatIconRadiusPx: Float = 0f

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val vibrator =
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    private val tickEffect: VibrationEffect =
        // Predefined TICK is crispest, but support is per-device; fall back
        // to a plain short buzz so the option never silently does nothing.
        if (android.os.Build.VERSION.SDK_INT >= 30 &&
            vibrator?.areAllEffectsSupported(VibrationEffect.EFFECT_TICK) ==
            Vibrator.VIBRATION_EFFECT_SUPPORT_YES
        ) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        } else {
            VibrationEffect.createOneShot(15, 120)
        }

    // Read live, not cached: a fold/unfold or display switch changes the
    // density under a long-lived service.
    private val density: Float get() = context.resources.displayMetrics.density

    private val deadZonePx: Float get() = 40 * density
    private val pillRadiusPx: Float get() = 38 * density

    /** Center-to-pill-center distance of the arc currently showing. */
    private val menuRadiusPx: Float
        get() = (arcsById[currentArcId]?.radiusDp ?: 150) * density

    /**
     * The pills' inner edge: crossing it outward through a container pill
     * commits into the child arc. Selection keeps tracking out to the
     * pills' outer edge ([outerPx]) and freezes only beyond that.
     */
    private val boundaryPx: Float get() = menuRadiusPx - pillRadiusPx
    private val outerPx: Float get() = menuRadiusPx + pillRadiusPx

    /**
     * Float mode's activation rim ("the icon ring, moved outward"): a
     * small gap past the icon's edge, so a twitch on the icon can't
     * activate anything. Crossing it is the activation — undrawn, the
     * pills themselves are the visual.
     */
    private val floatGapPx: Float get() = 14 * density
    private val floatRimPx: Float get() = floatIconRadiusPx + floatGapPx

    private var view: ArcView? = null
    private var tapMode = false
    private var floatMode = false
    private var insideRim = true
    private var mirrored = false
    private var center = PointF()
    private var currentArcId = 0L
    private var highlighted: KeyShortcutRepository.ArcSlotView? = null

    // -------------------------------------------------------------- lifecycle

    fun beginDrag(x: Float, y: Float, rootArcId: Long, mirroredEdge: Boolean) {
        if (itemsByArc[rootArcId].isNullOrEmpty()) return
        tapMode = false
        floatMode = false
        insideRim = true
        mirrored = mirroredEdge
        currentArcId = rootArcId
        // The center sits the arc's configured distance in from the edge
        // the finger started on (left edge = mirrored).
        val inset = (arcsById[rootArcId]?.startDistanceDp ?: 0) * density
        center.set(if (mirroredEdge) x + inset else x - inset, y)
        highlighted = null
        show(touchable = false)
    }

    /**
     * Opens the arc centered on the floating icon. Which way it faces
     * follows the icon's screen half: on the right half the pills open
     * westward as configured, on the left half they mirror eastward.
     */
    fun beginFloatDrag(cx: Float, cy: Float, rootArcId: Long) {
        if (itemsByArc[rootArcId].isNullOrEmpty()) return
        tapMode = false
        floatMode = true
        insideRim = true
        mirrored = cx < context.resources.displayMetrics.widthPixels / 2f
        currentArcId = rootArcId
        center.set(cx, cy)
        highlighted = null
        show(touchable = false)
    }

    fun dragMove(x: Float, y: Float) {
        val v = view ?: return
        val dx = x - center.x
        val dy = y - center.y
        val dist = hypot(dx, dy)
        if (floatMode) {
            // Float mode: the activation band sits a small gap past the
            // icon. The hover tracks the finger's direction everywhere
            // outside the icon+gap, and crossing outward into the band
            // over a container activates it right there — not out at the
            // destination pill.
            if (dist < floatRimPx) {
                insideRim = true
                highlighted = null
            } else {
                val was = highlighted?.id
                highlighted = itemAt(dx, dy)
                val now = highlighted
                if (vibrateOnSelection && now != null && now.id != was) tick()
                val crossing = insideRim
                insideRim = false
                if (crossing && now != null && now.childArcId != null &&
                    !itemsByArc[now.childArcId].isNullOrEmpty()
                ) {
                    now.binding?.let(fireBinding)
                    currentArcId = now.childArcId
                    center.set(x, y)
                    highlighted = null
                    insideRim = true
                    v.startZoom()
                }
            }
        } else if (dist < deadZonePx) {
            highlighted = null
            insideRim = true
        } else {
            // Edge mode: selection tracks the finger inside the ring, on
            // the arc band, and on the pills themselves — it freezes only
            // beyond the pills' outer edge, so a flick-through keeps its
            // target. A crossing event always updates the selection first,
            // so a fast flick can't slip past unselected.
            val crossing = insideRim && dist >= boundaryPx
            if (dist <= outerPx || crossing) {
                val was = highlighted?.id
                highlighted = itemAt(dx, dy)
                val now = highlighted
                if (vibrateOnSelection && now != null && now.id != was) tick()
            }
            insideRim = dist < boundaryPx
            val item = highlighted
            if (crossing && item != null && item.childArcId != null &&
                !itemsByArc[item.childArcId].isNullOrEmpty()
            ) {
                // Trigger-through: container shortcuts fire without a lift.
                // Only a radial crossing commits — rotating onto a container
                // at pill depth merely selects it.
                item.binding?.let(fireBinding)
                currentArcId = item.childArcId
                center.set(x, y)
                highlighted = null
                insideRim = true
                v.startZoom()
            }
        }
        v.invalidate()
    }

    private fun tick() {
        runCatching { vibrator?.vibrate(tickEffect) }
    }

    fun endDrag(fire: Boolean) {
        val item = highlighted
        hide()
        if (fire) item?.binding?.let(fireBinding)
    }

    fun showTapMode(rootArcId: Long) {
        if (itemsByArc[rootArcId].isNullOrEmpty()) return
        tapMode = true
        mirrored = false
        currentArcId = rootArcId
        highlighted = null
        val metrics = context.resources.displayMetrics
        center.set(metrics.widthPixels / 2f, metrics.heightPixels / 2f)
        show(touchable = true)
    }

    fun hide() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
        highlighted = null
    }

    val isShowing: Boolean get() = view != null

    // -------------------------------------------------------------- internals

    private fun show(touchable: Boolean) {
        hide()
        val v = ArcView()
        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
        try {
            windowManager.addView(v, params)
        } catch (e: Exception) {
            return
        }
        view = v
        v.prefetchIcons()
    }

    private fun items(): List<KeyShortcutRepository.ArcSlotView> =
        itemsByArc[currentArcId].orEmpty()

    /** Display slot (mirrored when opened from the left edge). */
    private fun displaySlot(item: KeyShortcutRepository.ArcSlotView): Int =
        if (mirrored) MIRROR[item.slot] else item.slot

    private fun itemAt(dx: Float, dy: Float): KeyShortcutRepository.ArcSlotView? {
        val degrees = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val fromNorth = ((degrees + 90 + 360) % 360)
        val slot = (fromNorth / 45.0).roundToInt() % 8
        return items().firstOrNull { displaySlot(it) == slot }
    }

    private fun pillCenter(item: KeyShortcutRepository.ArcSlotView, out: PointF) {
        val slot = displaySlot(item)
        out.set(
            center.x + SLOT_DX[slot] * menuRadiusPx,
            center.y + SLOT_DY[slot] * menuRadiusPx
        )
        val metrics = context.resources.displayMetrics
        out.x = out.x.coerceIn(pillRadiusPx, metrics.widthPixels - pillRadiusPx)
        out.y = out.y.coerceIn(pillRadiusPx, metrics.heightPixels - pillRadiusPx)
    }

    @SuppressLint("ViewConstructor")
    private inner class ArcView : View(context) {

        // Light palette: near-white pills over the app, dark text, a light
        // purple highlight, and a subtle outline so pills read on any wallpaper.
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xF7FFFFFF.toInt()
        }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFD0BCFF.toInt()
        }
        private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = 0x33000000
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
            color = 0xC06750A4.toInt()
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF1D1B20.toInt()
            textSize = 11 * density
            textAlign = Paint.Align.CENTER
        }
        private val emojiPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 24 * density
            textAlign = Paint.Align.CENTER
        }
        private val centerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x906750A4.toInt()
        }
        private val sectorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x306750A4
        }
        private val sectorHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x686750A4
        }
        private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
            color = 0x906750A4.toInt()
        }
        private val icons = HashMap<Long, Bitmap>()
        private val emojiIcons = HashMap<Long, String>()
        private val point = PointF()
        private val iconRect = RectF()
        private val sectorPath = Path()
        private val sectorOuter = RectF()
        private val sectorInner = RectF()

        /**
         * Entering a child arc zooms its graphics out from the new center.
         * Purely visual: hit-testing always uses the final geometry, so a
         * finger outrunning the animation still selects correctly.
         */
        private var zoomStart = 0L

        fun startZoom() {
            zoomStart = SystemClock.uptimeMillis()
            invalidate()
        }

        /**
         * Resolves each slot's visual: the shortcut's own icon (emoji drawn
         * as text, "file:" images as bitmaps — the arcSlots flow already
         * folded the context icon in for context switches), else the real
         * app icon for launches, else the label text alone.
         */
        fun prefetchIcons() {
            val slots = itemsByArc.values.flatten()
            scope.launch(Dispatchers.IO) {
                val bitmaps = HashMap<Long, Bitmap>()
                val emojis = HashMap<Long, String>()
                val inventory = LauncherRepository.get(context).inventory
                for (slot in slots) {
                    val spec = slot.icon
                    if (spec != null) {
                        if (ContextIcons.isFile(spec)) {
                            ContextIcons.bitmapFor(context, spec)
                                ?.let { bitmaps[slot.id] = it }
                        } else {
                            emojis[slot.id] = spec
                        }
                        continue
                    }
                    val binding = slot.binding ?: continue
                    if (binding.actionType != KeyActionType.LAUNCH) continue
                    val pkg = binding.targetPackage ?: continue
                    val cls = binding.targetClass ?: continue
                    try {
                        inventory.appIcon(pkg, cls)?.asAndroidBitmap()
                            ?.let { bitmaps[slot.id] = it }
                    } catch (e: Exception) {
                        // Missing app: the pill falls back to its label.
                    }
                }
                withContext(Dispatchers.Main) {
                    icons.clear()
                    icons.putAll(bitmaps)
                    emojiIcons.clear()
                    emojiIcons.putAll(emojis)
                    invalidate()
                }
            }
        }

        override fun onDraw(canvas: Canvas) {
            val t = if (zoomStart == 0L) {
                1f
            } else {
                ((SystemClock.uptimeMillis() - zoomStart) / ZOOM_MS).coerceIn(0f, 1f)
            }
            val eased = 1f - (1f - t) * (1f - t)
            val scale = 0.35f + 0.65f * eased
            val zooming = scale < 1f
            if (zooming) {
                canvas.save()
                canvas.scale(scale, scale, center.x, center.y)
            }
            canvas.drawCircle(center.x, center.y, 7 * density, centerPaint)
            drawActivationSectors(canvas)
            for (item in items()) {
                if (item.slot !in 0..7) continue
                pillCenter(item, point)
                val isHighlighted = highlighted?.id == item.id
                canvas.drawCircle(
                    point.x, point.y, pillRadiusPx,
                    if (isHighlighted) highlightPaint else pillPaint
                )
                canvas.drawCircle(point.x, point.y, pillRadiusPx, pillStrokePaint)
                // Containers get a second ring: "there's more behind this".
                if (item.childArcId != null) {
                    canvas.drawCircle(point.x, point.y, pillRadiusPx - 4 * density, ringPaint)
                }
                val icon = icons[item.id]
                val emoji = emojiIcons[item.id]
                when {
                    icon != null -> {
                        val iconHalf = 15 * density
                        iconRect.set(
                            point.x - iconHalf, point.y - iconHalf - 6 * density,
                            point.x + iconHalf, point.y + iconHalf - 6 * density
                        )
                        canvas.drawBitmap(icon, null, iconRect, null)
                        canvas.drawText(
                            ellipsize(item.label), point.x,
                            point.y + pillRadiusPx - 10 * density, textPaint
                        )
                    }
                    emoji != null -> {
                        canvas.drawText(emoji, point.x, point.y + 2 * density, emojiPaint)
                        canvas.drawText(
                            ellipsize(item.label), point.x,
                            point.y + pillRadiusPx - 10 * density, textPaint
                        )
                    }
                    else -> canvas.drawText(
                        ellipsize(item.label), point.x,
                        point.y + 4 * density, textPaint
                    )
                }
            }
            if (zooming) {
                canvas.restore()
                postInvalidateOnAnimation()
            }
        }

        /**
         * The activation area, made visible: each occupied direction gets
         * a tinted 45° wedge from just outside the center (dead zone, or
         * the icon rim in float mode) out to the pills' inner edge — where
         * selection freezes and containers commit — with divider lines
         * between neighboring wedges. The hovered wedge tints stronger.
         */
        private fun drawActivationSectors(canvas: Canvas) {
            val innerR = if (floatMode) floatRimPx else deadZonePx
            val outerR = boundaryPx
            if (outerR <= innerR) return
            sectorOuter.set(
                center.x - outerR, center.y - outerR,
                center.x + outerR, center.y + outerR
            )
            sectorInner.set(
                center.x - innerR, center.y - innerR,
                center.x + innerR, center.y + innerR
            )
            val edges = HashSet<Int>()
            for (item in items()) {
                if (item.slot !in 0..7) continue
                val slot = displaySlot(item)
                val startAngle = slot * 45f - 112.5f
                sectorPath.reset()
                sectorPath.arcTo(sectorOuter, startAngle, 45f)
                sectorPath.arcTo(sectorInner, startAngle + 45f, -45f)
                sectorPath.close()
                canvas.drawPath(
                    sectorPath,
                    if (highlighted?.id == item.id) sectorHighlightPaint else sectorPaint
                )
                edges.add(slot * 45 - 113)
                edges.add(slot * 45 - 68)
            }
            for (edge in edges) {
                val radians = Math.toRadians(edge + 0.5)
                val cos = Math.cos(radians).toFloat()
                val sin = Math.sin(radians).toFloat()
                canvas.drawLine(
                    center.x + innerR * cos, center.y + innerR * sin,
                    center.x + outerR * cos, center.y + outerR * sin,
                    dividerPaint
                )
            }
        }

        private fun ellipsize(text: String): String =
            if (text.length <= 9) text else text.take(8) + "…"

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!tapMode) return false
            if (event.actionMasked != MotionEvent.ACTION_UP) return true
            val x = event.x
            val y = event.y
            val tapped = items().firstOrNull { item ->
                pillCenter(item, point)
                hypot(x - point.x, y - point.y) <= pillRadiusPx * 1.2f
            }
            when {
                tapped == null -> hide()
                tapped.childArcId != null &&
                    !itemsByArc[tapped.childArcId].isNullOrEmpty() -> {
                    tapped.binding?.let(fireBinding)
                    currentArcId = tapped.childArcId
                    pillCenter(tapped, point)
                    center.set(point.x, point.y)
                    highlighted = null
                    startZoom()
                }
                else -> {
                    hide()
                    tapped.binding?.let(fireBinding)
                }
            }
            return true
        }
    }

    companion object {
        /** Child-arc zoom duration; very quick, graphics only. */
        private const val ZOOM_MS = 110f
        private const val D = 0.70710677f
        val SLOT_DX = floatArrayOf(0f, D, 1f, D, 0f, -D, -1f, -D)
        val SLOT_DY = floatArrayOf(-1f, -D, 0f, D, 1f, D, 0f, -D)
        val MIRROR = intArrayOf(0, 7, 6, 5, 4, 3, 2, 1)
    }
}
