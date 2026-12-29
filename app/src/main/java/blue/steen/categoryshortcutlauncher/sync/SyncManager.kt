package blue.steen.categoryshortcutlauncher.sync

import android.content.Context
import android.os.Build
import android.util.Log
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** How the user settles a section that changed on both sides. */
enum class SyncResolution { KEEP_THIS_DEVICE, USE_DROPBOX }

data class SyncConflict(
    val section: SyncSection,
    /** Device that last uploaded the section, and when (epoch ms). */
    val remoteDevice: String,
    val remoteUpdatedAt: Long
)

sealed interface SyncResult {
    /** Finished; the sections taken from and sent to Dropbox. */
    data class Done(val pulled: List<SyncSection>, val pushed: List<SyncSection>) : SyncResult

    /** Nothing was changed anywhere: these sections need the user's call first. */
    data class NeedsResolution(val conflicts: List<SyncConflict>) : SyncResult

    data class Failed(val message: String) : SyncResult
}

/**
 * Settings sync between devices through one JSON file in the app's
 * Dropbox folder. The file holds every [SyncSection] independently, each
 * with a version counter; a device only reads and writes the sections it
 * has switched on and leaves the others in the file untouched.
 *
 * Per section it is whole-section, newest-wins: a device remembers the
 * version it last saw and a hash of what it had then, so on the next sync
 * it can tell which side changed (see [decideSync]).
 */
