package org.stuvvion.stuverp.core.service.hr.employee

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.EmployeeProfileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.FieldCipherPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.time.LocalDate
import java.util.UUID

data class EducationCommand(
    val level: EducationLevel,
    val institution: String,
    val title: String,
    val field: String?,
    val startDate: LocalDate?,
    val endDate: LocalDate?,
    val completed: Boolean,
    val registrationNumber: String?,
)

data class CertificationCommand(val name: String, val issuer: String, val credentialId: String?, val issuedOn: LocalDate, val expiresOn: LocalDate?)

data class CompetencyCommand(
    val name: String,
    val category: CompetencyCategory,
    val level: Int,
    val source: CompetencySource,
    val assessedOn: LocalDate,
    val notes: String?,
)

data class ExperienceCommand(val company: String, val jobTitle: String, val startDate: LocalDate, val endDate: LocalDate?, val description: String?)

data class BankAccountCommand(val bankName: String, val accountType: BankAccountType, val accountNumber: String, val holderName: String)

/** Formación, certificaciones y datos bancarios del expediente (sección 4.3). */
@Service
class EmployeeProfileService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: EmployeeProfileRepositoryPort,
    private val cipher: FieldCipherPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Formación ----------------

    suspend fun education(employeeId: UUID): List<Education> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, employeeId)
        return repo.education(actor.tenantId, employeeId)
    }

    suspend fun addEducation(employeeId: UUID, cmd: EducationCommand): Education {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val today = LocalDate.now()
        if (cmd.startDate != null && cmd.startDate.isAfter(today)) throw HrValidationException("startDate no puede ser futura")
        if (cmd.startDate != null && cmd.endDate != null && cmd.endDate.isBefore(cmd.startDate)) throw HrValidationException("endDate debe ser posterior a startDate")
        if (cmd.completed && cmd.endDate != null && cmd.endDate.isAfter(today)) throw HrValidationException("Una formación completada no puede terminar en el futuro")
        val e = Education(UUID.randomUUID(), actor.tenantId, employeeId, cmd.level, text(cmd.institution, "institution", 200),
            text(cmd.title, "title", 200), optionalText(cmd.field, "field", 150), cmd.startDate, cmd.endDate, cmd.completed,
            optionalText(cmd.registrationNumber, "registrationNumber", 60), now())
        return uow.inTransaction {
            load(actor, employeeId)
            repo.insertEducation(e)
            audit.record(event(actor, "EDUCATION_ADDED", employeeId, null, e.auditSnapshot(), EmployeeFileService.ENTITY))
            e
        }
    }

    suspend fun removeEducation(employeeId: UUID, id: UUID) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            load(actor, employeeId)
            val removed = repo.deleteEducation(actor.tenantId, employeeId, id) ?: throw HrNotFoundException("Formación $id no existe")
            audit.record(event(actor, "EDUCATION_REMOVED", employeeId, removed.auditSnapshot(), null, EmployeeFileService.ENTITY))
        }
    }

    // ---------------- Certificaciones ----------------

    suspend fun certifications(employeeId: UUID): List<Certification> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, employeeId)
        return repo.certifications(actor.tenantId, employeeId)
    }

    suspend fun addCertification(employeeId: UUID, cmd: CertificationCommand): Certification {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        if (cmd.issuedOn.isAfter(LocalDate.now())) throw HrValidationException("issuedOn no puede ser futura")
        if (cmd.expiresOn != null && cmd.expiresOn.isBefore(cmd.issuedOn)) throw HrValidationException("expiresOn debe ser posterior a issuedOn")
        val c = Certification(UUID.randomUUID(), actor.tenantId, employeeId, text(cmd.name, "name", 200), text(cmd.issuer, "issuer", 200),
            optionalText(cmd.credentialId, "credentialId", 100), cmd.issuedOn, cmd.expiresOn, now())
        return uow.inTransaction {
            load(actor, employeeId)
            repo.insertCertification(c)
            audit.record(event(actor, "CERTIFICATION_ADDED", employeeId, null, c.auditSnapshot(), EmployeeFileService.ENTITY))
            c
        }
    }

    suspend fun removeCertification(employeeId: UUID, id: UUID) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            load(actor, employeeId)
            val removed = repo.deleteCertification(actor.tenantId, employeeId, id) ?: throw HrNotFoundException("Certificación $id no existe")
            audit.record(event(actor, "CERTIFICATION_REMOVED", employeeId, removed.auditSnapshot(), null, EmployeeFileService.ENTITY))
        }
    }

    /** Certificaciones vencidas o que vencen en los próximos [days] días. */
    suspend fun expiringCertifications(days: Int): List<Certification> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        if (days !in 0..MAX_EXPIRY_DAYS) throw HrValidationException("days debe estar entre 0 y $MAX_EXPIRY_DAYS")
        return repo.certificationsExpiringBy(actor.tenantId, LocalDate.now().plusDays(days.toLong()))
    }

    // ---------------- Competencias ----------------

    suspend fun competencies(employeeId: UUID): List<Competency> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, employeeId)
        return repo.competencies(actor.tenantId, employeeId)
    }

    suspend fun addCompetency(employeeId: UUID, cmd: CompetencyCommand): Competency {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        if (cmd.level !in 1..5) throw HrValidationException("level debe estar entre 1 y 5")
        if (cmd.assessedOn.isAfter(LocalDate.now())) throw HrValidationException("assessedOn no puede ser futura")
        val c = Competency(UUID.randomUUID(), actor.tenantId, employeeId, normalizeCompetency(cmd.name), cmd.category, cmd.level,
            cmd.source, cmd.assessedOn, optionalText(cmd.notes, "notes", 1000), actor.userId, now())
        return uow.inTransaction {
            load(actor, employeeId)
            repo.insertCompetency(c)
            audit.record(event(actor, "COMPETENCY_ASSESSED", employeeId, null, c.auditSnapshot(), EmployeeFileService.ENTITY))
            c
        }
    }

    suspend fun removeCompetency(employeeId: UUID, id: UUID) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            load(actor, employeeId)
            val removed = repo.deleteCompetency(actor.tenantId, employeeId, id) ?: throw HrNotFoundException("Competencia $id no existe")
            audit.record(event(actor, "COMPETENCY_REMOVED", employeeId, removed.auditSnapshot(), null, EmployeeFileService.ENTITY))
        }
    }

    /** Búsqueda de talento interno: quién tiene la competencia con nivel mínimo (última valoración). */
    suspend fun findByCompetency(name: String, minLevel: Int): List<CompetencyMatch> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        if (minLevel !in 1..5) throw HrValidationException("minLevel debe estar entre 1 y 5")
        return repo.findByCompetency(actor.tenantId, normalizeCompetency(name), minLevel)
    }

    // ---------------- Experiencia previa ----------------

    suspend fun experience(employeeId: UUID): List<WorkExperience> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, employeeId)
        return repo.experience(actor.tenantId, employeeId)
    }

    suspend fun addExperience(employeeId: UUID, cmd: ExperienceCommand): WorkExperience {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val today = LocalDate.now()
        if (cmd.startDate.isAfter(today)) throw HrValidationException("startDate no puede ser futura")
        if (cmd.endDate != null && cmd.endDate.isBefore(cmd.startDate)) throw HrValidationException("endDate debe ser posterior a startDate")
        if (cmd.endDate != null && cmd.endDate.isAfter(today)) throw HrValidationException("endDate no puede ser futura")
        val e = WorkExperience(UUID.randomUUID(), actor.tenantId, employeeId, text(cmd.company, "company", 200), text(cmd.jobTitle, "jobTitle", 150),
            cmd.startDate, cmd.endDate, optionalText(cmd.description, "description", 2000), now())
        return uow.inTransaction {
            load(actor, employeeId)
            repo.insertExperience(e)
            audit.record(event(actor, "EXPERIENCE_ADDED", employeeId, null, e.auditSnapshot(), EmployeeFileService.ENTITY))
            e
        }
    }

    suspend fun removeExperience(employeeId: UUID, id: UUID) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            load(actor, employeeId)
            val removed = repo.deleteExperience(actor.tenantId, employeeId, id) ?: throw HrNotFoundException("Experiencia $id no existe")
            audit.record(event(actor, "EXPERIENCE_REMOVED", employeeId, removed.auditSnapshot(), null, EmployeeFileService.ENTITY))
        }
    }

    // ---------------- Datos bancarios ----------------

    /** Vista enmascarada (****1234): con permiso de remuneración o bancario. */
    suspend fun bankAccounts(employeeId: UUID): List<BankAccountView> {
        val actor = access.currentActor()
        if (!actor.can(HrPermission.BANKING_READ) && !actor.can(HrPermission.COMPENSATION_READ)) {
            throw HrForbiddenException("Permiso requerido: ${HrPermission.BANKING_READ}")
        }
        load(actor, employeeId)
        return repo.bankAccounts(actor.tenantId, employeeId).map { it.view() }
    }

    /** Número completo de la cuenta activa. Cada revelado queda auditado. */
    suspend fun revealBankAccount(employeeId: UUID): BankAccountView {
        val actor = access.require(HrPermission.BANKING_READ)
        return uow.inTransaction {
            load(actor, employeeId)
            val a = repo.activeBankAccount(actor.tenantId, employeeId) ?: throw HrNotFoundException("El colaborador no tiene cuenta activa")
            val number = cipher.decrypt(a.accountNumberEncrypted, context(a))
            audit.record(event(actor, "BANK_ACCOUNT_REVEALED", employeeId, null, mapOf("accountId" to a.id.toString(), "last4" to a.last4), EmployeeFileService.ENTITY))
            a.view(number)
        }
    }

    /** Registra la cuenta de pago; la anterior queda inactiva (historial). */
    suspend fun setBankAccount(employeeId: UUID, cmd: BankAccountCommand): BankAccountView {
        val actor = access.require(HrPermission.BANKING_WRITE)
        val number = cmd.accountNumber.filterNot { it == ' ' || it == '-' }
        if (!ACCOUNT.matches(number)) throw HrValidationException("accountNumber debe tener entre 5 y 20 dígitos")
        val bank = text(cmd.bankName, "bankName", 150)
        val holder = text(cmd.holderName, "holderName", 150)
        return uow.inTransaction {
            val employee = load(actor, employeeId)
            if (employee.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
            val previous = repo.activeBankAccount(actor.tenantId, employeeId)
            val ts = now()
            previous?.let { repo.deactivateBankAccount(actor.tenantId, it.id, ts) }
            val id = UUID.randomUUID()
            val draft = BankAccount(id, actor.tenantId, employeeId, bank, cmd.accountType, "", number.takeLast(4), holder, true, actor.userId, ts, null)
            val account = draft.copy(accountNumberEncrypted = cipher.encrypt(number, context(draft)))
            repo.insertBankAccount(account)
            audit.record(event(actor, "BANK_ACCOUNT_CHANGED", employeeId, previous?.auditSnapshot(), account.auditSnapshot(), EmployeeFileService.ENTITY))
            account.view()
        }
    }

    private suspend fun load(actor: HrActor, employeeId: UUID) =
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")

    companion object {
        const val MAX_EXPIRY_DAYS = 365
        private val ACCOUNT = Regex("^[0-9]{5,20}$")

        /** AAD: el texto cifrado queda ligado a su tenant, colaborador y registro. */
        fun context(a: BankAccount) = "${a.tenantId}|${a.employeeId}|${a.id}"

        /** Nombre canónico (espacios colapsados) para que "Kotlin" y " kotlin " sean la misma competencia en búsquedas. */
        fun normalizeCompetency(raw: String): String {
            val v = raw.trim().replace(Regex("\\s+"), " ")
            if (v.isEmpty() || v.length > 120) throw HrValidationException("name es obligatorio (máx. 120 caracteres)")
            return v
        }

        private fun text(raw: String, field: String, max: Int): String {
            val v = raw.trim()
            if (v.isEmpty() || v.length > max) throw HrValidationException("$field es obligatorio (máx. $max caracteres)")
            return v
        }
    }
}
