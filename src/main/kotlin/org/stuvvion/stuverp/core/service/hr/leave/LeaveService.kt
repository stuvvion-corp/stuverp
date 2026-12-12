package org.stuvvion.stuverp.core.service.hr.leave

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.port.output.hr.EmployeeDocumentRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAttendanceRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrLeaveRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

data class LeaveTypeCommand(
    val code: String, val name: String, val unit: LeaveUnit, val countMode: CountMode, val paid: Boolean,
    val deductsVacation: Boolean, val requiresDocument: Boolean,
)

data class VacationPolicyCommand(
    val effectiveFrom: LocalDate, val baseDays: Int, val extraAfterYears: Int, val extraDaysPerYear: Int, val maxExtraDays: Int,
    val legalReference: String?,
)

data class LeaveRequestCommand(
    val leaveTypeId: UUID, val startDate: LocalDate, val endDate: LocalDate, val startTime: LocalTime?, val endTime: LocalTime?,
    val reason: String?, val documentId: UUID?,
)

/**
 * Permisos, licencias y vacaciones (sección 4.5): tipos configurables por tenant, política de vacaciones versionada,
 * saldo calculado por años de servicio cumplidos, solicitudes con aprobación humana (jefe directo o LEAVE_APPROVE),
 * sin autoaprobación, sin solapes y con bloqueo optimista. Todo cambio queda auditado.
 */
