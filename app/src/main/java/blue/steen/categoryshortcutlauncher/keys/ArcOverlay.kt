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
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
 *    target. Lifting on an item fires it.
 *  - Float drag: the activation rim sits a small gap past the icon — the
 *    icon's ring, moved outward. Outside it the hover tracks the finger's
 *    direction continuously; lifting fires the hovered item. The arc
 *    mirrors when the icon sits on the left half of the screen.
 *  - Sticky ("show launch arc" action): the overlay is touchable and stays
 *    up — the finger may not even be on the screen when it opens. Touches
 *    behave exactly like an edge drag (touch down, slide, lift on a
 *    selection to fire), which makes a plain tap on a pill fire it too;
 *    ending a touch with nothing selected dismisses. Arcs nest through
 *    this: a slot holding a show-arc shortcut fires it like any other, and
 *    the new arc opens at this arc's own origin.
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

    /** Tick strength, percent of the vibrator's full amplitude. */
    var vibrationIntensityPercent: Int = 50

    /** Radius of the floating icon; the commit boundary in float mode. */
    var floatIconRadiusPx: Float = 0f

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    // VIBRATOR_SERVICE returns a dead stub on some modern devices (the
    // Fold's ticks silently did nothing) — S+ wants the manager's default.
    private val vibrator: Vibrator? =
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    // The tick is a one-shot with explicit amplitude (not the predefined
    // TICK effect) so the intensity slider actually changes something.

    // Read live, not cached: a fold/unfold or display switch changes the
    // density under a long-lived service.
    private val density: Float get() = context.resources.displayMetrics.density

    private val deadZonePx: Float get() = 22 * density
    private val pillRadiusPx: Float get() = 38 * density

    /** Center-to-pill-center distance of the arc currently showing. */
    private val menuRadiusPx: Float
        get() = (arcsById[currentArcId]?.radiusDp ?: 150) * density

    /**
     * The pills' inner edge. Selection keeps tracking out to the pills'
     * outer edge ([outerPx]) and freezes only beyond that.
     */
    private val boundaryPx: Float get() = menuRadiusPx - pillRadiusPx
    private val outerPx: Float get() = menuRadiusPx + pillRadiusPx

    /**
     * The center of the current (or last shown) arc — every arc chained
     * from one of this arc's shortcuts opens at the same origin.
     */
    val origin: PointF get() = center

    /**
     * Float mode's activation rim ("the icon ring, moved outward"): a
     * small gap past the icon's edge, so a twitch on the icon can't
     * activate anything. Crossing it is the activation — undrawn, the
     * pills themselves are the visual.
     */
    private val floatGapPx: Float get() = 8 * density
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
            // Float mode: outside the icon+gap the hover tracks the
            // finger's direction continuously.
            if (dist < floatRimPx) {
                highlighted = null
            } else {
                val was = highlighted?.id
                highlighted = itemAt(dx, dy)
                val now = highlighted
                if (vibrateOnSelection && now != null && now.id != was) tick()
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
        }
        v.invalidate()
    }

    private fun tick() {
        val amplitude = (vibrationIntensityPercent * 255 / 100).coerceIn(1, 255)
        val effect = VibrationEffect.createOneShot(20, amplitude)
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                // Attributed as touch feedback — unattributed vibration from
                // a background service gets suppressed on some OEMs.
                vibrator?.vibrate(
                    effect,
                    VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH)
                )
            } else {
                vibrator?.vibrate(effect)
            }
        }
    }

    fun endDrag(fire: Boolean) {
        val item = highlighted
        hide()
        if (fire) item?.binding?.let(fireBinding)
    }

    /**
     * Shows the arc sticky around the given anchor: it stays up until a
     * touch fires a selection or ends away from the pills. The arc mirrors
     * when the anchor sits on the left half of the screen, so pills always
     * open toward screen center.
     */
    fun showTapMode(rootArcId: Long, cx: Float, cy: Float) {
        if (itemsByArc[rootArcId].isNullOrEmpty()) return
        tapMode = true
        floatMode = false
        mirrored = cx < context.resources.displayMetrics.widthPixels / 2f
        currentArcId = rootArcId
        highlighted = null
        center.set(cx, cy)
        show(touchable = true)
        view?.startZoom()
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
        ).apply {
            // Span the whole display so view coordinates match the raw
            // screen coordinates the anchors and drags are given in.
            if (android.os.Build.VERSION.SDK_INT >= 30) fitInsetsTypes = 0
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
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

        /** Shortcut-name badges for pills wearing an app-icon fallback. */
        private val iconBadges = HashMap<Long, String>()
        private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xE0202020.toInt()
        }
        private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = 7 * density
            textAlign = Paint.Align.CENTER
        }
        private val badgeRect = RectF()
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
                val badges = HashMap<Long, String>()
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
                    val action = slot.actions.firstOrNull() ?: continue
                    if (action.actionType == KeyActionType.LAUNCH) {
                        val pkg = action.targetPackage ?: continue
                        val cls = action.targetClass ?: continue
                        try {
                            inventory.appIcon(pkg, cls)?.asAndroidBitmap()
                                ?.let { bitmaps[slot.id] = it }
                        } catch (e: Exception) {
                            // Missing app: the pill falls back to its label.
                        }
                    } else if (action.actionType == KeyActionType.APP_SHORTCUT) {
                        // The shortcut's own icon when the system shares it,
                        // else the app's icon badged with the shortcut name.
                        val (pkg, shortcutId) =
                            ShortcutIcons.targetOf(action) ?: continue
                        val resolved = ShortcutIcons.resolve(context, pkg, shortcutId)
                        val own = resolved.icon
                        if (own != null) {
                            bitmaps[slot.id] = own
                        } else {
                            ShortcutIcons.appIcon(context, pkg)?.let {
                                bitmaps[slot.id] = it
                                (resolved.label ?: ShortcutIcons.badgeName(action))
                                    ?.let { name -> badges[slot.id] = name }
                            }
                        }
                    }
                }
                withContext(Dispatchers.Main) {
                    icons.clear()
                    icons.putAll(bitmaps)
                    emojiIcons.clear()
                    emojiIcons.putAll(emojis)
                    iconBadges.clear()
                    iconBadges.putAll(badges)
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
                // Arc-opening shortcuts get a second ring: "there's more
                // behind this".
                if (item.actions.any { it.actionType == KeyActionType.SHOW_ARC }) {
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
                        // App-icon fallback for a deep shortcut: a small
                        // badge naming the shortcut rides the icon's edge.
                        iconBadges[item.id]?.let { badge ->
                            val text =
                                if (badge.length <= 8) badge else badge.take(7) + "…"
                            val halfWidth =
                                badgeTextPaint.measureText(text) / 2 + 3 * density
                            val centerY = iconRect.bottom - 2 * density
                            badgeRect.set(
                                point.x - halfWidth, centerY - 4.5f * density,
                                point.x + halfWidth, centerY + 4.5f * density
                            )
                            canvas.drawRoundRect(
                                badgeRect, 4.5f * density, 4.5f * density, badgeBgPaint
                            )
                            canvas.drawText(
                                text, point.x, centerY + 2.5f * density, badgeTextPaint
                            )
                        }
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
         * the icon rim in float mode) out to the pills' inner edge, with
         * divider lines between neighboring wedges. The hovered wedge
         * tints stronger.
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
            // The sticky arc takes the same touches as an edge drag; a
            // plain tap on a pill selects on the way down and fires on
            // the way up, and lifting with nothing selected dismisses.
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Seed the rim state from where the finger lands, so a
                    // touch beyond the pills can't select via the fast-flick
                    // crossing rule; from here the stream is an edge drag.
                    val dist = hypot(event.x - center.x, event.y - center.y)
                    insideRim = dist < boundaryPx
                    dragMove(event.x, event.y)
                }
                MotionEvent.ACTION_MOVE -> dragMove(event.x, event.y)
                MotionEvent.ACTION_UP -> {
                    dragMove(event.x, event.y)
                    endDrag(fire = true)
                }
                MotionEvent.ACTION_CANCEL -> endDrag(fire = false)
            }
            return true
        }
    }

    companion object {
        /** Arc appear-zoom duration; very quick, graphics only. */
        private const val ZOOM_MS = 110f
        private const val D = 0.70710677f
        val SLOT_DX = floatArrayOf(0f, D, 1f, D, 0f, -D, -1f, -D)
        val SLOT_DY = floatArrayOf(-1f, -D, 0f, D, 1f, D, 0f, -D)
        val MIRROR = intArrayOf(0, 7, 6, 5, 4, 3, 2, 1)
    }
}
