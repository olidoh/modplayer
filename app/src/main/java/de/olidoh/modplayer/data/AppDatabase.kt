package de.olidoh.modplayer.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Track::class, Playlist::class, PlaylistEntry::class, RadioStation::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): MusicDao

    companion object {
        /** Feste ID der automatischen Playlist „Mag ich“. */
        const val LIKED_ID = 1L

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "modplayer.db")
                .addCallback(object : Callback() {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "INSERT INTO playlists (id, name, type, offline, createdAt) " +
                                "VALUES ($LIKED_ID, 'Mag ich', ${PlaylistType.LIKED}, 0, 0)"
                        )
                    }
                })
                .addMigrations(MIGRATION_1_2)
                .build()

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN parentId TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
