package blue.steen.categoryshortcutlauncher.sync

import android.content.Context
import android.util.Base64
import androidx.room.withTransaction
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.data.RegionKind
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.BindingActionEntity
import blue.steen.categoryshortcutlauncher.keys.ContextIcons
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.KeyActionType
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns each [SyncSection] into JSON and back.
 *
 * A section is exported whole and applied whole. The three key sections
 * reference each other by row id (a shortcut's gesture, a "show arc"
 * action's arc, an arc slot's shortcut), and ids are per-device, so every
 * export also names what it points at; on import — and for rows that stay
 * behind while the table they point into is replaced — references are
 * re-pointed by those names (see [resolveReference]). A device that syncs
 * all sections gets the tables verbatim, ids included.
 *
 * The homescreen is merged rather than replaced: apps exist per device,
 * so only the apps both sides have are moved, and a device's own extra
 * apps stay where they are.
 */
class SyncSnapshot(context: Context) {

    private val appContext = context.applicationContext
    private val db = LauncherDatabase.get(appContext)
    private val dao = db.syncDao()
    private val keyDao = db.keyDao()
    private val launcherDao = db.launcherDao()

    // ---------------------------------------------------------------- export

    suspend fun export(section: SyncSection): JSONObject = when (section) {
        SyncSection.GESTURES -> exportGestures()
        SyncSection.SHORTCUTS -> exportShortcuts()
        SyncSection.CIRCLES -> exportCircles()
        SyncSection.HOME -> exportHome()
    }

    private suspend fun exportGestures(): JSONObject =
        JSONObject().put("gestures", JSONArray(dao.gestures().map { it.toJson() }))

    private suspend fun exportShortcuts(): JSONObject {
        val contexts = dao.contexts()
        val bindings = dao.bindings()
        val actions = dao.actions()
        val gesturesById = dao.gestures().associateBy { it.id }
        val arcsById = dao.arcs().associateBy { it.id }

        // The gestures and arcs these shortcuts point at travel along (in
        // full for gestures, as a shell for arcs), so a device that does
        // not sync those sections can still give every reference a target.
        val gestureRefs = JSONObject()
        bindings.mapNotNull { it.gestureId }.distinct().sorted().forEach { id ->
            gesturesById[id]?.let { gestureRefs.put(id.toString(), it.toJson()) }
        }
        val arcRefs = JSONObject()
        actions.filter { it.actionType == KeyActionType.SHOW_ARC }
            .mapNotNull { it.argument?.toLongOrNull() }.distinct().sorted().forEach { id ->
                arcsById[id]?.let { arcRefs.put(id.toString(), it.toJson()) }
            }

        return JSONObject()
            .put("contexts", JSONArray(contexts.map { it.toJson() }))
            .put("bindings", JSONArray(bindings.map { it.toJson() }))
            .put("actions", JSONArray(actions.map { it.toJson() }))
            .put("gestureRefs", gestureRefs)
            .put("arcRefs", arcRefs)
            .put("icons", iconFiles(contexts.map { it.icon } + bindings.map { it.icon }))
    }

    private suspend fun exportCircles(): JSONObject {
        val items = dao.arcItems()
        val keys = bindingKeys(dao.bindings(), dao.contexts())
        val bindingKeys = JSONObject()
        items.mapNotNull { it.bindingId }.distinct().sorted().forEach { id ->
            keys[id]?.let { bindingKeys.put(id.toString(), it) }
        }
        return JSONObject()
            .put("arcs", JSONArray(dao.arcs().map { it.toJson() }))
            .put("items", JSONArray(items.map { it.toJson() }))
            .put("bindingKeys", bindingKeys)
    }

