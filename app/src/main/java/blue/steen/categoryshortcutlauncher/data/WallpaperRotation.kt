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
     * Turns whatever the user pasted — a board URL, a pin URL, a pin.it
     * short link (which may shorten either), or a bare "/user/board" path —
     * into the board's path ("/user/board"). A pin.it link is followed
     * through its redirect chain (Pinterest uses 308s, which
     * HttpURLConnection won't follow by itself) to see whether it lands on
     * a pin or a board; a pin page names its owning board in embedded
     * JSON. Null when nothing board-like can be found.
     */
    fun resolveBoardPath(input: String): String? {
        var trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("pin.it/")) {
            if (!trimmed.startsWith("http")) trimmed = "https://$trimmed"
            trimmed = finalUrl(trimmed) ?: return null
        }
        if (trimmed.contains("/pin/")) {
            return boardFromPinPage(trimmed)
        }
        // Board URL or bare path: the first two PATH segments — parse real
        // URLs properly so the host can't masquerade as a segment.
        val rawPath = when {
            trimmed.startsWith("http") ->
                runCatching { URL(trimmed).path }.getOrNull() ?: return null
            trimmed.startsWith("/") -> trimmed
            trimmed.contains("pinterest.") ->
                "/" + trimmed.substringAfter("pinterest.").substringAfter("/", "")
            else -> "/$trimmed"
        }
        val match = Regex("^/([^/?#\\s]+)/([^/?#\\s]+)").find(rawPath) ?: return null
        // A pasted pin path would have been handled above; reject the rest.
        if (match.groupValues[1] == "pin") return null
        return "/${match.groupValues[1]}/${match.groupValues[2]}"
    }

    /** Reads the owning board out of a pin page's embedded JSON. */
    private fun boardFromPinPage(pinUrl: String): String? {
        val html = try {
            httpGetText(pinUrl)
        } catch (e: Exception) {
            return null
        }
        return Regex("\"board\":\\{\"name\":[^}]*?\"url\":\"(/[^\"]+?)/?\"")
            .find(html)?.groupValues?.get(1)
    }

    /** Follows a redirect chain by hand (301/302/307/308 alike). */
    private fun finalUrl(start: String): String? {
        var current = start
        repeat(6) {
            val connection = try {
                URL(current).openConnection() as HttpURLConnection
            } catch (e: Exception) {
                return null
            }
            try {
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", USER_AGENT)
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                when (connection.responseCode) {
                    in 300..399 -> {
                        val location = connection.getHeaderField("Location")
                            ?: return null
                        current = URL(URL(current), location).toString()
                    }
                    in 200..299 -> return current
                    else -> return null
                }
            } catch (e: Exception) {
                return null
            } finally {
                connection.disconnect()
            }
        }
        return null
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

    /** The launcher-rendered wallpaper for the cover/compact screen. */
    fun coverFile(context: Context): java.io.File =
        java.io.File(java.io.File(context.filesDir, "wallpapers"), "cover.png")

    /** The main-screen rotation image, letterboxed by the launcher. */
    fun mainFile(context: Context): java.io.File =
        java.io.File(java.io.File(context.filesDir, "wallpapers"), "main.png")

    private fun saveTo(file: java.io.File, bitmap: Bitmap) {
        file.parentFile?.mkdirs()
        val tmp = java.io.File(file.parentFile, "${file.name}.tmp")
        tmp.outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 95, it)
        }
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    /**
     * One rotation across the configured surfaces: the main board sets the
     * system wallpaper (what the launcher and lock screen show), and the
     * cover board — Android has only one system wallpaper — is rendered to
     * a file the launcher draws itself on compact screens. Throws with a
     * human-readable message when nothing could be rotated. Runs regardless
     * of the enabled flag so "Rotate now" always works.
     */
    fun rotate(context: Context): String {
        val repo = LauncherRepository.get(context)
        var config = repo.wallpaperRotation.value
        if (config.boardUrl.isBlank() && config.coverBoardUrl.isBlank()) {
            throw IllegalStateException("no Pinterest board configured")
        }

        if (config.boardUrl.isNotBlank()) {
            var board = config.boardPath
            if (board.isBlank()) {
                board = resolveBoardPath(config.boardUrl)
                    ?: throw IllegalStateException("couldn't find a board at that link")
                config = config.copy(boardPath = board)
                repo.setWallpaperRotation(config)
            }
            val pick = pickPin(board, repo.lastWallpaperUrl)
            val bitmap = downloadBest(pick)
            val manager = WallpaperManager.getInstance(context)
            val flags = WallpaperManager.FLAG_SYSTEM or
                (if (config.applyToLock) WallpaperManager.FLAG_LOCK else 0)
            val setId = manager.setBitmap(bitmap, null, true, flags)
            // The launcher letterboxes this file itself (the system
            // wallpaper is center-cropped); the recorded id tells it the
            // rotation still owns the wallpaper.
            saveTo(mainFile(context), bitmap)
            repo.mainWallpaperSetId = setId
            repo.bumpMainWallpaperVersion()
            repo.lastWallpaperUrl = pick
        }

        if (config.coverBoardUrl.isNotBlank()) {
            var board = config.coverBoardPath
            if (board.isBlank()) {
                board = resolveBoardPath(config.coverBoardUrl)
                    ?: throw IllegalStateException(
                        "couldn't find a board at the cover-screen link"
                    )
                config = config.copy(coverBoardPath = board)
                repo.setWallpaperRotation(config)
            }
            val pick = pickPin(board, repo.lastCoverWallpaperUrl)
            val bitmap = downloadBest(pick)
            saveTo(coverFile(context), bitmap)
            repo.lastCoverWallpaperUrl = pick
            repo.bumpCoverWallpaperVersion()
        }

        return "ok"
    }

    private fun pickPin(boardPath: String, avoid: String?): String {
        val pins = fetchPinImageUrls(boardPath)
        if (pins.isEmpty()) {
            throw IllegalStateException("the board's feed has no pins")
        }
        return pins.filterNot { it == avoid }.ifEmpty { pins }.random()
    }

    /**
     * The feed carries thumbnails; prefer the original upload, then a
     * large render, then whatever the feed had.
     */
    private fun downloadBest(pick: String): Bitmap =
        downloadBitmap(resized(pick, "originals"))
            ?: downloadBitmap(resized(pick, "736x"))
            ?: downloadBitmap(pick)
            ?: throw IllegalStateException("couldn't download the image")

    /** Keeps the periodic job in step with the config. */
    fun syncSchedule(context: Context, config: LauncherRepository.WallpaperRotationConfig) {
        val workManager = WorkManager.getInstance(context)
        if (!config.enabled ||
            (config.boardUrl.isBlank() && config.coverBoardUrl.isBlank())
        ) {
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
