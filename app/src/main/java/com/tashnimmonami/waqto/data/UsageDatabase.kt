package com.tashnimmonami.waqto.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "sessions", indices = [Index("day", "start", "id"), Index("pkg", "day", "start")])
data class SessionRow(
    @PrimaryKey val id: String,
    val pkg: String,
    val day: Long,
    val start: Long,
    val end: Long,
    val duration: Long,
    val openings: Int,
    val source: String,
)

@Entity(tableName = "daily_usage", primaryKeys = ["day", "pkg"], indices = [Index("pkg", "day")])
data class DailyUsage(
    val day: Long,
    val pkg: String,
    val duration: Long,
    val openings: Long,
    val lastUsed: Long,
)

@Entity(tableName = "unlocks", indices = [Index("day")])
data class UnlockRow(@PrimaryKey val at: Long, val day: Long)

@Entity(tableName = "app_rules")
data class AppRule(
    @PrimaryKey val pkg: String,
    val label: String = "",
    val track: Boolean = true,
    val overlay: Boolean = true,
    val category: String = "",
    val goalMinutes: Int = 0,
    val reminderMinutes: Int = 0,
)

@Entity(tableName = "tracking_checkpoint")
data class Checkpoint(
    @PrimaryKey val key: Int = 0,
    val cursor: Long = 0,
    val observed: Long = 0,
    val elapsed: Long = 0,
    val bootCount: Int = -1,
    val activeId: String? = null,
    val activePkg: String? = null,
    val activeStart: Long = 0,
    val activeOrigin: Long = 0,
    val pauseAt: Long? = null,
    val opening: Boolean = false,
    val source: String = "live",
    val interactive: Boolean = true,
    val locked: Boolean = false,
    val anchorZone: String = "",
    val resetMinute: Int = 0,
    val enabled: Boolean = false,
)

@Entity(tableName = "daily_goal")
data class DailyGoal(@PrimaryKey val key: Int = 0, val minutes: Int = 0, val threshold: Int = 100)

@Entity(tableName = "reminder_log", primaryKeys = ["code", "day"])
data class ReminderMark(val code: String, val day: Long)

data class AppSummary(
    val pkg: String,
    val duration: Long,
    val openings: Long,
    val label: String?,
    val category: String?,
)

data class DaySummary(val day: Long, val duration: Long, val openings: Long)
data class UnlockSummary(val day: Long, val count: Long)
data class HourUsage(val slot: Int, val total: Long)
data class CategoryUsage(val category: String, val duration: Long)

