package io.github.david656558.agentpanel.usage

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import io.github.david656558.agentpanel.cli.json
import io.github.david656558.agentpanel.cli.string
import io.github.david656558.agentpanel.i18n.Language
import io.github.david656558.agentpanel.i18n.Texts
import io.github.david656558.agentpanel.i18n.text
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

/** One limit of the account. [model] is set when it covers a single model, for example Fable. */
data class UsageLimit(val model: String?, val weekly: Boolean, val percent: Int, val resetsAt: Instant?) {
    val name: String get() = model ?: text(if (weekly) "week" else "session")

    val scope: String get() = text(if (!weekly) "scopeSession" else if (model == null) "scopeWeek" else "scopeModel")

    /** When the limit runs out if it keeps being used as fast as since its start; null when it lasts until the reset. */
    fun runsOutAt(now: Instant): Instant? {
        val length = if (weekly) Duration.ofDays(7) else Duration.ofHours(5)
        val start = (resetsAt ?: return null) - length
        val passed = Duration.between(start, now)
        // Too early to tell anything from the first few percent of the time.
        if (percent !in 1..99 || passed < length.dividedBy(20)) return null
        return (start + passed.multipliedBy(100).dividedBy(percent.toLong())).takeIf { it < resetsAt }
    }

    fun toJson(now: Instant) = json {
        addProperty("model", model)
        addProperty("weekly", weekly)
        addProperty("percent", percent)
        addProperty("resets", resetsAt?.toEpochMilli() ?: 0)
        addProperty("runsOut", runsOutAt(now)?.toEpochMilli() ?: 0)
    }

    companion object {
        /** The limits of an incomplete answer with those of single models from an earlier one, as long as they are not reset. */
        fun withModelsOf(earlier: List<UsageLimit>, answer: List<UsageLimit>, now: Instant): List<UsageLimit> =
            answer + earlier.filter { old -> old.model != null && old.resetsAt?.isAfter(now) == true && answer.none { it.model == old.model } }

        /** Claude takes its numbers from two places that round differently, so one percent less than before is no change. */
        fun steady(earlier: List<UsageLimit>, answer: List<UsageLimit>, now: Instant): List<UsageLimit> = answer.map { new ->
            val old = earlier.find { it.model == new.model && it.weekly == new.weekly }
            if (old != null && old.percent == new.percent + 1 && old.resetsAt?.isAfter(now) == true) new.copy(percent = old.percent) else new
        }

        /** Older versions of claude name each limit instead of listing them. */
        private val NAMED = listOf("five_hour" to null, "seven_day" to null, "seven_day_opus" to "Opus", "seven_day_sonnet" to "Sonnet")

        /**
         * Whether the answer to `get_usage` lists every limit of the account. For some minutes after a reply, and now
         * and then also without one, Claude knows only the session and the week, and leaves out the limits of single
         * models such as Fable.
         */
        fun isComplete(usage: JsonObject): Boolean =
            !hasLimits(usage) || ((usage.get("rate_limits") as? JsonObject)?.get("limits") as? JsonArray).orEmpty().size() > 0

        /** False when the account is not a subscription, for example with an API key. */
        fun hasLimits(usage: JsonObject): Boolean = usage.get("rate_limits_available")?.asBoolean != false

        fun fromJson(limit: JsonObject) = UsageLimit(
            limit.string("model"),
            limit.get("weekly").asBoolean,
            limit.get("percent").asInt,
            limit.get("resets").asLong.takeIf { it > 0 }?.let(Instant::ofEpochMilli),
        )

        /** Reads the answer to `get_usage`. An account without a limit for Fable has none in a complete answer. */
        fun parse(usage: JsonObject): List<UsageLimit> {
            val rates = usage.get("rate_limits") as? JsonObject ?: return emptyList()
            val listed = (rates.get("limits") as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
                val model = ((it.get("scope") as? JsonObject)?.get("model") as? JsonObject)?.string("display_name")
                limit(model, it.string("group") != "session", it.string("percent"), it.string("resets_at"))
            }
            return listed.ifEmpty {
                NAMED.mapNotNull { (key, model) ->
                    val rate = rates.get(key) as? JsonObject ?: return@mapNotNull null
                    limit(model, key != "five_hour", rate.string("utilization"), rate.string("resets_at"))
                }
            }
        }

        private fun limit(model: String?, weekly: Boolean, percent: String?, resetsAt: String?): UsageLimit? =
            UsageLimit(model, weekly, percent?.toDoubleOrNull()?.roundToInt() ?: return null, resetsAt?.let(::instant))

        private fun instant(text: String): Instant? = try {
            OffsetDateTime.parse(text).toInstant()
        } catch (_: DateTimeParseException) {
            null
        }

        private fun JsonArray?.orEmpty() = this ?: JsonArray()
    }
}

/** For example "4 d 20 h", "4 h 55 min" or "21 min". */
fun timeLeft(until: Instant, now: Instant = Instant.now()): String {
    val minutes = Duration.between(now, until).plusSeconds(59).toMinutes()
    val hours = minutes / 60
    return when {
        minutes <= 0 -> text("now")
        hours >= 24 -> text("timeDays", hours / 24, hours % 24)
        hours > 0 -> text("timeHours", hours, minutes % 60)
        else -> text("timeMinutes", minutes)
    }
}

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private val DAYS = mapOf(Language.ENGLISH to "MMM d", Language.RUSSIAN to "d MMM")
    .mapValues { (language, pattern) -> DateTimeFormatter.ofPattern(pattern, language.locale) }

fun clock(time: Instant, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(time.atZone(zone))

/** For example "today at 18:20", "tomorrow at 09:00" or "Jan 2 at 09:00". */
fun moment(time: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val today = LocalDate.ofInstant(now, zone)
    val day = when (LocalDate.ofInstant(time, zone)) {
        today -> text("todaySmall")
        today.plusDays(1) -> text("tomorrowSmall")
        else -> DAYS.getValue(Texts.language).format(time.atZone(zone))
    }
    return text("momentAt", day, clock(time, zone))
}
