package org.stuvvion.stuverp.core.model.hr.employee

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class EducationLevel { PRIMARY, SECONDARY, TECHNICAL, TECHNOLOGICAL, BACHELOR, POSTGRADUATE, OTHER }

data class Education(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val level: EducationLevel,
    val institution: String,
    val title: String,
    val field: String?,
    val startDate: LocalDate?,
    val endDate: LocalDate?,
    val completed: Boolean,
    /** Registro del título (p. ej. SENESCYT), si aplica. */
    val registrationNumber: String?,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "level" to level.name, "institution" to institution, "title" to title, "field" to field,
        "startDate" to startDate?.toString(), "endDate" to endDate?.toString(), "completed" to completed,
        "registrationNumber" to registrationNumber,
    )
}

data class Certification(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val name: String,
    val issuer: String,
    val credentialId: String?,
    val issuedOn: LocalDate,
    val expiresOn: LocalDate?,
    val createdAt: Instant,
) {
    fun expired(today: LocalDate) = expiresOn != null && expiresOn.isBefore(today)

    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "name" to name, "issuer" to issuer, "credentialId" to credentialId,
        "issuedOn" to issuedOn.toString(), "expiresOn" to expiresOn?.toString(),
    )
}

enum class BankAccountType { SAVINGS, CHECKING }

/** Cuenta para pago de nómina. [accountNumberEncrypted] nunca sale del servicio; las vistas usan [BankAccountView]. */
data class BankAccount(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val bankName: String,
    val accountType: BankAccountType,
    val accountNumberEncrypted: String,
    val last4: String,
    val holderName: String,
    val active: Boolean,
    val createdBy: UUID,
    val createdAt: Instant,
    val deactivatedAt: Instant?,
) {
    /** Sin el número: la auditoría solo guarda los 4 últimos dígitos. */
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "bankName" to bankName, "accountType" to accountType.name, "last4" to last4, "holderName" to holderName, "active" to active,
    )

    fun view(fullNumber: String? = null) =
        BankAccountView(id, employeeId, bankName, accountType, "****$last4", fullNumber, holderName, active, createdAt, deactivatedAt)
}

data class BankAccountView(
    val id: UUID,
    val employeeId: UUID,
    val bankName: String,
    val accountType: BankAccountType,
    val maskedNumber: String,
    /** Solo en la operación explícita de revelado (auditada). */
    val accountNumber: String?,
    val holderName: String,
    val active: Boolean,
    val createdAt: Instant,
    val deactivatedAt: Instant?,
)

enum class CompetencyCategory { TECHNICAL, BEHAVIORAL, LEADERSHIP, LANGUAGE, OTHER }

/** Origen de la valoración: autoevaluación, RR. HH., evaluación de desempeño (sección 4.7) o certificación. */
enum class CompetencySource { SELF, HR, EVALUATION, CERTIFICATION, TRAINING }

/** Valoración de una competencia (nivel 1–5). Se conserva el histórico: una nueva valoración no borra las anteriores. */
data class Competency(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val name: String,
    val category: CompetencyCategory,
    val level: Int,
    val source: CompetencySource,
    val assessedOn: LocalDate,
    val notes: String?,
    val createdBy: UUID,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "name" to name, "category" to category.name, "level" to level, "source" to source.name,
        "assessedOn" to assessedOn.toString(), "notes" to notes,
    )
}

data class WorkExperience(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val company: String,
    val jobTitle: String,
    val startDate: LocalDate,
    val endDate: LocalDate?,
    val description: String?,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "company" to company, "jobTitle" to jobTitle, "startDate" to startDate.toString(),
        "endDate" to endDate?.toString(), "description" to description,
    )
}

/** Colaborador que cumple una competencia con nivel mínimo (búsqueda de talento / brechas). */
data class CompetencyMatch(val employeeId: UUID, val firstName: String, val lastName: String, val name: String, val level: Int, val assessedOn: LocalDate)
