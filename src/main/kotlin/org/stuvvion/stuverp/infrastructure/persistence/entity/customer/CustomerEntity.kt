package org.stuvvion.stuverp.infrastructure.persistence.entity.customer

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import org.stuvvion.stuverp.core.model.customer.Customer
import java.time.Instant
import java.util.UUID

@Table("customers")
data class CustomerEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID,
    @Column("identification_type") val identificationType: String,
    @Column("tax_id") val taxId: String? = null,
    val name: String,
    @Column("trade_name") val tradeName: String? = null,
    val email: String,
    val phone: String? = null,
    val street: String? = null,
    val city: String? = null,
    val state: String? = null,
    val country: String = "EC",
    @Column("postal_code") val postalCode: String? = null,
    @Column("customer_type") val customerType: String = "NATIONAL",
    @Column("is_accounting_obligated") val isAccountingObligated: Boolean = false,
    @Column("retains_vat") val retainsVat: Boolean = false,
    @Column("retains_income_tax") val retainsIncomeTax: Boolean = false,
    @Column("is_active") val isActive: Boolean = true,
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Column("updated_at") val updatedAt: Instant = Instant.now()
) {
    fun toDomain() = Customer(
        id = id,
        tenantId = tenantId,
        identificationType = IdentificationType.valueOf(identificationType),
        taxId = taxId,
        name = name,
        tradeName = tradeName,
        email = email,
        phone = phone,
        street = street,
        city = city,
        state = state,
        country = country,
        postalCode = postalCode,
        customerType = CustomerType.valueOf(customerType),
        isAccountingObligated = isAccountingObligated,
        retainsVat = retainsVat,
        retainsIncomeTax = retainsIncomeTax,
        isActive = isActive,
        createdAt = createdAt,
        updatedAt = updatedAt
    )

    companion object {
        fun fromDomain(d: Customer) = CustomerEntity(
            id = d.id,
            tenantId = d.tenantId,
            identificationType = d.identificationType.name,
            taxId = d.taxId,
            name = d.name,
            tradeName = d.tradeName,
            email = d.email,
            phone = d.phone,
            street = d.street,
            city = d.city,
            state = d.state,
            country = d.country,
            postalCode = d.postalCode,
            customerType = d.customerType.name,
            isAccountingObligated = d.isAccountingObligated,
            retainsVat = d.retainsVat,
            retainsIncomeTax = d.retainsIncomeTax,
            isActive = d.isActive,
            createdAt = d.createdAt,
            updatedAt = d.updatedAt
        )
    }
}