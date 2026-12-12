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
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Expediente sobre la tabla `employees` (columnas heredadas + nuevas). Cada sentencia filtra tenant_id. */
@Component
class R2dbcEmployeeFileAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : EmployeeFileRepositoryPort {

    override suspend fun find(tenantId: UUID, id: UUID): EmployeeRecord? =
        db.sql("SELECT * FROM employees WHERE tenant_id = :t AND id = :id")
            .bind("t", tenantId).bind("id", id).map(::toEmployee).awaitOneOrNull()

    override suspend fun list(tenantId: UUID, filter: EmployeeFilter): List<EmployeeRecord> {
        val sql = buildString {
            append("SELECT * FROM employees WHERE tenant_id = :t")
            if (filter.status != null) append(" AND status = :status")
            if (filter.orgUnitId != null) append(" AND org_unit_id = :unit")
            if (filter.positionId != null) append(" AND position_id = :pos")
            if (filter.search != null) append(" AND (first_name ILIKE :q OR last_name ILIKE :q OR tax_id ILIKE :q)")
            append(" ORDER BY last_name, first_name, id LIMIT :lim OFFSET :off")
        }
        var spec = db.sql(sql).bind("t", tenantId).bind("lim", filter.limit).bind("off", filter.offset)
        filter.status?.let { spec = spec.bind("status", it.name) }
        filter.orgUnitId?.let { spec = spec.bind("unit", it) }
        filter.positionId?.let { spec = spec.bind("pos", it) }
        filter.search?.let { spec = spec.bind("q", "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%") }
        return spec.map(::toEmployee).flow().toList()
    }

    override suspend fun idNumberExists(tenantId: UUID, idNumber: String, excludeId: UUID?): Boolean {
        var spec = db.sql("SELECT COUNT(*) AS n FROM employees WHERE tenant_id = :t AND tax_id = :n${if (excludeId != null) " AND id <> :ex" else ""}")
            .bind("t", tenantId).bind("n", idNumber)
        if (excludeId != null) spec = spec.bind("ex", excludeId)
        return spec.map { r -> r.long("n") }.awaitOne() > 0
    }

    override suspend fun insert(employee: EmployeeRecord) {
        db.sql(
            """INSERT INTO employees (id, tenant_id, id_type, tax_id, first_name, last_name, email, personal_email, phone, address,
                   birth_date, nationality, hired_at, status, position_id, org_unit_id, manager_id, base_salary, version, created_at, updated_at)
               VALUES (:id, :t, :idType, :idNumber, :fn, :ln, :email, :pemail, :phone, :addr, :birth, :nat, :hired, :status,
                   :pos, :unit, :mgr, :salary, :version, :created, :updated)"""
        ).bind("id", employee.id).bind("t", employee.tenantId).bindEmployee(employee)
            .bind("version", employee.version)
            .bind("created", LocalDateTime.ofInstant(employee.createdAt, ZoneOffset.UTC))
            .fetch().awaitRowsUpdated()
    }

    override suspend fun update(employee: EmployeeRecord, expectedVersion: Long): EmployeeRecord? =
        db.sql(
            """UPDATE employees SET id_type = :idType, tax_id = :idNumber, first_name = :fn, last_name = :ln, email = :email,
                   personal_email = :pemail, phone = :phone, address = :addr, birth_date = :birth, nationality = :nat,
                   hired_at = :hired, status = :status, position_id = :pos, org_unit_id = :unit, manager_id = :mgr,
                   base_salary = :salary, updated_at = :updated, version = version + 1
               WHERE id = :id AND tenant_id = :t AND version = :expected RETURNING *"""
        ).bind("id", employee.id).bind("t", employee.tenantId).bind("expected", expectedVersion).bindEmployee(employee)
            .map(::toEmployee).awaitOneOrNull()

    private fun DatabaseClient.GenericExecuteSpec.bindEmployee(e: EmployeeRecord) =
        bind("idType", e.idType.name).bind("idNumber", e.idNumber).bind("fn", e.firstName).bind("ln", e.lastName)
            .bindOrNull("email", e.email, String::class.java).bindOrNull("pemail", e.personalEmail, String::class.java)
            .bindOrNull("phone", e.phone, String::class.java).bindOrNull("addr", e.address, String::class.java)
            .bindOrNull("birth", e.birthDate, LocalDate::class.java).bindOrNull("nat", e.nationality, String::class.java)
            .bind("hired", e.hireDate).bind("status", e.status.name)
            .bindOrNull("pos", e.positionId, UUID::class.java).bindOrNull("unit", e.orgUnitId, UUID::class.java)
            .bindOrNull("mgr", e.managerId, UUID::class.java)
            .bind("salary", requireNotNull(e.baseSalary) { "baseSalary es obligatorio al persistir" })
            .bind("updated", e.updatedAt.toOffset())

    private fun toEmployee(r: Readable) = EmployeeRecord(
        r.uuid("id"), r.uuid("tenant_id"), IdType.valueOf(r.string("id_type")), r.stringOrNull("tax_id").orEmpty(),
        r.string("first_name"), r.string("last_name"), r.stringOrNull("email")?.ifEmpty { null }, r.stringOrNull("personal_email"),
        r.stringOrNull("phone"), r.stringOrNull("address"), r.get("birth_date", LocalDate::class.java), r.stringOrNull("nationality"),
        r.get("hired_at", LocalDate::class.java)!!, EmployeeStatus.valueOf(r.string("status")), r.uuidOrNull("position_id"),
        r.uuidOrNull("org_unit_id"), r.uuidOrNull("manager_id"), r.decimalOrNull("base_salary"), r.long("version"),
        r.get("created_at", LocalDateTime::class.java)!!.toInstant(ZoneOffset.UTC), r.instant("updated_at"),
    )

