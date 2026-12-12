package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.postgresql.codec.Json
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.port.output.hr.HrPayrollRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrPayrollAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrPayrollRepositoryPort {

    private val json = JsonMapper.builder().build()

    private fun Readable.dec(n: String): BigDecimal = get(n, BigDecimal::class.java)!!

    // ---------------- Parámetros ----------------

    override suspend fun parameters(tenantId: UUID): List<PayrollParameter> =
        db.sql("SELECT * FROM hr_payroll_parameters WHERE tenant_id = :t ORDER BY param_key, effective_from").bind("t", tenantId)
            .map { r -> r.string("param_key") to PayrollParameter(r.uuid("id"), r.uuid("tenant_id"), PayrollParam.SBU,
                r.get("effective_from", LocalDate::class.java)!!, r.dec("value"), r.stringOrNull("legal_reference"), r.uuid("created_by"), r.instant("created_at")) }
            .flow().toList()
            // Una clave retirada del enum se ignora: las versiones históricas no bloquean el cálculo.
            .mapNotNull { (k, p) -> PayrollParam.entries.firstOrNull { it.name == k }?.let { p.copy(key = it) } }

    override suspend fun insertParameter(p: PayrollParameter) {
        db.sql(
            """INSERT INTO hr_payroll_parameters (id, tenant_id, param_key, effective_from, value, legal_reference, created_by, created_at)
               VALUES (:id, :t, :k, :f, :v, :ref, :by, :at)"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("k", p.key.name).bind("f", p.effectiveFrom).bind("v", p.value)
            .bindOrNull("ref", p.legalReference, String::class.java).bind("by", p.createdBy).bind("at", p.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    // ---------------- Tabla IR ----------------

    override suspend fun taxBrackets(tenantId: UUID, year: Int): List<TaxBracket> =
        db.sql("SELECT * FROM hr_income_tax_brackets WHERE tenant_id = :t AND fiscal_year = :y ORDER BY lower_bound")
            .bind("t", tenantId).bind("y", year)
            .map { r -> TaxBracket(r.uuid("id"), r.uuid("tenant_id"), r.int("fiscal_year"), r.dec("lower_bound"),
                r.get("upper_bound", BigDecimal::class.java), r.dec("base_tax"), r.dec("marginal_rate"), r.uuid("created_by"), r.instant("created_at")) }
            .flow().toList()

    override suspend fun replaceTaxBrackets(tenantId: UUID, year: Int, brackets: List<TaxBracket>) {
        db.sql("DELETE FROM hr_income_tax_brackets WHERE tenant_id = :t AND fiscal_year = :y").bind("t", tenantId).bind("y", year)
            .fetch().awaitRowsUpdated()
        brackets.forEach { b ->
            db.sql(
                """INSERT INTO hr_income_tax_brackets (id, tenant_id, fiscal_year, lower_bound, upper_bound, base_tax, marginal_rate, created_by, created_at)
                   VALUES (:id, :t, :y, :lo, :hi, :base, :rate, :by, :at)"""
            ).bind("id", b.id).bind("t", tenantId).bind("y", year).bind("lo", b.lowerBound).bindOrNull("hi", b.upperBound, BigDecimal::class.java)
                .bind("base", b.baseTax).bind("rate", b.marginalRate).bind("by", b.createdBy).bind("at", b.createdAt.toOffset())
                .fetch().awaitRowsUpdated()
        }
    }

    // ---------------- Configuración del colaborador ----------------

    override suspend fun settings(tenantId: UUID, employeeId: UUID): EmployeePayrollSettings? =
        db.sql("SELECT * FROM hr_employee_payroll_settings WHERE tenant_id = :t AND employee_id = :e").bind("t", tenantId).bind("e", employeeId)
            .map(::toSettings).awaitOneOrNull()

    override suspend fun allSettings(tenantId: UUID): List<EmployeePayrollSettings> =
        db.sql("SELECT * FROM hr_employee_payroll_settings WHERE tenant_id = :t").bind("t", tenantId).map(::toSettings).flow().toList()

    override suspend fun saveSettings(s: EmployeePayrollSettings, expectedVersion: Long?): Boolean {
        val spec = if (expectedVersion == null) db.sql(
            """INSERT INTO hr_employee_payroll_settings (employee_id, tenant_id, thirteenth_monthly, fourteenth_monthly, reserve_fund_monthly,
                   annual_tax_rebate, version, updated_by, updated_at)
               VALUES (:e, :t, :d13, :d14, :fr, :reb, 0, :by, :at) ON CONFLICT (employee_id) DO NOTHING"""
        ) else db.sql(
            """UPDATE hr_employee_payroll_settings SET thirteenth_monthly = :d13, fourteenth_monthly = :d14, reserve_fund_monthly = :fr,
                   annual_tax_rebate = :reb, version = version + 1, updated_by = :by, updated_at = :at
               WHERE tenant_id = :t AND employee_id = :e AND version = :v"""
        ).bind("v", expectedVersion)
        return spec.bind("e", s.employeeId).bind("t", s.tenantId).bind("d13", s.thirteenthMonthly).bind("d14", s.fourteenthMonthly)
            .bind("fr", s.reserveFundMonthly).bind("reb", s.annualTaxRebate).bind("by", s.updatedBy).bind("at", s.updatedAt.toOffset())
            .fetch().awaitRowsUpdated() > 0
    }

    private fun toSettings(r: Readable) = EmployeePayrollSettings(r.uuid("employee_id"), r.uuid("tenant_id"), r.bool("thirteenth_monthly"),
        r.bool("fourteenth_monthly"), r.bool("reserve_fund_monthly"), r.dec("annual_tax_rebate"), r.long("version"), r.uuid("updated_by"), r.instant("updated_at"))

    // ---------------- Novedades ----------------

    override suspend fun items(tenantId: UUID, period: LocalDate, employeeId: UUID?): List<PayrollItem> =
        db.sql("SELECT * FROM hr_payroll_items WHERE tenant_id = :t AND period = :p AND (CAST(:e AS uuid) IS NULL OR employee_id = :e) ORDER BY created_at")
            .bind("t", tenantId).bind("p", period).bindOrNull("e", employeeId, UUID::class.java).map(::toItem).flow().toList()

    override suspend fun insertItem(i: PayrollItem) {
        db.sql(
            """INSERT INTO hr_payroll_items (id, tenant_id, employee_id, period, concept, quantity, amount, description, created_by, created_at)
               VALUES (:id, :t, :e, :p, :c, :q, :a, :d, :by, :at)"""
        ).bind("id", i.id).bind("t", i.tenantId).bind("e", i.employeeId).bind("p", i.period).bind("c", i.concept.name)
            .bindOrNull("q", i.quantity, BigDecimal::class.java).bindOrNull("a", i.amount, BigDecimal::class.java)
            .bindOrNull("d", i.description, String::class.java).bind("by", i.createdBy).bind("at", i.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteItem(tenantId: UUID, id: UUID): PayrollItem? =
        db.sql("DELETE FROM hr_payroll_items WHERE tenant_id = :t AND id = :id RETURNING *").bind("t", tenantId).bind("id", id).map(::toItem).awaitOneOrNull()

    override suspend fun findItem(tenantId: UUID, id: UUID): PayrollItem? =
        db.sql("SELECT * FROM hr_payroll_items WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toItem).awaitOneOrNull()

    private fun toItem(r: Readable) = PayrollItem(r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.get("period", LocalDate::class.java)!!,
        PayrollConcept.valueOf(r.string("concept")), r.get("quantity", BigDecimal::class.java), r.get("amount", BigDecimal::class.java),
        r.stringOrNull("description"), r.uuid("created_by"), r.instant("created_at"))

    // ---------------- Roles ----------------

    override suspend fun findRun(tenantId: UUID, id: UUID): PayrollRun? =
        db.sql("SELECT * FROM hr_payroll_runs WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRun).awaitOneOrNull()

    override suspend fun findRunByPeriod(tenantId: UUID, period: LocalDate): PayrollRun? =
        db.sql("SELECT * FROM hr_payroll_runs WHERE tenant_id = :t AND period = :p").bind("t", tenantId).bind("p", period).map(::toRun).awaitOneOrNull()

    override suspend fun runs(tenantId: UUID, year: Int): List<PayrollRun> =
        db.sql("SELECT * FROM hr_payroll_runs WHERE tenant_id = :t AND period >= :f AND period < :to ORDER BY period")
            .bind("t", tenantId).bind("f", LocalDate.of(year, 1, 1)).bind("to", LocalDate.of(year + 1, 1, 1)).map(::toRun).flow().toList()

    override suspend fun insertRun(r: PayrollRun) {
        db.sql("INSERT INTO hr_payroll_runs (id, tenant_id, period, status, version, created_at) VALUES (:id, :t, :p, :s, :v, :at)")
            .bind("id", r.id).bind("t", r.tenantId).bind("p", r.period).bind("s", r.status.name).bind("v", r.version).bind("at", r.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateRun(r: PayrollRun, expectedVersion: Long): PayrollRun? {
        val n = db.sql(
            """UPDATE hr_payroll_runs SET status = :s, employees = :n, total_gross = :g, total_net = :net, total_employer = :emp,
                   calculated_by = :cb, calculated_at = :ca, approved_by = :ab, approved_at = :aa, version = version + 1
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("s", r.status.name).bind("n", r.employees).bind("g", r.totalGross).bind("net", r.totalNet).bind("emp", r.totalEmployer)
            .bindOrNull("cb", r.calculatedBy, UUID::class.java).bindOrNull("ca", r.calculatedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("ab", r.approvedBy, UUID::class.java).bindOrNull("aa", r.approvedAt?.toOffset(), OffsetDateTime::class.java)
            .bind("t", r.tenantId).bind("id", r.id).bind("v", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    private fun toRun(r: Readable) = PayrollRun(r.uuid("id"), r.uuid("tenant_id"), r.get("period", LocalDate::class.java)!!,
        RunStatus.valueOf(r.string("status")), r.int("employees"), r.dec("total_gross"), r.dec("total_net"), r.dec("total_employer"),
        r.uuidOrNull("calculated_by"), r.get("calculated_at", OffsetDateTime::class.java)?.toInstant(), r.uuidOrNull("approved_by"),
        r.get("approved_at", OffsetDateTime::class.java)?.toInstant(), r.long("version"), r.instant("created_at"))

    override suspend fun replaceLines(tenantId: UUID, runId: UUID, lines: List<PayrollLine>) {
        db.sql("DELETE FROM hr_payroll_lines WHERE tenant_id = :t AND run_id = :r").bind("t", tenantId).bind("r", runId).fetch().awaitRowsUpdated()
        lines.forEach { l ->
            db.sql(
                """INSERT INTO hr_payroll_lines (id, tenant_id, run_id, employee_id, days_paid, gross, deductions, net, employer_cost, detail)
                   VALUES (:id, :t, :r, :e, :d, :g, :ded, :n, :c, :detail)"""
            ).bind("id", l.id).bind("t", tenantId).bind("r", runId).bind("e", l.employeeId).bind("d", l.daysPaid).bind("g", l.gross)
                .bind("ded", l.deductions).bind("n", l.net).bind("c", l.employerCost).bind("detail", Json.of(detail(l)))
                .fetch().awaitRowsUpdated()
        }
    }

    override suspend fun lines(tenantId: UUID, runId: UUID): List<PayrollLine> =
        db.sql("SELECT * FROM hr_payroll_lines WHERE tenant_id = :t AND run_id = :r ORDER BY employee_id").bind("t", tenantId).bind("r", runId)
            .map(::toLine).flow().toList()

    override suspend fun approvedLines(tenantId: UUID, employeeId: UUID): List<Pair<PayrollRun, PayrollLine>> =
        db.sql(
            """SELECT r.*, l.id AS line_id, l.run_id, l.employee_id, l.days_paid, l.gross, l.deductions, l.net, l.employer_cost, l.detail
               FROM hr_payroll_lines l JOIN hr_payroll_runs r ON r.id = l.run_id AND r.tenant_id = l.tenant_id
               WHERE l.tenant_id = :t AND l.employee_id = :e AND r.status = 'APPROVED' ORDER BY r.period DESC"""
        ).bind("t", tenantId).bind("e", employeeId).map { r -> toRun(r) to toLine(r, "line_id") }.flow().toList()

    /** Detalle persistido en jsonb: {entries:[{code,kind,amount,quantity}], parameters:{}, warnings:[]}; importes como texto (sin pérdida). */
    private fun detail(l: PayrollLine): String = json.writeValueAsString(mapOf(
        "entries" to l.entries.map { mapOf("code" to it.code, "kind" to it.kind.name, "amount" to it.amount.toPlainString(), "quantity" to it.quantity?.toPlainString()) },
        "parameters" to l.parameters, "warnings" to l.warnings))

    private fun toLine(r: Readable) = toLine(r, "id")

    @Suppress("UNCHECKED_CAST")
    private fun toLine(r: Readable, idCol: String): PayrollLine {
        val d = json.readValue(r.get("detail", Json::class.java)!!.asString(), Map::class.java) as Map<String, Any?>
        val entries = (d["entries"] as List<Map<String, String?>>).map {
            PayrollEntry(it["code"]!!, EntryKind.valueOf(it["kind"]!!), BigDecimal(it["amount"]!!), it["quantity"]?.let(::BigDecimal))
        }
        return PayrollLine(r.uuid(idCol), r.uuid("tenant_id"), r.uuid("run_id"), r.uuid("employee_id"), r.dec("days_paid"), r.dec("gross"),
            r.dec("deductions"), r.dec("net"), r.dec("employer_cost"), entries, d["parameters"] as Map<String, String>, d["warnings"] as List<String>)
    }

}
