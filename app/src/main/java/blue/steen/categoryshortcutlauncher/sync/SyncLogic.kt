package blue.steen.categoryshortcutlauncher.sync

/**
 * The independently syncable parts of the launcher's configuration. Each
 * device chooses which ones it takes part in; everything else (handle and
 * strip placement, sizes, behavior toggles, wallpaper) stays per-device.
 */
enum class SyncSection(val key: String, val title: String, val description: String) {
    SHORTCUTS(
        "shortcuts", "Shortcuts",
        "Key combos, contexts, and each shortcut's actions"
    ),
    GESTURES(
        "gestures", "Gestures",
        "The library of drawn glyphs"
    ),
    CIRCLES(
        "circles", "Circle items",
        "Launch arcs and the shortcut in each slot (needs Shortcuts)"
    ),
    HOME(
        "home", "Homescreen layout",
        "Sections, their order and icons, and which section each app is in"
    );

    companion object {
        fun fromKey(key: String): SyncSection? = entries.firstOrNull { it.key == key }
    }
}

enum class SyncDecision { NONE, PUSH, PULL, CONFLICT }

/**
 * What to do with one section, whole-section and newest-wins:
 * - [localHash] is the hash of this device's current export, [lastHash]
 *   the hash recorded at its last sync (null: never synced);
 * - [remoteVersion] is the section's counter in the Dropbox file (null:
 *   nobody has uploaded it yet), [lastVersion] the counter seen at the
 *   last sync.
 * Changed on one side only: that side wins. Changed on both: a conflict
 * the user settles, unless both sides happen to hold identical content.
 */
internal fun decideSync(
    localHash: String,
    lastHash: String?,
    remoteVersion: Long?,
    lastVersion: Long,
    remoteHash: String?
): SyncDecision {
    if (remoteVersion == null) return SyncDecision.PUSH
    val localChanged = lastHash == null || localHash != lastHash
    val remoteChanged = remoteVersion != lastVersion
    return when {
        !localChanged && !remoteChanged -> SyncDecision.NONE
        localChanged && !remoteChanged -> SyncDecision.PUSH
        !localChanged -> SyncDecision.PULL
        localHash == remoteHash -> SyncDecision.NONE
        else -> SyncDecision.CONFLICT
    }
}

/**
 * Re-points a reference at a row of a table that was (or may have been)
 * replaced. Row ids are per-device, so across sections a reference is
 * carried by the target's name: [wantedName] is what the referring side
 * called its target. Devices that sync everything share one id space, so
 * the same id with the same name is preferred (which also keeps
 * duplicate names apart); otherwise the first row with that name wins.
 * Null when nothing here has the name.
 */
internal fun resolveReference(
    id: Long,
    wantedName: String?,
    currentNamesById: Map<Long, String>
): Long? {
    wantedName ?: return null
    if (currentNamesById[id] == wantedName) return id
    return currentNamesById.entries
        .filter { it.value == wantedName }
        .minByOrNull { it.key }
        ?.key
}
