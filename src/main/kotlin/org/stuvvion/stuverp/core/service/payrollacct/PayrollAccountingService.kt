package org.stuvvion.stuverp.core.service.payrollacct

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.payroll.EntryKind
import org.stuvvion.stuverp.core.model.hr.payroll.PayrollLine
import org.stuvvion.stuverp.core.model.hr.payroll.RunStatus
import org.stuvvion.stuverp.core.port.output.hr.HrPayrollRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import java.math.BigDecimal
import java.time.YearMonth
import java.util.UUID

/** Resultado de contabilizar un rol: monto por cuenta (+ débito / − crédito). El asiento es obligatorio: si falta alguna cuenta del plan se rechaza (no se omite en silencio). */
data class PayrollPosting(val runId: UUID, val period: YearMonth, val lines: Map<String, BigDecimal>, val entry: JournalEntry?)

/**
 * Contabiliza un rol de pagos APROBADO en el libro mayor (RR. HH. aprueba; contabilidad contabiliza: dos permisos distintos).
 * Dr 5.2.1 sueldos, beneficios y provisiones · Dr 5.2.2 aporte patronal / Cr 2.1.3.01 neto · Cr 2.1.3.02 IESS (personal + patronal) · Cr 2.1.2.02 impuesto a la renta
 * · Cr 2.1.3.03/04/05/08 décimos, vacaciones y fondos de reserva provisionados · Cr 2.1.3.07 otros descuentos. Idempotente por rol (source PAYROLL, ref = id del rol).
 * Permiso: GL_WRITE. Los montos salen de las líneas ya calculadas; no se recalcula nada.
 */
@Service
class PayrollAccountingService(
    private val access: ErpAccessService,
    private val payroll: HrPayrollRepositoryPort,
    private val gl: GlService,
    private val uow: HrUnitOfWork,
) {
    suspend fun post(runId: UUID): PayrollPosting {
        val a = access.require(ErpPermission.GL_WRITE)
        return uow.inTransaction {
            val run = payroll.findRun(a.tenantId, runId) ?: throw GlNotFoundException("Rol $runId no existe")
            if (run.status != RunStatus.APPROVED) throw GlConflictException("Solo se contabiliza un rol aprobado (estado ${run.status})")
            val lines = payroll.lines(a.tenantId, runId)
            if (lines.isEmpty()) throw GlValidationException("el rol no tiene líneas")
            val by = amounts(lines)
            val period = YearMonth.from(run.period)
            val entry = gl.postAutomatic(period.atEndOfMonth(), "Nómina $period", "PAYROLL", runId.toString(),
                by.entries.filter { it.value.signum() != 0 }.map { (code, v) -> code to (if (v.signum() > 0) v to BigDecimal.ZERO else BigDecimal.ZERO to v.negate()) })
            if (entry == null) throw GlConflictException("el plan de cuentas no tiene las cuentas de nómina (5.2.1, 5.2.2, 2.1.2.02, 2.1.3.01 a 2.1.3.08): cree/actualice el plan y reintente")
            PayrollPosting(runId, period, by, entry)
        }
    }

    /** Agrega por cuenta. Débitos positivos, créditos negativos; la suma es cero (lo valida `GlRules.validateLines` al asentar). */
    internal fun amounts(lines: List<PayrollLine>): Map<String, BigDecimal> {
        fun entry(code: String, kind: EntryKind) = lines.sumOf { l -> l.entries.filter { it.code == code && it.kind == kind }.sumOf { it.amount } }
        val gross = lines.sumOf { it.gross }; val net = lines.sumOf { it.net }; val deductions = lines.sumOf { it.deductions }
        val iessP = entry("IESS_PERSONAL", EntryKind.DEDUCTION); val tax = entry("INCOME_TAX", EntryKind.DEDUCTION); val iessE = entry("IESS_EMPLOYER", EntryKind.EMPLOYER)
        val thirteenth = entry("THIRTEENTH", EntryKind.PROVISION); val fourteenth = entry("FOURTEENTH", EntryKind.PROVISION)
        val reserve = entry("RESERVE_FUND", EntryKind.PROVISION); val vacation = entry("VACATION", EntryKind.PROVISION)
        val provisions = thirteenth + fourteenth + reserve + vacation
        val other = deductions - iessP - tax
        val m = linkedMapOf<String, BigDecimal>()
        m["5.2.1"] = gross + provisions; m["5.2.2"] = iessE
        m["2.1.3.01"] = net.negate(); m["2.1.3.02"] = (iessP + iessE).negate(); m["2.1.2.02"] = tax.negate()
        m["2.1.3.03"] = thirteenth.negate(); m["2.1.3.04"] = fourteenth.negate(); m["2.1.3.08"] = reserve.negate(); m["2.1.3.05"] = vacation.negate(); m["2.1.3.07"] = other.negate()
        return m
    }
}
