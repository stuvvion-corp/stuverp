package org.stuvvion.stuverp.core.service.hr.payroll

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
import org.stuvvion.stuverp.core.model.hr.leave.CountMode
import org.stuvvion.stuverp.core.model.hr.leave.LeaveStatus
import org.stuvvion.stuverp.core.model.hr.leave.LeaveUnit
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrLeaveRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrPayrollRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.UUID

data class TaxBracketCommand(val lowerBound: BigDecimal, val upperBound: BigDecimal?, val baseTax: BigDecimal, val marginalRate: BigDecimal)

data class PayrollSettingsCommand(val thirteenthMonthly: Boolean, val fourteenthMonthly: Boolean, val reserveFundMonthly: Boolean, val annualTaxRebate: BigDecimal)

data class PayrollItemCommand(val concept: PayrollConcept, val quantity: BigDecimal?, val amount: BigDecimal?, val description: String?)

/** Rol de pagos del colaborador (solo roles aprobados). */
data class Payslip(val period: LocalDate, val runId: UUID, val line: PayrollLine)

/**
 * Nómina mensual (sección 4.6): parámetros legales versionados, tabla de IR por año, elecciones del colaborador, novedades,
 * cálculo determinista ([PayrollEngine]) y aprobación humana con segregación (quien aprueba no es quien calculó, salvo OWNER).
 * Un rol aprobado es inmutable: no admite recálculo ni cambios de novedades del período.
 */
