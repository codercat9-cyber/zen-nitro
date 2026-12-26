package com.zen.blaster.core

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

// ============================================================================
//  История трафика Proxy / Direct (SQLite WAL, без Room/KSP).
//  Хранение: 90 дней. Часовые бакеты за 24ч, дневные за 7/30/90д.
// ============================================================================
class TrafficStore(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "zen_traffic.db", null, 1) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS traffic_buckets (
                bucket_ts INTEGER NOT NULL,
                route TEXT NOT NULL,
                profile TEXT NOT NULL,
                rx INTEGER NOT NULL DEFAULT 0,
                tx INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (bucket_ts, route, profile)
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    fun addDelta(epochSec: Long, route: String, profile: String, rxDelta: Long, txDelta: Long) {
        if (rxDelta <= 0L && txDelta <= 0L) return
        val bucket = bucketStart(epochSec, HOUR_SECS)
        val db = writableDatabase
        db.execSQL(
            """
            INSERT INTO traffic_buckets(bucket_ts, route, profile, rx, tx)
            VALUES(?, ?, ?, ?, ?)
            ON CONFLICT(bucket_ts, route, profile)
            DO UPDATE SET rx = rx + excluded.rx, tx = tx + excluded.tx
            """.trimIndent(),
            arrayOf<Any>(bucket, route, profile, rxDelta.coerceAtLeast(0L), txDelta.coerceAtLeast(0L)),
        )
    }

    fun queryTotals(fromEpochSec: Long, routeFilter: String? = null): List<Row> {
        val db = readableDatabase
        val rows = mutableListOf<Row>()
        val sql = if (routeFilter.isNullOrEmpty()) {
            "SELECT bucket_ts, route, profile, rx, tx FROM traffic_buckets WHERE bucket_ts >= ? ORDER BY bucket_ts ASC"
        } else {
            "SELECT bucket_ts, route, profile, rx, tx FROM traffic_buckets WHERE bucket_ts >= ? AND route = ? ORDER BY bucket_ts ASC"
        }
        val args = if (routeFilter.isNullOrEmpty()) arrayOf(fromEpochSec.toString()) else arrayOf(fromEpochSec.toString(), routeFilter)
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                rows += Row(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4))
            }
        }
        return rows
    }

    fun pruneOld(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Int {
        val cutoff = nowEpochSec - RETENTION_SECS
        return writableDatabase.delete("traffic_buckets", "bucket_ts < ?", arrayOf(cutoff.toString()))
    }

    data class Row(val bucketTs: Long, val route: String, val profile: String, val rx: Long, val tx: Long)

    companion object {
        const val HOUR_SECS = 3600L
        const val DAY_SECS = 86_400L
        const val RETENTION_SECS = 90L * DAY_SECS

        fun bucketStart(epochSec: Long, bucketSecs: Long): Long =
            if (bucketSecs <= 0L) epochSec else (epochSec / bucketSecs) * bucketSecs

        fun aggregateByProfile(rows: List<Row>, routeFilter: String? = null): Map<String, Pair<Long, Long>> {
            val out = linkedMapOf<String, Pair<Long, Long>>()
            for (r in rows) {
                if (!routeFilter.isNullOrEmpty() && r.route != routeFilter) continue
                val cur = out[r.profile] ?: (0L to 0L)
                out[r.profile] = (cur.first + r.rx) to (cur.second + r.tx)
            }
            return out
        }
    }
}