class SyncManager private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("settings_sync", Context.MODE_PRIVATE)
    private val snapshot = SyncSnapshot(appContext)
    val dropbox = DropboxClient(appContext)
    private val mutex = Mutex()

    private val _enabled = MutableStateFlow(
        SyncSection.entries.filterTo(LinkedHashSet()) { prefs.getBoolean(PREF_ENABLED + it.key, true) }
            as Set<SyncSection>
    )
    val enabledSections: StateFlow<Set<SyncSection>> = _enabled

    fun setSectionEnabled(section: SyncSection, enabled: Boolean) {
        var next = if (enabled) _enabled.value + section else _enabled.value - section
        // Arc slots hold shortcuts: circle items cannot sync without them.
        if (SyncSection.SHORTCUTS !in next) next = next - SyncSection.CIRCLES
        val editor = prefs.edit()
        SyncSection.entries.forEach { editor.putBoolean(PREF_ENABLED + it.key, it in next) }
        editor.apply()
        _enabled.value = next
    }

    /** One line about the last sync, for the settings screen. */
    private val _status = MutableStateFlow(prefs.getString(PREF_STATUS, null))
    val lastStatus: StateFlow<String?> = _status

    val lastSyncTime: Long get() = prefs.getLong(PREF_LAST_TIME, 0)

    /** Forgets what was synced, e.g. after signing out of Dropbox. */
    fun resetState() {
        val editor = prefs.edit()
        SyncSection.entries.forEach {
            editor.remove(PREF_HASH + it.key).remove(PREF_VERSION + it.key)
        }
        editor.remove(PREF_STATUS).remove(PREF_LAST_TIME).apply()
        _status.value = null
    }

    suspend fun sync(resolutions: Map<SyncSection, SyncResolution> = emptyMap()): SyncResult =
        mutex.withLock {
            try {
                runSync(resolutions)
            } catch (e: DropboxConflictException) {
                SyncResult.Failed("Another device synced at the same moment — sync again")
            } catch (e: DropboxException) {
                SyncResult.Failed(e.message ?: "Dropbox error")
            } catch (e: Exception) {
                Log.w(TAG, "sync failed", e)
                SyncResult.Failed("Sync failed: ${e.message ?: e.javaClass.simpleName}")
            }.also { result ->
                if (result is SyncResult.Failed) setStatus(result.message)
            }
        }

    private suspend fun runSync(resolutions: Map<SyncSection, SyncResolution>): SyncResult {
        val enabled = SyncSection.entries.filter { it in _enabled.value }
        if (enabled.isEmpty()) return SyncResult.Failed("No sections are switched on")

        val download = dropbox.download(FILE_PATH)
        val file = download?.let { JSONObject(it.bytes.toString(Charsets.UTF_8)) } ?: JSONObject()
        if (file.optInt("format", FORMAT) > FORMAT) {
            return SyncResult.Failed("The Dropbox copy was written by a newer version of the app — update this device first")
        }
        val remoteSections = file.optJSONObject("sections") ?: JSONObject()

        // Decide every section before touching anything.
        val pulls = mutableListOf<SyncSection>()
        val pushes = mutableSetOf<SyncSection>()
        val conflicts = mutableListOf<SyncConflict>()
        for (section in enabled) {
            val remote = remoteSections.optJSONObject(section.key)
            val decision = decideSync(
                localHash = hash(snapshot.export(section)),
                lastHash = prefs.getString(PREF_HASH + section.key, null),
                remoteVersion = remote?.getLong("version"),
                lastVersion = prefs.getLong(PREF_VERSION + section.key, 0),
                remoteHash = remote?.optString("hash")
            )
            when (decision) {
                SyncDecision.NONE -> Unit
                SyncDecision.PUSH -> pushes += section
                SyncDecision.PULL -> pulls += section
                SyncDecision.CONFLICT -> when (resolutions[section]) {
                    SyncResolution.KEEP_THIS_DEVICE -> pushes += section
                    SyncResolution.USE_DROPBOX -> pulls += section
                    null -> conflicts += SyncConflict(
                        section,
                        remote?.optString("device").orEmpty().ifEmpty { "another device" },
                        remote?.optLong("updatedAt") ?: 0
                    )
                }
            }
        }
        if (conflicts.isNotEmpty()) return SyncResult.NeedsResolution(conflicts)

        // Before anything here is replaced, park this device's copy of it
        // in Dropbox (backups/ in the app folder). No backup, no overwrite.
        if (pulls.isNotEmpty()) {
            val replaced = JSONObject()
            pulls.forEach { replaced.put(it.key, snapshot.export(it)) }
            val backup = JSONObject()
                .put("format", FORMAT)
                .put("device", deviceName())
                .put("takenAt", System.currentTimeMillis())
                .put("sections", replaced)
            val slug = deviceName().replace(Regex("[^A-Za-z0-9]+"), "-").trim('-')
            dropbox.upload(
                "/backups/$slug-${System.currentTimeMillis()}.json",
                backup.toString().toByteArray(Charsets.UTF_8),
                null
            )
        }

        // Take what Dropbox has newer.
        val keySections = pulls.filter { it != SyncSection.HOME }
        if (keySections.isNotEmpty()) {
            snapshot.applyKeys(keySections.associateWith { remoteSections.getJSONObject(it.key).getJSONObject("data") })
        }
        if (SyncSection.HOME in pulls) {
            snapshot.applyHome(remoteSections.getJSONObject(SyncSection.HOME.key).getJSONObject("data"))
        }

        // Send what this device has newer. Sections that were neither
        // pulled nor due can still have shifted (a pull re-points their
        // references): the hash decides.
        val localNow = enabled.associateWith { snapshot.export(it) }
        val hashesNow = localNow.mapValues { hash(it.value) }
        val newVersions = HashMap<SyncSection, Long>()
        val now = System.currentTimeMillis()
        // What was received is already true on this device: remember it
        // before the upload, which can still fail and be retried.
        if (pulls.isNotEmpty()) {
            val received = prefs.edit()
            for (section in pulls) {
                received.putString(PREF_HASH + section.key, hashesNow[section])
                received.putLong(PREF_VERSION + section.key, remoteSections.getJSONObject(section.key).getLong("version"))
            }
            received.apply()
        }
        for (section in enabled) {
            if (section in pulls) continue
            val remote = remoteSections.optJSONObject(section.key)
            val unchanged = hashesNow[section] == prefs.getString(PREF_HASH + section.key, null)
            if (section !in pushes && unchanged && remote != null) continue
            val version = (remote?.getLong("version") ?: 0) + 1
            remoteSections.put(
                section.key,
                JSONObject()
                    .put("version", version)
                    .put("updatedAt", now)
                    .put("device", deviceName())
                    .put("hash", hashesNow[section])
                    .put("data", localNow[section])
            )
            newVersions[section] = version
        }
        if (newVersions.isNotEmpty()) {
            file.put("format", FORMAT).put("sections", remoteSections)
            dropbox.upload(FILE_PATH, file.toString().toByteArray(Charsets.UTF_8), download?.rev)
        }

        // Only now is the new state true on both sides: remember it.
        val editor = prefs.edit()
        for (section in enabled) {
            val version = newVersions[section]
                ?: remoteSections.optJSONObject(section.key)?.getLong("version") ?: 0
            editor.putString(PREF_HASH + section.key, hashesNow[section])
            editor.putLong(PREF_VERSION + section.key, version)
        }
        editor.putLong(PREF_LAST_TIME, now).apply()

        val pushed = enabled.filter { it in newVersions }
        setStatus(
            when {
                pulls.isEmpty() && pushed.isEmpty() -> "Already up to date"
                else -> listOfNotNull(
                    pulls.takeIf { it.isNotEmpty() }?.let { "Received: " + it.joinToString { s -> s.title } },
                    pushed.takeIf { it.isNotEmpty() }?.let { "Sent: " + it.joinToString { s -> s.title } }
                ).joinToString(" · ")
            }
        )
        return SyncResult.Done(pulls, pushed)
    }

    private fun setStatus(text: String) {
        prefs.edit().putString(PREF_STATUS, text).apply()
        _status.value = text
    }

    private fun hash(data: JSONObject): String =
        MessageDigest.getInstance("SHA-256").digest(data.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun deviceName(): String =
        listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }
            .joinToString(" ").ifEmpty { "Android device" }

    companion object {
        private const val TAG = "SyncManager"
        private const val FORMAT = 1
        private const val FILE_PATH = "/launcher-sync.json"
        private const val PREF_ENABLED = "enabled_"
        private const val PREF_HASH = "hash_"
        private const val PREF_VERSION = "version_"
        private const val PREF_STATUS = "last_status"
        private const val PREF_LAST_TIME = "last_time"

        @Volatile
        private var instance: SyncManager? = null

        fun get(context: Context): SyncManager =
            instance ?: synchronized(this) {
                instance ?: SyncManager(context).also { instance = it }
            }
    }
}