@Dao
interface UsageDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSessions(rows: List<SessionRow>): List<Long>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertDaily(row: DailyUsage): Long

    @Query("""
        UPDATE daily_usage SET duration = duration + :duration, openings = openings + :openings,
        lastUsed = MAX(lastUsed, :lastUsed) WHERE day = :day AND pkg = :pkg
    """)
    suspend fun updateDaily(day: Long, pkg: String, duration: Long, openings: Int, lastUsed: Long): Int

    @Query("""
        SELECT d.pkg, SUM(d.duration) AS duration, SUM(d.openings) AS openings, r.label, r.category
        FROM daily_usage d LEFT JOIN app_rules r ON d.pkg = r.pkg
        WHERE d.day BETWEEN :first AND :last GROUP BY d.pkg ORDER BY duration DESC
    """)
    fun observeApps(first: Long, last: Long): Flow<List<AppSummary>>

    @Query("""
        SELECT day, SUM(duration) AS duration, SUM(openings) AS openings
        FROM daily_usage WHERE day BETWEEN :first AND :last GROUP BY day ORDER BY day
    """)
    fun observeDays(first: Long, last: Long): Flow<List<DaySummary>>

    @Query("""
        SELECT day, SUM(duration) AS duration, SUM(openings) AS openings
        FROM daily_usage WHERE pkg = :pkg AND day BETWEEN :first AND :last GROUP BY day ORDER BY day
    """)
    fun observeAppDays(pkg: String, first: Long, last: Long): Flow<List<DaySummary>>

    @Query("""
        SELECT COALESCE(NULLIF(r.category, ''), 'Uncategorized') AS category, SUM(d.duration) AS duration
        FROM daily_usage d LEFT JOIN app_rules r ON d.pkg = r.pkg
        WHERE d.day BETWEEN :first AND :last
        GROUP BY COALESCE(NULLIF(r.category, ''), 'Uncategorized') ORDER BY duration DESC
    """)
    fun observeCategories(first: Long, last: Long): Flow<List<CategoryUsage>>

    @Query("SELECT MIN(day) FROM daily_usage")
    suspend fun firstDay(): Long?

    @Query("SELECT COALESCE(SUM(duration), 0) FROM daily_usage WHERE day = :day")
    suspend fun dayTotal(day: Long): Long

    @Query("SELECT COALESCE(SUM(duration), 0) FROM daily_usage WHERE day = :day AND pkg = :pkg")
    suspend fun appTotal(day: Long, pkg: String): Long

    @Query("""
        WITH RECURSIVE slots(slot, lo, hi) AS (
            SELECT 0, :start, MIN(:start + 3600000, :end)
            UNION ALL
            SELECT slot + 1, hi, MIN(hi + 3600000, :end) FROM slots WHERE hi < :end
        )
        SELECT slot, COALESCE(SUM(MIN(s.end, hi) - MAX(s.start, lo)), 0) AS total
        FROM slots LEFT JOIN sessions s
          ON s.day = :day AND s.start < hi AND s.end > lo AND (:pkg IS NULL OR s.pkg = :pkg)
        GROUP BY slot ORDER BY slot
    """)
    fun observeHours(day: Long, start: Long, end: Long, pkg: String?): Flow<List<HourUsage>>

    @Query("""
        SELECT * FROM sessions WHERE day = :day
        AND (start < :before OR (start = :before AND id < :id))
        ORDER BY start DESC, id DESC LIMIT :limit
    """)
    suspend fun timeline(day: Long, before: Long, id: String, limit: Int): List<SessionRow>

    @Query("""
        SELECT * FROM sessions
        WHERE day BETWEEN :first AND :last AND (day > :afterDay OR
            (day = :afterDay AND (start > :afterStart OR (start = :afterStart AND id > :afterId))))
        ORDER BY day, start, id LIMIT :limit
    """)
    suspend fun exportPage(first: Long, last: Long, afterDay: Long, afterStart: Long, afterId: String, limit: Int): List<SessionRow>

    @Query("""
        SELECT EXISTS(SELECT 1 FROM sessions
        WHERE day BETWEEN :minDay AND :maxDay AND start < :end AND end > :start)
    """)
    suspend fun overlaps(minDay: Long, maxDay: Long, start: Long, end: Long): Boolean

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM sessions WHERE pkg = :pkg")
    suspend fun deleteApp(pkg: String)

    @Query("DELETE FROM sessions WHERE day BETWEEN :first AND :last")
    suspend fun deleteSessionsIn(first: Long, last: Long)

    @Query("DELETE FROM daily_usage WHERE day BETWEEN :first AND :last")
    suspend fun clearDailyIn(first: Long, last: Long)

    @Query("""
        INSERT INTO daily_usage (day, pkg, duration, openings, lastUsed)
        SELECT day, pkg, SUM(duration), SUM(openings), MAX(end)
        FROM sessions WHERE day BETWEEN :first AND :last GROUP BY day, pkg
    """)
    suspend fun rebuildDailyIn(first: Long, last: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertUnlocks(rows: List<UnlockRow>)

    @Query("SELECT day, COUNT(*) AS count FROM unlocks WHERE day BETWEEN :first AND :last GROUP BY day ORDER BY day")
    fun observeUnlocks(first: Long, last: Long): Flow<List<UnlockSummary>>

    @Query("SELECT * FROM unlocks WHERE day BETWEEN :first AND :last AND at > :after ORDER BY at LIMIT :limit")
    suspend fun exportUnlocks(first: Long, last: Long, after: Long, limit: Int): List<UnlockRow>

    @Query("DELETE FROM unlocks WHERE day BETWEEN :first AND :last")
    suspend fun deleteUnlocksIn(first: Long, last: Long)

    @Upsert
    suspend fun saveRule(rule: AppRule)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun saveNewRule(rule: AppRule)

    @Query("UPDATE app_rules SET label = :label WHERE pkg = :pkg AND label = ''")
    suspend fun fillLabel(pkg: String, label: String)

    @Query("SELECT * FROM app_rules ORDER BY pkg")
    fun observeRules(): Flow<List<AppRule>>

    @Query("SELECT * FROM app_rules ORDER BY pkg")
    suspend fun rules(): List<AppRule>

    @Query("DELETE FROM app_rules")
    suspend fun clearRules()

    @Upsert
    suspend fun saveCheckpoint(checkpoint: Checkpoint)

    @Query("SELECT * FROM tracking_checkpoint LIMIT 1")
    suspend fun checkpoint(): Checkpoint?

    @Upsert
    suspend fun saveGoal(goal: DailyGoal)

    @Query("SELECT * FROM daily_goal LIMIT 1")
    fun observeGoal(): Flow<DailyGoal?>

    @Query("SELECT * FROM daily_goal LIMIT 1")
    suspend fun goal(): DailyGoal?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun markReminder(mark: ReminderMark): Long

    @Query("DELETE FROM reminder_log WHERE day < :before OR day > :after")
    suspend fun pruneReminders(before: Long, after: Long)

    @Query("DELETE FROM reminder_log")
    suspend fun clearReminders()
}

@Database(
    version = 1,
    entities = [SessionRow::class, DailyUsage::class, UnlockRow::class, AppRule::class,
        Checkpoint::class, DailyGoal::class, ReminderMark::class],
    exportSchema = true,
)
abstract class UsageDatabase : RoomDatabase() {
    abstract fun usage(): UsageDao
}
