package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOne
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.port.output.hr.HrLeaveRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrLeaveAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrLeaveRepositoryPort {

    // ---------------- Tipos ----------------

    override suspend fun findType(tenantId: UUID, id: UUID): LeaveType? =
        db.sql("SELECT * FROM hr_leave_types WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toType).awaitOneOrNull()

    override suspend fun listTypes(tenantId: UUID, includeInactive: Boolean): List<LeaveType> =
        db.sql("SELECT * FROM hr_leave_types WHERE tenant_id = :t AND (active OR :all) ORDER BY code")
            .bind("t", tenantId).bind("all", includeInactive).map(::toType).flow().toList()

    override suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_leave_types WHERE tenant_id = :t AND code = :c AND (CAST(:ex AS uuid) IS NULL OR id <> :ex)")
            .bind("t", tenantId).bind("c", code).bindOrNull("ex", excludeId, UUID::class.java).map { r -> r.long("n") }.awaitOne() > 0

    override suspend fun insertType(t: LeaveType) {
        db.sql(
            """INSERT INTO hr_leave_types (id, tenant_id, code, name, unit, count_mode, paid, deducts_vacation, requires_document, active,
                   version, created_at, updated_at)
               VALUES (:id, :t, :code, :name, :unit, :mode, :paid, :vac, :doc, :active, :v, :c, :u)"""
        ).bind("id", t.id).bind("t", t.tenantId).bind("code", t.code).bind("name", t.name).bind("unit", t.unit.name)
            .bind("mode", t.countMode.name).bind("paid", t.paid).bind("vac", t.deductsVacation).bind("doc", t.requiresDocument)
            .bind("active", t.active).bind("v", t.version).bind("c", t.createdAt.toOffset()).bind("u", t.updatedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateType(t: LeaveType, expectedVersion: Long): LeaveType? {
        val n = db.sql(
            """UPDATE hr_leave_types SET code = :code, name = :name, count_mode = :mode, paid = :paid, deducts_vacation = :vac,
                   requires_document = :doc, active = :active, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("code", t.code).bind("name", t.name).bind("mode", t.countMode.name).bind("paid", t.paid).bind("vac", t.deductsVacation)
            .bind("doc", t.requiresDocument).bind("active", t.active).bind("u", t.updatedAt.toOffset())
            .bind("t", t.tenantId).bind("id", t.id).bind("v", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    private fun toType(r: Readable) = LeaveType(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), LeaveUnit.valueOf(r.string("unit")),
        CountMode.valueOf(r.string("count_mode")), r.bool("paid"), r.bool("deducts_vacation"), r.bool("requires_document"),
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Políticas ----------------

    override suspend fun policies(tenantId: UUID): List<VacationPolicy> =
        db.sql("SELECT * FROM hr_vacation_policies WHERE tenant_id = :t ORDER BY effective_from").bind("t", tenantId)
            .map { r -> VacationPolicy(r.uuid("id"), r.uuid("tenant_id"), r.get("effective_from", LocalDate::class.java)!!, r.int("base_days"),
                r.int("extra_after_years"), r.int("extra_days_per_year"), r.int("max_extra_days"), r.stringOrNull("legal_reference"),
                r.uuid("created_by"), r.instant("created_at")) }
            .flow().toList()

    override suspend fun insertPolicy(p: VacationPolicy) {
        db.sql(
            """INSERT INTO hr_vacation_policies (id, tenant_id, effective_from, base_days, extra_after_years, extra_days_per_year,
                   max_extra_days, legal_reference, created_by, created_at)
               VALUES (:id, :t, :f, :b, :after, :per, :max, :ref, :by, :at)"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("f", p.effectiveFrom).bind("b", p.baseDays).bind("after", p.extraAfterYears)
            .bind("per", p.extraDaysPerYear).bind("max", p.maxExtraDays).bindOrNull("ref", p.legalReference, String::class.java)
            .bind("by", p.createdBy).bind("at", p.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    // ---------------- Ajustes ----------------

    override suspend fun adjustments(tenantId: UUID, employeeId: UUID): List<LeaveAdjustment> =
        db.sql("SELECT * FROM hr_leave_adjustments WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at")
            .bind("t", tenantId).bind("e", employeeId)
            .map { r -> LeaveAdjustment(r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.get("days", BigDecimal::class.java)!!,
                r.string("reason"), r.uuid("created_by"), r.instant("created_at")) }
            .flow().toList()

    override suspend fun insertAdjustment(a: LeaveAdjustment) {
        db.sql("INSERT INTO hr_leave_adjustments (id, tenant_id, employee_id, days, reason, created_by, created_at) VALUES (:id, :t, :e, :d, :r, :by, :at)")
            .bind("id", a.id).bind("t", a.tenantId).bind("e", a.employeeId).bind("d", a.days).bind("r", a.reason).bind("by", a.createdBy)
            .bind("at", a.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    // ---------------- Solicitudes ----------------

    override suspend fun findRequest(tenantId: UUID, id: UUID): LeaveRequest? =
        db.sql("SELECT * FROM hr_leave_requests WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRequest).awaitOneOrNull()

    override suspend fun insertRequest(r: LeaveRequest) {
        db.sql(
            """INSERT INTO hr_leave_requests (id, tenant_id, employee_id, leave_type_id, start_date, end_date, start_time, end_time, quantity,
                   unit, deducts_vacation, status, reason, document_id, requested_by, decided_by, decided_at, decision_comment, version,
                   created_at, updated_at)
               VALUES (:id, :t, :e, :type, :sd, :ed, :st, :et, :q, :unit, :vac, :status, :reason, :doc, :by, :dby, :dat, :dc, :v, :c, :u)"""
        ).bind("id", r.id).bind("t", r.tenantId).bind("e", r.employeeId).bind("type", r.leaveTypeId).bind("sd", r.startDate).bind("ed", r.endDate)
            .bindOrNull("st", r.startTime, LocalTime::class.java).bindOrNull("et", r.endTime, LocalTime::class.java).bind("q", r.quantity)
            .bind("unit", r.unit.name).bind("vac", r.deductsVacation).bind("status", r.status.name)
            .bindOrNull("reason", r.reason, String::class.java).bindOrNull("doc", r.documentId, UUID::class.java).bind("by", r.requestedBy)
            .bindOrNull("dby", r.decidedBy, UUID::class.java).bindOrNull("dat", r.decidedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("dc", r.decisionComment, String::class.java).bind("v", r.version).bind("c", r.createdAt.toOffset())
            .bind("u", r.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    /** Solo cambian estado y decisión: fechas, tipo y cantidad son inmutables una vez solicitada. */
    override suspend fun updateRequest(r: LeaveRequest, expectedVersion: Long): LeaveRequest? {
        val n = db.sql(
            """UPDATE hr_leave_requests SET status = :status, decided_by = :dby, decided_at = :dat, decision_comment = :dc,
                   version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :v"""
        ).bind("status", r.status.name).bindOrNull("dby", r.decidedBy, UUID::class.java)
            .bindOrNull("dat", r.decidedAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("dc", r.decisionComment, String::class.java)
            .bind("u", r.updatedAt.toOffset()).bind("t", r.tenantId).bind("id", r.id).bind("v", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID, from: LocalDate?, to: LocalDate?): List<LeaveRequest> =
        db.sql(
            """SELECT * FROM hr_leave_requests WHERE tenant_id = :t AND employee_id = :e
                 AND (CAST(:to AS date) IS NULL OR start_date <= :to) AND (CAST(:f AS date) IS NULL OR end_date >= :f)
               ORDER BY start_date DESC, created_at DESC"""
        ).bind("t", tenantId).bind("e", employeeId).bindOrNull("f", from, LocalDate::class.java).bindOrNull("to", to, LocalDate::class.java)
            .map(::toRequest).flow().toList()

    override suspend fun activeOverlapping(tenantId: UUID, employeeId: UUID, from: LocalDate, to: LocalDate, excludeId: UUID?): List<LeaveRequest> =
        db.sql(
            """SELECT * FROM hr_leave_requests WHERE tenant_id = :t AND employee_id = :e AND status IN ('PENDING','APPROVED')
                 AND start_date <= :to AND end_date >= :f AND (CAST(:ex AS uuid) IS NULL OR id <> :ex)"""
        ).bind("t", tenantId).bind("e", employeeId).bind("f", from).bind("to", to).bindOrNull("ex", excludeId, UUID::class.java)
            .map(::toRequest).flow().toList()

    override suspend fun vacationDays(tenantId: UUID, employeeId: UUID, status: LeaveStatus): BigDecimal =
        db.sql("SELECT COALESCE(SUM(quantity), 0) AS q FROM hr_leave_requests WHERE tenant_id = :t AND employee_id = :e AND deducts_vacation AND status = :s")
            .bind("t", tenantId).bind("e", employeeId).bind("s", status.name).map { r -> r.get("q", BigDecimal::class.java)!! }.awaitOne()

    override suspend fun pendingRequests(tenantId: UUID, managerEmployeeId: UUID?): List<LeaveRequest> =
        db.sql(
            """SELECT r.* FROM hr_leave_requests r JOIN employees e ON e.id = r.employee_id AND e.tenant_id = r.tenant_id
               WHERE r.tenant_id = :t AND r.status = 'PENDING' AND (CAST(:m AS uuid) IS NULL OR e.manager_id = :m)
               ORDER BY r.start_date, r.created_at"""
        ).bind("t", tenantId).bindOrNull("m", managerEmployeeId, UUID::class.java).map(::toRequest).flow().toList()

    private fun toRequest(r: Readable) = LeaveRequest(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuid("leave_type_id"), r.get("start_date", LocalDate::class.java)!!,
        r.get("end_date", LocalDate::class.java)!!, r.get("start_time", LocalTime::class.java), r.get("end_time", LocalTime::class.java),
        r.get("quantity", BigDecimal::class.java)!!, LeaveUnit.valueOf(r.string("unit")), r.bool("deducts_vacation"),
        LeaveStatus.valueOf(r.string("status")), r.stringOrNull("reason"), r.uuidOrNull("document_id"), r.uuid("requested_by"),
        r.uuidOrNull("decided_by"), r.get("decided_at", OffsetDateTime::class.java)?.toInstant(), r.stringOrNull("decision_comment"),
        r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )
}
