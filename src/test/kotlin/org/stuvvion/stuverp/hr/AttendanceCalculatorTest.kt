package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceCalculator
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AttendanceCalculatorTest {
    private val gye = ZoneId.of("America/Guayaquil")
    private val tenant = UUID.randomUUID()
    private val emp = UUID.randomUUID()
    private val monday = LocalDate.of(2026, 12, 7)
    private val office = schedule(
        (1..5).map { ScheduleDay(DayOfWeek.of(it), LocalTime.of(8, 0), LocalTime.of(17, 0), 60) }, tolerance = 5,
    )
    private val night = schedule(listOf(ScheduleDay(DayOfWeek.MONDAY, LocalTime.of(22, 0), LocalTime.of(6, 0), 30)), tolerance = 0)
    private val later = Instant.parse("2027-01-31T00:00:00Z")

    private fun schedule(days: List<ScheduleDay>, tolerance: Int) =
        WorkSchedule(UUID.randomUUID(), tenant, "S", "S", gye, tolerance, days, true, 0, Instant.EPOCH, Instant.EPOCH)

    private fun at(date: LocalDate, h: Int, m: Int) = date.atTime(h, m).atZone(gye).toInstant()

    private fun punch(i: Instant, t: PunchType, voided: Boolean = false) = Punch(UUID.randomUUID(), tenant, emp, i, t, PunchSource.DEVICE,
        null, null, null, null, null, emp, voided, null, i)

    private fun run(s: WorkSchedule?, punches: List<Punch>, from: LocalDate = monday, to: LocalDate = monday,
                    holidays: Map<LocalDate, String> = emptyMap(), now: Instant = later) =
        AttendanceCalculator.daily(from, to, { gye }, { s }, holidays, punches, now)

    @Test
    fun `dentro de tolerancia es puntual y calcula horas trabajadas`() {
        val d = run(office, listOf(punch(at(monday, 8, 4), PunchType.IN), punch(at(monday, 17, 30), PunchType.OUT))).single()
        assertEquals(DayStatus.PRESENT, d.status)
        assertEquals(0, d.lateMinutes)
        assertEquals(480, d.scheduledMinutes)
        assertEquals(566, d.workedMinutes)
        assertEquals(86, d.extraMinutes)
        assertEquals(0, d.earlyLeaveMinutes)
    }

    @Test
    fun `atraso se mide desde la hora de entrada y salida anticipada`() {
        val d = run(office, listOf(punch(at(monday, 8, 20), PunchType.IN), punch(at(monday, 16, 0), PunchType.OUT))).single()
        assertEquals(DayStatus.LATE, d.status)
        assertEquals(20, d.lateMinutes)
        assertEquals(60, d.earlyLeaveMinutes)
        assertEquals(0, d.extraMinutes)
    }

    @Test
    fun `varias sesiones en el dia y marcaciones anuladas ignoradas`() {
        val d = run(office, listOf(
            punch(at(monday, 7, 55), PunchType.IN), punch(at(monday, 12, 0), PunchType.OUT),
            punch(at(monday, 13, 0), PunchType.IN), punch(at(monday, 17, 0), PunchType.OUT),
            punch(at(monday, 18, 0), PunchType.IN, voided = true),
        )).single()
        assertEquals(DayStatus.PRESENT, d.status)
        assertEquals(485, d.workedMinutes)
        assertTrue(d.anomalies.isEmpty())
    }

    @Test
    fun `ausente, pendiente, descanso, feriado y sin jornada`() {
        val week = run(office, emptyList(), monday, monday.plusDays(6), mapOf(monday.plusDays(2) to "Feriado"))
        assertEquals(listOf(DayStatus.ABSENT, DayStatus.ABSENT, DayStatus.HOLIDAY, DayStatus.ABSENT, DayStatus.ABSENT,
            DayStatus.REST_DAY, DayStatus.REST_DAY), week.map { it.status })
        assertEquals("Feriado", week[2].holiday)
        assertEquals(DayStatus.PENDING, run(office, emptyList(), now = at(monday, 10, 0)).single().status)
        assertEquals(DayStatus.NO_SCHEDULE, run(null, emptyList()).single().status)
    }

    @Test
    fun `turno nocturno se imputa al dia de la entrada`() {
        val days = run(night, listOf(punch(at(monday, 22, 0), PunchType.IN), punch(at(monday.plusDays(1), 6, 0), PunchType.OUT)),
            monday, monday.plusDays(1))
        assertEquals(DayStatus.PRESENT, days[0].status)
        assertEquals(480, days[0].workedMinutes)
        assertEquals(450, days[0].scheduledMinutes)
        assertEquals(30, days[0].extraMinutes)
        assertEquals(0, days[1].workedMinutes)
    }

    @Test
    fun `marcaciones sin pareja se reportan como anomalias`() {
        val d = run(office, listOf(punch(at(monday, 7, 0), PunchType.OUT), punch(at(monday, 8, 0), PunchType.IN))).single()
        assertEquals(DayStatus.INCOMPLETE, d.status)
        assertEquals(2, d.anomalies.size)
        assertEquals(0, d.workedMinutes)
    }

    @Test
    fun `permiso por horas al inicio corre la entrada esperada y descuenta minutos`() {
        val abs = mapOf(monday to listOf(org.stuvvion.stuverp.core.model.hr.leave.ApprovedAbsence(monday, "Permiso", LocalTime.of(8, 0), LocalTime.of(10, 0))))
        val d = AttendanceCalculator.daily(monday, monday, { gye }, { office }, emptyMap(),
            listOf(punch(at(monday, 10, 3), PunchType.IN), punch(at(monday, 17, 0), PunchType.OUT)), later, abs).single()
        assertEquals(DayStatus.PRESENT, d.status)
        assertEquals(0, d.lateMinutes)
        assertEquals(360, d.scheduledMinutes)
        assertEquals(listOf("Permiso"), d.leaves)
    }
}
