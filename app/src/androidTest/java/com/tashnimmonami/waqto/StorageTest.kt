package com.tashnimmonami.waqto

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tashnimmonami.waqto.data.AppRule
import com.tashnimmonami.waqto.data.Checkpoint
import com.tashnimmonami.waqto.data.DailyGoal
import com.tashnimmonami.waqto.data.SessionRow
import com.tashnimmonami.waqto.data.UsageDatabase
import com.tashnimmonami.waqto.data.UsageRepository
import com.tashnimmonami.waqto.domain.ClosedSession
import com.tashnimmonami.waqto.domain.OpenSession
import com.tashnimmonami.waqto.domain.ReportingTime
import com.tashnimmonami.waqto.export.BackupFiles
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val time = ReportingTime(ZoneId.of("UTC"), 0)
    private val start = Instant.parse("2026-12-26T23:59:45Z").toEpochMilli()
    private val day = time.dayAt(start).toEpochDay()

    @Test
    fun insertingTwiceAndDeletingOneSliceKeepsAggregatesConsistent() = runBlocking {
        inMemory { repository ->
            val row = ClosedSession(OpenSession(UUID.randomUUID().toString(), "com.example.session", start, true, "live"), start + 30_000)
            repeat(2) { repository.record(listOf(row), listOf(start), time, Checkpoint(cursor = start)) }
            assertEquals(day, repository.dao.firstDay())
            val totals = repository.dao.observeDays(day, day + 1).first()
            assertEquals(listOf(15_000L, 15_000L), totals.map { it.duration })
            assertEquals(listOf(1L, 0L), totals.map { it.openings })
            val hour = repository.dao.observeHours(day, time.startOf(time.dayAt(start)),
                time.startOf(time.dayAt(start).plusDays(1)), null).first()
            assertEquals(15_000L, hour.last().total)
            assertEquals(1L, repository.dao.observeUnlocks(day, day + 1).first().single().count)
            val slice = repository.dao.timeline(day, Long.MAX_VALUE, "", 20).single()
            repository.deleteSession(slice)
            assertEquals(0L, repository.dao.dayTotal(day))
            assertEquals(15_000L, repository.dao.dayTotal(day + 1))
            assertTrue(checkNotNull(repository.dao.checkpoint()).cursor > 0L)
        }
    }

    @Test
    fun rejectedTransactionLeavesHistoryAndCheckpointConsistent() = runBlocking {
        inMemory { repository ->
            try {
                repository.transaction {
                    val row = ClosedSession(OpenSession(UUID.randomUUID().toString(), "com.example.rollback", start, true, "live"), start + 10_000)
                    repository.record(listOf(row), emptyList(), time, Checkpoint(cursor = start))
                    error("Interrupted")
                }
            } catch (error: IllegalStateException) {
                assertEquals("Interrupted", error.message)
            }
            assertEquals(0L, repository.dao.dayTotal(day))
            assertEquals(null, repository.dao.checkpoint())
        }
    }

    @Test
    fun aggregateAndKeysetQueriesStayCorrectWithTwentyThousandSessions(): Unit = runBlocking {
        inMemory { repository ->
            val pkg = "com.example.scale"
            val base = time.startOf(time.dayAt(start))
            val insertedAt = SystemClock.elapsedRealtime()
            repository.transaction {
                repeat(200) { dayOffset ->
                    val rows = List(100) { segment ->
                        val at = base + dayOffset * 86_400_000L + segment * 60_000L
                        SessionRow("benchmark:$at", pkg, day + dayOffset, at, at + 10_000, 10_000, 1, "live")
                    }
                    assertEquals(100, repository.addSessions(rows))
                }
            }
            val queriedAt = SystemClock.elapsedRealtime()
            val totals = repository.dao.observeDays(day, day + 199).first()
            val first = repository.dao.timeline(day, Long.MAX_VALUE, "", 50)
            val last = first.last()
            val second = repository.dao.timeline(day, last.start, last.id, 50)
            assertEquals(200, totals.size)
            assertEquals(200_000_000L, totals.sumOf { it.duration })
            assertEquals(100, (first + second).map { it.id }.toSet().size)
            Log.i("WaqtoVerification", "20k fixture insert: ${queriedAt - insertedAt} ms; daily aggregate and two timeline pages: ${SystemClock.elapsedRealtime() - queriedAt} ms")
        }
    }

    @Test
    fun appsWithoutACategoryShareOneTotal() = runBlocking {
        inMemory { repository ->
            val rows = listOf("com.example.norule", "com.example.blank", "com.example.work").mapIndexed { index, pkg ->
                val at = start - 60_000L * (index + 1)
                SessionRow("category:$at", pkg, day, at, at + 1_000, 1_000, 1, "live")
            }
            repository.addSessions(rows)
            repository.dao.saveRule(AppRule("com.example.blank", "Blank"))
            repository.dao.saveRule(AppRule("com.example.work", "Work", category = "Work"))
            val totals = repository.dao.observeCategories(day, day).first().associate { it.category to it.duration }
            assertEquals(mapOf("Uncategorized" to 2_000L, "Work" to 1_000L), totals)
            assertEquals(2, repository.dao.observeCategories(day, day).first().size)
        }
    }

    @Test
    fun backupRestoresGoalAndRulesUnlessTheUserChangedThem() = runBlocking {
        val repository = context.waqto.repository
        val dao = repository.dao
        val savedGoal = dao.goal() ?: DailyGoal()
        val savedRules = dao.rules()
        val auto = "com.example.rule.auto"
        val custom = "com.example.rule.custom"
        val backup = File.createTempFile("waqto-rules-", ".json", context.cacheDir)
        try {
            dao.saveGoal(DailyGoal(minutes = 90, threshold = 75))
            dao.saveRule(AppRule(auto, "Auto", track = false, goalMinutes = 25))
            dao.saveRule(AppRule(custom, "Custom", goalMinutes = 25))
            val files = BackupFiles(context)
            files.export(Uri.fromFile(backup), true, -1, -1)

            dao.saveGoal(DailyGoal())
            dao.saveRule(AppRule(auto, "Auto"))
            dao.saveRule(AppRule(custom, "Custom", goalMinutes = 40))
            files.merge(Uri.fromFile(backup))

            val rules = dao.rules().associateBy(AppRule::pkg)
            assertEquals(AppRule(auto, "Auto", track = false, goalMinutes = 25), rules[auto])
            assertEquals(40, rules[custom]?.goalMinutes)
            assertEquals(90, dao.goal()?.minutes)

            dao.saveGoal(DailyGoal(minutes = 30))
            files.merge(Uri.fromFile(backup))
            assertEquals(30, dao.goal()?.minutes)
        } finally {
            dao.clearRules()
            savedRules.forEach { dao.saveRule(it) }
            dao.saveGoal(savedGoal)
            backup.delete()
        }
        Unit
    }

    @Test
    fun settingsFallbackHomeIsNotTreatedAsALauncher() = runBlocking {
        val launchers = context.waqto.catalog.launcherPackages()
        assertTrue(launchers.isNotEmpty())
        assertTrue("com.android.settings" !in launchers)
    }

    private suspend fun <T> inMemory(block: suspend (UsageRepository) -> T): T {
        val db = Room.inMemoryDatabaseBuilder(context, UsageDatabase::class.java).build()
        return try {
            block(UsageRepository(db))
        } finally {
            db.close()
        }
    }

    @Test
    fun backupRoundTripDeduplicatesAndDoesNotCommitPartialImports() = runBlocking {
        val repository = context.waqto.repository
        val pkg = "com.example.backup.test"
        repository.deleteApp(pkg)
        val backup = File.createTempFile("waqto-valid-", ".json", context.cacheDir)
        val invalid = File.createTempFile("waqto-invalid-", ".json", context.cacheDir)
        try {
            val row = ClosedSession(OpenSession(UUID.randomUUID().toString(), pkg, start, true, "live"), start + 14_000)
            repository.record(listOf(row), emptyList(), time, null)
            val files = BackupFiles(context)
            files.export(Uri.fromFile(backup), true, day, day)
            invalid.writeText(backup.readText().substringBeforeLast("}"))
            repository.deleteApp(pkg)
            try {
                files.merge(Uri.fromFile(invalid))
                fail("An incomplete backup should fail.")
            } catch (_: java.io.IOException) {
                assertEquals(0L, repository.dao.appTotal(day, pkg))
            } catch (_: IllegalStateException) {
                assertEquals(0L, repository.dao.appTotal(day, pkg))
            }
            assertEquals(1, files.merge(Uri.fromFile(backup)).added)
            assertEquals(0, files.merge(Uri.fromFile(backup)).added)
            assertEquals(14_000L, repository.dao.appTotal(day, pkg))
        } finally {
            repository.deleteApp(pkg)
            backup.delete()
            invalid.delete()
        }
        Unit
    }
}