    // ---------------- Asignaciones ----------------

    override suspend fun currentAssignment(tenantId: UUID, employeeId: UUID): EmployeeAssignment? =
        db.sql("SELECT * FROM hr_employee_assignments WHERE tenant_id = :t AND employee_id = :e AND effective_to IS NULL")
            .bind("t", tenantId).bind("e", employeeId).map(::toAssignment).awaitOneOrNull()

    override suspend fun assignments(tenantId: UUID, employeeId: UUID): List<EmployeeAssignment> =
        db.sql("SELECT * FROM hr_employee_assignments WHERE tenant_id = :t AND employee_id = :e ORDER BY effective_from DESC, created_at DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toAssignment).flow().toList()

    override suspend fun insertAssignment(assignment: EmployeeAssignment) {
        val a = assignment
        db.sql(
            """INSERT INTO hr_employee_assignments (id, tenant_id, employee_id, position_id, org_unit_id, manager_id, base_salary,
                   effective_from, effective_to, reason, notes, created_by, created_at)
               VALUES (:id, :t, :e, :pos, :unit, :mgr, :salary, :from, :to, :reason, :notes, :by, :at)"""
        ).bind("id", a.id).bind("t", a.tenantId).bind("e", a.employeeId)
            .bindOrNull("pos", a.positionId, UUID::class.java).bindOrNull("unit", a.orgUnitId, UUID::class.java)
            .bindOrNull("mgr", a.managerId, UUID::class.java)
            .bind("salary", requireNotNull(a.baseSalary) { "baseSalary es obligatorio al persistir" })
            .bind("from", a.effectiveFrom).bindOrNull("to", a.effectiveTo, LocalDate::class.java).bind("reason", a.reason.name)
            .bindOrNull("notes", a.notes, String::class.java).bind("by", a.createdBy).bind("at", a.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun closeAssignment(tenantId: UUID, assignmentId: UUID, effectiveTo: LocalDate) {
        val n = db.sql("UPDATE hr_employee_assignments SET effective_to = :to WHERE tenant_id = :t AND id = :id AND effective_to IS NULL")
            .bind("to", effectiveTo).bind("t", tenantId).bind("id", assignmentId).fetch().awaitRowsUpdated()
        check(n == 1L) { "La asignación $assignmentId ya estaba cerrada" }
    }

    private fun toAssignment(r: Readable) = EmployeeAssignment(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuidOrNull("position_id"), r.uuidOrNull("org_unit_id"),
        r.uuidOrNull("manager_id"), r.decimalOrNull("base_salary"), r.get("effective_from", LocalDate::class.java)!!,
        r.get("effective_to", LocalDate::class.java), AssignmentReason.valueOf(r.string("reason")), r.stringOrNull("notes"),
        r.uuid("created_by"), r.instant("created_at"),
    )

    // ---------------- Contactos de emergencia ----------------

    override suspend fun contacts(tenantId: UUID, employeeId: UUID): List<EmergencyContact> =
        db.sql("SELECT * FROM hr_emergency_contacts WHERE tenant_id = :t AND employee_id = :e ORDER BY is_primary DESC, created_at")
            .bind("t", tenantId).bind("e", employeeId).map(::toContact).flow().toList()

    override suspend fun insertContact(contact: EmergencyContact) {
        val c = contact
        db.sql(
            """INSERT INTO hr_emergency_contacts (id, tenant_id, employee_id, full_name, relationship, phone, email, is_primary, created_at)
               VALUES (:id, :t, :e, :name, :rel, :phone, :email, :primary, :at)"""
        ).bind("id", c.id).bind("t", c.tenantId).bind("e", c.employeeId).bind("name", c.fullName).bind("rel", c.relationship)
            .bind("phone", c.phone).bindOrNull("email", c.email, String::class.java).bind("primary", c.primary)
            .bind("at", c.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun deleteContact(tenantId: UUID, employeeId: UUID, contactId: UUID): EmergencyContact? =
        db.sql("DELETE FROM hr_emergency_contacts WHERE tenant_id = :t AND employee_id = :e AND id = :id RETURNING *")
            .bind("t", tenantId).bind("e", employeeId).bind("id", contactId).map(::toContact).awaitOneOrNull()

    private fun toContact(r: Readable) = EmergencyContact(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("full_name"), r.string("relationship"),
        r.string("phone"), r.stringOrNull("email"), r.bool("is_primary"), r.instant("created_at"),
    )

    // ---------------- Vínculo con usuario ----------------

    override suspend fun findIdByUser(tenantId: UUID, userId: UUID): UUID? =
        db.sql("SELECT id FROM employees WHERE tenant_id = :t AND user_id = :u").bind("t", tenantId).bind("u", userId)
            .map { r -> r.uuid("id") }.awaitOneOrNull()

    override suspend fun userOf(tenantId: UUID, employeeId: UUID): UUID? =
        db.sql("SELECT user_id FROM employees WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", employeeId)
            .map { r -> java.util.Optional.ofNullable(r.uuidOrNull("user_id")) }.awaitOneOrNull()?.orElse(null)

    override suspend fun setUser(tenantId: UUID, employeeId: UUID, userId: UUID?) {
        db.sql("UPDATE employees SET user_id = :u, updated_at = NOW() WHERE tenant_id = :t AND id = :id")
            .bindOrNull("u", userId, UUID::class.java).bind("t", tenantId).bind("id", employeeId).fetch().awaitRowsUpdated()
    }
}
