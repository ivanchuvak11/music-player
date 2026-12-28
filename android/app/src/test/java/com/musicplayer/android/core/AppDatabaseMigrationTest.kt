package com.musicplayer.android.core

import android.content.ContentValues
import android.database.AbstractCursor
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteTransactionListener
import android.os.CancellationSignal
import android.util.Pair
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.sqlite.db.SupportSQLiteStatement
import com.musicplayer.android.core.database.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.util.Locale

class AppDatabaseMigrationTest {

    private class JdbcSupportSQLiteDatabase(private val conn: Connection) : SupportSQLiteDatabase {
        override fun compileStatement(sql: String): SupportSQLiteStatement = throw UnsupportedOperationException()
        override fun beginTransaction() { conn.autoCommit = false }
        override fun beginTransactionNonExclusive() { conn.autoCommit = false }
        override fun beginTransactionWithListener(transactionListener: SQLiteTransactionListener) { beginTransaction() }
        override fun beginTransactionWithListenerNonExclusive(transactionListener: SQLiteTransactionListener) { beginTransaction() }
        override fun endTransaction() { conn.autoCommit = true }
        override fun setTransactionSuccessful() { conn.commit() }
        override fun inTransaction(): Boolean = !conn.autoCommit
        override val isDbLockedByCurrentThread: Boolean get() = false
        override fun yieldIfContendedSafely(): Boolean = false
        override fun yieldIfContendedSafely(sleepAfterYieldDelayMillis: Long): Boolean = false
        override var version: Int
            get() = 0
            set(_) {}
        override val maximumSize: Long get() = Long.MAX_VALUE
        override fun setMaximumSize(numBytes: Long): Long = numBytes
        override var pageSize: Long
            get() = 4096
            set(_) {}

        override fun query(query: String): Cursor = query(query, emptyArray())

        override fun query(query: String, bindArgs: Array<out Any?>): Cursor {
            val ps = conn.prepareStatement(query)
            bindArgs.forEachIndexed { index, arg -> ps.setObject(index + 1, arg) }
            val rs = ps.executeQuery()
            return resultSetToMatrixCursor(rs).also {
                rs.close()
                ps.close()
            }
        }

        override fun query(query: SupportSQLiteQuery): Cursor = query(query.sql)
        override fun query(query: SupportSQLiteQuery, cancellationSignal: CancellationSignal?): Cursor = query(query.sql)
        override fun insert(table: String, conflictAlgorithm: Int, values: ContentValues): Long = throw UnsupportedOperationException()
        override fun delete(table: String, whereClause: String?, whereArgs: Array<out Any?>?): Int = throw UnsupportedOperationException()
        override fun update(table: String, conflictAlgorithm: Int, values: ContentValues, whereClause: String?, whereArgs: Array<out Any?>?): Int = throw UnsupportedOperationException()

        override fun execSQL(sql: String) {
            conn.createStatement().use { stmt -> stmt.execute(sql) }
        }

        override fun execSQL(sql: String, bindArgs: Array<out Any?>) {
            conn.prepareStatement(sql).use { ps ->
                bindArgs.forEachIndexed { i, arg -> ps.setObject(i + 1, arg) }
                ps.executeUpdate()
            }
        }

        override val isReadOnly: Boolean get() = false
        override val isOpen: Boolean get() = !conn.isClosed
        override fun needUpgrade(newVersion: Int): Boolean = false
        override val path: String get() = ":memory:"
        override fun setLocale(locale: Locale) {}
        override fun setMaxSqlCacheSize(cacheSize: Int) {}
        override fun setForeignKeyConstraintsEnabled(enable: Boolean) {
            execSQL("PRAGMA foreign_keys = ${if (enable) "ON" else "OFF"}")
        }
        override fun enableWriteAheadLogging(): Boolean = false
        override fun disableWriteAheadLogging() {}
        override val isWriteAheadLoggingEnabled: Boolean get() = false
        override val attachedDbs: List<Pair<String, String>>? get() = mutableListOf()
        override val isDatabaseIntegrityOk: Boolean get() = true
        override fun close() { conn.close() }

