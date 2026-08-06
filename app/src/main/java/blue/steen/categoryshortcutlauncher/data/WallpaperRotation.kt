package blue.steen.categoryshortcutlauncher.data

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Intermittent wallpapers from a public Pinterest board. The board's RSS
 * feed (its ~25 most recent pins) is the pool; each rotation picks a
 * random pin (avoiding an immediate repeat), downloads the full-size
 * image, and sets it as the system wallpaper — the surface the
 * homescreen renders. Scheduling is a WorkManager periodic job, so it
 * survives reboots and needs no running service.
 */
object WallpaperRotation {

    private const val WORK_NAME = "wallpaper-rotation"
    private const val USER_AGENT =
        "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/124.0 Safari/537.36"

    /**
     * Turns whatever the user pasted — a board URL, a pin URL, or a bare
     * "/user/board" path — into the board's path ("/user/board").
     * Resolving a pin fetches its page and reads the owning board out of
     * the embedded JSON. Null when nothing board-like can be found.
     */
    fun resolveBoardPath(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("/pin/")) {
            val html = try {
                httpGetText(trimmed)
            } catch (e: Exception) {
                return null
            }
            val match = Regex("\"board\":\\{\"name\":[^}]*?\"url\":\"(/[^\"]+?)/?\"")
                .find(html)
            return match?.groupValues?.get(1)
        }
        // Board URL or bare path: the first two path segments.
        val path = Regex("(?:pinterest\\.[a-z.]+)?(/[^/?#\\s]+/[^/?#\\s]+)")
            .find(trimmed)?.groupValues?.get(1) ?: return null
        // A pasted pin path would have matched above; reject obvious non-boards.
        if (path.startsWith("/pin/")) return null
        return path
    }

    /** The distinct pin image URLs in the board's RSS feed. */
    fun fetchPinImageUrls(boardPath: String): List<String> {
        val rss = httpGetText("https://www.pinterest.com$boardPath.rss")
        return Regex("https://i\\.pinimg\\.com/[0-9a-z]+x?/[a-f0-9/]+\\.(?:jpg|jpeg|png|webp)")
            .findAll(rss)
            .map { it.value }
            .distinct()
            .toList()
    }

    /**
     * One rotation: pick, download, set. Returns the chosen image URL;
     * throws with a human-readable message on failure. Runs regardless of
     * the enabled flag so "Rotate now" always works.
     */
    fun rotate(context: Context): String {
        val repo = LauncherRepository.get(context)
        val config = repo.wallpaperRotation.value
        if (config.boardUrl.isBlank()) {
            throw IllegalStateException("no Pinterest board configured")
        }
        var board = config.boardPath
        if (board.isBlank()) {
            board = resolveBoardPath(config.boardUrl)
                ?: throw IllegalStateException("couldn't find a board at that link")
            repo.setWallpaperRotation(config.copy(boardPath = board))
        }
        val pins = fetchPinImageUrls(board)
        if (pins.isEmpty()) {
            throw IllegalStateException("the board's feed has no pins")
        }
        val last = repo.lastWallpaperUrl
        val pick = pins.filterNot { it == last }.ifEmpty { pins }.random()
        // The feed carries thumbnails; prefer the original upload, then a
        // large render, then whatever the feed had.
        val bitmap = downloadBitmap(resized(pick, "originals"))
            ?: downloadBitmap(resized(pick, "736x"))
            ?: downloadBitmap(pick)
            ?: throw IllegalStateException("couldn't download the image")
        val manager = WallpaperManager.getInstance(context)
        val flags = WallpaperManager.FLAG_SYSTEM or
            (if (config.applyToLock) WallpaperManager.FLAG_LOCK else 0)
        manager.setBitmap(bitmap, null, true, flags)
        repo.lastWallpaperUrl = pick
        return pick
    }

    /** Keeps the periodic job in step with the config. */
    fun syncSchedule(context: Context, config: LauncherRepository.WallpaperRotationConfig) {
        val workManager = WorkManager.getInstance(context)
        if (!config.enabled || config.boardUrl.isBlank()) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (config.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()
        val request = PeriodicWorkRequestBuilder<RotateWorker>(
            config.intervalMinutes.toLong().coerceAtLeast(15), TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    class RotateWorker(
        context: Context,
        params: WorkerParameters
    ) : CoroutineWorker(context, params) {
        override suspend fun doWork(): Result {
            // A failed cycle (offline, feed hiccup) just waits for the next
            // period rather than retry-storming.
            runCatching { rotate(applicationContext) }
            return Result.success()
        }
    }

    private fun resized(url: String, size: String): String =
        url.replaceFirst(Regex("pinimg\\.com/[0-9a-z]+x?/"), "pinimg.com/$size/")

    private fun httpGetText(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        return try {
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("HTTP ${connection.responseCode} from Pinterest")
            }
            connection.inputStream.bufferedReader().readText()
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadBitmap(url: String): Bitmap? {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (e: Exception) {
            return null
        }
        return try {
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            if (connection.responseCode != 200) return null
            connection.inputStream.use { BitmapFactory.decodeStream(it) }
        } catch (e: Exception) {
            null
        } finally {
            connection.disconnect()
        }
    }
}
