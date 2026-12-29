package blue.steen.categoryshortcutlauncher.keys

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.util.UUID

/**
 * A context's icon is stored in one TEXT column: either an emoji, or
 * "file:<name>" naming a downscaled PNG copied into app-private storage
 * (filesDir/context_icons). Copying at pick time means no persisted URI
 * grants, and the accessibility service can read the file directly.
 */
object ContextIcons {

    private const val FILE_PREFIX = "file:"
    private const val DIR = "context_icons"
    private const val MAX_DIMENSION = 256

    fun isFile(icon: String?): Boolean = icon?.startsWith(FILE_PREFIX) == true

    /** Copies the picked image in, downscaled; returns the icon value or null. */
    fun import(context: Context, uri: Uri): String? = try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val maxSide = maxOf(info.size.width, info.size.height)
            if (maxSide > MAX_DIMENSION) {
                val scale = MAX_DIMENSION.toFloat() / maxSide
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1)
                )
            }
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FILE_PREFIX + file.name
    } catch (e: Exception) {
        null
    }

    /** Stores an already-decoded bitmap (e.g. from an icon pack), downscaled. */
    fun importBitmap(context: Context, bitmap: Bitmap): String? = try {
        val maxSide = maxOf(bitmap.width, bitmap.height)
        val scaled = if (maxSide > MAX_DIMENSION) {
            val scale = MAX_DIMENSION.toFloat() / maxSide
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * scale).toInt().coerceAtLeast(1),
                (bitmap.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        val file = File(dir, "${UUID.randomUUID()}.png")
        file.outputStream().use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
        FILE_PREFIX + file.name
    } catch (e: Exception) {
        null
    }

    fun bitmapFor(context: Context, icon: String): Bitmap? {
        if (!isFile(icon)) return null
        val file = File(File(context.filesDir, DIR), icon.removePrefix(FILE_PREFIX))
        return BitmapFactory.decodeFile(file.absolutePath)
    }

    /** The backing file's name for a "file:" icon; null for emoji/null. */
    fun fileName(icon: String?): String? =
        if (isFile(icon)) icon!!.removePrefix(FILE_PREFIX) else null

    /** Raw PNG bytes of a stored icon file (settings sync carries them along). */
    fun readFile(context: Context, name: String): ByteArray? = try {
        File(File(context.filesDir, DIR), File(name).name).takeIf { it.isFile }?.readBytes()
    } catch (e: Exception) {
        null
    }

    /** Stores icon bytes under [name] (only its last path segment is used). */
    fun writeFile(context: Context, name: String, bytes: ByteArray) {
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        File(dir, File(name).name).writeBytes(bytes)
    }

    fun deleteFile(context: Context, name: String) {
        File(File(context.filesDir, DIR), File(name).name).delete()
    }

    /** No-op for emoji/null; removes the backing file for "file:" icons. */
    fun delete(context: Context, icon: String?) {
        if (!isFile(icon)) return
        File(File(context.filesDir, DIR), icon!!.removePrefix(FILE_PREFIX)).delete()
    }
}
