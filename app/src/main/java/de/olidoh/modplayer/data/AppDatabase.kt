package de.olidoh.modplayer.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Track::class, Playlist::class, PlaylistEntry::class, RadioStation::class, Deletion::class, Play::class],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MusicDao

    companion object {
        /** Feste ID der automatischen Playlist „Mag ich“. */
        const val LIKED_ID = 1L
        const val LIKED_UID = "liked"
        const val TOP_ID = 2L
        const val TOP_UID = "top30"
        private const val INSERT_TOP =
            "INSERT OR IGNORE INTO playlists (id, name, type, offline, createdAt, uid, updatedAt) " +
                "VALUES ($TOP_ID, 'Mag ich Deluxe', ${PlaylistType.TOP}, 0, 0, '$TOP_UID', 0)"

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "modplayer.db")
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "INSERT INTO playlists (id, name, type, offline, createdAt, uid, updatedAt) " +
                                "VALUES ($LIKED_ID, 'Mag ich', ${PlaylistType.LIKED}, 0, 0, '$LIKED_UID', 0)"
                        )
                        db.execSQL(INSERT_TOP)
                    }
                })
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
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

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS plays (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, trackId TEXT NOT NULL, " +
                        "playedAt INTEGER NOT NULL, FOREIGN KEY(trackId) REFERENCES tracks(id) ON UPDATE NO ACTION ON DELETE CASCADE)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_plays_trackId ON plays (trackId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_plays_playedAt ON plays (playedAt)")
                // Falls eine selbst angelegte Playlist schon die ID 2 hat, bekommt sie eine neue.
                db.execSQL("PRAGMA defer_foreign_keys = ON")
                db.execSQL("UPDATE playlists SET id = (SELECT MAX(id) + 1 FROM playlists) WHERE id = $TOP_ID AND type != ${PlaylistType.TOP}")
                db.execSQL("UPDATE playlist_entries SET playlistId = (SELECT MAX(id) FROM playlists) WHERE playlistId = $TOP_ID")
                db.execSQL(INSERT_TOP)
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN addedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN tagsRead INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