    private suspend fun exportHome(): JSONObject {
        val regions = dao.regions()
        val keyById = regions.associate { it.id to it.categoryKey }
        val items = dao.items().mapNotNull { item ->
            val regionKey = keyById[item.regionId] ?: return@mapNotNull null
            JSONObject()
                .put("kind", item.kind)
                .put("packageName", item.packageName)
                .put("className", item.className)
                .put("shortcutId", item.shortcutId)
                .put("regionKey", regionKey)
                .put("sortOrder", item.sortOrder)
                .put("manuallyPlaced", item.manuallyPlaced)
                // An app's label is the installed app's own (it follows the
                // device's language); only a pinned shortcut's is ours.
                .apply { if (item.kind == ItemKind.SHORTCUT) put("label", item.label) }
        }
        return JSONObject()
            .put("regions", JSONArray(regions.map { region ->
                JSONObject()
                    .put("categoryKey", region.categoryKey)
                    .put("label", region.label)
                    .put("sortOrder", region.sortOrder)
                    .put("kind", region.kind)
                    .put("widthUnits", region.widthUnits)
                    .putOpt("icon", region.icon)
            }))
            .put("items", JSONArray(items))
            .put("icons", iconFiles(regions.map { it.icon }))
    }

    /** name -> base64 PNG for every "file:" icon among [icons]. */
    private fun iconFiles(icons: List<String?>): JSONObject {
        val out = JSONObject()
        icons.mapNotNull { ContextIcons.fileName(it) }.distinct().sorted().forEach { name ->
            ContextIcons.readFile(appContext, name)?.let {
                out.put(name, Base64.encodeToString(it, Base64.NO_WRAP))
            }
        }
        return out
    }

    private fun writeIconFiles(data: JSONObject) {
        val icons = data.optJSONObject("icons") ?: return
        icons.keys().forEach { name ->
            runCatching {
                ContextIcons.writeFile(appContext, name, Base64.decode(icons.getString(name), Base64.NO_WRAP))
            }
        }
    }

    /** Icon files of rows that were replaced and that nothing uses anymore. */
    private suspend fun deleteUnusedIconFiles(before: Collection<String?>) {
        val used = (dao.contexts().map { it.icon } + dao.bindings().map { it.icon } +
            dao.regions().map { it.icon }).mapNotNullTo(HashSet()) { ContextIcons.fileName(it) }
        before.mapNotNull { ContextIcons.fileName(it) }.distinct()
            .filter { it !in used }
            .forEach { ContextIcons.deleteFile(appContext, it) }
    }

    // ------------------------------------------------- import: key sections

