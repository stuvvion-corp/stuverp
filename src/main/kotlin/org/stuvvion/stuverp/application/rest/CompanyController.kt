package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.company.CompanyCreateRequest
import org.stuvvion.stuverp.core.model.company.Company
import org.stuvvion.stuverp.core.port.input.company.ManageCompanyUseCase
import jakarta.validation.Valid
import java.util.UUID

@RestController
@RequestMapping("/api/v1/companies")
@Validated
class CompanyController(
    private val manageCompanyUseCase: ManageCompanyUseCase
) {

    @PostMapping
    suspend fun createCompany(@Valid @RequestBody request: CompanyCreateRequest): ResponseEntity<Company> {
        val company = Company(
            legalName = request.legalName,
            taxId = request.taxId,
            address = request.address
        )
        val created = manageCompanyUseCase.createCompany(company)
        return ResponseEntity.status(HttpStatus.CREATED).body(created)
    }

    @GetMapping
    suspend fun listCompanies(): ResponseEntity<List<Company>> {
        return ResponseEntity.ok(manageCompanyUseCase.listCompanies())
    }

    @GetMapping("/{id}")
    suspend fun getCompany(@PathVariable id: UUID): ResponseEntity<Company> {
        val company = manageCompanyUseCase.getCompany(id)
        return if (company != null) ResponseEntity.ok(company) else ResponseEntity.notFound().build()
    }
}
