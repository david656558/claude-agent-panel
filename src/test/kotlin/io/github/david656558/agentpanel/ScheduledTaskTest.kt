package io.github.david656558.agentpanel

import com.google.gson.JsonParser
import com.intellij.configurationStore.deserialize
import com.intellij.configurationStore.serialize
import io.github.david656558.agentpanel.schedule.Outcome
import io.github.david656558.agentpanel.schedule.Repeat
import io.github.david656558.agentpanel.schedule.ScheduleService
import io.github.david656558.agentpanel.schedule.ScheduledTask
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduledTaskTest {
    private val zone = ZoneId.of("Asia/Yerevan")

    /** December 28, 2026 is a Monday. */
    private fun next(task: ScheduledTask, from: String, zone: ZoneId = this.zone): String? =
        task.runAfter(ZonedDateTime.of(LocalDateTime.parse(from), zone).toInstant(), zone)?.atZone(zone)?.toLocalDateTime()?.toString()

    @Test
    fun `the next run follows the clock of the user`() {
        val daily = ScheduledTask(repeat = Repeat.DAILY, time = "09:00")
        assertEquals("2026-12-28T09:00", next(daily, "2026-12-28T08:59:59"))
        assertEquals("the same minute is over", "2026-12-29T09:00", next(daily, "2026-12-28T09:00"))
        assertEquals("2027-01-01T09:00", next(daily, "2026-12-31T23:00"))

        val hourly = daily.copy(repeat = Repeat.HOURLY, time = "00:15")
        assertEquals("2026-12-28T10:15", next(hourly, "2026-12-28T10:05"))
        assertEquals("2026-12-29T00:15", next(hourly, "2026-12-28T23:15"))

        val weekdays = daily.copy(repeat = Repeat.WEEKDAYS)
        assertEquals("over the weekend", "2027-01-04T09:00", next(weekdays, "2027-01-01T10:00"))

        val weekly = daily.copy(repeat = Repeat.WEEKLY, weekday = 1)
        assertEquals("2026-12-28T09:00", next(weekly, "2026-12-28T08:00"))
        assertEquals("a week later", "2027-01-04T09:00", next(weekly, "2026-12-28T09:30"))
    }

    @Test
    fun `a task that runs once is over afterwards`() {
        val once = ScheduledTask(repeat = Repeat.ONCE, date = "2027-01-02", time = "08:00")
        assertEquals("2027-01-02T08:00", next(once, "2026-12-28T10:00"))
        assertEquals(null, next(once, "2027-01-02T08:00"))
    }

    @Test
    fun `fields without sense give no run`() {
        assertEquals(null, next(ScheduledTask(time = "25:00"), "2026-12-28T10:00"))
        assertEquals(null, next(ScheduledTask(repeat = Repeat.ONCE, date = "", time = "08:00"), "2026-12-28T10:00"))
        assertEquals(null, next(ScheduledTask(repeat = Repeat.WEEKLY, weekday = 9), "2026-12-28T10:00"))
    }

    @Test
    fun `the hour that a clock change skips does not stop the task`() {
        val berlin = ZoneId.of("Europe/Berlin")
        assertEquals("2027-03-28T03:30", next(ScheduledTask(time = "02:30"), "2027-03-28T01:00", berlin))
        assertEquals("2027-03-29T02:30", next(ScheduledTask(time = "02:30"), "2027-03-28T04:00", berlin))
    }

    @Test
    fun `the form changes only what it shows`() {
        val saved = ScheduledTask(id = "1", prompt = "old", directory = "/project", lastAt = 5, lastOutcome = Outcome.DONE, lastSession = "s")
        val form = JsonParser.parseString("""{"id":"1","prompt":" Run the tests\nand fix them ","repeat":"weekly","time":"17:30","date":"","weekday":5,"model":"opus","mode":"acceptEdits","catchUp":false}""").asJsonObject
        val expected = saved.copy(prompt = "Run the tests\nand fix them", repeat = Repeat.WEEKLY, time = "17:30", weekday = 5, model = "opus", permissionMode = "acceptEdits", catchUp = false)
        assertEquals(expected, saved.edited(form))
        assertEquals("Run the tests", expected.title)
    }

    @Test
    fun `tasks survive a restart`() {
        val tasks = ScheduleService.Saved().apply {
            tasks += ScheduledTask(id = "1", prompt = "a <b>\n\"c\"", directory = "/project", repeat = Repeat.WEEKLY, weekday = 5, catchUp = false, enabled = false, nextAt = 7, lastOutcome = Outcome.FAILED)
            tasks += ScheduledTask(id = "2", prompt = "defaults")
        }
        assertEquals(tasks.tasks, checkNotNull(serialize(tasks)).deserialize(ScheduleService.Saved::class.java).tasks)
    }
}
