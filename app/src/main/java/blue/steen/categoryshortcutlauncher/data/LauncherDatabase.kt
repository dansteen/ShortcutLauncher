package blue.steen.categoryshortcutlauncher.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import blue.steen.categoryshortcutlauncher.keys.KeyBindingEntity
import blue.steen.categoryshortcutlauncher.keys.KeyContextEntity
import blue.steen.categoryshortcutlauncher.keys.KeyDao

@Database(
    entities = [RegionEntity::class, ItemEntity::class, KeyContextEntity::class, KeyBindingEntity::class],
    version = 6,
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

        @Volatile
        private var instance: LauncherDatabase? = null

        fun get(context: Context): LauncherDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    LauncherDatabase::class.java,
                    "launcher.db"
                ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
                    .build().also { instance = it }
            }
    }
}
