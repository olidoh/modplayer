package de.olidoh.modplayer.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Track::class, Playlist::class, PlaylistEntry::class, RadioStation::class, Deletion::class],
    version = 3,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MusicDao

    companion object {
        /** Feste ID der automatischen Playlist „Mag ich“. */
        const val LIKED_ID = 1L
        const val LIKED_UID = "liked"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "modplayer.db")
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "INSERT INTO playlists (id, name, type, offline, createdAt, uid, updatedAt) " +
                                "VALUES ($LIKED_ID, 'Mag ich', ${PlaylistType.LIKED}, 0, 0, '$LIKED_UID', 0)"
                        )
                    }
                })
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN parentId TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("playlists", "radio_stations")) {
                    db.execSQL("ALTER TABLE $table ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE $table ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE $table SET uid = lower(hex(randomblob(16))) WHERE uid = ''")
                }
                db.execSQL("UPDATE playlists SET uid = '$LIKED_UID' WHERE id = $LIKED_ID")
                db.execSQL("CREATE TABLE IF NOT EXISTS deletions (uid TEXT NOT NULL, deletedAt INTEGER NOT NULL, PRIMARY KEY(uid))")
            }
        }
    }
}
