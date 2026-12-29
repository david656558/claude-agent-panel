package io.github.david656558.agentpanel

import com.google.gson.JsonParser
import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.usage.UsageLimit
import io.github.david656558.agentpanel.usage.moment
import io.github.david656558.agentpanel.usage.timeLeft
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class UsageLimitTest {
    @Before
    fun setUp() {
        Texts.forced = Language.RUSSIAN
    }

    @After
    fun tearDown() {
        Texts.forced = null
    }

    private fun parse(rates: String) = UsageLimit.parse(JsonParser.parseString("""{"rate_limits":$rates}""").asJsonObject)
    private val reset = Instant.parse("2027-01-02T05:00:00Z")

    @Test
    fun `limits are read as the server lists them`() {
        val session = """{"kind":"session","group":"session","percent":18,"resets_at":null,"severity":"normal","scope":null}"""
        val week = """{"kind":"weekly_all","group":"weekly","percent":41.6,"resets_at":"2027-01-02T05:00:00+00:00","scope":null}"""
        val fable = """{"kind":"weekly_scoped","group":"weekly","percent":76,"resets_at":"2027-01-02T09:00:00+04:00","severity":"warning","scope":{"model":{"display_name":"Fable","id":null}}}"""
        val expected = listOf(UsageLimit(null, false, 18, null), UsageLimit(null, true, 42, reset), UsageLimit("Fable", true, 76, reset))
        assertEquals(expected, parse("""{"limits":[$session,$week,$fable]}"""))
        assertEquals(listOf("Сессия", "Неделя", "Fable"), expected.map { it.name })
        assertEquals(expected.dropLast(1), parse("""{"limits":[$session,$week]}"""))
    }

    @Test
    fun `older answers without a list still work`() {
        val rates = """{"five_hour":{"utilization":95,"resets_at":"bad date"},"seven_day":null,"seven_day_opus":{"utilization":12,"resets_at":null}}"""
        assertEquals(listOf(UsageLimit(null, false, 95, null), UsageLimit("Opus", true, 12, null)), parse(rates))
    }

    @Test
    fun `limits of single models stay when claude leaves them out`() {
        fun usage(rates: String) = JsonParser.parseString("""{"rate_limits":$rates}""").asJsonObject
        val short = usage("""{"five_hour":{"utilization":20,"resets_at":null},"seven_day":{"utilization":43,"resets_at":null}}""")
        assertFalse("this is what claude answers after a reply", UsageLimit.isComplete(short))
        assertTrue(UsageLimit.isComplete(usage("""{"limits":[{"group":"session","percent":1}]}""")))
        assertFalse(UsageLimit.isComplete(usage("null")))
        assertTrue("an account without limits", UsageLimit.isComplete(JsonParser.parseString("""{"rate_limits_available":false,"rate_limits":null}""").asJsonObject))
        for (limit in listOf(UsageLimit("Fable", true, 76, reset), UsageLimit(null, false, 1, null))) assertEquals(limit, UsageLimit.fromJson(limit.toJson(reset)))

        val fable = UsageLimit("Fable", true, 76, reset)
        val answer = UsageLimit.parse(short)
        fun merged(now: Instant, answer: List<UsageLimit>) = UsageLimit.withModelsOf(listOf(UsageLimit(null, true, 42, reset), fable), answer, now)
        assertEquals("the new numbers and the known limit of the model", answer + fable, merged(reset.minusSeconds(1), answer))
        assertEquals("nothing is known after the reset", answer, merged(reset, answer))
        val newer = answer + fable.copy(percent = 80)
        assertEquals("a new number of the model wins", newer, merged(reset.minusSeconds(1), newer))
    }

    @Test
    fun `different rounding does not make the numbers jump`() {
        fun shown(before: Int, answer: Int, now: Instant = reset.minusSeconds(1)) =
            UsageLimit.steady(listOf(UsageLimit(null, true, before, reset)), listOf(UsageLimit(null, true, answer, reset)), now).single().percent
        assertEquals(listOf(45, 45, 46, 43), listOf(shown(45, 44), shown(45, 45), shown(45, 46), shown(45, 43)))
        assertEquals("after the reset", 0, shown(1, 0, reset))
        assertEquals("another limit", 44, UsageLimit.steady(listOf(UsageLimit("Fable", true, 45, reset)), listOf(UsageLimit(null, true, 44, reset)), Instant.EPOCH).single().percent)
    }

    @Test
    fun `an account without limits gives an empty list`() {
        assertEquals(emptyList<UsageLimit>(), parse("null"))
        assertEquals(emptyList<UsageLimit>(), parse("""{"limits":[]}"""))
    }

    @Test
    fun `the end is predicted from the speed so far`() {
        fun end(percent: Int, hoursLeft: Long) = UsageLimit(null, false, percent, reset).runsOutAt(reset - Duration.ofHours(hoursLeft))
        assertEquals("half used in the first hour", reset - Duration.ofHours(3), end(50, 4))
        assertEquals("lasts until the reset", null, end(10, 1))
        assertEquals("already used up", null, end(100, 4))
        assertEquals("nothing used", null, end(0, 4))
        assertEquals("too early to tell", null, end(3, 5))
        assertEquals("no reset time", null, UsageLimit(null, false, 50, null).runsOutAt(reset))
    }

    @Test
    fun `times are short`() {
        fun left(seconds: Long) = timeLeft(reset, reset.minusSeconds(seconds))
        assertEquals(listOf("сейчас", "1 мин", "21 мин", "4 ч 55 мин", "4 д 20 ч"), listOf(0L, 30, 21 * 60, 295 * 60, 116 * 3600).map(::left))
        fun day(daysLeft: Long) = moment(reset, reset - Duration.ofDays(daysLeft), ZoneOffset.UTC)
        assertEquals(listOf("сегодня в 05:00", "завтра в 05:00", "2 янв. в 05:00"), listOf(0L, 1, 5).map(::day))
        Texts.forced = Language.ENGLISH
        assertEquals(listOf("now", "21 min", "4 h 55 min", "4 d 20 h"), listOf(0L, 21 * 60, 295 * 60, 116 * 3600).map(::left))
        assertEquals(listOf("today at 05:00", "tomorrow at 05:00", "Jan 2 at 05:00"), listOf(0L, 1, 5).map(::day))
    }
}
