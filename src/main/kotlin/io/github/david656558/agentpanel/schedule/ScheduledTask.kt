package io.github.david656558.agentpanel.schedule

import com.google.gson.JsonObject
import com.intellij.util.xmlb.annotations.Tag
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit

enum class Repeat { ONCE, HOURLY, DAILY, WEEKDAYS, WEEKLY }

enum class Outcome { NONE, DONE, FAILED, SKIPPED, STOPPED }

/** A prompt that Claude gets at a set time. The fields can be changed only because the IDE needs that to read them from its settings. */
@Tag("task")
data class ScheduledTask(
    var id: String = "",
    var prompt: String = "",
    /** The project in which the task runs. */
    var directory: String = "",
    /** The worktree of that project in which Claude works, or empty for the project itself. */
    var worktree: String = "",
    var repeat: Repeat = Repeat.DAILY,
    /** For example "09:00". Of an hourly task only the minutes count. */
    var time: String = "09:00",
    /** For example "2027-01-02", only for a task that runs once. */
    var date: String = "",
    /** 1 is Monday, only for a weekly task. */
    var weekday: Int = 1,
    var model: String = "",
    var permissionMode: String = "",
    /** Run it as soon as possible when its time passed while the IDE or the project was closed. */
    var catchUp: Boolean = true,
    var enabled: Boolean = true,
    /** Milliseconds, like all times below; 0 when there is no next run. */
    var nextAt: Long = 0,
    var lastAt: Long = 0,
    var lastOutcome: Outcome = Outcome.NONE,
    var lastSession: String = "",
) {
    val title: String get() = prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(MAX_TITLE_CHARS).orEmpty()

    /** The first time after [moment], or null when a task that runs once is over or the fields make no sense. */
    fun runAfter(moment: Instant, zone: ZoneId = ZoneId.systemDefault()): Instant? {
        val from = moment.atZone(zone)
        val at: LocalTime
        val day: LocalDate?
        try {
            at = LocalTime.parse(time)
            day = if (repeat == Repeat.ONCE) LocalDate.parse(date) else null
        } catch (_: DateTimeParseException) {
            return null
        }
        val days = generateSequence(from.toLocalDate()) { it.plusDays(1) }.take(8)
        val next: ZonedDateTime? = when (repeat) {
            Repeat.ONCE -> ZonedDateTime.of(day, at, zone)
            Repeat.HOURLY -> from.truncatedTo(ChronoUnit.HOURS).withMinute(at.minute).let { if (it.isAfter(from)) it else it.plusHours(1) }
            Repeat.DAILY -> days.firstAt(at, from)
            Repeat.WEEKDAYS -> days.filter { it.dayOfWeek < DayOfWeek.SATURDAY }.firstAt(at, from)
            Repeat.WEEKLY -> days.filter { it.dayOfWeek.value == weekday }.firstAt(at, from)
        }
        return next?.takeIf { it.isAfter(from) }?.toInstant()
    }

    private fun Sequence<LocalDate>.firstAt(at: LocalTime, from: ZonedDateTime) =
        map { ZonedDateTime.of(it, at, from.zone) }.firstOrNull { it.isAfter(from) }

    fun toJson(running: Boolean, here: Boolean) = json {
        addProperty("id", id)
        addProperty("title", title)
        addProperty("prompt", prompt)
        addProperty("directory", directory)
        addProperty("worktree", worktree)
        addProperty("repeat", repeat.name.lowercase())
        addProperty("time", time)
        addProperty("date", date)
        addProperty("weekday", weekday)
        addProperty("model", model)
        addProperty("mode", permissionMode)
        addProperty("catchUp", catchUp)
        addProperty("enabled", enabled)
        addProperty("next", nextAt)
        addProperty("last", lastAt)
        addProperty("outcome", lastOutcome.name.lowercase())
        addProperty("session", lastSession)
        addProperty("running", running)
        addProperty("here", here)
    }

    /** This task with what the user typed into the form. */
    fun edited(form: JsonObject): ScheduledTask = copy(
        prompt = form.string("prompt").orEmpty().trim(),
        repeat = Repeat.entries.find { it.name.lowercase() == form.string("repeat") } ?: repeat,
        time = form.string("time") ?: time,
        date = form.string("date").orEmpty(),
        worktree = form.string("worktree").orEmpty(),
        weekday = form.string("weekday")?.toIntOrNull()?.takeIf { it in 1..7 } ?: weekday,
        model = form.string("model").orEmpty(),
        permissionMode = form.string("mode").orEmpty(),
        catchUp = form.get("catchUp")?.asBoolean ?: catchUp,
    )

    private companion object {
        const val MAX_TITLE_CHARS = 100
    }
}