        private fun resultSetToMatrixCursor(rs: ResultSet): Cursor {
            val meta = rs.metaData
            val colCount = meta.columnCount
            val colNames = Array(colCount) { idx -> meta.getColumnLabel(idx + 1) }
            val rows: List<Array<Any?>> = buildList {
                while (rs.next()) {
                    add(Array(colCount) { idx -> rs.getObject(idx + 1) })
                }
            }
            var pos = -1
            return java.lang.reflect.Proxy.newProxyInstance(
                Cursor::class.java.classLoader,
                arrayOf(Cursor::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "getCount" -> rows.size
                    "getPosition" -> pos
                    "moveToFirst" -> {
                        if (rows.isEmpty()) false else { pos = 0; true }
                    }
                    "moveToNext" -> {
                        if (pos + 1 < rows.size) { pos++; true } else { pos = rows.size; false }
                    }
                    "moveToPosition" -> {
                        val target = (args?.get(0) as? Int) ?: -1
                        if (target in rows.indices) { pos = target; true } else false
                    }
                    "isBeforeFirst" -> pos < 0
                    "isAfterLast" -> pos >= rows.size
                    "isFirst" -> pos == 0
                    "isLast" -> pos == rows.lastIndex
                    "getColumnCount" -> colCount
                    "getColumnNames" -> colNames
                    "getColumnIndex", "getColumnIndexOrThrow" -> {
                        val name = args?.get(0) as? String
                        colNames.indexOfFirst { it.equals(name, ignoreCase = true) }
                    }
                    "getColumnName" -> colNames[(args?.get(0) as Int)]
                    "getString" -> rows[pos][(args?.get(0) as Int)]?.toString()
                    "getShort" -> (rows[pos][(args?.get(0) as Int)] as? Number)?.toShort() ?: 0.toShort()
                    "getInt" -> (rows[pos][(args?.get(0) as Int)] as? Number)?.toInt() ?: 0
                    "getLong" -> (rows[pos][(args?.get(0) as Int)] as? Number)?.toLong() ?: 0L
                    "getFloat" -> (rows[pos][(args?.get(0) as Int)] as? Number)?.toFloat() ?: 0f
                    "getDouble" -> (rows[pos][(args?.get(0) as Int)] as? Number)?.toDouble() ?: 0.0
                    "isNull" -> rows[pos][(args?.get(0) as Int)] == null
                    "close" -> Unit
                    "isClosed" -> false
                    else -> null
                }
            } as Cursor
        }
    }

