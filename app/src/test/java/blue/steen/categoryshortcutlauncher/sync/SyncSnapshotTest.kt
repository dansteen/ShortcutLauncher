package blue.steen.categoryshortcutlauncher.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import blue.steen.categoryshortcutlauncher.data.ItemEntity
import blue.steen.categoryshortcutlauncher.data.ItemKind
import blue.steen.categoryshortcutlauncher.data.LauncherDatabase
import blue.steen.categoryshortcutlauncher.data.LauncherRepository
import blue.steen.categoryshortcutlauncher.data.RegionEntity
import blue.steen.categoryshortcutlauncher.data.RegionKind
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.BindingActionEntity
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.KeyActionType
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyShortcutRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Export / import against a real Room database: "device A" is seeded and
 * exported, the database is re-seeded as "device B", and A's sections are
 * applied on top.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SyncSnapshotTest {

    private lateinit var context: Context
    private lateinit var db: LauncherDatabase
    private lateinit var dao: SyncDao
    private lateinit var snapshot: SyncSnapshot

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = LauncherDatabase.get(context)
        dao = db.syncDao()
        snapshot = SyncSnapshot(context)
    }

    @After
    fun tearDown() {
        db.close()
        // Each test gets a fresh data directory: drop the process-wide handles.
        listOf(LauncherDatabase::class.java, KeyShortcutRepository::class.java, LauncherRepository::class.java)
            .forEach { cls ->
                cls.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
            }
    }

    private fun wipe() = runBlocking { withContext(Dispatchers.IO) { db.clearAllTables() } }

    /** Device A: two gestures, a context, three shortcuts, one arc with two slots. */
    private suspend fun seedA() {
        dao.insertGestures(listOf(GestureEntity(1, "Swipe", "s1"), GestureEntity(2, "Loop", "s2")))
        dao.insertContexts(listOf(KeyContextEntity(1, "Work", "💼")))
        dao.insertBindings(
            listOf(
                KeyBindingEntity(1, null, 30, 0, "Open mail", gestureId = 2),
                KeyBindingEntity(2, 1, null, null, "Show apps arc"),
                KeyBindingEntity(3, null, null, null, "Go work", gestureId = 1)
            )
        )
        dao.insertActions(
            listOf(
                BindingActionEntity(0, 1, 0, KeyActionType.LAUNCH, targetPackage = "com.mail", targetClass = "Main", label = "Mail"),
                BindingActionEntity(0, 2, 0, KeyActionType.SHOW_ARC, argument = "5"),
                BindingActionEntity(0, 3, 0, KeyActionType.CONTEXT, targetContextId = 1)
            )
        )
        dao.insertArcs(listOf(ArcEntity(5, "Apps", 150, 0)))
        dao.insertArcItems(
            listOf(ArcItemEntity(0, 5, 0, 1, ""), ArcItemEntity(0, 5, 2, 3, "W"))
        )
    }

    private suspend fun exportKeys(): Map<SyncSection, JSONObject> =
        listOf(SyncSection.GESTURES, SyncSection.SHORTCUTS, SyncSection.CIRCLES)
            .associateWith { JSONObject(snapshot.export(it).toString()) }

    private fun List<BindingActionEntity>.noIds() = map { it.copy(id = 0) }
    private fun List<ArcItemEntity>.withoutIds() = map { it.copy(id = 0) }

    @Test
    fun exportIsStable() = runBlocking {
        seedA()
        val first = exportKeys().mapValues { it.value.toString() }
        assertEquals(first, exportKeys().mapValues { it.value.toString() })
    }

    @Test
    fun applyingEverySectionCopiesDeviceAVerbatim() = runBlocking {
        seedA()
        val gestures = dao.gestures()
        val contexts = dao.contexts()
        val bindings = dao.bindings()
        val actions = dao.actions().noIds()
        val arcs = dao.arcs()
        val items = dao.arcItems().withoutIds()
        val exported = exportKeys()

        wipe()
        dao.insertGestures(listOf(GestureEntity(1, "Loop", "old"), GestureEntity(7, "Zig", "z")))
        dao.insertContexts(listOf(KeyContextEntity(4, "Play")))
        dao.insertBindings(listOf(KeyBindingEntity(9, 4, 40, 0, "Other thing", gestureId = 7)))
        dao.insertActions(listOf(BindingActionEntity(0, 9, 0, KeyActionType.HOME)))
        dao.insertArcs(listOf(ArcEntity(3, "Stuff")))
        dao.insertArcItems(listOf(ArcItemEntity(0, 3, 4, 9, "")))

        snapshot.applyKeys(exported)

        assertEquals(gestures, dao.gestures())
        assertEquals(contexts, dao.contexts())
        assertEquals(bindings, dao.bindings())
        assertEquals(actions, dao.actions().noIds())
        assertEquals(arcs, dao.arcs())
        assertEquals(items, dao.arcItems().withoutIds())
        // And the copy exports exactly as the original did.
        assertEquals(
            exported.mapValues { it.value.toString() },
            exportKeys().mapValues { it.value.toString() }
        )
    }

    @Test
    fun shortcutsAloneAreRewiredToThisDevicesGesturesAndArcs() = runBlocking {
        seedA()
        val shortcuts = exportKeys().getValue(SyncSection.SHORTCUTS)

        wipe()
        // Device B keeps its own gesture library and arcs, under other ids.
        dao.insertGestures(listOf(GestureEntity(10, "Loop", "b-loop")))
        dao.insertContexts(listOf(KeyContextEntity(4, "Work")))
        dao.insertBindings(listOf(KeyBindingEntity(50, null, 30, 0, "Open mail")))
        dao.insertActions(listOf(BindingActionEntity(0, 50, 0, KeyActionType.HOME)))
        dao.insertArcs(listOf(ArcEntity(20, "Apps", 120, 10)))
        dao.insertArcItems(listOf(ArcItemEntity(0, 20, 1, 50, "")))
        val keys = KeyShortcutRepository.get(context)
        keys.activateContext(4)

        snapshot.applyKeys(mapOf(SyncSection.SHORTCUTS to shortcuts))

        val bindings = dao.bindings().associateBy { it.label }
        assertEquals(setOf("Open mail", "Show apps arc", "Go work"), bindings.keys)
        // "Loop" exists here as id 10; "Swipe" did not and came along.
        val gestures = dao.gestures().associateBy { it.name }
        assertEquals(GestureEntity(10, "Loop", "b-loop"), gestures["Loop"])
        assertEquals("s1", gestures.getValue("Swipe").stroke)
        assertEquals(10L, bindings.getValue("Open mail").gestureId)
        assertEquals(gestures.getValue("Swipe").id, bindings.getValue("Go work").gestureId)
        // The "show arc" action points at this device's arc of that name.
        val showArc = dao.actions().single { it.actionType == KeyActionType.SHOW_ARC }
        assertEquals("20", showArc.argument)
        assertEquals(listOf(ArcEntity(20, "Apps", 120, 10)), dao.arcs())
        // This device's arc slot follows its shortcut to the new row.
        assertEquals(bindings.getValue("Open mail").id, dao.arcItems().single().bindingId)
        // The active context is still "Work", now under A's id.
        assertEquals(1L, keys.activeContextId.value)
    }

    @Test
    fun gesturesAloneRepointThisDevicesShortcuts() = runBlocking {
        seedA()
        val gesturesOfA = exportKeys().getValue(SyncSection.GESTURES)

        wipe()
        dao.insertGestures(
            listOf(GestureEntity(10, "Loop", "x"), GestureEntity(11, "Swipe", "y"), GestureEntity(12, "Gone", "z"))
        )
        dao.insertBindings(
            listOf(
                KeyBindingEntity(50, null, null, null, "a", gestureId = 10),
                KeyBindingEntity(51, null, null, null, "b", gestureId = 11),
                KeyBindingEntity(52, null, null, null, "c", gestureId = 12)
            )
        )
        dao.insertActions((50L..52L).map { BindingActionEntity(0, it, 0, KeyActionType.HOME) })

        snapshot.applyKeys(mapOf(SyncSection.GESTURES to gesturesOfA))

        assertEquals(listOf(GestureEntity(1, "Swipe", "s1"), GestureEntity(2, "Loop", "s2")), dao.gestures())
        val byLabel = dao.bindings().associateBy { it.label }
        assertEquals(2L, byLabel.getValue("a").gestureId)
        assertEquals(1L, byLabel.getValue("b").gestureId)
        assertNull(byLabel.getValue("c").gestureId)
    }

    @Test
    fun circlesAloneRepointActionsSlotsAndTheRootArc() = runBlocking {
        seedA()
        val circles = exportKeys().getValue(SyncSection.CIRCLES)

        wipe()
        dao.insertArcs(listOf(ArcEntity(20, "Apps"), ArcEntity(21, "Old")))
        dao.insertBindings(
            listOf(
                KeyBindingEntity(50, null, null, null, "Only shows the old arc"),
                KeyBindingEntity(51, null, null, null, "Open mail")
            )
        )
        dao.insertActions(
            listOf(
                BindingActionEntity(0, 50, 0, KeyActionType.SHOW_ARC, argument = "21"),
                BindingActionEntity(0, 51, 0, KeyActionType.SHOW_ARC, argument = "20"),
                BindingActionEntity(0, 51, 1, KeyActionType.HOME)
            )
        )
        dao.insertArcItems(listOf(ArcItemEntity(0, 21, 0, 50, "")))
        val keys = KeyShortcutRepository.get(context)
        keys.setArcArea(keys.arcArea.value.copy(rootArcId = 20))

        snapshot.applyKeys(mapOf(SyncSection.CIRCLES to circles))

        assertEquals(listOf(ArcEntity(5, "Apps", 150, 0)), dao.arcs())
        // "Old" is gone: the shortcut that only showed it goes with it.
        assertEquals(listOf("Open mail"), dao.bindings().map { it.label })
        assertEquals("5", dao.actions().single { it.actionType == KeyActionType.SHOW_ARC }.argument)
        // A's slot 0 held "Open mail" (found here by name); slot 2 held a
        // shortcut this device does not have.
        assertEquals(listOf(ArcItemEntity(0, 5, 0, 51, "")), dao.arcItems().withoutIds())
        assertEquals(5L, keys.arcArea.value.rootArcId)
    }

    @Test
    fun homescreenIsMergedByAppNotReplaced() = runBlocking {
        val launcherDao = db.launcherDao()
        suspend fun region(key: String, label: String, order: Int, kind: String, icon: String? = null) =
            launcherDao.insertRegion(RegionEntity(label = label, sortOrder = order, kind = kind, categoryKey = key, icon = icon))
        suspend fun app(pkg: String, regionId: Long, order: Int = 0, manual: Boolean = false) =
            launcherDao.insertItem(
                ItemEntity(kind = ItemKind.APP, packageName = pkg, className = "Main", label = pkg, regionId = regionId, sortOrder = order, manuallyPlaced = manual)
            )

        // Device A
        val aOther = region("OTHER", "Other", 20, RegionKind.CATEGORY)
        region("HIDDEN", "Hidden", Int.MAX_VALUE, RegionKind.HIDDEN)
        val aTools = region("custom:y", "Tools", 10, RegionKind.CUSTOM, "🔧")
        app("com.a", aTools, 3, true)
        app("com.b", aOther)
        app("com.only.on.a", aTools)
        launcherDao.insertItem(
            ItemEntity(kind = ItemKind.SHORTCUT, packageName = "com.a", shortcutId = "s1", label = "Pin", regionId = aTools, manuallyPlaced = true)
        )
        launcherDao.insertItem(
            ItemEntity(kind = ItemKind.SHORTCUT, packageName = "com.only.on.a", shortcutId = "s2", label = "Pin 2", regionId = aTools, manuallyPlaced = true)
        )
        val home = JSONObject(snapshot.export(SyncSection.HOME).toString())

        // Device B
        wipe()
        val bOther = region("OTHER", "Other", 1000, RegionKind.CATEGORY)
        region("HIDDEN", "Hidden", Int.MAX_VALUE, RegionKind.HIDDEN)
        region("custom:x", "Mine", 5, RegionKind.CUSTOM)
        val bGames = region("GAMES", "Games", 50, RegionKind.CATEGORY)
        app("com.a", bOther)
        app("com.b", bGames)
        app("com.only.on.b", bGames)

        snapshot.applyHome(home)

        val regions = dao.regions().associateBy { it.categoryKey }
        // A's sections arrive; B's empty one goes; the one still holding a
        // B-only app stays.
        assertEquals(setOf("OTHER", "HIDDEN", "custom:y", "GAMES"), regions.keys)
        assertEquals("Tools", regions.getValue("custom:y").label)
        assertEquals("🔧", regions.getValue("custom:y").icon)
        assertEquals(20, regions.getValue("OTHER").sortOrder)

        val items = dao.items().associateBy { it.packageName + "/" + it.shortcutId }
        val tools = regions.getValue("custom:y").id
        assertEquals(tools, items.getValue("com.a/").regionId)
        assertEquals(3, items.getValue("com.a/").sortOrder)
        assertTrue(items.getValue("com.a/").manuallyPlaced)
        assertEquals(regions.getValue("OTHER").id, items.getValue("com.b/").regionId)
        assertEquals(regions.getValue("GAMES").id, items.getValue("com.only.on.b/").regionId)
        // The pin for an app B has comes along; nothing is made up for apps it lacks.
        assertEquals(tools, items.getValue("com.a/s1").regionId)
        assertEquals("Pin", items.getValue("com.a/s1").label)
        assertEquals(setOf("com.a/", "com.b/", "com.only.on.b/", "com.a/s1"), items.keys)
    }
}
