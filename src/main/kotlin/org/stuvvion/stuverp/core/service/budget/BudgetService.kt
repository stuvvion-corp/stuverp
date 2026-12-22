package org.stuvvion.stuverp.core.service.budget

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.budget.*
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.port.output.budget.BudgetRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/**
 * Presupuestos por cuenta de ingreso/gasto y mes. Se edita en BORRADOR; la aprobación (otra persona, también por CHECK en BD) lo congela.
 * Ejecución = mayor real vs presupuesto acumulado. Flujo de caja = caja actual + cartera por cobrar y cuentas por pagar según vencimiento.
 */
@Service
class BudgetService(
    private val access: ErpAccessService,
    private val repo: BudgetRepositoryPort,
    private val gl: GlService,
    private val receivables: ReceivablesService,
    private val purchasing: PurchasingService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private data class Actor(val userId: UUID, val tenantId: UUID)
    private suspend fun actor(p: ErpPermission): Actor = access.require(p).let { Actor(it.userId, it.tenantId) }
    private suspend fun log(a: Actor, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), a.tenantId, a.userId, action, "BUDGET", id, null, after, Instant.now()))

    suspend fun create(name: String, year: Int, lines: List<BudgetLine>): Budget {
        val a = actor(ErpPermission.BUD_WRITE); val n = name.trim()
        if (n.isEmpty() || n.length > 150 || year !in 2000..2100) throw GlValidationException("nombre o año inválido")
        val clean = validated(lines)
        return uow.inTransaction {
            val b = Budget(UUID.randomUUID(), a.tenantId, n, year, BudgetStatus.DRAFT, a.userId, null)
            if (!repo.insert(b)) throw GlConflictException("Ya existe el presupuesto '$n' del $year")
            repo.replaceLines(b.id, clean); log(a, "BUD_CREATED", b.id, mapOf("year" to year, "lines" to clean.size)); b
        }
    }

    /** Reemplaza las líneas de un presupuesto en borrador. */
    suspend fun updateLines(id: UUID, lines: List<BudgetLine>): Budget {
        val a = actor(ErpPermission.BUD_WRITE); val clean = validated(lines)
        return uow.inTransaction {
            val b = repo.budget(a.tenantId, id, true) ?: throw GlNotFoundException("Presupuesto no existe")
            if (b.status != BudgetStatus.DRAFT) throw GlConflictException("un presupuesto aprobado no se modifica")
            repo.replaceLines(id, clean); log(a, "BUD_UPDATED", id, mapOf("lines" to clean.size)); b
        }
    }

    suspend fun approve(id: UUID): Budget {
        val a = actor(ErpPermission.BUD_APPROVE)
        return uow.inTransaction {
            val b = repo.budget(a.tenantId, id, true) ?: throw GlNotFoundException("Presupuesto no existe")
            if (b.status != BudgetStatus.DRAFT) throw GlConflictException("el presupuesto ya está aprobado")
            if (b.createdBy == a.userId) throw GlForbiddenException("quien creó el presupuesto no puede aprobarlo")
            if (repo.lines(id).isEmpty()) throw GlValidationException("el presupuesto no tiene líneas")
            repo.approve(a.tenantId, id, a.userId); log(a, "BUD_APPROVED", id, mapOf("name" to b.name)); b.copy(status = BudgetStatus.APPROVED, approvedBy = a.userId)
        }
    }

    suspend fun budgets(year: Int? = null) = repo.budgets(actor(ErpPermission.BUD_READ).tenantId, year)
    suspend fun lines(id: UUID): List<BudgetLine> { val a = actor(ErpPermission.BUD_READ); repo.budget(a.tenantId, id, false) ?: throw GlNotFoundException("Presupuesto no existe"); return repo.lines(id) }

    /** Ejecución acumulada de enero al [throughMonth]. Requiere BUD_READ y GL_READ. */
    suspend fun execution(id: UUID, throughMonth: Int): BudgetExecution {
        val a = actor(ErpPermission.BUD_READ)
        if (throughMonth !in 1..12) throw GlValidationException("mes inválido")
        val b = repo.budget(a.tenantId, id, false) ?: throw GlNotFoundException("Presupuesto no existe")
        val budgetBy = repo.lines(id).filter { it.month <= throughMonth }.groupBy { it.accountCode }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { s, l -> s + l.amount } }
        val tb = gl.trialBalance(LocalDate.of(b.year, 1, 1), YearMonth.of(b.year, throughMonth).atEndOfMonth())
        val actualBy = tb.rows.filter { it.type == AccountType.REVENUE || it.type == AccountType.EXPENSE }.associateBy { it.code }
        val names = gl.accounts().associateBy { it.code }
        val rows = (budgetBy.keys + actualBy.keys).sorted().mapNotNull { code ->
            val acc = names[code] ?: return@mapNotNull null
            val bud = budgetBy[code] ?: BigDecimal.ZERO; val act = actualBy[code]?.balance ?: BigDecimal.ZERO
            ExecutionRow(code, acc.name, acc.type, bud, act, act - bud, BudgetRules.pct(act, bud), BudgetRules.favorable(acc.type, act, bud))
        }
        fun sum(t: AccountType, f: (ExecutionRow) -> BigDecimal) = rows.filter { it.type == t }.fold(BigDecimal.ZERO) { s, r -> s + f(r) }
        return BudgetExecution(id, b.year, throughMonth, rows, sum(AccountType.REVENUE) { it.budget }, sum(AccountType.REVENUE) { it.actual }, sum(AccountType.EXPENSE) { it.budget }, sum(AccountType.EXPENSE) { it.actual })
    }

    /** Proyección de caja a [months] meses desde [from] (1 a 24). */
    suspend fun cashFlow(from: YearMonth, months: Int): CashFlowProjection {
        actor(ErpPermission.BUD_READ)
        if (months !in 1..24) throw GlValidationException("meses fuera de rango (1 a 24)")
        val cash = gl.trialBalance(null, from.atDay(1).minusDays(1)).rows.filter { it.code.startsWith("1.1.1") }.fold(BigDecimal.ZERO) { s, r -> s + r.balance }
        val ar = receivables.invoices(null, true); val ap = purchasing.bills(true)
        fun bucket(due: LocalDate): YearMonth = YearMonth.from(due).let { if (it.isBefore(from)) from else it }
        val inflow = ar.groupBy { bucket(it.dueDate) }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { s, i -> s + i.outstanding } }
        val outflow = ap.groupBy { bucket(it.dueDate) }.mapValues { e -> e.value.fold(BigDecimal.ZERO) { s, b -> s + b.outstanding } }
        var opening = cash; val list = mutableListOf<CashFlowMonth>()
        for (i in 0 until months) {
            val m = from.plusMonths(i.toLong()); val inn = inflow[m] ?: BigDecimal.ZERO; val out = outflow[m] ?: BigDecimal.ZERO
            list += CashFlowMonth(m, opening, inn, out, opening + inn - out); opening += inn - out
        }
        val overdueAr = ar.filter { YearMonth.from(it.dueDate).isBefore(from) }.fold(BigDecimal.ZERO) { s, i -> s + i.outstanding }
        val overdueAp = ap.filter { YearMonth.from(it.dueDate).isBefore(from) }.fold(BigDecimal.ZERO) { s, b -> s + b.outstanding }
        return CashFlowProjection(cash, list, overdueAr, overdueAp)
    }

    private suspend fun validated(lines: List<BudgetLine>): List<BudgetLine> {
        if (lines.isEmpty() || lines.size > 5000) throw GlValidationException("el presupuesto requiere entre 1 y 5000 líneas")
        if (lines.map { it.accountCode to it.month }.toSet().size != lines.size) throw GlValidationException("hay líneas repetidas (cuenta y mes)")
        val accounts = gl.accounts().associateBy { it.code }
        return lines.map { l ->
            val acc = accounts[l.accountCode] ?: throw GlValidationException("cuenta ${l.accountCode} no existe en el plan")
            if (acc.type != AccountType.REVENUE && acc.type != AccountType.EXPENSE) throw GlValidationException("${l.accountCode}: solo se presupuestan cuentas de ingreso o gasto")
            if (!acc.postable) throw GlValidationException("${l.accountCode}: la cuenta no es imputable")
            if (l.month !in 1..12) throw GlValidationException("mes inválido: ${l.month}")
            if (l.amount.signum() < 0 || l.amount.scale() > 2 || l.amount >= BigDecimal("1000000000")) throw GlValidationException("monto inválido en ${l.accountCode}")
            l.copy(amount = l.amount.setScale(2))
        }
    }
}
