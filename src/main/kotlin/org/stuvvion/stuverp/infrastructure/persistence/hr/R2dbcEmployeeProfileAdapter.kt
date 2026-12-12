package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.EmployeeProfileRepositoryPort
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcEmployeeProfileAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : EmployeeProfileRepositoryPort {

    override suspend fun education(tenantId: UUID, employeeId: UUID): List<Education> =
        db.sql("SELECT * FROM hr_employee_education WHERE tenant_id = :t AND employee_id = :e ORDER BY end_date DESC NULLS FIRST, created_at")
            .bind("t", tenantId).bind("e", employeeId).map(::toEducation).flow().toList()

    override suspend fun insertEducation(e: Education) {
        db.sql(
            """INSERT INTO hr_employee_education (id, tenant_id, employee_id, level, institution, title, field, start_date, end_date,
                   completed, registration_number, created_at)
               VALUES (:id, :t, :e, :level, :inst, :title, :field, :start, :end, :done, :reg, :at)"""
        ).bind("id", e.id).bind("t", e.tenantId).bind("e", e.employeeId).bind("level", e.level.name).bind("inst", e.institution)
            .bind("title", e.title).bindOrNull("field", e.field, String::class.java).bindOrNull("start", e.startDate, LocalDate::class.java)
            .bindOrNull("end", e.endDate, LocalDate::class.java).bind("done", e.completed)
            .bindOrNull("reg", e.registrationNumber, String::class.java).bind("at", e.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteEducation(tenantId: UUID, employeeId: UUID, id: UUID): Education? =
        db.sql("DELETE FROM hr_employee_education WHERE tenant_id = :t AND employee_id = :e AND id = :id RETURNING *")
            .bind("t", tenantId).bind("e", employeeId).bind("id", id).map(::toEducation).awaitOneOrNull()

    private fun toEducation(r: Readable) = Education(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), EducationLevel.valueOf(r.string("level")), r.string("institution"),
        r.string("title"), r.stringOrNull("field"), r.get("start_date", LocalDate::class.java), r.get("end_date", LocalDate::class.java),
        r.bool("completed"), r.stringOrNull("registration_number"), r.instant("created_at"),
    )

    override suspend fun certifications(tenantId: UUID, employeeId: UUID): List<Certification> =
        db.sql("SELECT * FROM hr_employee_certifications WHERE tenant_id = :t AND employee_id = :e ORDER BY issued_on DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toCertification).flow().toList()

    override suspend fun certificationsExpiringBy(tenantId: UUID, until: LocalDate): List<Certification> =
        db.sql(
            """SELECT c.* FROM hr_employee_certifications c JOIN employees e ON e.id = c.employee_id AND e.tenant_id = c.tenant_id
               WHERE c.tenant_id = :t AND c.expires_on IS NOT NULL AND c.expires_on <= :until AND e.status <> 'TERMINATED'
               ORDER BY c.expires_on"""
        ).bind("t", tenantId).bind("until", until).map(::toCertification).flow().toList()

    override suspend fun insertCertification(c: Certification) {
        db.sql(
            """INSERT INTO hr_employee_certifications (id, tenant_id, employee_id, name, issuer, credential_id, issued_on, expires_on, created_at)
               VALUES (:id, :t, :e, :name, :issuer, :cred, :issued, :expires, :at)"""
        ).bind("id", c.id).bind("t", c.tenantId).bind("e", c.employeeId).bind("name", c.name).bind("issuer", c.issuer)
            .bindOrNull("cred", c.credentialId, String::class.java).bind("issued", c.issuedOn)
            .bindOrNull("expires", c.expiresOn, LocalDate::class.java).bind("at", c.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteCertification(tenantId: UUID, employeeId: UUID, id: UUID): Certification? =
        db.sql("DELETE FROM hr_employee_certifications WHERE tenant_id = :t AND employee_id = :e AND id = :id RETURNING *")
            .bind("t", tenantId).bind("e", employeeId).bind("id", id).map(::toCertification).awaitOneOrNull()

    private fun toCertification(r: Readable) = Certification(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("name"), r.string("issuer"), r.stringOrNull("credential_id"),
        r.get("issued_on", LocalDate::class.java)!!, r.get("expires_on", LocalDate::class.java), r.instant("created_at"),
    )

    override suspend fun bankAccounts(tenantId: UUID, employeeId: UUID): List<BankAccount> =
        db.sql("SELECT * FROM hr_employee_bank_accounts WHERE tenant_id = :t AND employee_id = :e ORDER BY active DESC, created_at DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toBank).flow().toList()

    override suspend fun activeBankAccount(tenantId: UUID, employeeId: UUID): BankAccount? =
        db.sql("SELECT * FROM hr_employee_bank_accounts WHERE tenant_id = :t AND employee_id = :e AND active")
            .bind("t", tenantId).bind("e", employeeId).map(::toBank).awaitOneOrNull()

    override suspend fun insertBankAccount(a: BankAccount) {
        db.sql(
            """INSERT INTO hr_employee_bank_accounts (id, tenant_id, employee_id, bank_name, account_type, account_number_enc,
                   account_last4, holder_name, active, created_by, created_at)
               VALUES (:id, :t, :e, :bank, :type, :enc, :last4, :holder, :active, :by, :at)"""
        ).bind("id", a.id).bind("t", a.tenantId).bind("e", a.employeeId).bind("bank", a.bankName).bind("type", a.accountType.name)
            .bind("enc", a.accountNumberEncrypted).bind("last4", a.last4).bind("holder", a.holderName).bind("active", a.active)
            .bind("by", a.createdBy).bind("at", a.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun deactivateBankAccount(tenantId: UUID, id: UUID, at: Instant) {
        val n = db.sql("UPDATE hr_employee_bank_accounts SET active = FALSE, deactivated_at = :at WHERE tenant_id = :t AND id = :id AND active")
            .bind("at", at.toOffset()).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
        check(n == 1L) { "La cuenta $id ya estaba inactiva" }
    }

    private fun toBank(r: Readable) = BankAccount(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("bank_name"), BankAccountType.valueOf(r.string("account_type")),
        r.string("account_number_enc"), r.string("account_last4"), r.string("holder_name"), r.bool("active"), r.uuid("created_by"),
        r.instant("created_at"), r.get("deactivated_at", OffsetDateTime::class.java)?.toInstant(),
    )

    // ---------------- Competencias ----------------

    override suspend fun competencies(tenantId: UUID, employeeId: UUID): List<Competency> =
        db.sql("SELECT * FROM hr_employee_competencies WHERE tenant_id = :t AND employee_id = :e ORDER BY name, assessed_on DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toCompetency).flow().toList()

    override suspend fun insertCompetency(c: Competency) {
        db.sql(
            """INSERT INTO hr_employee_competencies (id, tenant_id, employee_id, name, category, level, source, assessed_on, notes, created_by, created_at)
               VALUES (:id, :t, :e, :name, :cat, :level, :src, :on, :notes, :by, :at)"""
        ).bind("id", c.id).bind("t", c.tenantId).bind("e", c.employeeId).bind("name", c.name).bind("cat", c.category.name)
            .bind("level", c.level.toShort()).bind("src", c.source.name).bind("on", c.assessedOn)
            .bindOrNull("notes", c.notes, String::class.java).bind("by", c.createdBy).bind("at", c.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteCompetency(tenantId: UUID, employeeId: UUID, id: UUID): Competency? =
        db.sql("DELETE FROM hr_employee_competencies WHERE tenant_id = :t AND employee_id = :e AND id = :id RETURNING *")
            .bind("t", tenantId).bind("e", employeeId).bind("id", id).map(::toCompetency).awaitOneOrNull()

    override suspend fun findByCompetency(tenantId: UUID, name: String, minLevel: Int): List<CompetencyMatch> =
        db.sql(
            """SELECT * FROM (
                   SELECT DISTINCT ON (c.employee_id) c.employee_id, e.first_name, e.last_name, c.name, c.level, c.assessed_on
                   FROM hr_employee_competencies c JOIN employees e ON e.id = c.employee_id AND e.tenant_id = c.tenant_id
                   WHERE c.tenant_id = :t AND lower(c.name) = lower(:name) AND e.status <> 'TERMINATED'
                   ORDER BY c.employee_id, c.assessed_on DESC, c.created_at DESC
               ) latest WHERE level >= :min ORDER BY level DESC, last_name, first_name"""
        ).bind("t", tenantId).bind("name", name).bind("min", minLevel)
            .map { r -> CompetencyMatch(r.uuid("employee_id"), r.string("first_name"), r.string("last_name"), r.string("name"),
                r.get("level", java.lang.Short::class.java)!!.toInt(), r.get("assessed_on", LocalDate::class.java)!!) }
            .flow().toList()

    private fun toCompetency(r: Readable) = Competency(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("name"), CompetencyCategory.valueOf(r.string("category")),
        r.get("level", java.lang.Short::class.java)!!.toInt(), CompetencySource.valueOf(r.string("source")),
        r.get("assessed_on", LocalDate::class.java)!!, r.stringOrNull("notes"), r.uuid("created_by"), r.instant("created_at"),
    )

    // ---------------- Experiencia previa ----------------

    override suspend fun experience(tenantId: UUID, employeeId: UUID): List<WorkExperience> =
        db.sql("SELECT * FROM hr_employee_experience WHERE tenant_id = :t AND employee_id = :e ORDER BY start_date DESC")
            .bind("t", tenantId).bind("e", employeeId).map(::toExperience).flow().toList()

    override suspend fun insertExperience(e: WorkExperience) {
        db.sql(
            """INSERT INTO hr_employee_experience (id, tenant_id, employee_id, company, job_title, start_date, end_date, description, created_at)
               VALUES (:id, :t, :e, :company, :title, :start, :end, :descr, :at)"""
        ).bind("id", e.id).bind("t", e.tenantId).bind("e", e.employeeId).bind("company", e.company).bind("title", e.jobTitle)
            .bind("start", e.startDate).bindOrNull("end", e.endDate, LocalDate::class.java)
            .bindOrNull("descr", e.description, String::class.java).bind("at", e.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteExperience(tenantId: UUID, employeeId: UUID, id: UUID): WorkExperience? =
        db.sql("DELETE FROM hr_employee_experience WHERE tenant_id = :t AND employee_id = :e AND id = :id RETURNING *")
            .bind("t", tenantId).bind("e", employeeId).bind("id", id).map(::toExperience).awaitOneOrNull()

    private fun toExperience(r: Readable) = WorkExperience(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("company"), r.string("job_title"),
        r.get("start_date", LocalDate::class.java)!!, r.get("end_date", LocalDate::class.java), r.stringOrNull("description"), r.instant("created_at"),
    )
}
