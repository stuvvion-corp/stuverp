package org.stuvvion.stuverp.application.mapper.customer

import org.stuvvion.stuverp.application.dto.response.address.AddressData
import org.stuvvion.stuverp.application.dto.response.customer.CustomerData
import org.stuvvion.stuverp.core.enums.type.BuyerDocumentType
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.IdentificationType
import org.stuvvion.stuverp.core.model.customer.Customer
import org.stuvvion.stuverp.infrastructure.persistence.entity.customer.CustomerEntity

object CustomerMapper {

    fun toDomain(entity: CustomerEntity): Customer = entity.toDomain()

    fun toEntity(domain: Customer): CustomerEntity = CustomerEntity.fromDomain(domain)

    fun toCustomerData(customer: Customer): CustomerData {
        val (firstName, lastName, businessName) = splitName(customer)
        return CustomerData(
            id = customer.id.toString(),
            firstName = firstName,
            lastName = lastName,
            businessName = businessName,
            customerType = mapCustomerType(customer.identificationType),
            documentType = mapBuyerDocumentType(customer.identificationType),
            documentNumber = customer.taxId,
            email = customer.email,
            phone = customer.phone,
            address = buildAddressData(customer)
        )
    }

    fun toFullName(customer: CustomerData): String =
        customer.businessName
            ?: "${customer.firstName.orEmpty()} ${customer.lastName.orEmpty()}".trim()

    private data class NameParts(
        val firstName: String?,
        val lastName: String?,
        val businessName: String?
    )

    private fun splitName(customer: Customer): NameParts =
        when (customer.identificationType) {
            IdentificationType.RUC,
            IdentificationType.BUSINESS_REGISTRY,
            IdentificationType.FINAL_CONSUMER ->
                NameParts(null, null, customer.name)

            else -> {
                val parts = customer.name.trim().split(" ", limit = 2)
                NameParts(
                    firstName = parts.getOrNull(0),
                    lastName = parts.getOrNull(1),
                    businessName = null
                )
            }
        }

    private fun mapCustomerType(type: IdentificationType): CustomerType =
        when (type) {
            IdentificationType.RUC,
            IdentificationType.BUSINESS_REGISTRY -> CustomerType.BUSINESS
            IdentificationType.PASSPORT          -> CustomerType.FOREIGN
            else                                 -> CustomerType.INDIVIDUAL
        }

    private fun mapBuyerDocumentType(type: IdentificationType): BuyerDocumentType =
        when (type) {
            IdentificationType.RUC               -> BuyerDocumentType.RUC
            IdentificationType.TAX_ID            -> BuyerDocumentType.TAX_ID
            IdentificationType.NATIONAL_ID       -> BuyerDocumentType.NATIONAL_ID
            IdentificationType.CI                -> BuyerDocumentType.CI
            IdentificationType.DNI               -> BuyerDocumentType.DNI
            IdentificationType.PASSPORT          -> BuyerDocumentType.PASSPORT
            IdentificationType.DRIVER_LICENSE    -> BuyerDocumentType.DRIVER_LICENSE
            IdentificationType.BUSINESS_REGISTRY -> BuyerDocumentType.BUSINESS_REGISTRY
            IdentificationType.CUIT              -> BuyerDocumentType.CUIT
            IdentificationType.RUT               -> BuyerDocumentType.RUT
            IdentificationType.NIT               -> BuyerDocumentType.NIT
            IdentificationType.VAT_ID            -> BuyerDocumentType.VAT_ID
            IdentificationType.EIN               -> BuyerDocumentType.EIN
            IdentificationType.SSN               -> BuyerDocumentType.SSN
            IdentificationType.ITIN              -> BuyerDocumentType.ITIN
            IdentificationType.FINAL_CONSUMER,
            IdentificationType.UNKNOWN           -> BuyerDocumentType.UNKNOWN
        }

    private fun buildAddressData(customer: Customer): AddressData? {
        if (customer.street == null && customer.city == null && customer.state == null) return null
        return AddressData(
            street = customer.street,
            city = customer.city,
            state = customer.state,
            country = customer.country,
            postalCode = customer.postalCode
        )
    }
}