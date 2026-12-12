package org.stuvvion.stuverp.core.service.hr.attendance

import org.stuvvion.stuverp.core.model.hr.attendance.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Cálculo puro y determinista de la asistencia diaria (reproducible y auditable). */
object AttendanceCalculator {

    /** Pares IN→OUT; cada par se imputa al día local de su IN. Un IN sin OUT queda abierto. */
    data class Session(val start: Instant, val end: Instant?)

    /** @return sesiones y marcaciones OUT huérfanas (sin IN previo). */
    fun sessions(punches: List<Punch>): Pair<List<Session>, List<Instant>> {
        val out = mutableListOf<Session>()
        val orphanOuts = mutableListOf<Instant>()
        var open: Instant? = null
        punches.filter { !it.voided }.sortedWith(compareBy({ it.at }, { it.type })).forEach { p ->
            when (p.type) {
                PunchType.IN -> {
                    open?.let { out += Session(it, null) } // IN repetido: el anterior queda sin salida
                    open = p.at
                }
                PunchType.OUT -> open?.let { out += Session(it, p.at); open = null } ?: run { orphanOuts += p.at }
            }
        }
        open?.let { out += Session(it, null) }
        return out to orphanOuts
    }

    fun daily(
        from: LocalDate,
        to: LocalDate,
        zoneFor: (LocalDate) -> ZoneId,
        scheduleFor: (LocalDate) -> WorkSchedule?,
        holidays: Map<LocalDate, String>,
        punches: List<Punch>,
        now: Instant,
    ): List<DailyAttendance> {
        val (all, orphanOuts) = sessions(punches)
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.map { date ->
            val zone = zoneFor(date)
            val schedule = scheduleFor(date)
            val day = schedule?.takeIf { it.active }?.day(date.dayOfWeek)
            val holiday = holidays[date]
            val dayStart = date.atStartOfDay(zone).toInstant()
            val dayEnd = date.plusDays(1).atStartOfDay(zone).toInstant()
            val mine = all.filter { !it.start.isBefore(dayStart) && it.start.isBefore(dayEnd) }
            val anomalies = mine.filter { it.end == null }.map { "IN sin OUT: ${it.start}" } +
                orphanOuts.filter { !it.isBefore(dayStart) && it.isBefore(dayEnd) }.map { "OUT sin IN: $it" }
            val worked = mine.sumOf { s -> s.end?.let { Duration.between(s.start, it).toMinutes() } ?: 0 }
            val firstIn = mine.minOfOrNull { it.start }
            val lastOut = mine.mapNotNull { it.end }.maxOrNull()
            val incomplete = mine.any { it.end == null }

            if (day == null || holiday != null) {
                val status = when {
                    holiday != null -> DayStatus.HOLIDAY
                    schedule == null -> DayStatus.NO_SCHEDULE
                    else -> DayStatus.REST_DAY
                }
                return@map DailyAttendance(date, if (incomplete) DayStatus.INCOMPLETE else status, null, null, 0, holiday,
                    firstIn, lastOut, worked, 0, 0, worked, anomalies)
            }

            val start = date.atTime(day.start).atZone(zone).toInstant()
            val end = (if (day.crossesMidnight) date.plusDays(1) else date).atTime(day.end).atZone(zone).toInstant()
            val scheduled = day.scheduledMinutes
            val late = firstIn?.takeIf { it.isAfter(start.plusSeconds(schedule.toleranceMinutes * 60L)) }
                ?.let { Duration.between(start, it).toMinutes() } ?: 0
            val early = if (!incomplete) lastOut?.takeIf { it.isBefore(end) }?.let { Duration.between(it, end).toMinutes() } ?: 0 else 0
            val status = when {
                firstIn == null && now.isBefore(end) -> DayStatus.PENDING
                firstIn == null -> DayStatus.ABSENT
                incomplete -> DayStatus.INCOMPLETE
                late > 0 -> DayStatus.LATE
                else -> DayStatus.PRESENT
            }
            DailyAttendance(date, status, start, end, scheduled, null, firstIn, lastOut, worked, late, early,
                (worked - scheduled).coerceAtLeast(0), anomalies)
        }.toList()
    }
}