@Service
class PayrollService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: HrPayrollRepositoryPort,
    private val leaves: HrLeaveRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Parámetros ----------------

    suspend fun addParameter(key: PayrollParam, effectiveFrom: LocalDate, value: BigDecimal, legalReference: String?): PayrollParameter {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        if (effectiveFrom.dayOfMonth != 1) throw HrValidationException("effectiveFrom debe ser el primer día de un mes")
        if (value.signum() < 0 || value > BigDecimal("1000000")) throw HrValidationException("value fuera de rango")
        if (key.name.endsWith("_RATE") || key.name.endsWith("_SURCHARGE")) {
            if (value > BigDecimal(5)) throw HrValidationException("$key es una fracción (p. ej. 0.0945), no un porcentaje")
        }
        if ((key.name.endsWith("_DIVISOR") || key == PayrollParam.MONTH_DAYS || key == PayrollParam.MONTHLY_HOURS) && value.signum() == 0)
            throw HrValidationException("$key no puede ser 0")
        val p = PayrollParameter(UUID.randomUUID(), actor.tenantId, key, effectiveFrom, value, optionalText(legalReference, "legalReference", 200), actor.userId, now())
        return uow.inTransaction {
            ensurePeriodsOpenFrom(actor, YearMonth.from(effectiveFrom))
            if (repo.parameters(actor.tenantId).any { it.key == key && it.effectiveFrom == effectiveFrom })
                throw HrConflictException("Ya existe $key vigente desde $effectiveFrom")
            repo.insertParameter(p)
            audit.record(event(actor, "PAYROLL_PARAMETER_ADDED", p.id, null, mapOf("key" to key.name, "effectiveFrom" to effectiveFrom.toString(),
                "value" to value.toPlainString(), "legalReference" to p.legalReference), ENTITY_PARAMETER))
            p
        }
    }

    suspend fun parameters(): List<PayrollParameter> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        return repo.parameters(actor.tenantId).sortedWith(compareBy({ it.key }, { it.effectiveFrom }))
    }

    /** Valores vigentes el primer día del período. */
    suspend fun effectiveParameters(period: YearMonth): Map<PayrollParam, BigDecimal> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        return resolve(repo.parameters(actor.tenantId), period)
    }

    // ---------------- Tabla de impuesto a la renta ----------------

    /** Reemplaza la tabla del año. Debe empezar en 0, ser contigua y terminar con un tramo abierto. */
    suspend fun setTaxTable(year: Int, rows: List<TaxBracketCommand>): List<TaxBracket> {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        if (year !in 2000..2100) throw HrValidationException("Año fiscal inválido")
        if (rows.isEmpty() || rows.size > 30) throw HrValidationException("La tabla debe tener entre 1 y 30 tramos")
        val sorted = rows.sortedBy { it.lowerBound }
        if (sorted.first().lowerBound.signum() != 0) throw HrValidationException("El primer tramo debe empezar en 0")
        sorted.zipWithNext().forEach { (a, b) ->
            if (a.upperBound == null || a.upperBound.compareTo(b.lowerBound) != 0) throw HrValidationException("Los tramos deben ser contiguos (${a.upperBound} ≠ ${b.lowerBound})")
        }
        if (sorted.last().upperBound != null) throw HrValidationException("El último tramo debe ser abierto (upperBound null)")
        sorted.forEach {
            if (it.upperBound != null && it.upperBound <= it.lowerBound) throw HrValidationException("Tramo inválido desde ${it.lowerBound}")
            if (it.baseTax.signum() < 0 || it.marginalRate.signum() < 0 || it.marginalRate >= BigDecimal.ONE)
                throw HrValidationException("Tramo desde ${it.lowerBound}: baseTax ≥ 0 y 0 ≤ marginalRate < 1 (fracción)")
        }
        val ts = now()
        val brackets = sorted.map { TaxBracket(UUID.randomUUID(), actor.tenantId, year, it.lowerBound, it.upperBound, it.baseTax, it.marginalRate, actor.userId, ts) }
        return uow.inTransaction {
            ensurePeriodsOpenFrom(actor, YearMonth.of(year, 1))
            val before = repo.taxBrackets(actor.tenantId, year)
            repo.replaceTaxBrackets(actor.tenantId, year, brackets)
            audit.record(event(actor, "INCOME_TAX_TABLE_SET", actor.tenantId, mapOf("year" to year, "rows" to before.size),
                mapOf("year" to year, "rows" to brackets.size, "table" to brackets.joinToString(";") {
                    "${it.lowerBound.toPlainString()}-${it.upperBound?.toPlainString() ?: "∞"}:${it.baseTax.toPlainString()}+${it.marginalRate.toPlainString()}" }),
                ENTITY_TAX_TABLE))
            brackets
        }
    }

    suspend fun taxTable(year: Int): List<TaxBracket> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        return repo.taxBrackets(actor.tenantId, year)
    }

    // ---------------- Configuración del colaborador ----------------

    suspend fun settings(employeeId: UUID): EmployeePayrollSettings? {
        val actor = access.require(HrPermission.PAYROLL_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.settings(actor.tenantId, employeeId)
    }

    /** [expectedVersion] null para la primera configuración. */
    suspend fun updateSettings(employeeId: UUID, expectedVersion: Long?, cmd: PayrollSettingsCommand): EmployeePayrollSettings {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        if (cmd.annualTaxRebate.signum() < 0 || cmd.annualTaxRebate > BigDecimal("1000000")) throw HrValidationException("annualTaxRebate fuera de rango")
        return uow.inTransaction {
            employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            val cur = repo.settings(actor.tenantId, employeeId)
            if ((cur == null) != (expectedVersion == null)) throw HrConflictException("Versión de configuración desactualizada; recargue")
            val s = EmployeePayrollSettings(employeeId, actor.tenantId, cmd.thirteenthMonthly, cmd.fourteenthMonthly, cmd.reserveFundMonthly,
                cmd.annualTaxRebate.setScale(2, RoundingMode.HALF_UP), (expectedVersion ?: -1) + 1, actor.userId, now())
            if (!repo.saveSettings(s, expectedVersion)) throw HrConflictException("Configuración modificada por otro usuario; recargue y reintente")
            audit.record(event(actor, "PAYROLL_SETTINGS_UPDATED", employeeId, cur?.let(::snapshot), snapshot(s), ENTITY_EMPLOYEE))
            s
        }
    }

    // ---------------- Novedades ----------------

    suspend fun addItem(employeeId: UUID, period: YearMonth, cmd: PayrollItemCommand): PayrollItem {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        checkPeriod(period)
        val qty = cmd.quantity?.setScale(2, RoundingMode.HALF_UP)
        val amt = cmd.amount?.setScale(2, RoundingMode.HALF_UP)
        if (cmd.concept.hours) {
            if (qty == null || amt != null) throw HrValidationException("${cmd.concept} se registra en horas (quantity), sin amount")
            if (qty.signum() <= 0 || qty > BigDecimal(300)) throw HrValidationException("quantity debe estar entre 0 y 300 horas")
        } else {
            if (amt == null || qty != null) throw HrValidationException("${cmd.concept} se registra por monto (amount), sin quantity")
            if (amt.signum() <= 0 || amt > BigDecimal("1000000")) throw HrValidationException("amount fuera de rango")
        }
        return uow.inTransaction {
            val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            if (emp.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
            ensureOpen(actor, period)
            val i = PayrollItem(UUID.randomUUID(), actor.tenantId, employeeId, period.atDay(1), cmd.concept, qty, amt,
                optionalText(cmd.description, "description", 300), actor.userId, now())
            repo.insertItem(i)
            audit.record(event(actor, "PAYROLL_ITEM_ADDED", employeeId, null, itemSnapshot(i), ENTITY_EMPLOYEE))
            i
        }
    }

    suspend fun removeItem(id: UUID) {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        uow.inTransaction {
            val i = repo.findItem(actor.tenantId, id) ?: throw HrNotFoundException("Novedad $id no existe")
            ensureOpen(actor, YearMonth.from(i.period))
            repo.deleteItem(actor.tenantId, id)
            audit.record(event(actor, "PAYROLL_ITEM_REMOVED", i.employeeId, itemSnapshot(i), null, ENTITY_EMPLOYEE))
        }
    }

    suspend fun items(period: YearMonth, employeeId: UUID?): List<PayrollItem> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        return repo.items(actor.tenantId, period.atDay(1), employeeId)
    }

    // ---------------- Rol del período ----------------

    /** Calcula (o recalcula) el rol del período para todos los colaboradores activos. */
    suspend fun calculate(period: YearMonth): PayrollRun {
        val actor = access.require(HrPermission.PAYROLL_WRITE)
        checkPeriod(period)
        return uow.inTransaction {
            val existing = repo.findRunByPeriod(actor.tenantId, period.atDay(1))
            if (existing?.status == RunStatus.APPROVED) throw HrConflictException("El rol de $period ya está aprobado")
            val params = resolve(repo.parameters(actor.tenantId), period)
            val missing = PayrollEngine.missingParams(params)
            if (missing.isNotEmpty()) throw HrConflictException("Faltan parámetros de nómina vigentes en $period: ${missing.joinToString()}")
            val brackets = repo.taxBrackets(actor.tenantId, period.year)
            if (brackets.isEmpty()) throw HrConflictException("Falta la tabla de impuesto a la renta del año ${period.year}")
            val settings = repo.allSettings(actor.tenantId).associateBy { it.employeeId }
            val items = repo.items(actor.tenantId, period.atDay(1), null).groupBy { it.employeeId }
            val ts = now()
            val run = existing ?: PayrollRun(UUID.randomUUID(), actor.tenantId, period.atDay(1), RunStatus.DRAFT, 0, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, null, 0, ts).also { repo.insertRun(it) }
            val paramSnapshot = params.entries.associate { it.key.name to it.value.stripTrailingZeros().toPlainString() }
            val lines = payable(actor, period).map { emp ->
                val (unpaidDays, unpaidHours) = UnpaidLeave.inPeriod(leaves, actor.tenantId, emp.id, period, params.getValue(PayrollParam.MONTH_DAYS))
                val c = PayrollEngine.calculate(PayrollInput(period, emp.baseSalary!!, emp.hireDate, unpaidDays, unpaidHours,
                    items[emp.id].orEmpty(), settings[emp.id], params, brackets))
                PayrollLine(UUID.randomUUID(), actor.tenantId, run.id, emp.id, c.daysPaid, c.gross, c.deductions, c.net, c.employerCost,
                    c.entries, paramSnapshot, c.warnings)
            }
            repo.replaceLines(actor.tenantId, run.id, lines)
            val saved = repo.updateRun(run.copy(status = RunStatus.CALCULATED, employees = lines.size,
                totalGross = lines.sumOf { it.gross }, totalNet = lines.sumOf { it.net }, totalEmployer = lines.sumOf { it.employerCost },
                calculatedBy = actor.userId, calculatedAt = ts), run.version)
                ?: throw HrConflictException("El rol fue modificado por otro usuario; reintente")
            audit.record(event(actor, "PAYROLL_CALCULATED", run.id, null, mapOf("period" to period.toString(), "employees" to lines.size,
                "totalNet" to saved.totalNet.toPlainString(), "warnings" to lines.sumOf { it.warnings.size }), ENTITY_RUN))
            saved
        }
    }

    suspend fun approve(runId: UUID, expectedVersion: Long): PayrollRun {
        val actor = access.require(HrPermission.PAYROLL_APPROVE)
        return uow.inTransaction {
            val run = repo.findRun(actor.tenantId, runId) ?: throw HrNotFoundException("Rol $runId no existe")
            if (run.status != RunStatus.CALCULATED) throw HrConflictException("Solo se aprueba un rol calculado (estado ${run.status})")
            if (run.calculatedBy == actor.userId && !actor.isOwner) throw HrForbiddenException("Quien calcula el rol no puede aprobarlo")
            val negatives = repo.lines(actor.tenantId, runId).filter { it.net.signum() < 0 }
            if (negatives.isNotEmpty()) throw HrConflictException("Hay ${negatives.size} colaborador(es) con neto negativo; corrija las novedades")
            val ts = now()
            val saved = repo.updateRun(run.copy(status = RunStatus.APPROVED, approvedBy = actor.userId, approvedAt = ts), expectedVersion)
                ?: throw HrConflictException("El rol fue modificado (¿recalculado?); revise y reintente")
            audit.record(event(actor, "PAYROLL_APPROVED", runId, mapOf("status" to run.status.name),
                mapOf("status" to saved.status.name, "period" to YearMonth.from(run.period).toString(), "totalNet" to run.totalNet.toPlainString()), ENTITY_RUN))
            saved
        }
    }

    suspend fun runs(year: Int): List<PayrollRun> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        return repo.runs(actor.tenantId, year)
    }

    suspend fun lines(runId: UUID): List<PayrollLine> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        repo.findRun(actor.tenantId, runId) ?: throw HrNotFoundException("Rol $runId no existe")
        return repo.lines(actor.tenantId, runId)
    }

    suspend fun employeePayslips(employeeId: UUID): List<Payslip> {
        val actor = access.require(HrPermission.PAYROLL_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.approvedLines(actor.tenantId, employeeId).map { (r, l) -> Payslip(r.period, r.id, l) }
    }

    /** Autoservicio: el colaborador ve sus roles de pago aprobados. */
    suspend fun myPayslips(): List<Payslip> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return repo.approvedLines(actor.tenantId, me).map { (r, l) -> Payslip(r.period, r.id, l) }
    }

    // ---------------- Reglas ----------------

    private suspend fun payable(actor: HrActor, period: YearMonth): List<EmployeeRecord> {
        val out = mutableListOf<EmployeeRecord>()
        var offset = 0
        while (true) {
            val page = employees.list(actor.tenantId, EmployeeFilter(status = EmployeeStatus.ACTIVE, limit = PAGE, offset = offset))
            out += page.filter { it.baseSalary != null && !it.hireDate.isAfter(period.atEndOfMonth()) }
            if (page.size < PAGE) return out
            offset += PAGE
        }
    }

    private suspend fun ensureOpen(actor: HrActor, period: YearMonth) {
        if (repo.findRunByPeriod(actor.tenantId, period.atDay(1))?.status == RunStatus.APPROVED)
            throw HrConflictException("El rol de $period está aprobado; no admite cambios")
    }

    /** Un parámetro o tabla nueva no puede afectar roles ya aprobados. */
    private suspend fun ensurePeriodsOpenFrom(actor: HrActor, from: YearMonth) {
        val approved = (from.year..from.year + 1).flatMap { repo.runs(actor.tenantId, it) }
            .filter { it.status == RunStatus.APPROVED && !YearMonth.from(it.period).isBefore(from) }
        if (approved.isNotEmpty()) throw HrConflictException("Afectaría roles ya aprobados (${approved.joinToString { YearMonth.from(it.period).toString() }})")
    }

    private fun checkPeriod(period: YearMonth) {
        val current = YearMonth.now(DEFAULT_ZONE)
        if (period.isAfter(current.plusMonths(1))) throw HrValidationException("Período demasiado lejano: $period")
        if (period.isBefore(YearMonth.of(2000, 1))) throw HrValidationException("Período inválido: $period")
    }

    private fun snapshot(s: EmployeePayrollSettings): Map<String, Any?> = mapOf("thirteenthMonthly" to s.thirteenthMonthly,
        "fourteenthMonthly" to s.fourteenthMonthly, "reserveFundMonthly" to s.reserveFundMonthly,
        "annualTaxRebate" to s.annualTaxRebate.toPlainString(), "version" to s.version)

    private fun itemSnapshot(i: PayrollItem): Map<String, Any?> = mapOf("itemId" to i.id.toString(), "period" to i.period.toString(),
        "concept" to i.concept.name, "quantity" to i.quantity?.toPlainString(), "amount" to i.amount?.toPlainString(), "description" to i.description)

    companion object {
        const val ENTITY_PARAMETER = "PAYROLL_PARAMETER"
        const val ENTITY_TAX_TABLE = "INCOME_TAX_TABLE"
        const val ENTITY_RUN = "PAYROLL_RUN"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        private const val PAGE = 200

        fun resolve(all: List<PayrollParameter>, period: YearMonth): Map<PayrollParam, BigDecimal> {
            val at = period.atDay(1)
            return all.filter { !it.effectiveFrom.isAfter(at) }.groupBy { it.key }
                .mapValues { (_, v) -> v.maxBy { it.effectiveFrom }.value }
        }
    }
}

