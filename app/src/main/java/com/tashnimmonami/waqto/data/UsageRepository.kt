package com.tashnimmonami.waqto.data

import androidx.room.withTransaction
import com.tashnimmonami.waqto.domain.ClosedSession
import com.tashnimmonami.waqto.domain.ReportingTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class UsageRepository(private val database: UsageDatabase) {
    val dao = database.usage()
    val writer = Mutex()
    private val mutableRevision = MutableStateFlow(0L)
    val revision = mutableRevision.asStateFlow()

    suspend fun record(
        closed: List<ClosedSession>,
        unlocks: List<Long>,
        reporting: ReportingTime,
        checkpoint: Checkpoint?,
    ) {
        database.withTransaction {
            addSessions(closed.flatMap { (session, end) ->
                reporting.split(session.start, end).map { slice ->
                    SessionRow(
                        "${session.id}:${slice.start}", session.pkg, slice.day, slice.start, slice.end,
                        slice.end - slice.start, if (session.countsOpening && slice.start == session.start) 1 else 0,
                        session.source,
                    )
                }.toList()
            })
            if (unlocks.isNotEmpty()) {
                dao.insertUnlocks(unlocks.map { UnlockRow(it, reporting.dayAt(it).toEpochDay()) })
            }
            if (checkpoint != null) dao.saveCheckpoint(checkpoint)
        }
    }

    suspend fun addSessions(rows: List<SessionRow>): Int {
        if (rows.isEmpty()) return 0
        val inserted = dao.insertSessions(rows)
        var count = 0
        for ((index, row) in rows.withIndex()) {
            if (inserted[index] == -1L) continue
            if (dao.updateDaily(row.day, row.pkg, row.duration, row.openings, row.end) == 0) {
                dao.insertDaily(DailyUsage(row.day, row.pkg, row.duration, row.openings.toLong(), row.end))
            }
            count++
        }
        return count
    }

    suspend fun <T> transaction(run: suspend () -> T): T = database.withTransaction { run() }

    suspend fun deleteHistory(first: Long, last: Long) = erase {
        dao.deleteSessionsIn(first, last)
        dao.clearDailyIn(first, last)
        dao.deleteUnlocksIn(first, last)
    }

    suspend fun deleteApp(pkg: String) = erase {
        dao.deleteApp(pkg)
        rebuild(Long.MIN_VALUE, Long.MAX_VALUE)
    }

    suspend fun deleteSession(row: SessionRow) = erase {
        dao.deleteSession(row.id)
        rebuild(row.day, row.day)
    }

    suspend fun reset() = erase {
        dao.deleteSessionsIn(Long.MIN_VALUE, Long.MAX_VALUE)
        dao.clearDailyIn(Long.MIN_VALUE, Long.MAX_VALUE)
        dao.deleteUnlocksIn(Long.MIN_VALUE, Long.MAX_VALUE)
        dao.clearRules()
        dao.clearReminders()
        dao.saveGoal(DailyGoal())
    }

    suspend fun retainFrom(day: Long) {
        database.withTransaction {
            dao.deleteSessionsIn(Long.MIN_VALUE, day - 1)
            dao.clearDailyIn(Long.MIN_VALUE, day - 1)
            dao.deleteUnlocksIn(Long.MIN_VALUE, day - 1)
        }
    }

    private suspend fun rebuild(first: Long, last: Long) {
        dao.clearDailyIn(first, last)
        dao.rebuildDailyIn(first, last)
    }

    private suspend fun erase(action: suspend () -> Unit) = writer.withLock {
        database.withTransaction {
            action()
            val now = System.currentTimeMillis()
            dao.saveCheckpoint(Checkpoint(cursor = now, observed = now))
        }
        mutableRevision.value++
    }
}
