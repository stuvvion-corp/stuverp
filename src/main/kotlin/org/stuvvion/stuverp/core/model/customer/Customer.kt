package org.stuvvion.stuverp.core.model.customer

import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import java.time.Instant
import java.util.UUID

data class Customer(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val identificationType: IdentificationType,
    val taxId: String? = null,
    val name: String,
    val tradeName: String? = null,
    val email: String,
    val phone: String? = null,
    val street: String? = null,
    val city: String? = null,
    val state: String? = null,
    val country: String = "EC",
    val postalCode: String? = null,
    val customerType: CustomerType = CustomerType.NATIONAL,
    val isAccountingObligated: Boolean = false,
    val retainsVat: Boolean = false,
    val retainsIncomeTax: Boolean = false,
    val isActive: Boolean = true,
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant = Instant.now()
)