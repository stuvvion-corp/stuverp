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
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.port.output.hr.HrOffboardingRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrOffboardingAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrOffboardingRepositoryPort {

    private val json = JsonMapper.builder().build()

    // ---------------- Tipos ----------------

    override suspend fun findType(tenantId: UUID, id: UUID): SeparationType? =
        db.sql("SELECT * FROM hr_separation_types WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toType).awaitOneOrNull()

    override suspend fun listTypes(tenantId: UUID, includeInactive: Boolean): List<SeparationType> =
        db.sql("SELECT * FROM hr_separation_types WHERE tenant_id = :t AND (active OR :all) ORDER BY code")
            .bind("t", tenantId).bind("all", includeInactive).map(::toType).flow().toList()

    override suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_separation_types WHERE tenant_id = :t AND code = :c AND (CAST(:ex AS uuid) IS NULL OR id <> :ex)")
            .bind("t", tenantId).bind("c", code).bindOrNull("ex", excludeId, UUID::class.java).map { r -> r.long("n") }.awaitOneOrNull()!! > 0

    override suspend fun insertType(t: SeparationType) {
        bindType(db.sql(
            """INSERT INTO hr_separation_types (id, tenant_id, code, name, self_service, pays_unused_vacation, severance_rate_per_year, indemnity_enabled,
                   indemnity_years_threshold, indemnity_min_months, indemnity_months_per_year, indemnity_max_months, round_up_partial_years,
                   legal_reference, active, version, created_at, updated_at)
               VALUES (:id, :t, :code, :name, :ss, :vac, :sev, :ind, :thr, :mn, :per, :mx, :ru, :ref, :active, :v, :c, :u)"""
        ), t).bind("v", t.version).bind("c", t.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateType(t: SeparationType, expectedVersion: Long): SeparationType? {
        val n = bindType(db.sql(
            """UPDATE hr_separation_types SET code = :code, name = :name, self_service = :ss, pays_unused_vacation = :vac,
                   severance_rate_per_year = :sev, indemnity_enabled = :ind, indemnity_years_threshold = :thr, indemnity_min_months = :mn,
                   indemnity_months_per_year = :per, indemnity_max_months = :mx, round_up_partial_years = :ru, legal_reference = :ref,
                   active = :active, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), t).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    private fun bindType(spec: DatabaseClient.GenericExecuteSpec, t: SeparationType) =
        spec.bind("id", t.id).bind("t", t.tenantId).bind("code", t.code).bind("name", t.name).bind("ss", t.selfService)
            .bind("vac", t.paysUnusedVacation).bindOrNull("sev", t.severanceRatePerYear, BigDecimal::class.java).bind("ind", t.indemnityEnabled)
            .bindOrNull("thr", t.indemnityYearsThreshold, Integer::class.java).bindOrNull("mn", t.indemnityMinMonths, BigDecimal::class.java)
            .bindOrNull("per", t.indemnityMonthsPerYear, BigDecimal::class.java).bindOrNull("mx", t.indemnityMaxMonths, BigDecimal::class.java)
            .bind("ru", t.roundUpPartialYears).bindOrNull("ref", t.legalReference, String::class.java).bind("active", t.active)
            .bind("u", t.updatedAt.toOffset())

    private fun toType(r: Readable) = SeparationType(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), r.bool("self_service"), r.bool("pays_unused_vacation"),
        r.decimalOrNull("severance_rate_per_year"), r.bool("indemnity_enabled"), r.get("indemnity_years_threshold", Integer::class.java)?.toInt(),
        r.decimalOrNull("indemnity_min_months"), r.decimalOrNull("indemnity_months_per_year"), r.decimalOrNull("indemnity_max_months"),
        r.bool("round_up_partial_years"), r.stringOrNull("legal_reference"), r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Procesos ----------------

    override suspend fun find(tenantId: UUID, id: UUID): Separation? =
        db.sql("SELECT * FROM hr_separations WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSeparation).awaitOneOrNull()

    override suspend fun findOpen(tenantId: UUID, employeeId: UUID): Separation? =
        db.sql("SELECT * FROM hr_separations WHERE tenant_id = :t AND employee_id = :e AND status IN ('REQUESTED','APPROVED')")
            .bind("t", tenantId).bind("e", employeeId).map(::toSeparation).awaitOneOrNull()

    override suspend fun insert(s: Separation) {
        db.sql(
            """INSERT INTO hr_separations (id, tenant_id, employee_id, type_id, status, notice_date, last_working_day, reason, requested_by,
                   version, created_at, updated_at)
               VALUES (:id, :t, :e, :type, :s, :nd, :lwd, :reason, :by, :v, :c, :u)"""
        ).bind("id", s.id).bind("t", s.tenantId).bind("e", s.employeeId).bind("type", s.typeId).bind("s", s.status.name)
            .bind("nd", s.noticeDate).bind("lwd", s.lastWorkingDay).bindOrNull("reason", s.reason, String::class.java).bind("by", s.requestedBy)
            .bind("v", s.version).bind("c", s.createdAt.toOffset()).bind("u", s.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    /** Solo cambian estado, decisión y cierre; tipo y fechas son inmutables una vez registrados. */
    override suspend fun update(s: Separation, expectedVersion: Long): Separation? {
        val n = db.sql(
            """UPDATE hr_separations SET status = :s, decided_by = :db, decided_at = :da, decision_comment = :dc, closed_by = :cb,
                   closed_at = :ca, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("s", s.status.name).bindOrNull("db", s.decidedBy, UUID::class.java)
            .bindOrNull("da", s.decidedAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("dc", s.decisionComment, String::class.java)
            .bindOrNull("cb", s.closedBy, UUID::class.java).bindOrNull("ca", s.closedAt?.toOffset(), OffsetDateTime::class.java)
            .bind("u", s.updatedAt.toOffset()).bind("t", s.tenantId).bind("id", s.id).bind("v", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else s.copy(version = expectedVersion + 1)
    }

    override suspend fun list(tenantId: UUID, status: SeparationStatus?): List<Separation> =
        db.sql("SELECT * FROM hr_separations WHERE tenant_id = :t AND (CAST(:s AS varchar) IS NULL OR status = :s) ORDER BY last_working_day DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toSeparation).flow().toList()

    override suspend fun byEmployee(tenantId: UUID, employeeId: UUID): List<Separation> =
        db.sql("SELECT * FROM hr_separations WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toSeparation).flow().toList()

    override suspend fun closedBetween(tenantId: UUID, from: LocalDate, to: LocalDate): List<Separation> =
        db.sql("SELECT * FROM hr_separations WHERE tenant_id = :t AND status = 'CLOSED' AND last_working_day BETWEEN :f AND :to")
            .bind("t", tenantId).bind("f", from).bind("to", to).map(::toSeparation).flow().toList()

    private fun toSeparation(r: Readable) = Separation(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuid("type_id"), SeparationStatus.valueOf(r.string("status")),
        r.get("notice_date", LocalDate::class.java)!!, r.get("last_working_day", LocalDate::class.java)!!, r.stringOrNull("reason"),
        r.uuid("requested_by"), r.uuidOrNull("decided_by"), r.get("decided_at", OffsetDateTime::class.java)?.toInstant(), r.stringOrNull("decision_comment"),
        r.uuidOrNull("closed_by"), r.get("closed_at", OffsetDateTime::class.java)?.toInstant(), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Checklist ----------------

    override suspend fun tasks(tenantId: UUID, separationId: UUID): List<SeparationTask> =
        db.sql("SELECT * FROM hr_separation_tasks WHERE tenant_id = :t AND separation_id = :s ORDER BY created_at, kind")
            .bind("t", tenantId).bind("s", separationId).map(::toTask).flow().toList()

    override suspend fun insertTask(t: SeparationTask) {
        db.sql(
            """INSERT INTO hr_separation_tasks (id, tenant_id, separation_id, kind, description, done, version, created_at)
               VALUES (:id, :t, :s, :k, :d, :done, :v, :c)"""
        ).bind("id", t.id).bind("t", t.tenantId).bind("s", t.separationId).bind("k", t.kind.name).bind("d", t.description)
            .bind("done", t.done).bind("v", t.version).bind("c", t.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateTask(t: SeparationTask, expectedVersion: Long): SeparationTask? {
        val n = db.sql(
            """UPDATE hr_separation_tasks SET done = :done, notes = :n, done_by = :by, done_at = :at, version = version + 1
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("done", t.done).bindOrNull("n", t.notes, String::class.java).bindOrNull("by", t.doneBy, UUID::class.java)
            .bindOrNull("at", t.doneAt?.toOffset(), OffsetDateTime::class.java).bind("t", t.tenantId).bind("id", t.id).bind("v", expectedVersion)
            .fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    private fun toTask(r: Readable) = SeparationTask(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("separation_id"), TaskKind.valueOf(r.string("kind")), r.string("description"), r.bool("done"),
        r.stringOrNull("notes"), r.uuidOrNull("done_by"), r.get("done_at", OffsetDateTime::class.java)?.toInstant(), r.long("version"), r.instant("created_at"),
    )

    // ---------------- Ajustes ----------------

    override suspend fun adjustments(tenantId: UUID, separationId: UUID): List<SeparationAdjustment> =
        db.sql("SELECT * FROM hr_separation_adjustments WHERE tenant_id = :t AND separation_id = :s ORDER BY created_at")
            .bind("t", tenantId).bind("s", separationId).map(::toAdjustment).flow().toList()

    override suspend fun insertAdjustment(a: SeparationAdjustment) {
        db.sql(
            """INSERT INTO hr_separation_adjustments (id, tenant_id, separation_id, kind, amount, description, created_by, created_at)
               VALUES (:id, :t, :s, :k, :a, :d, :by, :c)"""
        ).bind("id", a.id).bind("t", a.tenantId).bind("s", a.separationId).bind("k", a.kind.name).bind("a", a.amount).bind("d", a.description)
            .bind("by", a.createdBy).bind("c", a.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun deleteAdjustment(tenantId: UUID, separationId: UUID, id: UUID): SeparationAdjustment? =
        db.sql("DELETE FROM hr_separation_adjustments WHERE tenant_id = :t AND separation_id = :s AND id = :id RETURNING *")
            .bind("t", tenantId).bind("s", separationId).bind("id", id).map(::toAdjustment).awaitOneOrNull()

    private fun toAdjustment(r: Readable) = SeparationAdjustment(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("separation_id"), AdjustmentKind.valueOf(r.string("kind")), r.get("amount", BigDecimal::class.java)!!,
        r.string("description"), r.uuid("created_by"), r.instant("created_at"),
    )

    // ---------------- Liquidación ----------------

    override suspend fun settlement(tenantId: UUID, separationId: UUID): Settlement? =
        db.sql("SELECT * FROM hr_settlements WHERE tenant_id = :t AND separation_id = :s").bind("t", tenantId).bind("s", separationId)
            .map(::toSettlement).awaitOneOrNull()

    override suspend fun saveSettlement(s: Settlement, expectedVersion: Long?): Boolean {
        val detail = Json.of(json.writeValueAsString(mapOf(
            "entries" to s.entries.map { mapOf("code" to it.code, "kind" to it.kind.name, "amount" to it.amount.toPlainString(), "basis" to it.basis) },
            "inputs" to s.inputs)))
        val spec = if (expectedVersion == null) db.sql(
            """INSERT INTO hr_settlements (id, tenant_id, separation_id, status, total_earnings, total_deductions, net, detail, calculated_by,
                   calculated_at, approved_by, approved_at, version)
               VALUES (:id, :t, :s, :st, :e, :d, :n, :detail, :cb, :ca, :ab, :aa, 0) ON CONFLICT (separation_id) DO NOTHING"""
        ).bind("id", s.id) else db.sql(
            """UPDATE hr_settlements SET status = :st, total_earnings = :e, total_deductions = :d, net = :n, detail = :detail, calculated_by = :cb,
                   calculated_at = :ca, approved_by = :ab, approved_at = :aa, version = version + 1
               WHERE tenant_id = :t AND separation_id = :s AND version = :v"""
        ).bind("v", expectedVersion)
        return spec.bind("t", s.tenantId).bind("s", s.separationId).bind("st", s.status.name).bind("e", s.totalEarnings).bind("d", s.totalDeductions)
            .bind("n", s.net).bind("detail", detail).bind("cb", s.calculatedBy).bind("ca", s.calculatedAt.toOffset())
            .bindOrNull("ab", s.approvedBy, UUID::class.java).bindOrNull("aa", s.approvedAt?.toOffset(), OffsetDateTime::class.java)
            .fetch().awaitRowsUpdated() > 0
    }

    @Suppress("UNCHECKED_CAST")
    private fun toSettlement(r: Readable): Settlement {
        val d = json.readValue(r.get("detail", Json::class.java)!!.asString(), Map::class.java) as Map<String, Any?>
        val entries = (d["entries"] as List<Map<String, String?>>).map {
            SettlementEntry(it["code"]!!, AdjustmentKind.valueOf(it["kind"]!!), BigDecimal(it["amount"]!!), it["basis"])
        }
        return Settlement(r.uuid("id"), r.uuid("tenant_id"), r.uuid("separation_id"), SettlementStatus.valueOf(r.string("status")),
            r.get("total_earnings", BigDecimal::class.java)!!, r.get("total_deductions", BigDecimal::class.java)!!, r.get("net", BigDecimal::class.java)!!,
            entries, d["inputs"] as Map<String, String?>, r.uuid("calculated_by"), r.instant("calculated_at"), r.uuidOrNull("approved_by"),
            r.get("approved_at", OffsetDateTime::class.java)?.toInstant(), r.long("version"))
    }
}
