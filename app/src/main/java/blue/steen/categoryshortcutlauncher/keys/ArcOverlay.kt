package blue.steen.categoryshortcutlauncher.keys

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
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
 *  - Drag (edge strip): the strip owns the pointer stream. Selection only
 *    changes while the finger is inside the ring (between the dead zone and
 *    the pills' outer edge); passing through a pill to the outside freezes
 *    the selection until the finger comes back inside, so a flick-through
 *    keeps its target. Passing outward through a container pill fires its
 *    shortcut (no lift) and recenters on its child arc; lifting on a leaf
 *    fires it.
 *  - Tap (SHOW_ARC action): the overlay is touchable; tapping items walks
 *    or fires, tapping elsewhere dismisses.
 */
class ArcOverlayController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val fireBinding: (KeyBindingEntity) -> Unit
) {

    var itemsByArc: Map<Long, List<KeyShortcutRepository.ArcSlotView>> = emptyMap()

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val density = context.resources.displayMetrics.density

    private val deadZonePx = 40 * density
    private val menuRadiusPx = 150 * density
    private val pillRadiusPx = 38 * density

    /**
     * Outer edge of the ring: selection updates only inside it, and passing
     * beyond it through a container pill commits into the child arc.
     */
    private val outerRadiusPx = menuRadiusPx + pillRadiusPx

    private var view: ArcView? = null
    private var tapMode = false
    private var mirrored = false
    private var center = PointF()
    private var currentArcId = 0L
    private var highlighted: KeyShortcutRepository.ArcSlotView? = null

    // -------------------------------------------------------------- lifecycle

    fun beginDrag(x: Float, y: Float, rootArcId: Long, mirroredEdge: Boolean) {
        if (itemsByArc[rootArcId].isNullOrEmpty()) return
        tapMode = false
        mirrored = mirroredEdge
        currentArcId = rootArcId
        center.set(x, y)
        highlighted = null
        show(touchable = false)
    }

    fun dragMove(x: Float, y: Float) {
        val v = view ?: return
        val dx = x - center.x
        val dy = y - center.y
        val dist = hypot(dx, dy)
        if (dist < deadZonePx) {
            highlighted = null
        } else {
            // Selection tracks the finger only inside the ring; beyond the
            // pills' outer edge it stays frozen so flicking through an item
            // keeps it selected no matter where the finger ends up.
            if (dist <= outerRadiusPx) {
                highlighted = itemAt(dx, dy)
            }
            val item = highlighted
            if (item != null && item.childArcId != null && dist >= outerRadiusPx &&
                !itemsByArc[item.childArcId].isNullOrEmpty()
            ) {
                // Trigger-through: container shortcuts fire without a lift.
                item.binding?.let(fireBinding)
                currentArcId = item.childArcId
                center.set(x, y)
                highlighted = null
            }
        }
        v.invalidate()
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
        private val icons = HashMap<Long, Bitmap>()
        private val emojiIcons = HashMap<Long, String>()
        private val point = PointF()
        private val iconRect = RectF()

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
            canvas.drawCircle(center.x, center.y, 7 * density, centerPaint)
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
                    invalidate()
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
        private const val D = 0.70710677f
        val SLOT_DX = floatArrayOf(0f, D, 1f, D, 0f, -D, -1f, -D)
        val SLOT_DY = floatArrayOf(-1f, -D, 0f, D, 1f, D, 0f, -D)
        val MIRROR = intArrayOf(0, 7, 6, 5, 4, 3, 2, 1)
    }
}
