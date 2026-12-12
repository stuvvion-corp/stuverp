package org.stuvvion.stuverp.application.rest.hr

import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.http.server.reactive.ServerHttpRequest
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import java.time.LocalDate
import java.util.UUID

/** Asistencia: jornadas, horarios, feriados, marcaciones y resúmenes diarios. */
@RestController
@RequestMapping("/api/v1/hr")
class AttendanceController(private val service: AttendanceService) {

    @GetMapping("/attendance/schedules")
    suspend fun schedules(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.listSchedules(includeInactive)

    @PostMapping("/attendance/schedules") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createSchedule(@RequestBody req: ScheduleRequest) = service.createSchedule(req.toCommand())

    @PutMapping("/attendance/schedules/{id}")
    suspend fun updateSchedule(@PathVariable id: UUID, @RequestBody req: ScheduleRequest) =
        service.updateSchedule(id, req.version ?: throw HrValidationException("version es obligatorio"), req.toCommand())

    @PatchMapping("/attendance/schedules/{id}/active")
    suspend fun setActive(@PathVariable id: UUID, @RequestBody req: ScheduleActiveRequest) = service.setScheduleActive(id, req.version, req.active)

    @GetMapping("/employees/{id}/schedules")
    suspend fun employeeSchedules(@PathVariable id: UUID) = service.employeeSchedules(id)

    @PostMapping("/employees/{id}/schedules") @ResponseStatus(HttpStatus.CREATED)
    suspend fun assign(@PathVariable id: UUID, @RequestBody req: AssignScheduleRequest) = service.assignSchedule(id, req.scheduleId, req.effectiveFrom)

    @PutMapping("/employees/{id}/user-link") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun linkUser(@PathVariable id: UUID, @RequestBody req: UserLinkRequest) = service.linkUser(id, req.userId)

    @GetMapping("/attendance/holidays")
    suspend fun holidays(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
                         @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate) = service.holidays(from, to)

    @PostMapping("/attendance/holidays") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addHoliday(@RequestBody req: HolidayRequest) = service.addHoliday(req.date, req.name)

    @DeleteMapping("/attendance/holidays/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeHoliday(@PathVariable id: UUID) = service.removeHoliday(id)

    @PostMapping("/attendance/me/punch") @ResponseStatus(HttpStatus.CREATED)
    suspend fun selfPunch(@RequestBody req: SelfPunchRequest, request: ServerHttpRequest) =
        service.selfPunch(req.type, req.latitude, req.longitude, request.remoteAddress?.address?.hostAddress)

    @GetMapping("/attendance/me/daily")
    suspend fun myDaily(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate) = service.myDaily(from, to)

    @PostMapping("/attendance/punches") @ResponseStatus(HttpStatus.CREATED)
    suspend fun manualPunch(@RequestBody req: ManualPunchRequest) = service.manualPunch(req.employeeId, req.at, req.type, req.reason)

    @PostMapping("/attendance/punches/import")
    suspend fun import(@RequestBody req: List<DevicePunchRequest>) = service.importDevicePunches(req.map { it.toCommand() })

    @PostMapping("/attendance/punches/{id}/void") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun void(@PathVariable id: UUID, @RequestBody req: VoidPunchRequest) = service.voidPunch(id, req.reason)

    @GetMapping("/employees/{id}/attendance/punches")
    suspend fun punches(@PathVariable id: UUID,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
                        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate) = service.punches(id, from, to)

    @GetMapping("/employees/{id}/attendance/daily")
    suspend fun daily(@PathVariable id: UUID,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate,
                      @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate) = service.daily(id, from, to)
}
