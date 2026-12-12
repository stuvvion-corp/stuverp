package org.stuvvion.stuverp.core.service.hr.offboarding

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.leave.LeaveStatus
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.model.hr.payroll.EntryKind
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollParam
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.leave.LeaveService
import org.stuvvion.stuverp.core.service.hr.leave.VacationAccrual
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollEngine
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollInput
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import org.stuvvion.stuverp.core.service.hr.payroll.UnpaidLeave
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

data class SeparationTypeCommand(
    val code: String, val name: String, val selfService: Boolean, val paysUnusedVacation: Boolean, val severanceRatePerYear: BigDecimal?,
    val indemnityEnabled: Boolean, val indemnityYearsThreshold: Int?, val indemnityMinMonths: BigDecimal?, val indemnityMonthsPerYear: BigDecimal?,
    val indemnityMaxMonths: BigDecimal?, val roundUpPartialYears: Boolean, val legalReference: String?,
)

/**
 * Desvinculación (sección 4.9): solicitud (RR. HH. o renuncia en autoservicio), aprobación humana segregada, checklist de salida
 * (activos, accesos, entrevista, firma), liquidación reproducible con aprobación de nómina y cierre del expediente
 * (estado TERMINATED, cierre de asignaciones y horario, desvínculo del usuario, cancelación de ausencias futuras). Todo auditado.
 * La revocación de accesos en Management y la entrega de activos se registran como tareas: el ERP no invoca sistemas externos.
 */
