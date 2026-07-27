package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import blue.steen.categoryshortcutlauncher.keys.ArcEntity
import blue.steen.categoryshortcutlauncher.keys.ArcItemEntity
import blue.steen.categoryshortcutlauncher.keys.GestureEntity
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyDao

@Database(
    entities = [
        RegionEntity::class, ItemEntity::class, KeyContextEntity::class,
        KeyBindingEntity::class, GestureEntity::class,
        ArcEntity::class, ArcItemEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class LauncherDatabase : RoomDatabase() {

    abstract fun launcherDao(): LauncherDao

    abstract fun keyDao(): KeyDao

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
                    MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9
                )
                    .build().also { instance = it }
            }
    }
}
