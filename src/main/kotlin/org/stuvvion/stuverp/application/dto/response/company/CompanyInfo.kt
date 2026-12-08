package org.stuvvion.stuverp.application.dto.response.company

import org.stuvvion.stuverp.application.dto.response.address.AddressData
import org.stuvvion.stuverp.application.dto.response.organization.ContactInfo
import java.time.Instant

data class CompanyInfo(
    val name: String,
    val taxId: String,
    val address: AddressData,
    val contact: ContactInfo,
    val createdAt: Instant,
    val updatedAt: Instant?
)
