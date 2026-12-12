package org.stuvvion.stuverp.core.model.hr.employee

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class IdType { CEDULA, PASSPORT }

/** TERMINATED lo asigna el proceso de desvinculación (sección 4.9), no la edición del expediente. */
enum class EmployeeStatus { ACTIVE, SUSPENDED, TERMINATED }

enum class AssignmentReason { HIRE, PROMOTION, TRANSFER, SALARY_ADJUSTMENT, REORGANIZATION, CORRECTION, OTHER }

/** Expediente del colaborador. [baseSalary] es null en las vistas de quien no tiene permiso de remuneración. */
data class EmployeeRecord(
    val id: UUID,
    val tenantId: UUID,
    val idType: IdType,
    val idNumber: String,
    val firstName: String,
    val lastName: String,
    val email: String?,
    val personalEmail: String?,
    val phone: String?,
    val address: String?,
    val birthDate: LocalDate?,
    val nationality: String?,
    val hireDate: LocalDate,
    val status: EmployeeStatus,
    val positionId: UUID?,
    val orgUnitId: UUID?,
    val managerId: UUID?,
    val baseSalary: BigDecimal?,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    /** La remuneración se audita aparte (solo visible con AUDIT_READ, que ya es restringido). */
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "idType" to idType.name, "idNumber" to idNumber, "firstName" to firstName, "lastName" to lastName,
        "email" to email, "personalEmail" to personalEmail, "phone" to phone, "address" to address,
        "birthDate" to birthDate?.toString(), "nationality" to nationality, "hireDate" to hireDate.toString(),
        "status" to status.name, "positionId" to positionId?.toString(), "orgUnitId" to orgUnitId?.toString(),
        "managerId" to managerId?.toString(), "baseSalary" to baseSalary?.toPlainString(), "version" to version,
    )
}

data class EmployeeAssignment(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val positionId: UUID?,
    val orgUnitId: UUID?,
    val managerId: UUID?,
    val baseSalary: BigDecimal?,
    val effectiveFrom: LocalDate,
    val effectiveTo: LocalDate?,
    val reason: AssignmentReason,
    val notes: String?,
    val createdBy: UUID,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "positionId" to positionId?.toString(), "orgUnitId" to orgUnitId?.toString(), "managerId" to managerId?.toString(),
        "baseSalary" to baseSalary?.toPlainString(), "effectiveFrom" to effectiveFrom.toString(),
        "effectiveTo" to effectiveTo?.toString(), "reason" to reason.name, "notes" to notes,
    )
}

data class EmergencyContact(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val fullName: String,
    val relationship: String,
    val phone: String,
    val email: String?,
    val primary: Boolean,
    val createdAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "fullName" to fullName, "relationship" to relationship, "phone" to phone, "email" to email, "primary" to primary,
    )
}

data class EmployeeFilter(
    val status: EmployeeStatus? = null,
    val orgUnitId: UUID? = null,
    val positionId: UUID? = null,
    /** Coincidencia parcial en nombres, apellidos o identificación. */
    val search: String? = null,
    val limit: Int = 50,
    val offset: Int = 0,
)

/** Validación de identificación ecuatoriana (cédula, módulo 10) y formato de pasaporte. */
object EcuadorIdValidator {
    private val PASSPORT = Regex("^[A-Z0-9]{3,20}$")

    fun normalize(type: IdType, raw: String): String? {
        val v = raw.trim().uppercase()
        return when (type) {
            IdType.CEDULA -> v.takeIf { isValidCedula(it) }
            IdType.PASSPORT -> v.takeIf { PASSPORT.matches(it) }
        }
    }

    /** 10 dígitos; provincia 01–24 o 30 (exterior); tercer dígito < 6; dígito verificador módulo 10 (coeficientes 2,1,2,…). */
    fun isValidCedula(v: String): Boolean {
        if (v.length != 10 || !v.all(Char::isDigit)) return false
        val d = v.map { it - '0' }
        val province = d[0] * 10 + d[1]
        if (province !in 1..24 && province != 30) return false
        if (d[2] >= 6) return false
        val sum = (0..8).sumOf { i -> (d[i] * if (i % 2 == 0) 2 else 1).let { if (it > 9) it - 9 else it } }
        return (10 - sum % 10) % 10 == d[9]
    }
}