/** Días y horas de licencias/permisos aprobados no remunerados dentro de un período (nómina y liquidación). */
object UnpaidLeave {
    suspend fun inPeriod(leaves: HrLeaveRepositoryPort, tenantId: UUID, employeeId: UUID, period: YearMonth, monthDays: BigDecimal,
                         until: LocalDate = period.atEndOfMonth()): Pair<BigDecimal, BigDecimal> {
        val start = period.atDay(1); val end = minOf(until, period.atEndOfMonth())
        var days = BigDecimal.ZERO; var hours = BigDecimal.ZERO
        leaves.requestsByEmployee(tenantId, employeeId, start, end).filter { it.status == LeaveStatus.APPROVED }.forEach { r ->
            val type = leaves.findType(tenantId, r.leaveTypeId)
            if (type?.paid ?: true) return@forEach
            if (r.unit == LeaveUnit.HOURS) { if (!r.startDate.isAfter(end)) hours += r.quantity; return@forEach }
            val overlap = ChronoUnit.DAYS.between(maxOf(r.startDate, start), minOf(r.endDate, end)) + 1
            if (overlap <= 0) return@forEach
            val total = ChronoUnit.DAYS.between(r.startDate, r.endDate) + 1
            days += if (type?.countMode == CountMode.WORKING) r.quantity * BigDecimal(overlap) / BigDecimal(total) else BigDecimal(overlap)
        }
        return days.setScale(2, RoundingMode.HALF_UP).min(monthDays) to hours.setScale(2, RoundingMode.HALF_UP)
    }
}
