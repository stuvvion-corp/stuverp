package org.stuvvion.stuverp.application.dto.response.trade

import org.stuvvion.stuverp.application.dto.response.company.CompanyInfo
import org.stuvvion.stuverp.application.dto.response.tax.TaxDetail
import org.stuvvion.stuverp.core.enums.status.CustomsStatus
import java.time.Instant

data class CustomsDeclaration(
    val declarationNumber: String,
    val exporter: CompanyInfo,
    val importer: CompanyInfo,
    val items: List<CustomsItem>,
    val totalValue: Double,
    val totalWeight: Double,
    val incoterm: String,
    val transportMode: String,
    val departureDate: Instant,
    val arrivalDate: Instant? = null,
    val customsValue: Double,
    val duties: List<DutyCalculation>,
    val taxes: List<TaxDetail>,
    val status: CustomsStatus
)