    /**
     * Applies downloaded data for any of [SyncSection.GESTURES],
     * [SyncSection.SHORTCUTS] and [SyncSection.CIRCLES] together, in one
     * transaction, then re-points every reference that crosses into or out
     * of a replaced table.
     */
    suspend fun applyKeys(remote: Map<SyncSection, JSONObject>) {
        val g = remote[SyncSection.GESTURES]
        val s = remote[SyncSection.SHORTCUTS]
        val c = remote[SyncSection.CIRCLES]
        if (g == null && s == null && c == null) return
        s?.let { writeIconFiles(it) }

        var preContextNames: Map<Long, String> = emptyMap()
        var preArcNames: Map<Long, String> = emptyMap()
        var preIcons: List<String?> = emptyList()

        db.withTransaction {
            val preContexts = dao.contexts()
            val preBindings = dao.bindings()
            val preGestureNames = dao.gestures().associate { it.id to it.name }
            preArcNames = dao.arcs().associate { it.id to it.name }
            preContextNames = preContexts.associate { it.id to it.name }
            val preBindingKeys = bindingKeys(preBindings, preContexts)
            if (s != null) preIcons = preContexts.map { it.icon } + preBindings.map { it.icon }

            // 1. Replace the tables of every section being applied.
            if (g != null) {
                dao.clearGestures()
                dao.insertGestures(g.rows("gestures").map { it.toGesture() })
            }
            if (s != null) {
                dao.clearActions()
                dao.clearBindings()
                dao.clearContexts()
                dao.insertContexts(s.rows("contexts").map { it.toContext() })
                dao.insertBindings(s.rows("bindings").map { it.toBinding() })
                dao.insertActions(s.rows("actions").map { it.toAction() })
            }
            if (c != null) {
                dao.clearArcItems()
                dao.clearArcs()
                dao.insertArcs(c.rows("arcs").map { it.toArc() })
                dao.insertArcItems(c.rows("items").map { it.toArcItem() })
            }

            // 2. Shortcuts bring along the gestures and arcs they point at:
            // whatever this device has no namesake for is created.
            val sGestureRefs = s?.refs("gestureRefs").orEmpty()
            val sArcRefs = s?.refs("arcRefs").orEmpty()
            if (s != null) {
                val gestures = dao.gestures()
                val missingGestures = sGestureRefs.filter { (_, ref) ->
                    gestures.none { it.name == ref.getString("name") }
                }.entries.distinctBy { it.value.getString("name") }
                dao.insertGestures(missingGestures.map { (id, ref) ->
                    ref.toGesture().copy(id = if (gestures.none { it.id == id }) id else 0)
                })
                val arcs = dao.arcs()
                val missingArcs = sArcRefs.filter { (_, ref) ->
                    arcs.none { it.name == ref.getString("name") }
                }.entries.distinctBy { it.value.getString("name") }
                dao.insertArcs(missingArcs.map { (id, ref) ->
                    ref.toArc().copy(id = if (arcs.none { it.id == id }) id else 0)
                })
            }

            // 3. shortcut -> gesture
            if (s != null || g != null) {
                val current = dao.gestures().associate { it.id to it.name }
                dao.bindings().forEach { binding ->
                    val old = binding.gestureId ?: return@forEach
                    val name = if (s != null) sGestureRefs[old]?.getString("name") else preGestureNames[old]
                    val now = resolveReference(old, name, current)
                    if (now != old) dao.setBindingGesture(binding.id, now)
                }
            }

            // 4. "show arc" action -> arc. An action whose arc is gone goes
            // the way it does when an arc is deleted by hand.
            if (s != null || c != null) {
                val current = dao.arcs().associate { it.id to it.name }
                var dropped = false
                dao.actions().filter { it.actionType == KeyActionType.SHOW_ARC }.forEach { action ->
                    val old = action.argument?.toLongOrNull()
                    val name = old?.let { if (s != null) sArcRefs[it]?.getString("name") else preArcNames[it] }
                    val now = old?.let { resolveReference(it, name, current) }
                    when {
                        now == null -> {
                            dao.deleteAction(action.id)
                            dropped = true
                        }
                        now != old -> dao.setActionArgument(action.id, now.toString())
                    }
                }
                if (dropped) {
                    keyDao.deleteItemsForActionlessBindings()
                    keyDao.deleteActionlessBindings()
                }
            }

            // 5. arc slot -> shortcut
            if (s != null || c != null) {
                val current = bindingKeys(dao.bindings(), dao.contexts())
                val cKeys = c?.optJSONObject("bindingKeys")
                dao.arcItems().forEach { item ->
                    val old = item.bindingId ?: return@forEach
                    val key = if (c != null) cKeys?.optStringOrNull(old.toString()) else preBindingKeys[old]
                    val now = resolveReference(old, key, current)
                    when {
                        now == null -> dao.deleteArcItem(item.id)
                        now != old -> dao.setArcItemBinding(item.id, now)
                    }
                }
            }

            keyDao.deleteOrphanActions()
            keyDao.deleteOrphanArcItems()
        }

        // Per-device settings that point at replaced rows follow them too.
        val repo = KeyShortcutRepository.get(appContext)
        if (s != null) {
            val current = dao.contexts().associate { it.id to it.name }
            repo.activeContextId.value?.let { active ->
                val now = resolveReference(active, preContextNames[active], current)
                if (now != active) repo.activateContext(now)
            }
            val area = repo.gestureArea.value
            val triggers = area.triggers.map { trigger ->
                trigger.copy(contextIds = trigger.contextIds.mapNotNullTo(LinkedHashSet()) {
                    resolveReference(it, preContextNames[it], current)
                })
            }
            if (triggers != area.triggers) repo.setGestureArea(area.copy(triggers = triggers))
            deleteUnusedIconFiles(preIcons)
        }
        if (c != null) {
            val current = dao.arcs().associate { it.id to it.name }
            val area = repo.arcArea.value
            area.rootArcId?.let { root ->
                val now = resolveReference(root, preArcNames[root], current)
                if (now != root) repo.setArcArea(area.copy(rootArcId = now))
            }
        }
    }

