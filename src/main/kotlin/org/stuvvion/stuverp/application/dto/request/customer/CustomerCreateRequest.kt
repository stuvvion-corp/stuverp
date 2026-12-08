package org.stuvvion.stuverp.application.dto.request.customer

import jakarta.validation.constraints.*
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType

data class CustomerCreateRequest(
    @field:NotNull(message = "Identification type is required")
    val identificationType: IdentificationType,
    @field:Size(max = 20)
    val taxId: String? = null,
    @field:NotBlank(message = "Customer name is required")
    @field:Size(min = 2, max = 200)
    val name: String,
    @field:Size(max = 200)
    val tradeName: String? = null,
    @field:NotBlank(message = "Email is required")
    @field:Email
    val email: String,
    @field:Size(max = 20)
    val phone: String? = null,
    @field:Size(max = 300)
    val street: String? = null,

    @field:Size(max = 100)
    val city: String? = null,
    @field:Size(max = 100)
    val state: String? = null,
    @field:Size(min = 2, max = 3)
    val country: String = "EC",
    @field:Size(max = 10)
    val postalCode: String? = null,
    val customerType: CustomerType = CustomerType.NATIONAL,
    val isAccountingObligated: Boolean = false,
    val retainsVat: Boolean = false,
    val retainsIncomeTax: Boolean = false
)