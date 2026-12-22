package org.stuvvion.stuverp.infrastructure.persistence.budget

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.budget.*
import org.stuvvion.stuverp.core.port.output.budget.BudgetRepositoryPort
import java.math.BigDecimal
import java.util.UUID

/** Toda consulta filtra por tenant_id (las líneas por el presupuesto, que se valida contra el tenant antes). */
@Component
class R2dbcBudgetAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : BudgetRepositoryPort {
    private fun toBudget(r: Readable) = Budget(r.get("id", UUID::class.java)!!, r.get("tenant_id", UUID::class.java)!!, r.get("name", String::class.java)!!, r.get("fiscal_year", Integer::class.java)!!.toInt(),
        BudgetStatus.valueOf(r.get("status", String::class.java)!!), r.get("created_by", UUID::class.java)!!, r.get("approved_by", UUID::class.java))

    override suspend fun insert(b: Budget) =
        db.sql("INSERT INTO bud_budgets (id, tenant_id, name, fiscal_year, status, created_by) VALUES (:id, :t, :n, :y, 'DRAFT', :c) ON CONFLICT (tenant_id, fiscal_year, name) DO NOTHING")
            .bind("id", b.id).bind("t", b.tenantId).bind("n", b.name).bind("y", b.year).bind("c", b.createdBy).fetch().awaitRowsUpdated() > 0
    override suspend fun budget(tenantId: UUID, id: UUID, lock: Boolean) =
        db.sql("SELECT * FROM bud_budgets WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toBudget).awaitOneOrNull()
    override suspend fun budgets(tenantId: UUID, year: Int?) =
        db.sql("SELECT * FROM bud_budgets WHERE tenant_id = :t AND (CAST(:y AS INT) IS NULL OR fiscal_year = :y) ORDER BY fiscal_year DESC, name").bind("t", tenantId)
            .let { if (year == null) it.bindNull("y", Integer::class.java) else it.bind("y", year) }.map(::toBudget).flow().toList()
    override suspend fun replaceLines(budgetId: UUID, lines: List<BudgetLine>) {
        db.sql("DELETE FROM bud_lines WHERE budget_id = :b").bind("b", budgetId).fetch().awaitRowsUpdated()
        lines.forEach { l -> db.sql("INSERT INTO bud_lines (budget_id, account_code, month, amount) VALUES (:b, :c, :m, :a)").bind("b", budgetId).bind("c", l.accountCode).bind("m", l.month).bind("a", l.amount).fetch().awaitRowsUpdated() }
    }
    override suspend fun lines(budgetId: UUID) = db.sql("SELECT account_code, month, amount FROM bud_lines WHERE budget_id = :b ORDER BY account_code, month").bind("b", budgetId)
        .map { r -> BudgetLine(r.get("account_code", String::class.java)!!, r.get("month", Integer::class.java)!!.toInt(), r.get("amount", BigDecimal::class.java)!!) }.flow().toList()
    override suspend fun approve(tenantId: UUID, id: UUID, approvedBy: UUID) {
        db.sql("UPDATE bud_budgets SET status = 'APPROVED', approved_by = :a WHERE tenant_id = :t AND id = :id").bind("a", approvedBy).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }
}