    /**
     * A shortcut's cross-device identity for arc slots: its context's name
     * and its own label (ids are per-device, and a shortcut has no other
     * stable handle).
     */
    private fun bindingKeys(
        bindings: List<KeyBindingEntity>,
        contexts: List<KeyContextEntity>
    ): Map<Long, String> {
        val names = contexts.associate { it.id to it.name }
        return bindings.associate { binding ->
            binding.id to (binding.contextId?.let { names[it] } ?: "") + "\u001F" + binding.label
        }
    }

    // ---------------------------------------------------- import: homescreen

    suspend fun applyHome(data: JSONObject) {
        writeIconFiles(data)
        val preIcons = dao.regions().map { it.icon }
        LauncherRepository.get(appContext).withInventoryLock {
            db.withTransaction {
                val remoteRegions = data.rows("regions")
                val localRegions = dao.regions().associateBy { it.categoryKey }
                remoteRegions.forEach { r ->
                    val key = r.getString("categoryKey")
                    val icon = r.optStringOrNull("icon")
                    val existing = localRegions[key]
                    if (existing != null) {
                        dao.updateRegion(
                            existing.id, r.getString("label"), r.getInt("sortOrder"),
                            r.optInt("widthUnits", existing.widthUnits), icon
                        )
                    } else {
                        launcherDao.insertRegion(
                            RegionEntity(
                                label = r.getString("label"),
                                sortOrder = r.getInt("sortOrder"),
                                kind = r.getString("kind"),
                                categoryKey = key,
                                widthUnits = r.optInt("widthUnits", 2),
                                icon = icon
                            )
                        )
                    }
                }

                val regionIdByKey = dao.regions().associate { it.categoryKey to it.id }
                val localItems = dao.items().associateBy { it.identity() }
                val installed = localItems.values.filter { it.kind == ItemKind.APP }
                    .mapTo(HashSet()) { it.packageName }
                data.rows("items").forEach { r ->
                    val regionId = regionIdByKey[r.getString("regionKey")] ?: return@forEach
                    val kind = r.getString("kind")
                    val packageName = r.getString("packageName")
                    val className = r.optString("className")
                    val shortcutId = r.optString("shortcutId")
                    val sortOrder = r.optInt("sortOrder", 0)
                    val manual = r.optBoolean("manuallyPlaced", false)
                    val local = localItems[listOf(kind, packageName, className, shortcutId)]
                    when {
                        local != null -> {
                            if (local.regionId != regionId || local.sortOrder != sortOrder ||
                                local.manuallyPlaced != manual
                            ) {
                                dao.placeItem(local.id, regionId, sortOrder, manual)
                            }
                            val label = r.optStringOrNull("label")
                            if (kind == ItemKind.SHORTCUT && label != null && label != local.label) {
                                launcherDao.updateItemLabel(local.id, label)
                            }
                        }
                        // A pin from the other device, for an app this one has too.
                        kind == ItemKind.SHORTCUT && packageName in installed -> launcherDao.insertItem(
                            ItemEntity(
                                kind = kind,
                                packageName = packageName,
                                className = className,
                                shortcutId = shortcutId,
                                label = r.optStringOrNull("label") ?: shortcutId,
                                regionId = regionId,
                                sortOrder = sortOrder,
                                manuallyPlaced = true
                            )
                        )
                        // An app only the other device has: nothing to place.
                    }
                }

                // Sections the other device no longer has go, unless apps
                // only this device has are still in them.
                val remoteKeys = remoteRegions.mapTo(HashSet()) { it.getString("categoryKey") }
                dao.regions()
                    .filter { it.categoryKey !in remoteKeys && it.kind != RegionKind.HIDDEN }
                    .forEach { dao.deleteRegionIfEmpty(it.id) }
            }
        }
        deleteUnusedIconFiles(preIcons)
    }