    private fun seedLegacyTablesAndAssertPreserved(runMigration: (SupportSQLiteDatabase) -> Unit) {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            val db = JdbcSupportSQLiteDatabase(conn)

            db.execSQL("""
                CREATE TABLE cached_tracks (
                    id TEXT PRIMARY KEY NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    localFilePath TEXT,
                    originalUrl TEXT NOT NULL,
                    durationMs INTEGER NOT NULL,
                    cachedAtTimestamp INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("INSERT INTO cached_tracks VALUES ('t1', 'Title 1', 'Artist 1', '/tmp/1.mp3', 'https://ex/1', 120000, 100)")

            db.execSQL("""
                CREATE TABLE favorite_tracks (
                    id TEXT PRIMARY KEY NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    audioUrl TEXT NOT NULL,
                    artworkUrl TEXT,
                    durationMs INTEGER NOT NULL,
                    favoritedAtTimestamp INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("INSERT INTO favorite_tracks VALUES ('f1', 'Fav 1', 'Fav Artist', 'https://ex/f1', NULL, 200000, 200)")

            db.execSQL("""
                CREATE TABLE play_history (
                    historyId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    trackId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    audioUrl TEXT NOT NULL,
                    artworkUrl TEXT,
                    durationMs INTEGER NOT NULL DEFAULT 0,
                    playedAtTimestamp INTEGER NOT NULL DEFAULT 0
                )
            """.trimIndent())
            db.execSQL("INSERT INTO play_history (trackId, title, artist, audioUrl, artworkUrl, durationMs, playedAtTimestamp) VALUES ('h1', 'Hist 1', 'Hist Artist', 'https://ex/h1', NULL, 150000, 300)")

            db.execSQL("""
                CREATE TABLE local_playlists (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    name TEXT NOT NULL,
                    createdAt INTEGER NOT NULL
                )
            """.trimIndent())
            db.execSQL("INSERT INTO local_playlists (id, name, createdAt) VALUES (1, 'My Mix', 400)")

            db.execSQL("""
                CREATE TABLE playlist_tracks (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    playlistId INTEGER NOT NULL,
                    trackId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    artist TEXT NOT NULL,
                    audioUrl TEXT NOT NULL,
                    durationMs INTEGER NOT NULL DEFAULT 0,
                    isLocal INTEGER NOT NULL DEFAULT 1,
                    addedAt INTEGER NOT NULL DEFAULT 0
                )
            """.trimIndent())
            db.execSQL("INSERT INTO playlist_tracks (playlistId, trackId, title, artist, audioUrl, durationMs, isLocal, addedAt) VALUES (1, 'pt1', 'Mix Track', 'Mix Artist', 'https://ex/pt1', 180000, 0, 500)")

            runMigration(db)

            fun countRows(table: String): Int {
                db.query("SELECT COUNT(*) FROM $table").use { c ->
                    assertTrue(c.moveToFirst())
                    return c.getInt(0)
                }
            }

            assertEquals(1, countRows("cached_tracks"))
            assertEquals(1, countRows("favorite_tracks"))
            assertEquals(1, countRows("play_history"))
            assertEquals(1, countRows("local_playlists"))
            assertEquals(1, countRows("playlist_tracks"))

            fun hasColumn(table: String, column: String): Boolean {
                db.query("PRAGMA table_info($table)").use { c ->
                    val nameIdx = c.getColumnIndex("name")
                    while (c.moveToNext()) {
                        if (c.getString(nameIdx) == column) return true
                    }
                    return false
                }
            }

            assertTrue(hasColumn("cached_tracks", "artworkUrl"))
            assertTrue(hasColumn("play_history", "lastPositionMs"))
            assertTrue(hasColumn("playlist_tracks", "artworkUrl"))

            var hasCascade = false
            db.query("PRAGMA foreign_key_list(playlist_tracks)").use { c ->
                val tableIdx = c.getColumnIndex("table")
                val onDeleteIdx = c.getColumnIndex("on_delete")
                while (c.moveToNext()) {
                    if (c.getString(tableIdx) == "local_playlists" &&
                        c.getString(onDeleteIdx).equals("CASCADE", ignoreCase = true)
                    ) {
                        hasCascade = true
                    }
                }
            }
            assertTrue("Expected ON DELETE CASCADE foreign key on playlist_tracks", hasCascade)

            val indexes = mutableSetOf<String>()
            db.query("SELECT name FROM sqlite_master WHERE type = 'index'").use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let(indexes::add)
                }
            }
            assertTrue(indexes.contains("index_cached_tracks_cachedAtTimestamp"))
            assertTrue(indexes.contains("index_favorite_tracks_favoritedAtTimestamp"))
            assertTrue(indexes.contains("index_play_history_trackId"))
            assertTrue(indexes.contains("index_play_history_playedAtTimestamp"))
            assertTrue(indexes.contains("index_playlist_tracks_playlistId"))
            assertTrue(indexes.contains("index_playlist_tracks_trackId"))
        }
    }

    @Test
    fun migration_1_7_preserves_all_existing_table_data_and_adds_schema7_columns() {
        seedLegacyTablesAndAssertPreserved { db -> AppDatabase.MIGRATION_1_7.migrate(db) }
    }

    @Test
    fun migration_2_7_preserves_all_existing_table_data_and_adds_schema7_columns() {
        seedLegacyTablesAndAssertPreserved { db -> AppDatabase.MIGRATION_2_7.migrate(db) }
    }

    @Test
    fun migration_2_7_drops_orphan_playlist_tracks_without_fk_crash() {
        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            val db = JdbcSupportSQLiteDatabase(conn)
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("CREATE TABLE cached_tracks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, localFilePath TEXT, originalUrl TEXT NOT NULL, durationMs INTEGER NOT NULL, cachedAtTimestamp INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE favorite_tracks (id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, audioUrl TEXT NOT NULL, durationMs INTEGER NOT NULL, favoritedAtTimestamp INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE play_history (historyId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, trackId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, audioUrl TEXT NOT NULL, durationMs INTEGER NOT NULL DEFAULT 0, playedAtTimestamp INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE local_playlists (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            db.execSQL("INSERT INTO local_playlists (id, name, createdAt) VALUES (1, 'Valid', 100)")
            db.execSQL("CREATE TABLE playlist_tracks (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, playlistId INTEGER NOT NULL, trackId TEXT NOT NULL, title TEXT NOT NULL, artist TEXT NOT NULL, audioUrl TEXT NOT NULL, durationMs INTEGER NOT NULL DEFAULT 0, isLocal INTEGER NOT NULL DEFAULT 1, addedAt INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("INSERT INTO playlist_tracks (playlistId, trackId, title, artist, audioUrl) VALUES (1, 'ok', 'Ok Song', 'A', 'u1')")
            db.execSQL("INSERT INTO playlist_tracks (playlistId, trackId, title, artist, audioUrl) VALUES (999, 'orphan', 'Orphan Song', 'B', 'u2')")

            AppDatabase.MIGRATION_2_7.migrate(db)

            db.query("SELECT COUNT(*) FROM playlist_tracks").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
            db.query("SELECT trackId FROM playlist_tracks").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals("ok", c.getString(0))
            }
        }
    }
}