@Service
class LeaveService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: HrLeaveRepositoryPort,
    private val attendance: HrAttendanceRepositoryPort,
    private val documents: EmployeeDocumentRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Tipos ----------------

    suspend fun createType(cmd: LeaveTypeCommand): LeaveType {
        val actor = access.require(HrPermission.LEAVE_WRITE)
        val v = validateType(cmd)
        val ts = now()
        val t = LeaveType(UUID.randomUUID(), actor.tenantId, v.code, v.name, v.unit, v.countMode, v.paid, v.deductsVacation,
            v.requiresDocument, true, 0, ts, ts)
        return uow.inTransaction {
            if (repo.typeCodeExists(actor.tenantId, t.code, null)) throw HrConflictException("Código de tipo duplicado: ${t.code}")
            repo.insertType(t)
            audit.record(event(actor, "LEAVE_TYPE_CREATED", t.id, null, t.auditSnapshot(), ENTITY_TYPE))
            t
        }
    }

    /** La unidad no cambia (afectaría solicitudes existentes); el resto sí, y solo rige para solicitudes nuevas. */
    suspend fun updateType(id: UUID, expectedVersion: Long, cmd: LeaveTypeCommand, active: Boolean): LeaveType {
        val actor = access.require(HrPermission.LEAVE_WRITE)
        val v = validateType(cmd)
        return uow.inTransaction {
            val cur = repo.findType(actor.tenantId, id) ?: throw HrNotFoundException("Tipo de ausencia $id no existe")
            if (v.unit != cur.unit) throw HrValidationException("La unidad de un tipo existente no puede cambiar")
            if (repo.typeCodeExists(actor.tenantId, v.code, id)) throw HrConflictException("Código de tipo duplicado: ${v.code}")
            val saved = repo.updateType(cur.copy(code = v.code, name = v.name, countMode = v.countMode, paid = v.paid,
                deductsVacation = v.deductsVacation, requiresDocument = v.requiresDocument, active = active, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("Tipo $id fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "LEAVE_TYPE_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_TYPE))
            saved
        }
    }

    /** Lectura abierta a todo usuario autenticado del tenant: el colaborador necesita los tipos para solicitar. */
    suspend fun listTypes(includeInactive: Boolean): List<LeaveType> {
        val actor = access.currentActor()
        return repo.listTypes(actor.tenantId, includeInactive && HrPermission.LEAVE_READ in actor.permissions)
    }

    // ---------------- Política de vacaciones ----------------

    /** Las versiones no se modifican: un cambio legal se registra como nueva versión con su vigencia. */
    suspend fun addPolicy(cmd: VacationPolicyCommand): VacationPolicy {
        val actor = access.require(HrPermission.LEAVE_WRITE)
        if (listOf(cmd.baseDays, cmd.extraAfterYears, cmd.extraDaysPerYear, cmd.maxExtraDays).any { it !in 0..366 })
            throw HrValidationException("Los parámetros de la política deben estar entre 0 y 366")
        val p = VacationPolicy(UUID.randomUUID(), actor.tenantId, cmd.effectiveFrom, cmd.baseDays, cmd.extraAfterYears, cmd.extraDaysPerYear,
            cmd.maxExtraDays, optionalText(cmd.legalReference, "legalReference", 200), actor.userId, now())
        return uow.inTransaction {
            if (repo.policies(actor.tenantId).any { it.effectiveFrom == p.effectiveFrom }) throw HrConflictException("Ya existe una política vigente desde ${p.effectiveFrom}")
            repo.insertPolicy(p)
            audit.record(event(actor, "VACATION_POLICY_ADDED", p.id, null, mapOf("effectiveFrom" to p.effectiveFrom.toString(),
                "baseDays" to p.baseDays, "extraAfterYears" to p.extraAfterYears, "extraDaysPerYear" to p.extraDaysPerYear,
                "maxExtraDays" to p.maxExtraDays, "legalReference" to p.legalReference), ENTITY_POLICY))
            p
        }
    }

    suspend fun policies(): List<VacationPolicy> {
        val actor = access.require(HrPermission.LEAVE_READ)
        return repo.policies(actor.tenantId)
    }

    // ---------------- Saldos ----------------

    suspend fun addAdjustment(employeeId: UUID, days: BigDecimal, reason: String): LeaveAdjustment {
        val actor = access.require(HrPermission.LEAVE_WRITE)
        val why = optionalText(reason, "reason", 500) ?: throw HrValidationException("reason es obligatorio")
        val d = days.setScale(2, RoundingMode.HALF_UP)
        if (d.signum() == 0 || d.abs() > BigDecimal(366)) throw HrValidationException("days debe ser distinto de 0 y de magnitud ≤ 366")
        return uow.inTransaction {
            employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            val a = LeaveAdjustment(UUID.randomUUID(), actor.tenantId, employeeId, d, why, actor.userId, now())
            repo.insertAdjustment(a)
            audit.record(event(actor, "VACATION_ADJUSTED", employeeId, null, mapOf("days" to d.toPlainString(), "reason" to why), ENTITY_EMPLOYEE))
            a
        }
    }

    suspend fun adjustments(employeeId: UUID): List<LeaveAdjustment> {
        val actor = access.require(HrPermission.LEAVE_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.adjustments(actor.tenantId, employeeId)
    }

    suspend fun balance(employeeId: UUID, asOf: LocalDate?): VacationBalance {
        val actor = access.require(HrPermission.LEAVE_READ)
        val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return computeBalance(actor, emp, asOf ?: today())
    }

    suspend fun myBalance(): VacationBalance {
        val actor = access.currentActor()
        return computeBalance(actor, self(actor), today())
    }

    /** Saldo sin control de permisos: solo para uso interno de otros procesos (p. ej. liquidación), que ya validan su acceso. */
    suspend fun balanceFor(tenantId: UUID, emp: EmployeeRecord, asOf: LocalDate): VacationBalance {
        val policies = repo.policies(tenantId).sortedBy { it.effectiveFrom }
        if (policies.isEmpty()) throw HrConflictException("Configure la política de vacaciones antes de consultar saldos")
        val years = VacationAccrual.completedYears(emp.hireDate, asOf)
        val earned = VacationAccrual.earned(emp.hireDate, asOf, policies)
        val adj = repo.adjustments(tenantId, emp.id).fold(BigDecimal.ZERO) { s, a -> s + a.days }
        val taken = repo.vacationDays(tenantId, emp.id, LeaveStatus.APPROVED)
        val pending = repo.vacationDays(tenantId, emp.id, LeaveStatus.PENDING)
        val next = emp.hireDate.plusYears(years + 1L)
        return VacationBalance(emp.id, asOf, years, BigDecimal(earned).setScale(2), adj.setScale(2), taken.setScale(2), pending.setScale(2),
            (BigDecimal(earned) + adj - taken - pending).setScale(2), next, VacationAccrual.policyAt(policies, next)?.daysForServiceYear(years + 1))
    }

    private suspend fun computeBalance(actor: HrActor, emp: EmployeeRecord, asOf: LocalDate) = balanceFor(actor.tenantId, emp, asOf)

    // ---------------- Solicitudes ----------------

    /** Solicitud propia (autoservicio). */
    suspend fun request(cmd: LeaveRequestCommand): LeaveRequest {
        val actor = access.currentActor()
        val emp = self(actor)
        if (cmd.startDate.isBefore(today().minusDays(MAX_SELF_BACKDATE_DAYS))) throw HrValidationException("No puede registrar ausencias de hace más de $MAX_SELF_BACKDATE_DAYS días; acuda a RR. HH.")
        return create(actor, emp, cmd)
    }

    /** Registro por RR. HH. en nombre del colaborador (p. ej. licencia médica); sigue el mismo flujo de aprobación. */
    suspend fun requestFor(employeeId: UUID, cmd: LeaveRequestCommand): LeaveRequest {
        val actor = access.require(HrPermission.LEAVE_WRITE)
        val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        if (cmd.startDate.isBefore(today().minusDays(MAX_HR_BACKDATE_DAYS))) throw HrValidationException("La ausencia supera $MAX_HR_BACKDATE_DAYS días de antigüedad")
        return create(actor, emp, cmd)
    }

    private suspend fun create(actor: HrActor, emp: EmployeeRecord, cmd: LeaveRequestCommand): LeaveRequest = uow.inTransaction {
        if (emp.status != EmployeeStatus.ACTIVE) throw HrConflictException("El colaborador no está activo (${emp.status})")
        val type = repo.findType(actor.tenantId, cmd.leaveTypeId) ?: throw HrValidationException("Tipo de ausencia ${cmd.leaveTypeId} no existe")
        if (!type.active) throw HrValidationException("El tipo ${type.code} está inactivo")
        if (cmd.endDate.isBefore(cmd.startDate)) throw HrValidationException("endDate debe ser igual o posterior a startDate")
        if (ChronoUnit.DAYS.between(cmd.startDate, cmd.endDate) >= MAX_RANGE_DAYS) throw HrValidationException("El rango máximo es de $MAX_RANGE_DAYS días")
        if (cmd.startDate.isBefore(emp.hireDate)) throw HrValidationException("La ausencia no puede ser anterior al ingreso")
        val quantity = quantity(actor, emp.id, type, cmd)
        if (type.requiresDocument && cmd.documentId == null) throw HrValidationException("El tipo ${type.code} exige un documento de respaldo")
        cmd.documentId?.let {
            val d = documents.find(actor.tenantId, emp.id, it) ?: throw HrValidationException("Documento $it no existe en el expediente")
            if (d.archived) throw HrValidationException("El documento $it está archivado")
        }
        ensureNoOverlap(actor, emp.id, cmd.startDate, cmd.endDate, cmd.startTime, cmd.endTime, null)
        if (type.deductsVacation) ensureBalance(actor, emp, quantity)
        val ts = now()
        val r = LeaveRequest(UUID.randomUUID(), actor.tenantId, emp.id, type.id, cmd.startDate, cmd.endDate,
            cmd.startTime.takeIf { type.unit == LeaveUnit.HOURS }, cmd.endTime.takeIf { type.unit == LeaveUnit.HOURS }, quantity, type.unit,
            type.deductsVacation, LeaveStatus.PENDING, optionalText(cmd.reason, "reason", 1000), cmd.documentId, actor.userId,
            null, null, null, 0, ts, ts)
        repo.insertRequest(r)
        audit.record(event(actor, "LEAVE_REQUESTED", emp.id, null, r.auditSnapshot() + ("requestId" to r.id.toString()), ENTITY_EMPLOYEE))
        r
    }

    /** Aprobación humana: jefe directo del colaborador o LEAVE_APPROVE. Nunca sobre la propia solicitud. */
    suspend fun approve(id: UUID, expectedVersion: Long, comment: String?): LeaveRequest = decide(id, expectedVersion, true, comment)

    suspend fun reject(id: UUID, expectedVersion: Long, comment: String): LeaveRequest {
        if (comment.isBlank()) throw HrValidationException("El rechazo requiere un comentario")
        return decide(id, expectedVersion, false, comment)
    }

    private suspend fun decide(id: UUID, expectedVersion: Long, approve: Boolean, comment: String?): LeaveRequest {
        val actor = access.currentActor()
        val note = optionalText(comment, "comment", 1000)
        return uow.inTransaction {
            val r = repo.findRequest(actor.tenantId, id) ?: throw HrNotFoundException("Solicitud $id no existe")
            val emp = employees.find(actor.tenantId, r.employeeId) ?: throw HrNotFoundException("Colaborador ${r.employeeId} no existe")
            ensureCanApprove(actor, emp)
            if (r.status != LeaveStatus.PENDING) throw HrConflictException("La solicitud ya fue resuelta (${r.status})")
            if (approve) {
                // Revalidación: entre la solicitud y la aprobación pudo cambiar el saldo o aprobarse otra ausencia.
                ensureNoOverlap(actor, r.employeeId, r.startDate, r.endDate, r.startTime, r.endTime, r.id)
                if (r.deductsVacation) ensureBalance(actor, emp, BigDecimal.ZERO)
            }
            val ts = now()
            val saved = repo.updateRequest(r.copy(status = if (approve) LeaveStatus.APPROVED else LeaveStatus.REJECTED,
                decidedBy = actor.userId, decidedAt = ts, decisionComment = note, updatedAt = ts), expectedVersion)
                ?: throw HrConflictException("La solicitud fue modificada por otro usuario; recargue y reintente")
            audit.record(event(actor, if (approve) "LEAVE_APPROVED" else "LEAVE_REJECTED", r.employeeId,
                r.auditSnapshot(), saved.auditSnapshot() + ("requestId" to id.toString()), ENTITY_EMPLOYEE))
            saved
        }
    }

    /**
     * El colaborador cancela su solicitud pendiente o aprobada que aún no inicia. RR. HH. (LEAVE_WRITE) puede cancelar
     * cualquier solicitud pendiente o aprobada, con motivo (p. ej. reincorporación anticipada).
     */
    suspend fun cancel(id: UUID, expectedVersion: Long, reason: String?): LeaveRequest {
        val actor = access.currentActor()
        val why = optionalText(reason, "reason", 1000)
        return uow.inTransaction {
            val r = repo.findRequest(actor.tenantId, id) ?: throw HrNotFoundException("Solicitud $id no existe")
            val own = employees.findIdByUser(actor.tenantId, actor.userId) == r.employeeId
            val hr = HrPermission.LEAVE_WRITE in actor.permissions
            if (!own && !hr) throw HrForbiddenException("No puede cancelar esta solicitud")
            if (r.status != LeaveStatus.PENDING && r.status != LeaveStatus.APPROVED) throw HrConflictException("La solicitud ya está ${r.status}")
            if (!hr && r.status == LeaveStatus.APPROVED && !r.startDate.isAfter(today())) throw HrConflictException("La ausencia ya inició; solicite la cancelación a RR. HH.")
            if (hr && !own && why == null) throw HrValidationException("reason es obligatorio cuando RR. HH. cancela")
            val ts = now()
            val saved = repo.updateRequest(r.copy(status = LeaveStatus.CANCELLED, decisionComment = why ?: r.decisionComment, updatedAt = ts), expectedVersion)
                ?: throw HrConflictException("La solicitud fue modificada por otro usuario; recargue y reintente")
            audit.record(event(actor, "LEAVE_CANCELLED", r.employeeId, r.auditSnapshot(), saved.auditSnapshot() + ("requestId" to id.toString()), ENTITY_EMPLOYEE))
            saved
        }
    }

    suspend fun myRequests(from: LocalDate?, to: LocalDate?): List<LeaveRequest> {
        val actor = access.currentActor()
        return repo.requestsByEmployee(actor.tenantId, self(actor).id, from, to)
    }

    suspend fun employeeRequests(employeeId: UUID, from: LocalDate?, to: LocalDate?): List<LeaveRequest> {
        val actor = access.require(HrPermission.LEAVE_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.requestsByEmployee(actor.tenantId, employeeId, from, to)
    }

    /** Bandeja: todas las pendientes con LEAVE_APPROVE; si no, las de sus reportes directos. Excluye las propias. */
    suspend fun pendingApprovals(): List<LeaveRequest> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        val list = when {
            HrPermission.LEAVE_APPROVE in actor.permissions -> repo.pendingRequests(actor.tenantId, null)
            me != null -> repo.pendingRequests(actor.tenantId, me)
            else -> throw HrForbiddenException("No tiene solicitudes para aprobar")
        }
        return list.filter { it.employeeId != me }
    }

    // ---------------- Reglas ----------------

    private suspend fun self(actor: HrActor): EmployeeRecord {
        val id = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return employees.find(actor.tenantId, id) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
    }

    private suspend fun ensureCanApprove(actor: HrActor, emp: EmployeeRecord) {
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == emp.id) throw HrForbiddenException("No puede resolver su propia solicitud")
        val isManager = me != null && emp.managerId == me
        if (!isManager && HrPermission.LEAVE_APPROVE !in actor.permissions) throw HrForbiddenException("Solo el jefe directo o RR. HH. puede aprobar")
    }

    private suspend fun ensureNoOverlap(actor: HrActor, employeeId: UUID, from: LocalDate, to: LocalDate, st: LocalTime?, et: LocalTime?, excludeId: UUID?) {
        val clash = repo.activeOverlapping(actor.tenantId, employeeId, from, to, excludeId).firstOrNull { o ->
            // Dos permisos por horas el mismo día solo chocan si sus franjas se cruzan.
            !(st != null && o.startTime != null && (et!! <= o.startTime || o.endTime!! <= st))
        }
        if (clash != null) throw HrConflictException("Se solapa con la solicitud ${clash.id} (${clash.startDate}…${clash.endDate}, ${clash.status})")
    }

    /** [extra] = días adicionales a comprometer (0 al aprobar: la solicitud ya cuenta como pendiente). */
    private suspend fun ensureBalance(actor: HrActor, emp: EmployeeRecord, extra: BigDecimal) {
        val b = computeBalance(actor, emp, today())
        if (b.available < extra) throw HrConflictException("Saldo de vacaciones insuficiente: disponible ${b.available}, solicitado $extra")
    }

    private suspend fun quantity(actor: HrActor, employeeId: UUID, type: LeaveType, cmd: LeaveRequestCommand): BigDecimal = when (type.unit) {
        LeaveUnit.HOURS -> {
            if (cmd.startDate != cmd.endDate) throw HrValidationException("Un permiso por horas debe ser de un solo día")
            val st = cmd.startTime ?: throw HrValidationException("startTime y endTime son obligatorios en permisos por horas")
            val et = cmd.endTime ?: throw HrValidationException("startTime y endTime son obligatorios en permisos por horas")
            if (!et.isAfter(st)) throw HrValidationException("endTime debe ser posterior a startTime")
            BigDecimal(Duration.between(st, et).toMinutes()).divide(BigDecimal(60), 2, RoundingMode.HALF_UP)
        }
        LeaveUnit.DAYS -> {
            if (cmd.startTime != null || cmd.endTime != null) throw HrValidationException("Un permiso por días no lleva horas")
            val days = when (type.countMode) {
                CountMode.CALENDAR -> ChronoUnit.DAYS.between(cmd.startDate, cmd.endDate) + 1
                CountMode.WORKING -> workingDays(actor, employeeId, cmd.startDate, cmd.endDate)
            }
            if (days <= 0) throw HrValidationException("El rango no contiene días laborables")
            BigDecimal(days).setScale(2)
        }
    }

    private suspend fun workingDays(actor: HrActor, employeeId: UUID, from: LocalDate, to: LocalDate): Long {
        val assignments = attendance.employeeSchedules(actor.tenantId, employeeId)
        val schedules = assignments.map { it.scheduleId }.distinct().mapNotNull { attendance.findSchedule(actor.tenantId, it) }.associateBy { it.id }
        val holidays = attendance.holidays(actor.tenantId, from, to).map { it.date }.toSet()
        return generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.count { d ->
            val s = assignments.firstOrNull { it.covers(d) }?.let { schedules[it.scheduleId] }
                ?: throw HrValidationException("El colaborador no tiene jornada asignada el $d; no se pueden contar días laborables")
            d !in holidays && s.day(d.dayOfWeek) != null
        }.toLong()
    }

    private data class ValidType(val code: String, val name: String, val unit: LeaveUnit, val countMode: CountMode, val paid: Boolean,
                                 val deductsVacation: Boolean, val requiresDocument: Boolean)

    private fun validateType(cmd: LeaveTypeCommand): ValidType {
        if (cmd.deductsVacation && cmd.unit != LeaveUnit.DAYS) throw HrValidationException("Solo los tipos por días pueden descontar vacaciones")
        return ValidType(normalizeCode(cmd.code), requireName(cmd.name, "name"), cmd.unit, cmd.countMode, cmd.paid, cmd.deductsVacation, cmd.requiresDocument)
    }

    private fun today() = LocalDate.now(DEFAULT_ZONE)

    companion object {
        const val ENTITY_TYPE = "LEAVE_TYPE"
        const val ENTITY_POLICY = "VACATION_POLICY"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        const val MAX_RANGE_DAYS = 366L
        const val MAX_SELF_BACKDATE_DAYS = 30L
        const val MAX_HR_BACKDATE_DAYS = 365L
    }
}

/** Acumulación pura de vacaciones por años de servicio cumplidos, con la política vigente en cada aniversario. */
object VacationAccrual {
    fun completedYears(hireDate: LocalDate, asOf: LocalDate): Int =
        if (asOf.isBefore(hireDate)) 0 else ChronoUnit.YEARS.between(hireDate, asOf).toInt()

    /** Política vigente en [date]; antes de la primera versión se aplica la primera (configuración inicial del tenant). */
    fun policyAt(policies: List<VacationPolicy>, date: LocalDate): VacationPolicy? =
        policies.filter { !it.effectiveFrom.isAfter(date) }.maxByOrNull { it.effectiveFrom } ?: policies.minByOrNull { it.effectiveFrom }

    fun earned(hireDate: LocalDate, asOf: LocalDate, policies: List<VacationPolicy>): Int =
        (1..completedYears(hireDate, asOf)).sumOf { n -> policyAt(policies, hireDate.plusYears(n.toLong()))?.daysForServiceYear(n) ?: 0 }
}