@Service
class OffboardingService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: HrOffboardingRepositoryPort,
    private val payroll: HrPayrollRepositoryPort,
    private val leaves: HrLeaveRepositoryPort,
    private val leaveService: LeaveService,
    private val attendance: HrAttendanceRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Tipos ----------------

    suspend fun createType(cmd: SeparationTypeCommand): SeparationType {
        val actor = access.require(HrPermission.OFFBOARDING_WRITE)
        val ts = now()
        val t = validateType(cmd).let { v -> v.copy(id = UUID.randomUUID(), tenantId = actor.tenantId, createdAt = ts, updatedAt = ts) }
        return uow.inTransaction {
            if (repo.typeCodeExists(actor.tenantId, t.code, null)) throw HrConflictException("Código de tipo duplicado: ${t.code}")
            repo.insertType(t)
            audit.record(event(actor, "SEPARATION_TYPE_CREATED", t.id, null, t.auditSnapshot(), ENTITY_TYPE))
            t
        }
    }

    /** Los cambios rigen para liquidaciones futuras; las calculadas guardan las reglas usadas. */
    suspend fun updateType(id: UUID, expectedVersion: Long, cmd: SeparationTypeCommand, active: Boolean): SeparationType {
        val actor = access.require(HrPermission.OFFBOARDING_WRITE)
        val v = validateType(cmd)
        return uow.inTransaction {
            val cur = repo.findType(actor.tenantId, id) ?: throw HrNotFoundException("Tipo de salida $id no existe")
            if (repo.typeCodeExists(actor.tenantId, v.code, id)) throw HrConflictException("Código de tipo duplicado: ${v.code}")
            val saved = repo.updateType(v.copy(id = id, tenantId = actor.tenantId, active = active, version = cur.version,
                createdAt = cur.createdAt, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("Tipo $id fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "SEPARATION_TYPE_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_TYPE))
            saved
        }
    }

    /** Sin OFFBOARDING_READ solo se listan los tipos de autoservicio activos. */
    suspend fun listTypes(includeInactive: Boolean): List<SeparationType> {
        val actor = access.currentActor()
        return if (HrPermission.OFFBOARDING_READ in actor.permissions) repo.listTypes(actor.tenantId, includeInactive)
        else repo.listTypes(actor.tenantId, false).filter { it.selfService }
    }

    // ---------------- Solicitud y aprobación ----------------

    suspend fun requestFor(employeeId: UUID, typeId: UUID, noticeDate: LocalDate, lastWorkingDay: LocalDate, reason: String?): Separation {
        val actor = access.require(HrPermission.OFFBOARDING_WRITE)
        return uow.inTransaction {
            val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            create(actor, emp, typeId, noticeDate, lastWorkingDay, reason, selfService = false)
        }
    }

    /** Renuncia (u otro tipo de autoservicio) iniciada por el propio colaborador; la fecha de aviso es hoy. */
    suspend fun resign(typeId: UUID, lastWorkingDay: LocalDate, reason: String?): Separation {
        val actor = access.currentActor()
        return uow.inTransaction {
            val emp = self(actor)
            create(actor, emp, typeId, today(), lastWorkingDay, reason, selfService = true)
        }
    }

    private suspend fun create(actor: HrActor, emp: EmployeeRecord, typeId: UUID, notice: LocalDate, last: LocalDate, reason: String?, selfService: Boolean): Separation {
        if (emp.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador ya está desvinculado")
        val type = repo.findType(actor.tenantId, typeId) ?: throw HrValidationException("Tipo de salida $typeId no existe")
        if (!type.active) throw HrValidationException("El tipo ${type.code} está inactivo")
        if (selfService && !type.selfService) throw HrForbiddenException("El tipo ${type.code} no se puede iniciar desde autoservicio")
        if (last.isBefore(notice)) throw HrValidationException("lastWorkingDay debe ser igual o posterior a noticeDate")
        if (last.isBefore(emp.hireDate)) throw HrValidationException("lastWorkingDay es anterior al ingreso")
        if (last.isAfter(today().plusDays(MAX_FUTURE_DAYS))) throw HrValidationException("lastWorkingDay supera $MAX_FUTURE_DAYS días")
        if (repo.findOpen(actor.tenantId, emp.id) != null) throw HrConflictException("El colaborador ya tiene un proceso de salida abierto")
        val ts = now()
        val s = Separation(UUID.randomUUID(), actor.tenantId, emp.id, type.id, SeparationStatus.REQUESTED, notice, last,
            optionalText(reason, "reason", 2000), actor.userId, null, null, null, null, null, 0, ts, ts)
        repo.insert(s)
        audit.record(event(actor, "SEPARATION_REQUESTED", emp.id, null, s.auditSnapshot(), ENTITY_EMPLOYEE))
        return s
    }

    /** Aprobación humana: no la puede dar quien la solicitó (salvo OWNER) ni el propio colaborador. Crea el checklist de salida. */
    suspend fun approve(id: UUID, expectedVersion: Long, comment: String?): Separation {
        val actor = access.require(HrPermission.OFFBOARDING_APPROVE)
        return uow.inTransaction {
            val s = find(actor, id)
            if (s.status != SeparationStatus.REQUESTED) throw HrConflictException("El proceso no está pendiente (${s.status})")
            ensureNotSelf(actor, s)
            if (s.requestedBy == actor.userId && !actor.isOwner) throw HrForbiddenException("Quien registró la salida no puede aprobarla")
            val ts = now()
            val saved = repo.update(s.copy(status = SeparationStatus.APPROVED, decidedBy = actor.userId, decidedAt = ts,
                decisionComment = optionalText(comment, "comment", 1000), updatedAt = ts), expectedVersion) ?: conflict()
            DEFAULT_TASKS.forEach { (kind, desc) ->
                repo.insertTask(SeparationTask(UUID.randomUUID(), actor.tenantId, id, kind, desc, false, null, null, null, 0, ts))
            }
            audit.record(event(actor, "SEPARATION_APPROVED", s.employeeId, s.auditSnapshot(), saved.auditSnapshot(), ENTITY_EMPLOYEE))
            saved
        }
    }

    suspend fun reject(id: UUID, expectedVersion: Long, comment: String): Separation {
        val actor = access.require(HrPermission.OFFBOARDING_APPROVE)
        val why = optionalText(comment, "comment", 1000) ?: throw HrValidationException("El rechazo requiere un comentario")
        return uow.inTransaction {
            val s = find(actor, id)
            if (s.status != SeparationStatus.REQUESTED) throw HrConflictException("El proceso no está pendiente (${s.status})")
            ensureNotSelf(actor, s)
            val ts = now()
            val saved = repo.update(s.copy(status = SeparationStatus.REJECTED, decidedBy = actor.userId, decidedAt = ts, decisionComment = why, updatedAt = ts),
                expectedVersion) ?: conflict()
            audit.record(event(actor, "SEPARATION_REJECTED", s.employeeId, s.auditSnapshot(), saved.auditSnapshot(), ENTITY_EMPLOYEE))
            saved
        }
    }

    /** El colaborador retira su solicitud pendiente; RR. HH. puede cancelar un proceso no cerrado, con motivo. */
    suspend fun cancel(id: UUID, expectedVersion: Long, reason: String?): Separation {
        val actor = access.currentActor()
        val why = optionalText(reason, "reason", 1000)
        return uow.inTransaction {
            val s = repo.find(actor.tenantId, id) ?: throw HrNotFoundException("Proceso $id no existe")
            val own = employees.findIdByUser(actor.tenantId, actor.userId) == s.employeeId
            val hr = HrPermission.OFFBOARDING_WRITE in actor.permissions
            when {
                hr -> if (why == null) throw HrValidationException("reason es obligatorio")
                own -> if (s.status != SeparationStatus.REQUESTED) throw HrConflictException("Solo puede retirar una solicitud pendiente")
                else -> throw HrForbiddenException("No puede cancelar este proceso")
            }
            if (s.status != SeparationStatus.REQUESTED && s.status != SeparationStatus.APPROVED) throw HrConflictException("El proceso está ${s.status}")
            val saved = repo.update(s.copy(status = SeparationStatus.CANCELLED, decisionComment = why ?: s.decisionComment, updatedAt = now()),
                expectedVersion) ?: conflict()
            audit.record(event(actor, "SEPARATION_CANCELLED", s.employeeId, s.auditSnapshot(), saved.auditSnapshot(), ENTITY_EMPLOYEE))
            saved
        }
    }

    suspend fun get(id: UUID): Separation {
        val actor = access.require(HrPermission.OFFBOARDING_READ)
        return find(actor, id)
    }

    suspend fun list(status: SeparationStatus?): List<Separation> {
        val actor = access.require(HrPermission.OFFBOARDING_READ)
        return repo.list(actor.tenantId, status)
    }

    suspend fun byEmployee(employeeId: UUID): List<Separation> {
        val actor = access.require(HrPermission.OFFBOARDING_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.byEmployee(actor.tenantId, employeeId)
    }

    suspend fun mine(): List<Separation> {
        val actor = access.currentActor()
        return repo.byEmployee(actor.tenantId, self(actor).id)
    }

    // ---------------- Checklist ----------------

    suspend fun tasks(separationId: UUID): List<SeparationTask> {
        val actor = access.require(HrPermission.OFFBOARDING_READ)
        find(actor, separationId)
        return repo.tasks(actor.tenantId, separationId)
    }

    suspend fun addTask(separationId: UUID, kind: TaskKind, description: String): SeparationTask {
        val actor = access.require(HrPermission.OFFBOARDING_WRITE)
        return uow.inTransaction {
            val s = find(actor, separationId)
            if (s.status != SeparationStatus.APPROVED) throw HrConflictException("El checklist se gestiona con el proceso aprobado")
            val t = SeparationTask(UUID.randomUUID(), actor.tenantId, separationId, kind, requireText(description, "description", 300),
                false, null, null, null, 0, now())
            repo.insertTask(t)
            audit.record(event(actor, "SEPARATION_TASK_ADDED", s.employeeId, null, mapOf("taskId" to t.id.toString(), "kind" to kind.name,
                "description" to t.description), ENTITY_EMPLOYEE))
            t
        }
    }

    suspend fun completeTask(separationId: UUID, taskId: UUID, expectedVersion: Long, notes: String?): SeparationTask {
        val actor = access.require(HrPermission.OFFBOARDING_WRITE)
        return uow.inTransaction {
            val s = find(actor, separationId)
            if (s.status != SeparationStatus.APPROVED) throw HrConflictException("El checklist se gestiona con el proceso aprobado")
            val t = repo.tasks(actor.tenantId, separationId).firstOrNull { it.id == taskId } ?: throw HrNotFoundException("Tarea $taskId no existe")
            if (t.done) throw HrConflictException("La tarea ya está completada")
            val saved = repo.updateTask(t.copy(done = true, notes = optionalText(notes, "notes", 4000), doneBy = actor.userId, doneAt = now()), expectedVersion)
                ?: conflict()
            // Las notas (p. ej. entrevista de salida) no se copian a la auditoría.
            audit.record(event(actor, "SEPARATION_TASK_DONE", s.employeeId, null, mapOf("taskId" to taskId.toString(), "kind" to t.kind.name), ENTITY_EMPLOYEE))
            saved
        }
    }

    // ---------------- Ajustes y liquidación ----------------

    suspend fun adjustments(separationId: UUID): List<SeparationAdjustment> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        find(actor, separationId)
        return repo.adjustments(actor.tenantId, separationId)
    }

    suspend fun addAdjustment(separationId: UUID, kind: AdjustmentKind, amount: BigDecimal, description: String): SeparationAdjustment {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        val amt = amount.setScale(2, RoundingMode.HALF_UP)
        if (amt.signum() <= 0 || amt > BigDecimal("1000000")) throw HrValidationException("amount fuera de rango")
        return uow.inTransaction {
            val s = find(actor, separationId)
            ensureSettlementEditable(actor, s)
            val a = SeparationAdjustment(UUID.randomUUID(), actor.tenantId, separationId, kind, amt, requireText(description, "description", 300), actor.userId, now())
            repo.insertAdjustment(a)
            audit.record(event(actor, "SETTLEMENT_ADJUSTMENT_ADDED", s.employeeId, null, mapOf("adjustmentId" to a.id.toString(), "kind" to kind.name,
                "amount" to amt.toPlainString(), "description" to a.description), ENTITY_EMPLOYEE))
            a
        }
    }

    suspend fun removeAdjustment(separationId: UUID, adjustmentId: UUID) {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        uow.inTransaction {
            val s = find(actor, separationId)
            ensureSettlementEditable(actor, s)
            val a = repo.deleteAdjustment(actor.tenantId, separationId, adjustmentId) ?: throw HrNotFoundException("Ajuste $adjustmentId no existe")
            audit.record(event(actor, "SETTLEMENT_ADJUSTMENT_REMOVED", s.employeeId, mapOf("adjustmentId" to a.id.toString(),
                "amount" to a.amount.toPlainString()), null, ENTITY_EMPLOYEE))
        }
    }

    suspend fun settlement(separationId: UUID): Settlement? {
        val actor = access.require(HrPermission.PAYROLL_READ)
        find(actor, separationId)
        return repo.settlement(actor.tenantId, separationId)
    }

    /** Calcula (o recalcula) la liquidación del proceso aprobado. */
    suspend fun calculateSettlement(separationId: UUID): Settlement {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        return uow.inTransaction {
            val s = find(actor, separationId)
            if (s.status != SeparationStatus.APPROVED) throw HrConflictException("La liquidación requiere el proceso aprobado")
            val existing = repo.settlement(actor.tenantId, separationId)
            if (existing?.status == SettlementStatus.APPROVED) throw HrConflictException("La liquidación ya está aprobada")
            val emp = employees.find(actor.tenantId, s.employeeId) ?: throw HrNotFoundException("Colaborador ${s.employeeId} no existe")
            val salary = emp.baseSalary ?: throw HrConflictException("El colaborador no tiene remuneración registrada")
            val type = repo.findType(actor.tenantId, s.typeId) ?: throw HrNotFoundException("Tipo de salida ${s.typeId} no existe")
            val last = s.lastWorkingDay
            val finalPeriod = YearMonth.from(last)
            val params = PayrollService.resolve(payroll.parameters(actor.tenantId), finalPeriod)
            val missing = PayrollParam.entries.filter { it !in params }
            if (missing.isNotEmpty()) throw HrConflictException("Faltan parámetros vigentes en $finalPeriod: ${missing.joinToString()}")
            val monthDays = params.getValue(PayrollParam.MONTH_DAYS)

            val approved = payroll.approvedLines(actor.tenantId, emp.id)
            val finalPaid = approved.any { it.first.period == finalPeriod.atDay(1) }
            val finalMonth = if (finalPaid) null else {
                val brackets = payroll.taxBrackets(actor.tenantId, finalPeriod.year)
                val (unpaidDays, unpaidHours) = UnpaidLeave.inPeriod(leaves, actor.tenantId, emp.id, finalPeriod, monthDays, last)
                val after = if (last == finalPeriod.atEndOfMonth()) BigDecimal.ZERO else (monthDays - BigDecimal(last.dayOfMonth)).max(BigDecimal.ZERO)
                PayrollEngine.calculate(PayrollInput(finalPeriod, salary, emp.hireDate, (unpaidDays + after).min(monthDays), unpaidHours,
                    payroll.items(actor.tenantId, finalPeriod.atDay(1), emp.id), payroll.settings(actor.tenantId, emp.id), params, brackets))
            }
            val c13 = cycleStart(params.getValue(PayrollParam.THIRTEENTH_CYCLE_START_MONTH), last)
            val c14 = cycleStart(params.getValue(PayrollParam.FOURTEENTH_CYCLE_START_MONTH), last)
            fun accrued(code: String, from: LocalDate) = approved.filter { (run, _) -> !run.period.isBefore(from) && !run.period.isAfter(finalPeriod.atDay(1)) }
                .sumOf { (_, line) -> line.entries.filter { it.code == code && it.kind == EntryKind.PROVISION }.sumOf { it.amount } }
            val vacationDays = if (type.paysUnusedVacation) unusedVacationDays(actor, emp, last) else BigDecimal.ZERO
            val adjustments = repo.adjustments(actor.tenantId, separationId)
            val input = SettlementInput(emp.hireDate, last, salary, monthDays, finalMonth, accrued("THIRTEENTH", c13), accrued("FOURTEENTH", c14),
                vacationDays, type, adjustments)
            val calc = SettlementCalculator.calculate(input)
            val inputs: Map<String, String?> = params.entries.associate { "param.${it.key.name}" to it.value.stripTrailingZeros().toPlainString() } +
                type.rules().mapKeys { "type.${it.key}" }.mapValues { it.value?.toString() } + mapOf(
                    "hireDate" to emp.hireDate.toString(), "lastWorkingDay" to last.toString(), "lastSalary" to salary.toPlainString(),
                    "finalMonthPaidInPayroll" to finalPaid.toString(), "thirteenthCycleStart" to c13.toString(), "fourteenthCycleStart" to c14.toString(),
                    "accruedThirteenth" to input.accruedThirteenth.toPlainString(), "accruedFourteenth" to input.accruedFourteenth.toPlainString(),
                    "vacationDays" to vacationDays.toPlainString(), "serviceYears" to calc.serviceYears.toPlainString(),
                    "indemnityYears" to calc.indemnityYears.toString(),
                )
            val ts = now()
            val st = Settlement(existing?.id ?: UUID.randomUUID(), actor.tenantId, separationId, SettlementStatus.CALCULATED, calc.totalEarnings,
                calc.totalDeductions, calc.net, calc.entries, inputs, actor.userId, ts, null, null, (existing?.version ?: -1) + 1)
            if (!repo.saveSettlement(st, existing?.version)) conflict()
            audit.record(event(actor, "SETTLEMENT_CALCULATED", emp.id, null, mapOf("separationId" to separationId.toString(),
                "net" to calc.net.toPlainString(), "entries" to calc.entries.size), ENTITY_EMPLOYEE))
            st
        }
    }

    /** Aprobación de la liquidación por nómina: distinta de quien la calculó (salvo OWNER). */
    suspend fun approveSettlement(separationId: UUID, expectedVersion: Long): Settlement {
        val actor = access.require(HrPermission.PAYROLL_APPROVE)
        return uow.inTransaction {
            val s = find(actor, separationId)
            if (s.status != SeparationStatus.APPROVED) throw HrConflictException("El proceso no está aprobado (${s.status})")
            ensureNotSelf(actor, s)
            val st = repo.settlement(actor.tenantId, separationId) ?: throw HrNotFoundException("No hay liquidación calculada")
            if (st.status != SettlementStatus.CALCULATED) throw HrConflictException("La liquidación ya está aprobada")
            if (st.calculatedBy == actor.userId && !actor.isOwner) throw HrForbiddenException("Quien calcula la liquidación no puede aprobarla")
            if (st.net.signum() < 0) throw HrConflictException("La liquidación tiene neto negativo; revise los ajustes")
            val ts = now()
            val saved = st.copy(status = SettlementStatus.APPROVED, approvedBy = actor.userId, approvedAt = ts, version = expectedVersion + 1)
            if (!repo.saveSettlement(saved, expectedVersion)) conflict()
            audit.record(event(actor, "SETTLEMENT_APPROVED", s.employeeId, mapOf("status" to st.status.name),
                mapOf("separationId" to separationId.toString(), "status" to saved.status.name, "net" to st.net.toPlainString()), ENTITY_EMPLOYEE))
            saved
        }
    }

    // ---------------- Cierre ----------------

    /**
     * Cierra el ciclo laboral: exige proceso aprobado, liquidación aprobada, checklist completo y que haya pasado el último día.
     * Marca TERMINATED, cierra cargo y horario, desvincula el usuario y cancela ausencias posteriores. El expediente se conserva.
     */
    suspend fun close(separationId: UUID, expectedVersion: Long): Separation {
        val actor = access.require(HrPermission.OFFBOARDING_APPROVE)
        return uow.inTransaction {
            val s = find(actor, separationId)
            if (s.status != SeparationStatus.APPROVED) throw HrConflictException("Solo se cierra un proceso aprobado (${s.status})")
            ensureNotSelf(actor, s)
            if (today().isBefore(s.lastWorkingDay)) throw HrConflictException("El cierre procede desde el último día de trabajo (${s.lastWorkingDay})")
            if (repo.settlement(actor.tenantId, separationId)?.status != SettlementStatus.APPROVED) throw HrConflictException("La liquidación no está aprobada")
            val pending = repo.tasks(actor.tenantId, separationId).filter { !it.done }
            if (pending.isNotEmpty()) throw HrConflictException("Checklist incompleto: ${pending.joinToString { it.kind.name }}")
            val emp = employees.find(actor.tenantId, s.employeeId) ?: throw HrNotFoundException("Colaborador ${s.employeeId} no existe")
            val ts = now()
            employees.update(emp.copy(status = EmployeeStatus.TERMINATED, updatedAt = ts), emp.version)
                ?: throw HrConflictException("El expediente fue modificado por otro usuario; reintente")
            employees.currentAssignment(actor.tenantId, emp.id)?.let { a ->
                employees.closeAssignment(actor.tenantId, a.id, maxOf(a.effectiveFrom, s.lastWorkingDay))
            }
            attendance.employeeSchedules(actor.tenantId, emp.id).firstOrNull { it.effectiveTo == null }?.let { a ->
                attendance.closeEmployeeSchedule(actor.tenantId, a.id, maxOf(a.effectiveFrom, s.lastWorkingDay))
            }
            val user = employees.userOf(actor.tenantId, emp.id)
            if (user != null) employees.setUser(actor.tenantId, emp.id, null)
            val cancelled = leaves.requestsByEmployee(actor.tenantId, emp.id, s.lastWorkingDay.plusDays(1), null)
                .filter { it.startDate.isAfter(s.lastWorkingDay) && (it.status == LeaveStatus.PENDING || it.status == LeaveStatus.APPROVED) }
                .count { r -> leaves.updateRequest(r.copy(status = LeaveStatus.CANCELLED, decisionComment = "Desvinculación", updatedAt = ts), r.version) != null }
            val saved = repo.update(s.copy(status = SeparationStatus.CLOSED, closedBy = actor.userId, closedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "EMPLOYEE_SEPARATED", emp.id, mapOf("status" to emp.status.name, "userId" to user?.toString()),
                mapOf("status" to EmployeeStatus.TERMINATED.name, "lastWorkingDay" to s.lastWorkingDay.toString(), "separationId" to s.id.toString(),
                    "leaveRequestsCancelled" to cancelled), ENTITY_EMPLOYEE))
            saved
        }
    }

    // ---------------- Rotación ----------------

    /** Rotación mensual del año: salidas cerradas (por último día) / plantilla promedio del mes. */
    suspend fun turnover(year: Int): List<TurnoverMonth> {
        val actor = access.require(HrPermission.OFFBOARDING_READ)
        if (year !in 2000..2100) throw HrValidationException("Año inválido")
        val all = mutableListOf<EmployeeRecord>()
        var offset = 0
        while (true) {
            val page = employees.list(actor.tenantId, EmployeeFilter(limit = PAGE, offset = offset))
            all += page
            if (page.size < PAGE) break
            offset += PAGE
        }
        val closed = repo.closedBetween(actor.tenantId, LocalDate.of(2000, 1, 1), LocalDate.of(year, 12, 31))
        val exitDay = closed.associate { it.employeeId to it.lastWorkingDay }
        val types = repo.listTypes(actor.tenantId, true).associate { it.id to it.code }
        fun headcount(at: LocalDate) = all.count { !it.hireDate.isAfter(at) && (exitDay[it.id]?.isBefore(at) != true) }
        val lastMonth = if (year == today().year) today().monthValue else 12
        return (1..lastMonth).map { m ->
            val ym = YearMonth.of(year, m)
            val start = headcount(ym.atDay(1))
            val end = headcount(ym.atEndOfMonth())
            val exits = closed.filter { YearMonth.from(it.lastWorkingDay) == ym }
            val avg = BigDecimal(start + end).divide(BigDecimal(2), 4, RoundingMode.HALF_UP)
            TurnoverMonth(ym.toString(), start, end, exits.size, exits.groupingBy { types[it.typeId] ?: "?" }.eachCount(),
                if (avg.signum() == 0) BigDecimal.ZERO.setScale(4) else BigDecimal(exits.size).divide(avg, 4, RoundingMode.HALF_UP))
        }
    }

    // ---------------- Reglas ----------------

    /** Días no gozados al último día: devengado + ajustes − aprobadas iniciadas hasta ese día + proporcional del año en curso. */
    private suspend fun unusedVacationDays(actor: HrActor, emp: EmployeeRecord, last: LocalDate): BigDecimal {
        val b = leaveService.balanceFor(actor.tenantId, emp, last)
        val taken = leaves.requestsByEmployee(actor.tenantId, emp.id, null, null)
            .filter { it.deductsVacation && it.status == LeaveStatus.APPROVED && !it.startDate.isAfter(last) }
            .fold(BigDecimal.ZERO) { acc, r -> acc + r.quantity }
        val policies = leaves.policies(actor.tenantId).sortedBy { it.effectiveFrom }
        val anniversary = emp.hireDate.plusYears(b.completedServiceYears.toLong())
        val nextAnniversary = anniversary.plusYears(1)
        val yearDays = ChronoUnit.DAYS.between(anniversary, nextAnniversary)
        val elapsed = ChronoUnit.DAYS.between(anniversary, last) + 1
        val yearEntitlement = VacationAccrual.policyAt(policies, nextAnniversary)?.daysForServiceYear(b.completedServiceYears + 1) ?: 0
        val proportional = BigDecimal(yearEntitlement).multiply(BigDecimal(elapsed)).divide(BigDecimal(yearDays), 2, RoundingMode.HALF_UP)
        return (b.earned + b.adjustments - taken + proportional).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP)
    }

    private fun cycleStart(monthParam: BigDecimal, last: LocalDate): LocalDate {
        val m = monthParam.toInt()
        if (m !in 1..12) throw HrConflictException("Mes de inicio de ciclo inválido: $m")
        val candidate = LocalDate.of(last.year, m, 1)
        return if (candidate.isAfter(last)) candidate.minusYears(1) else candidate
    }

    private suspend fun ensureSettlementEditable(actor: HrActor, s: Separation) {
        if (s.status != SeparationStatus.APPROVED) throw HrConflictException("La liquidación requiere el proceso aprobado")
        if (repo.settlement(actor.tenantId, s.id)?.status == SettlementStatus.APPROVED) throw HrConflictException("La liquidación ya está aprobada")
    }

    private suspend fun ensureNotSelf(actor: HrActor, s: Separation) {
        if (employees.findIdByUser(actor.tenantId, actor.userId) == s.employeeId) throw HrForbiddenException("No puede resolver su propio proceso de salida")
    }

    private suspend fun find(actor: HrActor, id: UUID) = repo.find(actor.tenantId, id) ?: throw HrNotFoundException("Proceso $id no existe")

    private suspend fun self(actor: HrActor): EmployeeRecord {
        val id = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return employees.find(actor.tenantId, id) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
    }

    private fun validateType(cmd: SeparationTypeCommand): SeparationType {
        cmd.severanceRatePerYear?.let { if (it.signum() < 0 || it > BigDecimal(5)) throw HrValidationException("severanceRatePerYear es una fracción entre 0 y 5") }
        if (cmd.indemnityEnabled) {
            val t = cmd.indemnityYearsThreshold; val mn = cmd.indemnityMinMonths; val per = cmd.indemnityMonthsPerYear; val mx = cmd.indemnityMaxMonths
            if (t == null || mn == null || per == null || mx == null) throw HrValidationException("La indemnización requiere umbral, mínimo, meses por año y máximo")
            if (t !in 0..60 || listOf(mn, per, mx).any { it.signum() < 0 || it > BigDecimal(120) } || mx < mn)
                throw HrValidationException("Parámetros de indemnización fuera de rango")
        }
        return SeparationType(UUID(0, 0), UUID(0, 0), normalizeCode(cmd.code), requireName(cmd.name, "name"), cmd.selfService, cmd.paysUnusedVacation,
            cmd.severanceRatePerYear, cmd.indemnityEnabled, cmd.indemnityYearsThreshold.takeIf { cmd.indemnityEnabled },
            cmd.indemnityMinMonths.takeIf { cmd.indemnityEnabled }, cmd.indemnityMonthsPerYear.takeIf { cmd.indemnityEnabled },
            cmd.indemnityMaxMonths.takeIf { cmd.indemnityEnabled }, cmd.roundUpPartialYears, optionalText(cmd.legalReference, "legalReference", 200),
            true, 0, java.time.Instant.EPOCH, java.time.Instant.EPOCH)
    }

    private fun requireText(raw: String, field: String, max: Int) = optionalText(raw, field, max) ?: throw HrValidationException("$field es obligatorio")

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    private fun today() = LocalDate.now(DEFAULT_ZONE)

    companion object {
        const val ENTITY_TYPE = "SEPARATION_TYPE"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        const val MAX_FUTURE_DAYS = 365L
        private const val PAGE = 200
        val DEFAULT_TASKS = listOf(
            TaskKind.ASSET_RETURN to "Entrega de activos asignados",
            TaskKind.ACCESS_REVOCATION to "Revocación de accesos a sistemas (Management y otros)",
            TaskKind.EXIT_INTERVIEW to "Entrevista de salida",
            TaskKind.DOCUMENT_SIGNATURE to "Firma de documentos de salida (acta de finiquito)",
        )
    }
}
