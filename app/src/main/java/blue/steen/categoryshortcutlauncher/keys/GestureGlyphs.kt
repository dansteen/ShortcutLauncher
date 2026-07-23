package blue.steen.categoryshortcutlauncher.keys

import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Drawn-glyph gesture matching, in the $1 unistroke recognizer family
 * (Wobbrock et al.). Deviations from classic $1, both deliberate:
 *
 *  - scaling preserves aspect ratio (classic $1 stretches to a square,
 *    which makes near-straight strokes explode into noise), and
 *  - rotation is only *tolerated* within a small range instead of fully
 *    normalized away, so orientation-distinct glyphs (N vs Z, up-flick vs
 *    down-flick) stay distinguishable.
 *
 * Stored gestures are already resampled + normalized; [serialize] them at
 * record time and match raw strokes with [bestMatch].
 */
object GestureGlyphs {

    /** Minimum score for a stroke to fire a shortcut. */
    const val MATCH_THRESHOLD = 0.78f

    /** Best match must beat other shortcuts' scores by this much. */
    const val MATCH_MARGIN = 0.04f

    private const val POINTS = 64
    private const val SIZE = 250f
    private val TOLERATED_ANGLES = floatArrayOf(-0.26f, 0f, 0.26f) // ~±15°

    data class Point(val x: Float, val y: Float)

    /** Resample + normalize a raw stroke into template space. */
    fun normalize(raw: List<Point>): List<Point> {
        if (raw.size < 2) return emptyList()
        val resampled = resample(raw)
        val scaled = scale(resampled)
        return translateToOrigin(scaled)
    }

    fun serialize(normalized: List<Point>): String =
        normalized.joinToString(";") {
            String.format(Locale.US, "%.1f:%.1f", it.x, it.y)
        }

    fun deserialize(value: String): List<Point> = try {
        value.split(";").map {
            val (x, y) = it.split(":")
            Point(x.toFloat(), y.toFloat())
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Total path length of a raw stroke, for reject-as-accidental checks. */
    fun pathLength(points: List<Point>): Float {
        var length = 0f
        for (i in 1 until points.size) {
            length += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        }
        return length
    }

    data class Match(val binding: KeyBindingEntity, val score: Float)

    /**
     * Scores [stroke] (raw screen points) against candidates (shortcut +
     * its library stroke), returning matches sorted best-first. With
     * [includeMirrored], the horizontal mirror of the stroke also counts —
     * so a glyph recorded right-handed works drawn from the left edge.
     */
    fun rank(
        stroke: List<Point>,
        candidates: List<Pair<KeyBindingEntity, String>>,
        includeMirrored: Boolean
    ): List<Match> {
        val normalized = normalize(stroke)
        if (normalized.isEmpty()) return emptyList()
        val mirrored = if (includeMirrored) {
            normalize(stroke.map { Point(-it.x, it.y) })
        } else {
            null
        }
        return candidates.mapNotNull { (binding, strokeText) ->
            val template = deserialize(strokeText)
            if (template.size < 2) return@mapNotNull null
            var best = score(normalized, template)
            mirrored?.let { best = maxOf(best, score(it, template)) }
            Match(binding, best)
        }.sortedByDescending { it.score }
    }

    /**
     * Score of one serialized (normalized) stroke against another — used by
     * the editor's Test mode. Mirroring is applied to the sample, matching
     * runtime behavior.
     */
    fun compareStrokes(sample: String, template: String, includeMirrored: Boolean): Float {
        val a = deserialize(sample)
        val b = deserialize(template)
        if (a.size < 2 || b.size < 2) return 0f
        var best = score(a, b)
        if (includeMirrored) {
            best = maxOf(best, score(a.map { Point(-it.x, it.y) }, b))
        }
        return best
    }

    private fun score(a: List<Point>, b: List<Point>): Float {
        var best = Float.MAX_VALUE
        for (angle in TOLERATED_ANGLES) {
            val d = pathDistance(rotate(a, angle), b)
            if (d < best) best = d
        }
        val halfDiagonal = 0.5f * sqrt(2f) * SIZE
        return (1f - best / halfDiagonal).coerceIn(0f, 1f)
    }

    private fun pathDistance(a: List<Point>, b: List<Point>): Float {
        val n = minOf(a.size, b.size)
        if (n == 0) return Float.MAX_VALUE
        var total = 0f
        for (i in 0 until n) {
            total += hypot(a[i].x - b[i].x, a[i].y - b[i].y)
        }
        return total / n
    }

    private fun resample(points: List<Point>): List<Point> {
        val interval = pathLength(points) / (POINTS - 1)
        if (interval <= 0f) return emptyList()
        val result = mutableListOf(points.first())
        var accumulated = 0f
        var previous = points.first()
        var i = 1
        while (i < points.size) {
            val current = points[i]
            val segment = hypot(current.x - previous.x, current.y - previous.y)
            if (accumulated + segment >= interval && segment > 0f) {
                val t = (interval - accumulated) / segment
                val q = Point(
                    previous.x + t * (current.x - previous.x),
                    previous.y + t * (current.y - previous.y)
                )
                result.add(q)
                previous = q
                accumulated = 0f
            } else {
                accumulated += segment
                previous = current
                i++
            }
        }
        while (result.size < POINTS) result.add(points.last())
        return result.take(POINTS)
    }

    private fun scale(points: List<Point>): List<Point> {
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        points.forEach {
            if (it.x < minX) minX = it.x
            if (it.y < minY) minY = it.y
            if (it.x > maxX) maxX = it.x
            if (it.y > maxY) maxY = it.y
        }
        // Uniform scale by the larger side keeps straight lines sane.
        val span = max(maxX - minX, maxY - minY)
        if (span <= 0f) return points
        val factor = SIZE / span
        return points.map { Point((it.x - minX) * factor, (it.y - minY) * factor) }
    }

    private fun translateToOrigin(points: List<Point>): List<Point> {
        val cx = points.map { it.x }.average().toFloat()
        val cy = points.map { it.y }.average().toFloat()
        return points.map { Point(it.x - cx, it.y - cy) }
    }

    private fun rotate(points: List<Point>, angle: Float): List<Point> {
        if (angle == 0f) return points
        val c = cos(angle)
        val s = sin(angle)
        return points.map { Point(it.x * c - it.y * s, it.x * s + it.y * c) }
    }
}
