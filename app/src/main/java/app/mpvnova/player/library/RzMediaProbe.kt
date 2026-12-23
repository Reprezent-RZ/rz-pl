package app.mpvnova.player.library

import android.content.Context
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.mpvnova.player.network.NetworkRepository
import java.util.concurrent.Executors

internal object RzMediaProbe {

    private val worker = Executors.newSingleThreadExecutor()

    private val available by lazy {
        runCatching {
            System.loadLibrary("rzprobe")
        }.isSuccess
    }

    private external fun nativeProbe(input: String): String?

    private class Cache(context: Context) :
        SQLiteOpenHelper(context, "rz-media-probe.db", null, 1) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """CREATE TABLE metadata(
                    source_id TEXT NOT NULL,
                    target TEXT NOT NULL,
                    size INTEGER NOT NULL,
                    data TEXT NOT NULL,
                    updated INTEGER NOT NULL,
                    PRIMARY KEY(source_id,target)
                )"""
            )
        }

        override fun onUpgrade(
            db: SQLiteDatabase,
            oldVersion: Int,
            newVersion: Int
        ) = Unit
    }

    @Volatile
    private var cache: Cache? = null

    private fun database(context: Context): Cache =
        cache ?: synchronized(this) {
            cache ?: Cache(context.applicationContext)
                .also { cache = it }
        }

    fun cached(context: Context, file: LibraryFile): String? {
        return database(context).readableDatabase.rawQuery(
            """SELECT data FROM metadata
                WHERE source_id=? AND target=? AND size=?
                AND updated>?""",
            arrayOf(
                file.sourceId,
                file.target,
                file.size.toString(),
                (System.currentTimeMillis() -
                    7L * 24 * 60 * 60 * 1000).toString()
            )
        ).use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }

    private fun save(
        context: Context,
        file: LibraryFile,
        data: String
    ) {
        val values = ContentValues().apply {
            put("source_id", file.sourceId)
            put("target", file.target)
            put("size", file.size)
            put("data", data)
            put("updated", System.currentTimeMillis())
        }

        database(context).writableDatabase.insertWithOnConflict(
            "metadata",
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun analyze(
        context: Context,
        file: LibraryFile,
        callback: (String?) -> Unit
    ) {
        val app = context.applicationContext

        worker.execute {
            val result = runCatching {
                cached(app, file) ?: run {
                    if (!available) return@runCatching null

                    val target = file.target

                    // First test: ordinary local files only.
                    // Network and SAF require separate handling.
                    val input = if (target.startsWith("/")) {
                        target
                    } else {
                        NetworkRepository.resolveProbeUrl(app, target)
                            ?: return@runCatching null
                    }

                    nativeProbe(input)?.also {
                        save(app, file, it)
                    }
                }
            }.getOrNull()

            android.os.Handler(
                android.os.Looper.getMainLooper()
            ).post {
                callback(result)
            }
        }
    }
}
