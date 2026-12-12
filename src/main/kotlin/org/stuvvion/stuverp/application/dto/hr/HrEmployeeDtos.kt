package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.employee.AssignmentReason
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.service.hr.employee.EmergencyContactCommand
import org.stuvvion.stuverp.core.service.hr.employee.EmployeePersonalData
import org.stuvvion.stuverp.core.service.hr.employee.HireCommand
import org.stuvvion.stuverp.core.service.hr.employee.ReassignCommand
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class PersonalDataRequest(
    val idType: IdType,
    val idNumber: String,
    val firstName: String,
    val lastName: String,
    val email: String? = null,
    val personalEmail: String? = null,
    val phone: String? = null,
    val address: String? = null,
    val birthDate: LocalDate? = null,
    val nationality: String? = null,
    /** Obligatorio al actualizar. */
    val version: Long? = null,
) {
    fun toData() = EmployeePersonalData(idType, idNumber, firstName, lastName, email, personalEmail, phone, address, birthDate, nationality)
}

data class HireRequest(
    val personal: PersonalDataRequest,
    val hireDate: LocalDate,
    val positionId: UUID,
    val managerId: UUID? = null,
    val baseSalary: BigDecimal,
    val notes: String? = null,
) {
    fun toCommand() = HireCommand(personal.toData(), hireDate, positionId, managerId, baseSalary, notes)
}

data class ReassignRequest(
    val version: Long,
    val positionId: UUID,
    val managerId: UUID? = null,
    val baseSalary: BigDecimal? = null,
    val effectiveFrom: LocalDate,
    val reason: AssignmentReason,
    val notes: String? = null,
) {
    fun toCommand() = ReassignCommand(positionId, managerId, baseSalary, effectiveFrom, reason, notes)
}

data class StatusRequest(val version: Long, val status: EmployeeStatus)

data class EmergencyContactRequest(val fullName: String, val relationship: String, val phone: String, val email: String? = null, val primary: Boolean = false) {
    fun toCommand() = EmergencyContactCommand(fullName, relationship, phone, email, primary)
}

data class EducationRequest(
    val level: org.stuvvion.stuverp.core.model.hr.employee.EducationLevel,
    val institution: String,
    val title: String,
    val field: String? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val completed: Boolean = false,
    val registrationNumber: String? = null,
) {
    fun toCommand() = org.stuvvion.stuverp.core.service.hr.employee.EducationCommand(level, institution, title, field, startDate, endDate, completed, registrationNumber)
}

data class CertificationRequest(val name: String, val issuer: String, val credentialId: String? = null, val issuedOn: LocalDate, val expiresOn: LocalDate? = null) {
    fun toCommand() = org.stuvvion.stuverp.core.service.hr.employee.CertificationCommand(name, issuer, credentialId, issuedOn, expiresOn)
}

data class BankAccountRequest(
    val bankName: String,
    val accountType: org.stuvvion.stuverp.core.model.hr.employee.BankAccountType,
    val accountNumber: String,
    val holderName: String,
) {
    fun toCommand() = org.stuvvion.stuverp.core.service.hr.employee.BankAccountCommand(bankName, accountType, accountNumber, holderName)

    /** Nunca imprimir el número en logs. */
    override fun toString() = "BankAccountRequest(bankName=$bankName, accountType=$accountType, accountNumber=****, holderName=$holderName)"
}

data class CompetencyRequest(
    val name: String,
    val category: org.stuvvion.stuverp.core.model.hr.employee.CompetencyCategory,
    val level: Int,
    val source: org.stuvvion.stuverp.core.model.hr.employee.CompetencySource,
    val assessedOn: LocalDate,
    val notes: String? = null,
) {
    fun toCommand() = org.stuvvion.stuverp.core.service.hr.employee.CompetencyCommand(name, category, level, source, assessedOn, notes)
}

data class ExperienceRequest(val company: String, val jobTitle: String, val startDate: LocalDate, val endDate: LocalDate? = null, val description: String? = null) {
    fun toCommand() = org.stuvvion.stuverp.core.service.hr.employee.ExperienceCommand(company, jobTitle, startDate, endDate, description)
}
