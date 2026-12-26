package com.tashnimmonami.waqto.export

import android.content.Context
import android.net.Uri
import android.util.JsonReader
import android.util.JsonWriter
import com.tashnimmonami.waqto.data.AppRule
import com.tashnimmonami.waqto.data.DailyGoal
import com.tashnimmonami.waqto.data.SessionRow
import com.tashnimmonami.waqto.data.UnlockRow
import com.tashnimmonami.waqto.waqto
import java.io.FilterReader
import java.io.IOException
import java.io.Reader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class BackupFiles(private val context: Context) {
    private val graph get() = context.waqto
    private val repository get() = graph.repository
    private val dao get() = repository.dao

    suspend fun export(uri: Uri, json: Boolean, first: Long, last: Long) = withContext(Dispatchers.IO) {
        val output = context.contentResolver.openOutputStream(uri, "wt")
            ?: throw IOException("Could not open the selected file.")
        output.bufferedWriter().use { writer ->
            repository.transaction {
                if (json) {
                    JsonWriter(writer).apply {
                        beginObject()
                        name("format").value(FORMAT)
                        name("version").value(VERSION)
                        name("sessions").beginArray()
                        sessionPages(first, last) { writeSession(it) }
                        endArray()
                        name("unlocks").beginArray()
                        var cursor = 0L
                        do {
                            val page = dao.exportUnlocks(first, last, cursor, PAGE)
                            for (unlock in page) {
                                beginArray().value(unlock.at).value(unlock.day).endArray()
                            }
                            if (page.isNotEmpty()) cursor = page.last().at
                        } while (page.size == PAGE)
                        endArray()
                        name("appRules").beginArray()
                        for (rule in dao.rules()) writeRule(rule)
                        endArray()
                        val goal = dao.goal() ?: DailyGoal()
                        name("dailyGoal").beginArray().value(goal.minutes.toLong()).value(goal.threshold.toLong()).endArray()
                        endObject()
                        flush()
                    }
                } else {
                    writer.appendLine("package,reporting_date,start_epoch_ms,end_epoch_ms,duration_ms,app_openings,source")
                    sessionPages(first, last) {
                        writer.appendLine("${it.pkg},${java.time.LocalDate.ofEpochDay(it.day)},${it.start},${it.end},${it.duration},${it.openings},${it.source}")
                    }
                }
            }
        }
    }

    suspend fun merge(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("Could not open the selected file.")
        JsonReader(LimitedReader(input.bufferedReader())).use { reader ->
            repository.writer.withLock {
                repository.transaction { readBackup(reader) }
            }
        }
    }

    private suspend fun readBackup(reader: JsonReader): ImportResult {
        var added = 0
        var skipped = 0
        // Tracking stores a label-only rule for every used app. Only rules the user changed take precedence.
        val localRules = dao.rules().associateBy(AppRule::pkg)
        val keptRules = localRules.values.filter { it != AppRule(it.pkg, it.label) }.mapTo(mutableSetOf(), AppRule::pkg)
        val options = graph.settings.current()
        val firstDay = if (options.retention > 0) {
            options.reporting().dayAt(System.currentTimeMillis()).toEpochDay() - options.retention + 1
        } else MIN_DAY
        val live = graph.state.value.active
        val now = System.currentTimeMillis()
        with(reader) {
            beginObject()
            require(nextName() == "format" && nextString() == FORMAT) { "This is not a Waqto JSON backup." }
            require(nextName() == "version" && nextLong() == VERSION) { "Unsupported Waqto backup version." }
            require(nextName() == "sessions") { "The sessions section is missing." }
            beginArray()
            while (hasNext()) {
                val row = readSession()
                val overlapsLive = live != null && row.start < now && row.end > live.start
                if (row.day < firstDay || overlapsLive ||
                    dao.overlaps(row.day - 3, row.day + 3, row.start, row.end)
                ) {
                    skipped++
                } else {
                    val inserted = repository.addSessions(listOf(row))
                    added += inserted
                    skipped += 1 - inserted
                }
            }
            endArray()
            require(nextName() == "unlocks") { "The unlocks section is missing." }
            beginArray()
            val unlocks = ArrayList<UnlockRow>(PAGE)
            while (hasNext()) {
                beginArray()
                val at = nextLong()
                val day = nextLong()
                endArray()
                require(at in MIN_TIME..MAX_TIME && day in MIN_DAY..MAX_DAY && coherentDay(at, day)) { "Invalid unlock record." }
                if (day >= firstDay) unlocks.add(UnlockRow(at, day))
                if (unlocks.size == PAGE) {
                    dao.insertUnlocks(unlocks)
                    unlocks.clear()
                }
            }
            endArray()
            if (unlocks.isNotEmpty()) dao.insertUnlocks(unlocks)
            require(nextName() == "appRules") { "The app rules section is missing." }
            beginArray()
            while (hasNext()) {
                val rule = readRule()
                if (keptRules.add(rule.pkg)) {
                    dao.saveRule(rule.copy(label = rule.label.ifBlank { localRules[rule.pkg]?.label.orEmpty() }))
                }
            }
            endArray()
            require(nextName() == "dailyGoal") { "The daily goal section is missing." }
            beginArray()
            val minutes = nextInt()
            val threshold = nextInt()
            endArray()
            require(minutes in 0..1440 && threshold in 10..100) { "Invalid overall goal." }
            if ((dao.goal()?.minutes ?: 0) == 0 && minutes > 0) dao.saveGoal(DailyGoal(minutes = minutes, threshold = threshold))
            endObject()
            require(peek() == android.util.JsonToken.END_DOCUMENT) { "Unexpected content after the backup." }
        }
        return ImportResult(added, skipped)
    }

    private suspend fun sessionPages(first: Long, last: Long, emit: (SessionRow) -> Unit) {
        var day = first - 1
        var start = 0L
        var id = ""
        do {
            val page = dao.exportPage(first, last, day, start, id, PAGE)
            for (row in page) emit(row)
            page.lastOrNull()?.let {
                day = it.day
                start = it.start
                id = it.id
            }
        } while (page.size == PAGE)
    }

    private fun JsonWriter.writeSession(row: SessionRow) {
        beginArray().value(row.id).value(row.pkg).value(row.day).value(row.start).value(row.end)
            .value(row.duration).value(row.openings.toLong()).value(row.source).endArray()
    }

    private fun JsonReader.readSession(): SessionRow {
        beginArray()
        val id = nextString()
        val pkg = nextString()
        val day = nextLong()
        val start = nextLong()
        val end = nextLong()
        val duration = nextLong()
        val openings = nextInt()
        val source = nextString()
        endArray()
        require(id.length <= 53 && SESSION_ID.matches(id) && id.endsWith(":$start") &&
            validPackage(pkg) && day in MIN_DAY..MAX_DAY && coherentDay(start, day) &&
            start in MIN_TIME..MAX_TIME && end in MIN_TIME..MAX_TIME &&
            duration in 1..MAX_SESSION && end - start == duration && openings in 0..1 &&
            source in SOURCES) { "Invalid usage session." }
        return SessionRow(id, pkg, day, start, end, duration, openings, source)
    }

    private fun JsonWriter.writeRule(rule: AppRule) {
        beginArray().value(rule.pkg).value(rule.label).value(rule.track).value(rule.overlay)
            .value(rule.category).value(rule.goalMinutes.toLong()).value(rule.reminderMinutes.toLong()).endArray()
    }

    private fun JsonReader.readRule(): AppRule {
        beginArray()
        val pkg = nextString()
        val label = nextString()
        val track = nextBoolean()
        val overlay = nextBoolean()
        val category = nextString()
        val goal = nextInt()
        val reminder = nextInt()
        endArray()
        require(validPackage(pkg) && label.length <= 120 && category.length <= 40 &&
            goal in 0..1440 && reminder in 0..1440) { "Invalid app rule." }
        return AppRule(pkg, label, track, overlay, category, goal, reminder)
    }

    private fun validPackage(pkg: String) = pkg.length <= 255 && PACKAGE.matches(pkg)
    private fun coherentDay(at: Long, day: Long) = day in (Math.floorDiv(at, 86_400_000L) - 2)..(Math.floorDiv(at, 86_400_000L) + 1)

    private class LimitedReader(source: Reader) : FilterReader(source) {
        private var count = 0L
        private var stringLength = 0
        private var inString = false
        private var escaped = false

        override fun read(buffer: CharArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read < 0) return read
            count += read
            if (count > MAX_CHARS) throw IOException("Backups larger than 64 million characters are unsupported.")
            for (i in offset until offset + read) scan(buffer[i])
            return read
        }

        private fun scan(ch: Char) {
            if (!inString) {
                if (ch == '"') {
                    inString = true
                    stringLength = 0
                }
                return
            }
            if (++stringLength > 4096) throw IOException("A field in this backup is too long.")
            when {
                escaped -> escaped = false
                ch == '\\' -> escaped = true
                ch == '"' -> inString = false
            }
        }
    }

    companion object {
        private const val FORMAT = "waqto-backup"
        private const val VERSION = 1L
        private const val MAX_CHARS = 64L * 1024 * 1024
        private const val MIN_TIME = 0L
        private const val MAX_TIME = 253_402_300_799_999L
        private const val MIN_DAY = -2L
        private const val MAX_DAY = 2_932_899L
        private const val MAX_SESSION = 49 * 3_600_000L
        private const val PAGE = 256
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)*")
        private val SESSION_ID = Regex("[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}:[0-9]{1,15}")
        private val SOURCES = setOf("live", "android_history")
    }
}

data class ImportResult(val added: Int, val skipped: Int)
