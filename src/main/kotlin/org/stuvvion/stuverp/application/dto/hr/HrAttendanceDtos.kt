package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.attendance.PunchType
import org.stuvvion.stuverp.core.model.hr.attendance.ScheduleDay
import org.stuvvion.stuverp.core.service.hr.attendance.DevicePunch
import org.stuvvion.stuverp.core.service.hr.attendance.ScheduleCommand
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class ScheduleDayRequest(val dayOfWeek: Int, val start: LocalTime, val end: LocalTime, val breakMinutes: Int = 0) {
    fun toDay(): ScheduleDay {
        if (dayOfWeek !in 1..7) throw HrValidationException("dayOfWeek debe estar entre 1 (lunes) y 7 (domingo)")
        return ScheduleDay(DayOfWeek.of(dayOfWeek), start, end, breakMinutes)
    }
}

data class ScheduleRequest(
    val code: String,
    val name: String,
    val timeZone: String = "America/Guayaquil",
    val toleranceMinutes: Int = 0,
    val days: List<ScheduleDayRequest>,
    /** Obligatorio en actualizaciones (bloqueo optimista). */
    val version: Long? = null,
) {
    fun toCommand() = ScheduleCommand(code, name, timeZone, toleranceMinutes, days.map { it.toDay() })
}

data class ScheduleActiveRequest(val version: Long, val active: Boolean)

data class AssignScheduleRequest(val scheduleId: UUID, val effectiveFrom: LocalDate)

data class UserLinkRequest(val userId: UUID?)

data class HolidayRequest(val date: LocalDate, val name: String)

data class SelfPunchRequest(val type: PunchType, val latitude: Double? = null, val longitude: Double? = null)

data class ManualPunchRequest(val employeeId: UUID, val at: Instant, val type: PunchType, val reason: String)

data class DevicePunchRequest(val employeeId: UUID, val at: Instant, val type: PunchType, val externalId: String) {
    fun toCommand() = DevicePunch(employeeId, at, type, externalId)
}

data class VoidPunchRequest(val reason: String)
