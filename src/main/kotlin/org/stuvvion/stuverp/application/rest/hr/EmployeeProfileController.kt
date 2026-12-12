package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.BankAccountRequest
import org.stuvvion.stuverp.application.dto.hr.CertificationRequest
import org.stuvvion.stuverp.application.dto.hr.EducationRequest
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeProfileService
import java.util.UUID

/** Formación, certificaciones y datos bancarios del colaborador. */
@RestController
@RequestMapping("/api/v1/hr")
class EmployeeProfileController(private val service: EmployeeProfileService) {

    @GetMapping("/employees/{id}/education")
    suspend fun education(@PathVariable id: UUID) = service.education(id)

    @PostMapping("/employees/{id}/education") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addEducation(@PathVariable id: UUID, @RequestBody req: EducationRequest) = service.addEducation(id, req.toCommand())

    @DeleteMapping("/employees/{id}/education/{itemId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeEducation(@PathVariable id: UUID, @PathVariable itemId: UUID) = service.removeEducation(id, itemId)

    @GetMapping("/employees/{id}/certifications")
    suspend fun certifications(@PathVariable id: UUID) = service.certifications(id)

    @PostMapping("/employees/{id}/certifications") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addCertification(@PathVariable id: UUID, @RequestBody req: CertificationRequest) = service.addCertification(id, req.toCommand())

    @DeleteMapping("/employees/{id}/certifications/{itemId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeCertification(@PathVariable id: UUID, @PathVariable itemId: UUID) = service.removeCertification(id, itemId)

    @GetMapping("/certifications/expiring")
    suspend fun expiring(@RequestParam(defaultValue = "30") days: Int) = service.expiringCertifications(days)

    @GetMapping("/employees/{id}/bank-accounts")
    suspend fun bankAccounts(@PathVariable id: UUID) = service.bankAccounts(id)

    @PutMapping("/employees/{id}/bank-account")
    suspend fun setBankAccount(@PathVariable id: UUID, @RequestBody req: BankAccountRequest) = service.setBankAccount(id, req.toCommand())

    @PostMapping("/employees/{id}/bank-account/reveal")
    suspend fun reveal(@PathVariable id: UUID) = service.revealBankAccount(id)
}
