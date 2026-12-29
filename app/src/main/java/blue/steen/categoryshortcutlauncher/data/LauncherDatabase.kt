package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.BindingActionEntity
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyDao

@Database(
    entities = [
        RegionEntity::class, ItemEntity::class, KeyContextEntity::class,
        KeyBindingEntity::class, BindingActionEntity::class, GestureEntity::class,
        ArcEntity::class, ArcItemEntity::class
    ],
    version = 16,
    exportSchema = false
)
abstract class LauncherDatabase : RoomDatabase() {

    abstract fun launcherDao(): LauncherDao

    abstract fun keyDao(): KeyDao

    abstract fun syncDao(): blue.steen.categoryshortcutlauncher.sync.SyncDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE regions ADD COLUMN widthUnits INTEGER NOT NULL DEFAULT 2")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE items ADD COLUMN isNew INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE key_bindings ADD COLUMN argument TEXT")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE key_contexts ADD COLUMN icon TEXT")
            }
        }

        // Shortcuts gain a gesture trigger and the key combo becomes
        // optional; nullability changes need a table rebuild.
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `key_bindings_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contextId` INTEGER, " +
                        "`keyCode` INTEGER, `metaMask` INTEGER, " +
                        "`actionType` TEXT NOT NULL, `targetPackage` TEXT, `targetClass` TEXT, " +
                        "`targetContextId` INTEGER, `label` TEXT NOT NULL, `argument` TEXT, " +
                        "`gesture` TEXT)"
                )
                db.execSQL(
                    "INSERT INTO key_bindings_new (id, contextId, keyCode, metaMask, actionType, " +
                        "targetPackage, targetClass, targetContextId, label, argument) " +
                        "SELECT id, contextId, keyCode, metaMask, actionType, targetPackage, " +
                        "targetClass, targetContextId, label, argument FROM key_bindings"
                )
                db.execSQL("DROP TABLE key_bindings")
                db.execSQL("ALTER TABLE key_bindings_new RENAME TO key_bindings")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `key_contexts` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `key_bindings` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contextId` INTEGER, " +
                        "`keyCode` INTEGER NOT NULL, `metaMask` INTEGER NOT NULL, " +
                        "`actionType` TEXT NOT NULL, `targetPackage` TEXT, `targetClass` TEXT, " +
                        "`targetContextId` INTEGER, `label` TEXT NOT NULL)"
                )
            }
        }

        // Inline gesture strokes become a named library; shortcuts point at
        // library rows so one glyph can drive different actions per context.
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `gestures` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL, `stroke` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO gestures (name, stroke) " +
                        "SELECT label, gesture FROM key_bindings WHERE gesture IS NOT NULL"
                )
                db.execSQL(
                    "CREATE TABLE `key_bindings_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `contextId` INTEGER, " +
                        "`keyCode` INTEGER, `metaMask` INTEGER, " +
                        "`actionType` TEXT NOT NULL, `targetPackage` TEXT, `targetClass` TEXT, " +
                        "`targetContextId` INTEGER, `label` TEXT NOT NULL, `argument` TEXT, " +
                        "`gestureId` INTEGER)"
                )
                db.execSQL(
                    "INSERT INTO key_bindings_new (id, contextId, keyCode, metaMask, actionType, " +
                        "targetPackage, targetClass, targetContextId, label, argument, gestureId) " +
                        "SELECT b.id, b.contextId, b.keyCode, b.metaMask, b.actionType, " +
                        "b.targetPackage, b.targetClass, b.targetContextId, b.label, b.argument, " +
                        "(SELECT g.id FROM gestures g WHERE g.stroke = b.gesture LIMIT 1) " +
                        "FROM key_bindings b"
                )
                db.execSQL("DROP TABLE key_bindings")
                db.execSQL("ALTER TABLE key_bindings_new RENAME TO key_bindings")
            }
        }

        // Launch arcs: radial menus with items at fixed compass slots.
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `arcs` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`name` TEXT NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE `arc_items` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`arcId` INTEGER NOT NULL, `slot` INTEGER NOT NULL, " +
                        "`actionType` TEXT, `targetPackage` TEXT, `targetClass` TEXT, " +
                        "`targetContextId` INTEGER, `label` TEXT NOT NULL, " +
                        "`argument` TEXT, `childArcId` INTEGER)"
                )
            }
        }

        // Arc slots stop carrying their own action config and instead run a
        // shortcut (bindingId) — an arc becomes a third trigger type next to
        // key combos and gestures. Each old item's inline action is matched
        // to an existing shortcut with the same action, or becomes a new
        // trigger-less shortcut. The stored label becomes an override (blank
        // = follow the shortcut), and old labels equal the shortcut's label,
        // so they migrate to blank.
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `arc_items_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`arcId` INTEGER NOT NULL, `slot` INTEGER NOT NULL, " +
                        "`bindingId` INTEGER, `label` TEXT NOT NULL, `childArcId` INTEGER)"
                )
                val cursor = db.query(
                    "SELECT arcId, slot, actionType, targetPackage, targetClass, " +
                        "targetContextId, label, argument, childArcId FROM arc_items"
                )
                while (cursor.moveToNext()) {
                    val arcId = cursor.getLong(0)
                    val slot = cursor.getLong(1)
                    val actionType = if (cursor.isNull(2)) null else cursor.getString(2)
                    val pkg = if (cursor.isNull(3)) null else cursor.getString(3)
                    val cls = if (cursor.isNull(4)) null else cursor.getString(4)
                    val ctxId = if (cursor.isNull(5)) null else cursor.getLong(5)
                    val label = cursor.getString(6)
                    val arg = if (cursor.isNull(7)) null else cursor.getString(7)
                    val childArcId = if (cursor.isNull(8)) null else cursor.getLong(8)

                    var bindingId: Long? = null
                    if (actionType != null) {
                        val match = db.query(
                            "SELECT id FROM key_bindings WHERE actionType = ? " +
                                "AND IFNULL(targetPackage, '') = ? AND IFNULL(targetClass, '') = ? " +
                                "AND IFNULL(targetContextId, -1) = ? AND IFNULL(argument, '') = ? " +
                                "LIMIT 1",
                            arrayOf<Any>(actionType, pkg ?: "", cls ?: "", ctxId ?: -1L, arg ?: "")
                        )
                        if (match.moveToFirst()) bindingId = match.getLong(0)
                        match.close()
                        if (bindingId == null) {
                            val insert = db.compileStatement(
                                "INSERT INTO key_bindings (contextId, keyCode, metaMask, " +
                                    "actionType, targetPackage, targetClass, targetContextId, " +
                                    "label, argument, gestureId) " +
                                    "VALUES (NULL, NULL, NULL, ?, ?, ?, ?, ?, ?, NULL)"
                            )
                            insert.bindString(1, actionType)
                            if (pkg == null) insert.bindNull(2) else insert.bindString(2, pkg)
                            if (cls == null) insert.bindNull(3) else insert.bindString(3, cls)
                            if (ctxId == null) insert.bindNull(4) else insert.bindLong(4, ctxId)
                            insert.bindString(5, label)
                            if (arg == null) insert.bindNull(6) else insert.bindString(6, arg)
                            bindingId = insert.executeInsert()
                        }
                    }

                    val insertItem = db.compileStatement(
                        "INSERT INTO arc_items_new (arcId, slot, bindingId, label, childArcId) " +
                            "VALUES (?, ?, ?, ?, ?)"
                    )
                    insertItem.bindLong(1, arcId)
                    insertItem.bindLong(2, slot)
                    val linked = bindingId
                    if (linked == null) insertItem.bindNull(3) else insertItem.bindLong(3, linked)
                    insertItem.bindString(4, if (linked != null) "" else label)
                    if (childArcId == null) insertItem.bindNull(5) else insertItem.bindLong(5, childArcId)
                    insertItem.executeInsert()
                }
                cursor.close()
                db.execSQL("DROP TABLE arc_items")
                db.execSQL("ALTER TABLE arc_items_new RENAME TO arc_items")
            }
        }

        // Shortcuts gain an optional icon (emoji or "file:<name>"), shown on
        // arc pills and in lists.
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE key_bindings ADD COLUMN icon TEXT")
            }
        }

        // Arc size and start distance become per-arc (they were global
        // prefs; the repository carries existing values over on first run).
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE arcs ADD COLUMN radiusDp INTEGER NOT NULL DEFAULT 150")
                db.execSQL("ALTER TABLE arcs ADD COLUMN startDistanceDp INTEGER NOT NULL DEFAULT 0")
            }
        }

        // Sub-arcs stop being a per-slot setting: a slot that opens another
        // arc now simply holds a "show launch arc" shortcut. Slots whose
        // only purpose was the sub-arc get one created (reusing an existing
        // SHOW_ARC shortcut when possible); slots that also carried a
        // shortcut keep it and drop the nesting. Then childArcId goes away.
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query(
                    "SELECT id, childArcId FROM arc_items " +
                        "WHERE childArcId IS NOT NULL AND bindingId IS NULL"
                )
                while (cursor.moveToNext()) {
                    val itemId = cursor.getLong(0)
                    val childId = cursor.getLong(1)
                    var bindingId: Long? = null
                    val match = db.query(
                        "SELECT id FROM key_bindings WHERE actionType = 'SHOW_ARC' " +
                            "AND argument = ? LIMIT 1",
                        arrayOf<Any>(childId.toString())
                    )
                    if (match.moveToFirst()) bindingId = match.getLong(0)
                    match.close()
                    if (bindingId == null) {
                        var name = "Arc"
                        val arc = db.query(
                            "SELECT name FROM arcs WHERE id = ?", arrayOf<Any>(childId)
                        )
                        if (arc.moveToFirst()) name = arc.getString(0)
                        arc.close()
                        val insert = db.compileStatement(
                            "INSERT INTO key_bindings (contextId, keyCode, metaMask, " +
                                "actionType, targetPackage, targetClass, targetContextId, " +
                                "label, argument, gestureId, icon) " +
                                "VALUES (NULL, NULL, NULL, 'SHOW_ARC', NULL, NULL, NULL, " +
                                "?, ?, NULL, NULL)"
                        )
                        insert.bindString(1, name)
                        insert.bindString(2, childId.toString())
                        bindingId = insert.executeInsert()
                    }
                    db.execSQL(
                        "UPDATE arc_items SET bindingId = $bindingId WHERE id = $itemId"
                    )
                }
                cursor.close()
                db.execSQL(
                    "CREATE TABLE `arc_items_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`arcId` INTEGER NOT NULL, `slot` INTEGER NOT NULL, " +
                        "`bindingId` INTEGER, `label` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO arc_items_new (id, arcId, slot, bindingId, label) " +
                        "SELECT id, arcId, slot, bindingId, label FROM arc_items"
                )
                db.execSQL("DROP TABLE arc_items")
                db.execSQL("ALTER TABLE arc_items_new RENAME TO arc_items")
            }
        }

        // A slot can now fire several shortcuts in order: bindings move
        // from a column on arc_items into an ordered join table.
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `arc_item_bindings` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`itemId` INTEGER NOT NULL, `bindingId` INTEGER NOT NULL, " +
                        "`position` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO arc_item_bindings (itemId, bindingId, position) " +
                        "SELECT id, bindingId, 0 FROM arc_items WHERE bindingId IS NOT NULL"
                )
                db.execSQL(
                    "CREATE TABLE `arc_items_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`arcId` INTEGER NOT NULL, `slot` INTEGER NOT NULL, " +
                        "`label` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO arc_items_new (id, arcId, slot, label) " +
                        "SELECT id, arcId, slot, label FROM arc_items"
                )
                db.execSQL("DROP TABLE arc_items")
                db.execSQL("ALTER TABLE arc_items_new RENAME TO arc_items")
            }
        }

        // Multi-action shortcuts: the action moves off key_bindings into the
        // ordered binding_actions table, and arc slots go back to holding a
        // single shortcut. A slot that held several shortcuts becomes one
        // merged shortcut carrying all their actions in order.
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE `binding_actions` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`bindingId` INTEGER NOT NULL, `position` INTEGER NOT NULL, " +
                        "`actionType` TEXT NOT NULL, `targetPackage` TEXT, " +
                        "`targetClass` TEXT, `targetContextId` INTEGER, " +
                        "`argument` TEXT, `label` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO binding_actions (bindingId, position, actionType, " +
                        "targetPackage, targetClass, targetContextId, argument, label) " +
                        "SELECT id, 0, actionType, targetPackage, targetClass, " +
                        "targetContextId, argument, label FROM key_bindings"
                )

                // Arc slots: back to one shortcut per slot. Single-entry
                // lists collapse to that entry; multi-entry lists become a
                // fresh merged shortcut with the actions of each, in order.
                db.execSQL(
                    "CREATE TABLE `arc_items_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`arcId` INTEGER NOT NULL, `slot` INTEGER NOT NULL, " +
                        "`bindingId` INTEGER, `label` TEXT NOT NULL)"
                )
                db.execSQL(
                    "INSERT INTO arc_items_new (id, arcId, slot, bindingId, label) " +
                        "SELECT ai.id, ai.arcId, ai.slot, " +
                        "(SELECT aib.bindingId FROM arc_item_bindings aib " +
                        " WHERE aib.itemId = ai.id ORDER BY aib.position LIMIT 1), " +
                        "ai.label FROM arc_items ai"
                )
                val multi = db.query(
                    "SELECT itemId FROM arc_item_bindings " +
                        "GROUP BY itemId HAVING COUNT(*) > 1"
                )
                while (multi.moveToNext()) {
                    val itemId = multi.getLong(0)
                    val constituents = mutableListOf<Long>()
                    val joins = db.query(
                        "SELECT bindingId FROM arc_item_bindings " +
                            "WHERE itemId = ? ORDER BY position",
                        arrayOf<Any>(itemId)
                    )
                    while (joins.moveToNext()) constituents.add(joins.getLong(0))
                    joins.close()
                    val labels = mutableListOf<String>()
                    var icon: String? = null
                    constituents.forEachIndexed { index, bindingId ->
                        val row = db.query(
                            "SELECT label, icon FROM key_bindings WHERE id = ?",
                            arrayOf<Any>(bindingId)
                        )
                        if (row.moveToFirst()) {
                            labels.add(row.getString(0))
                            if (index == 0 && !row.isNull(1)) icon = row.getString(1)
                        }
                        row.close()
                    }
                    val insert = db.compileStatement(
                        "INSERT INTO key_bindings (contextId, keyCode, metaMask, " +
                            "actionType, targetPackage, targetClass, targetContextId, " +
                            "label, argument, gestureId, icon) " +
                            "VALUES (NULL, NULL, NULL, 'MULTI', NULL, NULL, NULL, " +
                            "?, NULL, NULL, ?)"
                    )
                    insert.bindString(1, labels.joinToString(" + "))
                    val mergedIcon = icon
                    if (mergedIcon == null) insert.bindNull(2) else insert.bindString(2, mergedIcon)
                    val mergedId = insert.executeInsert()
                    var position = 0
                    constituents.forEach { bindingId ->
                        val actions = db.query(
                            "SELECT actionType, targetPackage, targetClass, " +
                                "targetContextId, argument, label FROM binding_actions " +
                                "WHERE bindingId = ? ORDER BY position",
                            arrayOf<Any>(bindingId)
                        )
                        while (actions.moveToNext()) {
                            val copy = db.compileStatement(
                                "INSERT INTO binding_actions (bindingId, position, " +
                                    "actionType, targetPackage, targetClass, " +
                                    "targetContextId, argument, label) " +
                                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
                            )
                            copy.bindLong(1, mergedId)
                            copy.bindLong(2, position.toLong())
                            copy.bindString(3, actions.getString(0))
                            if (actions.isNull(1)) copy.bindNull(4) else copy.bindString(4, actions.getString(1))
                            if (actions.isNull(2)) copy.bindNull(5) else copy.bindString(5, actions.getString(2))
                            if (actions.isNull(3)) copy.bindNull(6) else copy.bindLong(6, actions.getLong(3))
                            if (actions.isNull(4)) copy.bindNull(7) else copy.bindString(7, actions.getString(4))
                            copy.bindString(8, actions.getString(5))
                            copy.executeInsert()
                            position++
                        }
                        actions.close()
                    }
                    db.execSQL(
                        "UPDATE arc_items_new SET bindingId = $mergedId WHERE id = $itemId"
                    )
                }
                multi.close()
                db.execSQL("DROP TABLE arc_item_bindings")
                db.execSQL("DROP TABLE arc_items")
                db.execSQL("ALTER TABLE arc_items_new RENAME TO arc_items")

                // Finally, key_bindings sheds its action columns.
                db.execSQL(
                    "CREATE TABLE `key_bindings_new` " +
                        "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`contextId` INTEGER, `keyCode` INTEGER, `metaMask` INTEGER, " +
                        "`label` TEXT NOT NULL, `gestureId` INTEGER, `icon` TEXT)"
                )
                db.execSQL(
                    "INSERT INTO key_bindings_new (id, contextId, keyCode, metaMask, " +
                        "label, gestureId, icon) " +
                        "SELECT id, contextId, keyCode, metaMask, label, gestureId, icon " +
                        "FROM key_bindings"
                )
                db.execSQL("DROP TABLE key_bindings")
                db.execSQL("ALTER TABLE key_bindings_new RENAME TO key_bindings")
            }
        }

        // Homescreen regions gain an optional icon (emoji or "file:<name>"),
        // shown on the collapsed region header.
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE regions ADD COLUMN icon TEXT")
            }
        }

        @Volatile
        private var instance: LauncherDatabase? = null

        fun get(context: Context): LauncherDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LauncherDatabase::class.java,
                    "launcher.db"
                ).addMigrations(
                    MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5,
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9,
                    MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
                    MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16
                )
                    .build().also { instance = it }
            }
    }
}
