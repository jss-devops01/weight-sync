package com.jssdevops.weightsync.ui

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The app is in English only, so dates are too, whatever the phone's language. */
class Format(private val zone: ZoneId = ZoneId.systemDefault(), private val today: LocalDate = LocalDate.now(zone)) {

    /** The scale measures in steps of 0.05 kg: "57.4", but "57.45". */
    fun kg(kg: Double): String {
        val rounded = BigDecimal.valueOf(kg).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros()
        return rounded.setScale(maxOf(rounded.scale(), 1)).toPlainString()
    }

    fun percent(percent: Double): String = String.format(Locale.UK, "%.1f%%", percent)

    fun time(instant: Instant): String = TIME.format(instant.atZone(zone))

    /** "today at 07:12", "yesterday at 07:12" or "22 December at 07:09". */
    fun dayAndTime(instant: Instant, separator: String = " at "): String = day(instant) + separator + time(instant)

    /** Leaves the day out when it is today. */
    fun shortMoment(instant: Instant): String =
        if (instant.atZone(zone).toLocalDate() == today) time(instant) else dayAndTime(instant)

    /** For a sentence such as "Scale reached at 07:24". */
    fun atMoment(instant: Instant): String =
        if (instant.atZone(zone).toLocalDate() == today) "at ${time(instant)}" else dayAndTime(instant)

    private fun day(instant: Instant): String {
        val date = instant.atZone(zone).toLocalDate()
        return when {
            date == today -> "today"
            date == today.minusDays(1) -> "yesterday"
            date.year == today.year -> DAY.format(date)
            else -> DAY_AND_YEAR.format(date)
        }
    }

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.UK)
        val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.UK)
        val DAY_AND_YEAR: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.UK)
    }
}
