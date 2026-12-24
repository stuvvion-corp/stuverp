package org.stuvvion.stuverp.core.model.purchasing

import java.math.BigDecimal
import java.time.LocalDate

/** Retención en la fuente de renta (detalleAir del ATS). */
data class AtsAir(val code: String, val base: BigDecimal, val percentage: BigDecimal, val amount: BigDecimal)

/** Comprobante de retención que emitimos al proveedor. */
data class AtsRetentionDoc(val establishment: String, val emissionPoint: String, val sequential: String, val authorization: String, val date: LocalDate)

/**
 * Datos de una compra que el ATS exige y la factura del libro no tiene. Los códigos (sustento, comprobante, forma de pago, concepto de retención)
 * son los del catálogo ATS y los elige el contador.
 */
data class PurchaseAtsData(
    val supportCode: String,
    val documentType: String,
    val authorization: String,
    val relatedParty: Boolean = false,
    val baseNotSubject: BigDecimal = BigDecimal.ZERO,
    val baseZero: BigDecimal = BigDecimal.ZERO,
    val baseTaxed: BigDecimal = BigDecimal.ZERO,
    val baseExempt: BigDecimal = BigDecimal.ZERO,
    val ice: BigDecimal = BigDecimal.ZERO,
    val vatWithheld10: BigDecimal = BigDecimal.ZERO,
    val vatWithheld20: BigDecimal = BigDecimal.ZERO,
    val vatWithheld30: BigDecimal = BigDecimal.ZERO,
    val vatWithheld50: BigDecimal = BigDecimal.ZERO,
    val vatWithheld70: BigDecimal = BigDecimal.ZERO,
    val vatWithheld100: BigDecimal = BigDecimal.ZERO,
    val paymentMethods: List<String> = emptyList(),
    val air: List<AtsAir> = emptyList(),
    val retention: AtsRetentionDoc? = null,
)