    private fun ItemEntity.identity() = listOf(kind, packageName, className, shortcutId)

    // ------------------------------------------------------------------ json

    private fun GestureEntity.toJson() = JSONObject()
        .put("id", id).put("name", name).put("stroke", stroke)

    private fun JSONObject.toGesture() = GestureEntity(
        id = optLong("id", 0), name = getString("name"), stroke = getString("stroke")
    )

    private fun KeyContextEntity.toJson() = JSONObject()
        .put("id", id).put("name", name).putOpt("icon", icon)

    private fun JSONObject.toContext() = KeyContextEntity(
        id = getLong("id"), name = getString("name"), icon = optStringOrNull("icon")
    )

    private fun KeyBindingEntity.toJson() = JSONObject()
        .put("id", id)
        .putOpt("contextId", contextId)
        .putOpt("keyCode", keyCode)
        .putOpt("metaMask", metaMask)
        .put("label", label)
        .putOpt("gestureId", gestureId)
        .putOpt("icon", icon)

    private fun JSONObject.toBinding() = KeyBindingEntity(
        id = getLong("id"),
        contextId = optLongOrNull("contextId"),
        keyCode = optIntOrNull("keyCode"),
        metaMask = optIntOrNull("metaMask"),
        label = getString("label"),
        gestureId = optLongOrNull("gestureId"),
        icon = optStringOrNull("icon")
    )

    private fun BindingActionEntity.toJson() = JSONObject()
        .put("bindingId", bindingId)
        .put("position", position)
        .put("actionType", actionType)
        .putOpt("targetPackage", targetPackage)
        .putOpt("targetClass", targetClass)
        .putOpt("targetContextId", targetContextId)
        .putOpt("argument", argument)
        .put("label", label)

    private fun JSONObject.toAction() = BindingActionEntity(
        bindingId = getLong("bindingId"),
        position = getInt("position"),
        actionType = getString("actionType"),
        targetPackage = optStringOrNull("targetPackage"),
        targetClass = optStringOrNull("targetClass"),
        targetContextId = optLongOrNull("targetContextId"),
        argument = optStringOrNull("argument"),
        label = optString("label")
    )

    private fun ArcEntity.toJson() = JSONObject()
        .put("id", id).put("name", name)
        .put("radiusDp", radiusDp).put("startDistanceDp", startDistanceDp)

    private fun JSONObject.toArc() = ArcEntity(
        id = optLong("id", 0),
        name = getString("name"),
        radiusDp = optInt("radiusDp", 150),
        startDistanceDp = optInt("startDistanceDp", 0)
    )

    private fun ArcItemEntity.toJson() = JSONObject()
        .put("arcId", arcId).put("slot", slot)
        .putOpt("bindingId", bindingId).put("label", label)

    private fun JSONObject.toArcItem() = ArcItemEntity(
        arcId = getLong("arcId"),
        slot = getInt("slot"),
        bindingId = optLongOrNull("bindingId"),
        label = optString("label")
    )

    private fun JSONObject.rows(name: String): List<JSONObject> {
        val array = optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).map { array.getJSONObject(it) }
    }

    /** An "id -> object" map as exported for cross-section references. */
    private fun JSONObject.refs(name: String): Map<Long, JSONObject> {
        val obj = optJSONObject(name) ?: return emptyMap()
        val out = LinkedHashMap<Long, JSONObject>()
        obj.keys().asSequence().mapNotNull { it.toLongOrNull() }.sorted().forEach { id ->
            obj.optJSONObject(id.toString())?.let { out[id] = it }
        }
        return out
    }

    private fun JSONObject.optStringOrNull(name: String): String? =
        if (isNull(name)) null else getString(name)

    private fun JSONObject.optLongOrNull(name: String): Long? =
        if (isNull(name)) null else getLong(name)

    private fun JSONObject.optIntOrNull(name: String): Int? =
        if (isNull(name)) null else getInt(name)
}
