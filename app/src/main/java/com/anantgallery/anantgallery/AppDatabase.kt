package com.anantgallery.anantgallery

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [LocalPhotoEntity::class, OfflineUploadEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun photoDao(): PhotoDao
    abstract fun offlineUploadDao(): OfflineUploadDao

    companion object {
        private const val TAG = "AppDatabase"
        private const val DB_NAME = "anant_gallery_database"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        private fun columnExists(db: SupportSQLiteDatabase, tableName: String, columnName: String): Boolean {
            return try {
                val cursor = db.query("PRAGMA table_info(`$tableName`)")
                cursor.use { c ->
                    val nameIndex = c.getColumnIndex("name")
                    var exists = false
                    while (c.moveToNext()) {
                        if (nameIndex != -1 && c.getString(nameIndex).equals(columnName, ignoreCase = true)) {
                            exists = true
                            break
                        }
                    }
                    exists
                }
            } catch (_: Exception) {
                false
            }
        }

        private fun tableExists(db: SupportSQLiteDatabase, tableName: String): Boolean {
            return try {
                val cursor = db.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$tableName'")
                cursor.use { c ->
                    c.count > 0
                }
            } catch (_: Exception) {
                false
            }
        }

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (tableExists(db, "local_photos")) {
                    if (!columnExists(db, "local_photos", "albumId")) {
                        db.execSQL("ALTER TABLE `local_photos` ADD COLUMN `albumId` TEXT DEFAULT NULL")
                    }
                    if (!columnExists(db, "local_photos", "originalFileName")) {
                        db.execSQL("ALTER TABLE `local_photos` ADD COLUMN `originalFileName` TEXT NOT NULL DEFAULT ''")
                    }
                    if (!columnExists(db, "local_photos", "originalFileSize")) {
                        db.execSQL("ALTER TABLE `local_photos` ADD COLUMN `originalFileSize` INTEGER NOT NULL DEFAULT 0")
                    }
                }

                if (!tableExists(db, "offline_uploads")) {
                    db.execSQL(
                        "CREATE TABLE IF NOT EXISTS `offline_uploads` (" +
                                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "`uriString` TEXT NOT NULL, " +
                                "`currentView` TEXT NOT NULL DEFAULT 'GRID', " +
                                "`retryCount` INTEGER NOT NULL DEFAULT 0, " +
                                "`addedAt` INTEGER NOT NULL DEFAULT 0)",
                    )
                }
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (tableExists(db, "local_photos")) {
                    if (!columnExists(db, "local_photos", "dominantColorHex")) {
                        db.execSQL("ALTER TABLE `local_photos` ADD COLUMN `dominantColorHex` TEXT NOT NULL DEFAULT '#1A1A24'")
                    }
                }
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (tableExists(db, "local_photos")) {
                    if (!columnExists(db, "local_photos", "contentHash")) {
                        db.execSQL("ALTER TABLE `local_photos` ADD COLUMN `contentHash` TEXT NOT NULL DEFAULT ''")
                    }
                }
                if (tableExists(db, "offline_uploads")) {
                    if (!columnExists(db, "offline_uploads", "contentHash")) {
                        db.execSQL("ALTER TABLE `offline_uploads` ADD COLUMN `contentHash` TEXT NOT NULL DEFAULT ''")
                    }
                    if (!columnExists(db, "offline_uploads", "fileSize")) {
                        db.execSQL("ALTER TABLE `offline_uploads` ADD COLUMN `fileSize` INTEGER NOT NULL DEFAULT 0")
                    }
                    if (!columnExists(db, "offline_uploads", "fileName")) {
                        db.execSQL("ALTER TABLE `offline_uploads` ADD COLUMN `fileName` TEXT NOT NULL DEFAULT ''")
                    }
                    if (!columnExists(db, "offline_uploads", "status")) {
                        db.execSQL("ALTER TABLE `offline_uploads` ADD COLUMN `status` TEXT NOT NULL DEFAULT 'PENDING'")
                    }
                }
            }
        }

        private val MIGRATION_1_3 = object : Migration(1, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2.migrate(db)
                MIGRATION_2_3.migrate(db)
            }
        }

        private val MIGRATION_1_4 = object : Migration(1, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_1_2.migrate(db)
                MIGRATION_2_3.migrate(db)
                MIGRATION_3_4.migrate(db)
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = createDatabaseWithFallback(context)
                INSTANCE = instance
                instance
            }
        }

        private fun createDatabaseWithFallback(context: Context): AppDatabase {
            val appContext = context.applicationContext
            return try {
                val db = buildDatabase(appContext)
                db.openHelper.writableDatabase
                db
            } catch (e: Exception) {
                Log.e(TAG, "Database schema validation or migration error, resetting database: ${e.localizedMessage}", e)
                try {
                    appContext.deleteDatabase(DB_NAME)
                } catch (_: Exception) {}

                val freshDb = buildDatabase(appContext)
                try {
                    freshDb.openHelper.writableDatabase
                } catch (e2: Exception) {
                    Log.e(TAG, "Fatal error building fresh database: ${e2.localizedMessage}", e2)
                }
                freshDb
            }
        }

        private fun buildDatabase(context: Context): AppDatabase {
            return Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                DB_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_1_3, MIGRATION_1_4)
                .fallbackToDestructiveMigration(dropAllTables = true)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
                .build()
        }
    }
}
