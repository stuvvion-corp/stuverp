package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.customer.CustomerCreateRequest
import org.stuvvion.stuverp.core.model.customer.Customer
import org.stuvvion.stuverp.core.port.input.customer.ManageCustomerUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import jakarta.validation.Valid
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import java.util.*

@RestController
@RequestMapping("/api/v1/customers")
@Validated
class CustomerController(
    private val manageCustomerUseCase: ManageCustomerUseCase
) {

    @PostMapping
    suspend fun createCustomer(@Valid @RequestBody request: CustomerCreateRequest): ResponseEntity<Customer> {
        if (request.identificationType != IdentificationType.FINAL_CONSUMER && request.taxId.isNullOrBlank())
            return ResponseEntity.badRequest().build()

        val customer = Customer(
            tenantId = currentTenantId(),
            identificationType = request.identificationType,
            taxId = request.taxId,
            name = request.name,
            tradeName = request.tradeName,
            email = request.email,
            phone = request.phone,
            street = request.street,
            city = request.city,
            state = request.state,
            country = request.country,
            postalCode = request.postalCode,
            customerType = request.customerType,
            isAccountingObligated = request.isAccountingObligated,
            retainsVat = request.retainsVat,
            retainsIncomeTax = request.retainsIncomeTax
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(manageCustomerUseCase.createCustomer(customer))
    }

    @GetMapping("/{id}")
    suspend fun getCustomer(@PathVariable id: UUID): ResponseEntity<Customer> {
        val customer = manageCustomerUseCase.getCustomer(id, currentTenantId())
            ?: return ResponseEntity.notFound().build()
        return ResponseEntity.ok(customer)
    }

    @GetMapping
    suspend fun listCustomers(): ResponseEntity<List<Customer>> =
        ResponseEntity.ok(manageCustomerUseCase.listCustomers(currentTenantId()))

    @PutMapping("/{id}")
    suspend fun updateCustomer(
        @PathVariable id: UUID,
        @Valid @RequestBody request: CustomerCreateRequest
    ): ResponseEntity<Customer> {
        if (request.identificationType != IdentificationType.FINAL_CONSUMER && request.taxId.isNullOrBlank())
            return ResponseEntity.badRequest().build()

        val customer = Customer(
            id = id,
            tenantId = currentTenantId(),
            identificationType = request.identificationType,
            taxId = request.taxId,
            name = request.name,
            tradeName = request.tradeName,
            email = request.email,
            phone = request.phone,
            street = request.street,
            city = request.city,
            state = request.state,
            country = request.country,
            postalCode = request.postalCode,
            customerType = request.customerType,
            isAccountingObligated = request.isAccountingObligated,
            retainsVat = request.retainsVat,
            retainsIncomeTax = request.retainsIncomeTax
        )
        return ResponseEntity.ok(manageCustomerUseCase.updateCustomer(customer))
    }

    @DeleteMapping("/{id}")
    suspend fun deactivateCustomer(@PathVariable id: UUID): ResponseEntity<Customer> =
        ResponseEntity.ok(manageCustomerUseCase.deactivateCustomer(id, currentTenantId()))
}