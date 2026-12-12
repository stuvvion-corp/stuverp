package org.stuvvion.stuverp.core.service.hr.attendance

import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.model.hr.leave.ApprovedAbsence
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
        absences: Map<LocalDate, List<ApprovedAbsence>> = emptyMap(),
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
            val dayAbsences = absences[date].orEmpty()
            val leaveLabels = dayAbsences.map { it.label }
            val fullDayLeave = dayAbsences.any { it.startTime == null }

            if (day == null || holiday != null || fullDayLeave) {
                val status = when {
                    holiday != null -> DayStatus.HOLIDAY
                    fullDayLeave -> DayStatus.ON_LEAVE
                    schedule == null -> DayStatus.NO_SCHEDULE
                    else -> DayStatus.REST_DAY
                }
                return@map DailyAttendance(date, if (incomplete) DayStatus.INCOMPLETE else status, null, null, 0, holiday, leaveLabels,
                    firstIn, lastOut, worked, 0, 0, worked, anomalies)
            }

            val start = date.atTime(day.start).atZone(zone).toInstant()
            val end = (if (day.crossesMidnight) date.plusDays(1) else date).atTime(day.end).atZone(zone).toInstant()
            // Permisos por horas aprobados: corren la entrada/salida esperadas y descuentan minutos programados.
            var expectedStart = start
            var expectedEnd = end
            var excused = 0L
            dayAbsences.forEach { a ->
                val aStart = date.atTime(a.startTime).atZone(zone).toInstant()
                val aEnd = date.atTime(a.endTime).atZone(zone).toInstant()
                val ovStart = maxOf(aStart, start)
                val ovEnd = minOf(aEnd, end)
                if (ovEnd.isAfter(ovStart)) excused += Duration.between(ovStart, ovEnd).toMinutes()
                if (!aStart.isAfter(expectedStart) && aEnd.isAfter(expectedStart)) expectedStart = minOf(aEnd, end)
                if (!aEnd.isBefore(expectedEnd) && aStart.isBefore(expectedEnd)) expectedEnd = maxOf(aStart, start)
            }
            val scheduled = (day.scheduledMinutes - excused).coerceAtLeast(0)
            val late = firstIn?.takeIf { it.isAfter(expectedStart.plusSeconds(schedule.toleranceMinutes * 60L)) }
                ?.let { Duration.between(expectedStart, it).toMinutes() } ?: 0
            val early = if (!incomplete) lastOut?.takeIf { it.isBefore(expectedEnd) }?.let { Duration.between(it, expectedEnd).toMinutes() } ?: 0 else 0
            val status = when {
                firstIn == null && scheduled == 0L -> DayStatus.ON_LEAVE
                firstIn == null && now.isBefore(end) -> DayStatus.PENDING
                firstIn == null -> DayStatus.ABSENT
                incomplete -> DayStatus.INCOMPLETE
                late > 0 -> DayStatus.LATE
                else -> DayStatus.PRESENT
            }
            DailyAttendance(date, status, start, end, scheduled, null, leaveLabels, firstIn, lastOut, worked, late, early,
                (worked - scheduled).coerceAtLeast(0), anomalies)
        }.toList()
    }
}
