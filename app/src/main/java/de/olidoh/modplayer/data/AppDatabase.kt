package de.olidoh.modplayer.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [Track::class, Playlist::class, PlaylistEntry::class, RadioStation::class],
    version = 1,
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
                .build()
    }
}
