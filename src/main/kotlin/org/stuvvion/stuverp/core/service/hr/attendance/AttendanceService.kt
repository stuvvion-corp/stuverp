package org.stuvvion.stuverp.core.service.hr.attendance

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAttendanceRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrLeaveRepositoryPort
import org.stuvvion.stuverp.core.model.hr.leave.ApprovedAbsence
import org.stuvvion.stuverp.core.model.hr.leave.LeaveStatus
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class ScheduleCommand(val code: String, val name: String, val timeZone: String, val toleranceMinutes: Int, val days: List<ScheduleDay>)

data class DevicePunch(val employeeId: UUID, val at: Instant, val type: PunchType, val externalId: String)

data class ImportResult(val created: Int, val duplicates: Int, val rejected: List<String>)

/**
 * Asistencia (sección 4.5): jornadas por día de la semana con zona horaria y tolerancia, horario por colaborador con vigencias,
 * feriados como datos, marcaciones (autoservicio con hora del servidor, manuales con motivo, dispositivos con idempotencia),
 * anulación auditada y resumen diario calculado (atrasos, salidas anticipadas, minutos trabajados y adicionales).
 */
@Service
class AttendanceService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: HrAttendanceRepositoryPort,
    private val leaves: HrLeaveRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Jornadas ----------------

    suspend fun createSchedule(cmd: ScheduleCommand): WorkSchedule {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        val ts = now()
        val v = validateSchedule(cmd)
        val s = WorkSchedule(UUID.randomUUID(), actor.tenantId, v.code, v.name, v.timeZone, v.toleranceMinutes, v.days, true, 0, ts, ts)
        return uow.inTransaction {
            if (repo.scheduleCodeExists(actor.tenantId, s.code, null)) throw HrConflictException("Código de jornada duplicado: ${s.code}")
            repo.insertSchedule(s)
            audit.record(event(actor, "SCHEDULE_CREATED", s.id, null, s.auditSnapshot(), ENTITY_SCHEDULE))
            s
        }
    }

    suspend fun updateSchedule(id: UUID, expectedVersion: Long, cmd: ScheduleCommand): WorkSchedule {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        val v = validateSchedule(cmd)
        return uow.inTransaction {
            val current = repo.findSchedule(actor.tenantId, id) ?: throw HrNotFoundException("Jornada $id no existe")
            if (repo.scheduleCodeExists(actor.tenantId, v.code, id)) throw HrConflictException("Código de jornada duplicado: ${v.code}")
            val saved = repo.updateSchedule(current.copy(code = v.code, name = v.name, timeZone = v.timeZone,
                toleranceMinutes = v.toleranceMinutes, days = v.days, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("Jornada $id fue modificada por otro usuario; recargue y reintente")
            audit.record(event(actor, "SCHEDULE_UPDATED", id, current.auditSnapshot(), saved.auditSnapshot(), ENTITY_SCHEDULE))
            saved
        }
    }

    suspend fun setScheduleActive(id: UUID, expectedVersion: Long, active: Boolean): WorkSchedule {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        return uow.inTransaction {
            val current = repo.findSchedule(actor.tenantId, id) ?: throw HrNotFoundException("Jornada $id no existe")
            if (current.active == active) return@inTransaction current
            if (!active && repo.countOpenAssignments(actor.tenantId, id) > 0) throw HrConflictException("La jornada está asignada a colaboradores")
            val saved = repo.updateSchedule(current.copy(active = active, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("Jornada $id fue modificada por otro usuario; recargue y reintente")
            audit.record(event(actor, if (active) "SCHEDULE_ACTIVATED" else "SCHEDULE_DEACTIVATED", id,
                current.auditSnapshot(), saved.auditSnapshot(), ENTITY_SCHEDULE))
            saved
        }
    }

    suspend fun listSchedules(includeInactive: Boolean): List<WorkSchedule> {
        val actor = access.require(HrPermission.ATTENDANCE_READ)
        return repo.listSchedules(actor.tenantId, includeInactive)
    }

    // ---------------- Horario del colaborador ----------------

    suspend fun assignSchedule(employeeId: UUID, scheduleId: UUID, effectiveFrom: LocalDate): EmployeeSchedule {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        return uow.inTransaction {
            val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            if (emp.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
            val schedule = repo.findSchedule(actor.tenantId, scheduleId) ?: throw HrValidationException("Jornada $scheduleId no existe")
            if (!schedule.active) throw HrValidationException("La jornada ${schedule.code} está inactiva")
            val open = repo.employeeSchedules(actor.tenantId, employeeId).firstOrNull { it.effectiveTo == null }
            if (open != null) {
                if (!effectiveFrom.isAfter(open.effectiveFrom)) throw HrValidationException("effectiveFrom debe ser posterior a ${open.effectiveFrom}")
                if (open.scheduleId == scheduleId) throw HrValidationException("El colaborador ya tiene esa jornada vigente")
                repo.closeEmployeeSchedule(actor.tenantId, open.id, effectiveFrom.minusDays(1))
            }
            val a = EmployeeSchedule(UUID.randomUUID(), actor.tenantId, employeeId, scheduleId, effectiveFrom, null, actor.userId, now())
            repo.insertEmployeeSchedule(a)
            audit.record(event(actor, "SCHEDULE_ASSIGNED", employeeId, open?.let { mapOf("scheduleId" to it.scheduleId.toString()) },
                mapOf("scheduleId" to scheduleId.toString(), "effectiveFrom" to effectiveFrom.toString()), ENTITY_EMPLOYEE))
            a
        }
    }

    suspend fun employeeSchedules(employeeId: UUID): List<EmployeeSchedule> {
        val actor = access.require(HrPermission.ATTENDANCE_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.employeeSchedules(actor.tenantId, employeeId)
    }

    /** Vincula el colaborador con su usuario de Management para autoservicio (null desvincula). */
    suspend fun linkUser(employeeId: UUID, userId: UUID?) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            if (userId != null) employees.findIdByUser(actor.tenantId, userId)?.takeIf { it != employeeId }?.let {
                throw HrConflictException("El usuario ya está vinculado a otro colaborador")
            }
            val before = employees.userOf(actor.tenantId, employeeId)
            employees.setUser(actor.tenantId, employeeId, userId)
            audit.record(event(actor, "EMPLOYEE_USER_LINKED", employeeId, mapOf("userId" to before?.toString()),
                mapOf("userId" to userId?.toString()), ENTITY_EMPLOYEE))
        }
    }

    // ---------------- Feriados ----------------

    suspend fun addHoliday(date: LocalDate, name: String): Holiday {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        val h = Holiday(UUID.randomUUID(), actor.tenantId, date, requireName(name, "name"), now())
        return uow.inTransaction {
            if (repo.holidays(actor.tenantId, date, date).isNotEmpty()) throw HrConflictException("Ya existe un feriado el $date")
            repo.insertHoliday(h)
            audit.record(event(actor, "HOLIDAY_ADDED", h.id, null, mapOf("date" to date.toString(), "name" to h.name), ENTITY_HOLIDAY))
            h
        }
    }

    suspend fun removeHoliday(id: UUID) {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        uow.inTransaction {
            val h = repo.deleteHoliday(actor.tenantId, id) ?: throw HrNotFoundException("Feriado $id no existe")
            audit.record(event(actor, "HOLIDAY_REMOVED", id, mapOf("date" to h.date.toString(), "name" to h.name), null, ENTITY_HOLIDAY))
        }
    }

    suspend fun holidays(from: LocalDate, to: LocalDate): List<Holiday> {
        val actor = access.require(HrPermission.ATTENDANCE_READ)
        checkRange(from, to, MAX_HOLIDAY_RANGE_DAYS)
        return repo.holidays(actor.tenantId, from, to)
    }

    // ---------------- Marcaciones ----------------

    /** Marcación propia: hora del servidor; el cliente no puede fijarla. */
    suspend fun selfPunch(type: PunchType, latitude: Double?, longitude: Double?, ip: String?): Punch {
        val actor = access.currentActor()
        val employeeId = employees.findIdByUser(actor.tenantId, actor.userId)
            ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        validateCoordinates(latitude, longitude)
        return uow.inTransaction {
            requirePunchable(actor, employeeId)
            val at = now()
            validateSequence(actor, employeeId, type, at)
            val p = Punch(UUID.randomUUID(), actor.tenantId, employeeId, at, type, PunchSource.SELF, null, latitude, longitude,
                ip?.take(45), null, actor.userId, false, null, at)
            repo.insertPunch(p)
            p
        }
    }

    /** Marcación registrada por RR. HH. (olvido, falla del reloj): motivo obligatorio y auditada. */
    suspend fun manualPunch(employeeId: UUID, at: Instant, type: PunchType, reason: String): Punch {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        val why = optionalText(reason, "reason", 500) ?: throw HrValidationException("reason es obligatorio en marcaciones manuales")
        val ts = now()
        if (at.isAfter(ts)) throw HrValidationException("La marcación no puede ser futura")
        if (at.isBefore(ts.minus(Duration.ofDays(MAX_MANUAL_BACKDATE_DAYS)))) throw HrValidationException("La marcación supera $MAX_MANUAL_BACKDATE_DAYS días de antigüedad")
        return uow.inTransaction {
            requirePunchable(actor, employeeId)
            val p = Punch(UUID.randomUUID(), actor.tenantId, employeeId, at, type, PunchSource.MANUAL, null, null, null, null, why,
                actor.userId, false, null, ts)
            repo.insertPunch(p)
            audit.record(event(actor, "PUNCH_MANUAL", employeeId, null, p.auditSnapshot(), ENTITY_EMPLOYEE))
            p
        }
    }

    /** Lote de un reloj/biométrico (adaptador externo). Idempotente por externalId; las filas inválidas se informan, no abortan el lote. */
    suspend fun importDevicePunches(batch: List<DevicePunch>): ImportResult {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        if (batch.isEmpty() || batch.size > MAX_IMPORT) throw HrValidationException("El lote debe tener entre 1 y $MAX_IMPORT marcaciones")
        var created = 0; var duplicates = 0
        val rejected = mutableListOf<String>()
        val ts = now()
        uow.inTransaction {
            for (d in batch) {
                val ext = d.externalId.trim()
                if (ext.isEmpty() || ext.length > 100) { rejected += "externalId inválido"; continue }
                if (d.at.isAfter(ts)) { rejected += "$ext: marcación futura"; continue }
                val emp = employees.find(actor.tenantId, d.employeeId)
                if (emp == null || emp.status == EmployeeStatus.TERMINATED) { rejected += "$ext: colaborador inexistente o desvinculado"; continue }
                val p = Punch(UUID.randomUUID(), actor.tenantId, d.employeeId, d.at, d.type, PunchSource.DEVICE, ext, null, null, null,
                    null, actor.userId, false, null, ts)
                if (repo.insertPunch(p)) created++ else duplicates++
            }
            audit.record(event(actor, "PUNCHES_IMPORTED", actor.userId, null,
                mapOf("created" to created, "duplicates" to duplicates, "rejected" to rejected.size), ENTITY_IMPORT))
        }
        return ImportResult(created, duplicates, rejected)
    }

    /** Las marcaciones no se borran: se anulan con motivo. */
    suspend fun voidPunch(punchId: UUID, reason: String) {
        val actor = access.require(HrPermission.ATTENDANCE_WRITE)
        val why = optionalText(reason, "reason", 500) ?: throw HrValidationException("reason es obligatorio para anular")
        uow.inTransaction {
            val p = repo.findPunch(actor.tenantId, punchId) ?: throw HrNotFoundException("Marcación $punchId no existe")
            if (p.voided) throw HrConflictException("La marcación ya está anulada")
            repo.voidPunch(actor.tenantId, punchId, why)
            audit.record(event(actor, "PUNCH_VOIDED", p.employeeId, p.auditSnapshot(), p.copy(voided = true, voidReason = why).auditSnapshot(), ENTITY_EMPLOYEE))
        }
    }

    suspend fun punches(employeeId: UUID, from: LocalDate, to: LocalDate): List<Punch> {
        val actor = access.require(HrPermission.ATTENDANCE_READ)
        checkRange(from, to, MAX_REPORT_DAYS)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.punches(actor.tenantId, employeeId, from.atStartOfDay(DEFAULT_ZONE).toInstant(), to.plusDays(1).atStartOfDay(DEFAULT_ZONE).toInstant())
    }

    // ---------------- Reportes ----------------

    suspend fun daily(employeeId: UUID, from: LocalDate, to: LocalDate): List<DailyAttendance> {
        val actor = access.require(HrPermission.ATTENDANCE_READ)
        return computeDaily(actor, employeeId, from, to)
    }

    /** Autoservicio: el colaborador consulta su propia asistencia. */
    suspend fun myDaily(from: LocalDate, to: LocalDate): List<DailyAttendance> {
        val actor = access.currentActor()
        val employeeId = employees.findIdByUser(actor.tenantId, actor.userId)
            ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return computeDaily(actor, employeeId, from, to)
    }

    private suspend fun computeDaily(actor: HrActor, employeeId: UUID, from: LocalDate, to: LocalDate): List<DailyAttendance> {
        checkRange(from, to, MAX_REPORT_DAYS)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        val assignments = repo.employeeSchedules(actor.tenantId, employeeId)
        val schedules = assignments.map { it.scheduleId }.distinct().mapNotNull { repo.findSchedule(actor.tenantId, it) }.associateBy { it.id }
        val scheduleFor = { d: LocalDate -> assignments.firstOrNull { it.covers(d) }?.let { schedules[it.scheduleId] } }
        val zoneFor = { d: LocalDate -> scheduleFor(d)?.timeZone ?: DEFAULT_ZONE }
        val holidays = repo.holidays(actor.tenantId, from, to).associate { it.date to it.name }
        // Margen: turnos nocturnos y zonas horarias distintas a la por defecto.
        val punches = repo.punches(actor.tenantId, employeeId, from.minusDays(1).atStartOfDay(DEFAULT_ZONE).toInstant(),
            to.plusDays(2).atStartOfDay(DEFAULT_ZONE).toInstant())
        val approved = leaves.requestsByEmployee(actor.tenantId, employeeId, from, to).filter { it.status == LeaveStatus.APPROVED }
        val typeNames = approved.map { it.leaveTypeId }.distinct().associateWith { leaves.findType(actor.tenantId, it)?.name ?: "Ausencia" }
        val absences = approved.flatMap { r ->
            generateSequence(maxOf(r.startDate, from)) { it.plusDays(1) }.takeWhile { !it.isAfter(minOf(r.endDate, to)) }
                .map { ApprovedAbsence(it, typeNames.getValue(r.leaveTypeId), r.startTime, r.endTime) }.toList()
        }.groupBy { it.date }
        return AttendanceCalculator.daily(from, to, zoneFor, scheduleFor, holidays, punches, now(), absences)
    }

    // ---------------- Reglas ----------------

    private suspend fun requirePunchable(actor: HrActor, employeeId: UUID) {
        val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("El colaborador no está activo (${emp.status})")
    }

    /** Secuencia coherente: no dos IN seguidos (salvo jornada abandonada > 24 h), no OUT sin IN, sin rebotes < 1 min. */
    private suspend fun validateSequence(actor: HrActor, employeeId: UUID, type: PunchType, at: Instant) {
        val last = repo.lastPunch(actor.tenantId, employeeId)
        if (last != null && Duration.between(last.at, at).seconds < MIN_SECONDS_BETWEEN) throw HrConflictException("Marcación duplicada: espere un momento")
        val openIn = last?.takeIf { it.type == PunchType.IN && Duration.between(it.at, at) < Duration.ofHours(MAX_SESSION_HOURS) }
        when (type) {
            PunchType.IN -> if (openIn != null) throw HrConflictException("Ya tiene una entrada abierta desde ${openIn.at}")
            PunchType.OUT -> if (openIn == null) throw HrConflictException("No hay una entrada abierta")
        }
    }

    private data class ValidSchedule(val code: String, val name: String, val timeZone: ZoneId, val toleranceMinutes: Int, val days: List<ScheduleDay>)

    private fun validateSchedule(cmd: ScheduleCommand): ValidSchedule {
        val zone = try { ZoneId.of(cmd.timeZone.trim()) } catch (e: DateTimeException) { throw HrValidationException("timeZone inválida: ${cmd.timeZone}") }
        if (cmd.toleranceMinutes !in 0..240) throw HrValidationException("toleranceMinutes debe estar entre 0 y 240")
        if (cmd.days.isEmpty()) throw HrValidationException("La jornada debe tener al menos un día laborable")
        if (cmd.days.map { it.dayOfWeek }.toSet().size != cmd.days.size) throw HrValidationException("Día de la semana repetido")
        cmd.days.forEach {
            if (it.start == it.end) throw HrValidationException("${it.dayOfWeek}: inicio y fin no pueden coincidir")
            if (it.breakMinutes < 0 || it.scheduledMinutes <= 0) throw HrValidationException("${it.dayOfWeek}: el descanso debe ser menor que el tramo")
        }
        return ValidSchedule(normalizeCode(cmd.code), requireName(cmd.name, "name"), zone, cmd.toleranceMinutes, cmd.days.sortedBy { it.dayOfWeek })
    }

    private fun checkRange(from: LocalDate, to: LocalDate, max: Long) {
        if (to.isBefore(from)) throw HrValidationException("to debe ser igual o posterior a from")
        if (Duration.between(from.atStartOfDay(), to.atStartOfDay()).toDays() >= max) throw HrValidationException("El rango máximo es de $max días")
    }

    private fun validateCoordinates(lat: Double?, lon: Double?) {
        if ((lat == null) != (lon == null)) throw HrValidationException("Envíe latitud y longitud juntas")
        if (lat != null && (lat !in -90.0..90.0 || lon!! !in -180.0..180.0)) throw HrValidationException("Coordenadas inválidas")
    }

    companion object {
        const val ENTITY_SCHEDULE = "WORK_SCHEDULE"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        const val ENTITY_HOLIDAY = "HOLIDAY"
        const val ENTITY_IMPORT = "PUNCH_IMPORT"
        const val MAX_REPORT_DAYS = 62L
        const val MAX_HOLIDAY_RANGE_DAYS = 731L
        const val MAX_MANUAL_BACKDATE_DAYS = 90L
        const val MAX_IMPORT = 1000
        const val MAX_SESSION_HOURS = 24L
        const val MIN_SECONDS_BETWEEN = 60L
        /** Zona por defecto cuando el colaborador no tiene jornada asignada. */
        val DEFAULT_ZONE: ZoneId = ZoneId.of("America/Guayaquil")
    }
}
