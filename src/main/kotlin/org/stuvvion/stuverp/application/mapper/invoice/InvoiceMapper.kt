package org.stuvvion.stuverp.application.mapper.invoice

import org.stuvvion.stuverp.application.dto.request.invoice.InvoiceLineItemRequest
import org.stuvvion.stuverp.application.dto.response.document.DocumentData
import org.stuvvion.stuverp.application.dto.response.invoice.*
import org.stuvvion.stuverp.application.dto.response.customer.CustomerData
import org.stuvvion.stuverp.application.dto.response.provider.ProviderData
import org.stuvvion.stuverp.core.enums.status.InvoiceStatus
import org.stuvvion.stuverp.core.enums.status.OperationStatus
import org.stuvvion.stuverp.core.enums.status.PaymentStatus
import org.stuvvion.stuverp.core.enums.type.BuyerDocumentType
import org.stuvvion.stuverp.core.enums.type.CustomerType
import org.stuvvion.stuverp.core.enums.type.TaxType
import org.stuvvion.stuverp.core.model.invoice.Invoice
import org.stuvvion.stuverp.core.model.invoice.InvoiceLineItem
import org.stuvvion.stuverp.infrastructure.persistence.entity.invoice.InvoiceEntity
import org.stuvvion.stuverp.infrastructure.persistence.entity.invoice.InvoiceLineItemEntity
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

object InvoiceMapper {

    fun toDomain(entity: InvoiceEntity, lineItems: List<InvoiceLineItemEntity>): Invoice =
        Invoice(
            id                         = entity.id,
            invoiceType                = enumValueOf(entity.invoiceType),
            establishment              = entity.establishment,
            emissionPoint              = entity.emissionPoint,
            sequential                 = entity.sequential,
            accessKey                  = entity.accessKey,
            authorizationNumber        = entity.authorizationNumber,
            authorizationDate          = entity.authorizationDate,
            issuerRuc                  = entity.issuerRuc,
            issuerName                 = entity.issuerName,
            issuerAddress              = entity.issuerAddress,
            issuerPhone                = entity.issuerPhone,
            customerId                 = entity.customerId,
            customerIdentificationType = entity.customerIdentificationType,
            customerTaxId              = entity.customerTaxId,
            customerName               = entity.customerName,
            customerEmail              = entity.customerEmail,
            customerAddress            = entity.customerAddress,
            customerPhone              = entity.customerPhone,
            currency                   = entity.currency,
            subtotal0                  = entity.subtotal0,
            subtotal15                 = entity.subtotal15,
            subtotal12                 = entity.subtotal12,
            subtotalExempt             = entity.subtotalExempt,
            subtotalNoObject           = entity.subtotalNoObject,
            totalDiscount              = entity.totalDiscount,
            vatAmount                  = entity.vatAmount,
            total                      = entity.total,
            lineItems                  = lineItems.map { it.toDomain() },
            status                     = enumValueOf(entity.status),
            notes                      = entity.notes,
            createdAt                  = entity.createdAt,
            updatedAt                  = entity.updatedAt
        )

    fun toEntity(domain: Invoice): InvoiceEntity =
        InvoiceEntity(
            id                         = domain.id,
            invoiceType                = domain.invoiceType.name,
            establishment              = domain.establishment,
            emissionPoint              = domain.emissionPoint,
            sequential                 = domain.sequential,
            accessKey                  = domain.accessKey,
            authorizationNumber        = domain.authorizationNumber,
            authorizationDate          = domain.authorizationDate,
            environment                = domain.environment.name,
            issuerRuc                  = domain.issuerRuc,
            issuerName                 = domain.issuerName,
            issuerAddress              = domain.issuerAddress,
            issuerPhone                = domain.issuerPhone,
            customerId                 = domain.customerId,
            customerIdentificationType = domain.customerIdentificationType,
            customerTaxId              = domain.customerTaxId,
            customerName               = domain.customerName,
            customerEmail              = domain.customerEmail,
            customerAddress            = domain.customerAddress,
            customerPhone              = domain.customerPhone,
            currency                   = domain.currency,
            subtotal0                  = domain.subtotal0,
            subtotal15                 = domain.subtotal15,
            subtotal12                 = domain.subtotal12,
            subtotalExempt             = domain.subtotalExempt,
            subtotalNoObject           = domain.subtotalNoObject,
            totalDiscount              = domain.totalDiscount,
            vatAmount                  = domain.vatAmount,
            total                      = domain.total,
            status                     = domain.status.name,
            notes                      = domain.notes,
            createdAt                  = domain.createdAt,
            updatedAt                  = domain.updatedAt
        )

    fun toLineItemEntities(invoiceId: UUID, domain: Invoice): List<InvoiceLineItemEntity> =
        domain.lineItems.map { item ->
            InvoiceLineItemEntity(
                id          = item.id,
                invoiceId   = invoiceId,
                description = item.description,
                quantity    = item.quantity,
                unitPrice   = item.unitPrice,
                discount    = item.discount,
                taxType     = item.taxType.name,
                subtotal    = item.subtotal
            )
        }

    fun InvoiceLineItemRequest.toDomain(): InvoiceLineItem =
        InvoiceLineItem(
            id          = UUID.randomUUID(),
            description = description,
            quantity    = quantity,
            unitPrice   = unitPrice,
            discount    = discount,
            taxType     = resolveTaxType(vatRateCode)
        )

    fun toInvoiceData(invoice: Invoice): InvoiceData {
        val providerInfo = ProviderData(
            id             = invoice.issuerRuc,
            name           = invoice.issuerName,
            documentType   = "RUC",
            documentNumber = invoice.issuerRuc,
            address        = invoice.issuerAddress,
            email          = null,
            phone          = invoice.issuerPhone
        )

        val customerInfo = CustomerData(
            id             = invoice.customerId.toString(),
            businessName   = invoice.customerName,
            documentType   = mapBuyerDocumentType(invoice.customerIdentificationType),
            documentNumber = invoice.customerTaxId,
            email          = invoice.customerEmail,
            phone          = invoice.customerPhone,
            customerType   = CustomerType.INDIVIDUAL
        )

        val items = invoice.lineItems.map { toInvoiceItemData(it) }
        val taxes = buildTaxList(invoice)

        return InvoiceData(
            id            = invoice.id.toString(),
            providerInfo  = providerInfo,
            customerInfo  = customerInfo,
            number        = "${invoice.establishment}-${invoice.emissionPoint}-${invoice.sequential}",
            date          = invoice.createdAt,
            dueDate       = invoice.createdAt,
            items         = items,
            subtotal      = invoice.subtotal15.add(invoice.subtotal0)
                .add(invoice.subtotal12).toPlainString(),
            taxes         = taxes,
            tax           = invoice.vatAmount.toPlainString(),
            total         = invoice.total.toPlainString(),
            status        = mapOperationStatus(invoice.status),
            paymentStatus = PaymentStatus.PENDING,
            currency      = invoice.currency,
            notes         = invoice.notes,
            createdAt     = invoice.createdAt
        )
    }

    fun toElectronicInvoiceData(invoice: Invoice): ElectronicInvoiceData =
        ElectronicInvoiceData(
            invoiceId           = toInvoiceData(invoice),
            accessKey           = invoice.accessKey ?: "",
            xmlSigned           = "",
            authorizationDate   = invoice.authorizationDate,
            authorizationNumber = invoice.authorizationNumber,
            status              = invoice.status
        )

    fun toDocumentData(invoice: InvoiceData): DocumentData {
        val receiverName = invoice.customerInfo.businessName
            ?: "${invoice.customerInfo.firstName} ${invoice.customerInfo.lastName}".trim()

        return DocumentData(
            documentId    = invoice.id,
            invoiceNumber = invoice.number,
            issueDate     = invoice.date.toString(),
            currency      = invoice.currency,
            emitterRuc    = invoice.providerInfo.documentNumber,
            emitterName   = invoice.providerInfo.name,
            receiverRuc   = invoice.customerInfo.documentNumber,
            receiverName  = receiverName,
            subtotal      = toSafeDouble(invoice.subtotal),
            taxAmount     = toSafeDouble(invoice.tax),
            total         = toSafeDouble(invoice.total),
            items         = invoice.items,
            country       = invoice.customerInfo.address?.country
        )
    }

    fun fromDocumentData(doc: DocumentData): PartialInvoiceData =
        PartialInvoiceData(
            number      = doc.invoiceNumber ?: "",
            date        = parseInstant(doc.issueDate),
            currency    = doc.currency ?: "USD",
            subtotal    = doc.subtotal?.toString() ?: "0.00",
            tax         = doc.taxAmount?.toString() ?: "0.00",
            total       = doc.total?.toString() ?: "0.00",
            providerRuc = doc.emitterRuc,
            providerName= doc.emitterName
        )

    private fun InvoiceLineItemEntity.toDomain(): InvoiceLineItem =
        InvoiceLineItem(
            id          = id,
            description = description,
            quantity    = quantity,
            unitPrice   = unitPrice,
            discount    = discount,
            taxType     = runCatching { enumValueOf<TaxType>(taxType) }.getOrDefault(TaxType.IVA_15),
            subtotal    = subtotal
        )

    private fun toInvoiceItemData(item: InvoiceLineItem): InvoiceItemData =
        InvoiceItemData(
            id          = item.id.toString(),
            code        = "",
            productId   = "",
            description = item.description,
            quantity    = item.quantity.toPlainString(),
            unitPrice   = item.unitPrice.toPlainString(),
            discount    = item.discount.toPlainString(),
            tax         = item.taxType.name,
            taxAmount   = computeTaxAmount(item).toPlainString(),
            subtotal    = item.subtotal.toPlainString(),
            total       = item.subtotal.add(computeTaxAmount(item)).toPlainString()
        )

    private fun computeTaxAmount(item: InvoiceLineItem): BigDecimal {
        val rate = when (item.taxType) {
            TaxType.IVA_15 -> BigDecimal("0.15")
            TaxType.IVA_12 -> BigDecimal("0.12")
            else           -> BigDecimal.ZERO
        }
        return item.subtotal.multiply(rate).setScale(2, RoundingMode.HALF_UP)
    }

    private fun buildTaxList(invoice: Invoice): List<InvoiceTax> {
        val taxes = mutableListOf<InvoiceTax>()
        if (invoice.subtotal15 > BigDecimal.ZERO)
            taxes.add(InvoiceTax(TaxType.IVA_15, 15.0, invoice.vatAmount.toDouble()))
        if (invoice.subtotal12 > BigDecimal.ZERO)
            taxes.add(InvoiceTax(TaxType.IVA_12, 12.0,
                invoice.subtotal12.multiply(BigDecimal("0.12")).toDouble()))
        if (invoice.subtotal0 > BigDecimal.ZERO)
            taxes.add(InvoiceTax(TaxType.IVA_0, 0.0, 0.0))
        return taxes
    }

    private fun resolveTaxType(vatRateCode: Int): TaxType =
        when (vatRateCode) {
            0    -> TaxType.IVA_0
            2    -> TaxType.IVA_12
            3, 4 -> TaxType.IVA_15
            6    -> TaxType.IVA_0
            7    -> TaxType.IVA_0
            else -> TaxType.IVA_15
        }

    private fun mapBuyerDocumentType(identificationType: String): BuyerDocumentType =
        when (identificationType.uppercase()) {
            "RUC"                              -> BuyerDocumentType.RUC
            "CEDULA"                           -> BuyerDocumentType.CI
            "PASAPORTE", "PASSPORT"            -> BuyerDocumentType.PASSPORT
            "CONSUMIDOR_FINAL","FINAL_CONSUMER"-> BuyerDocumentType.UNKNOWN
            else                               -> BuyerDocumentType.UNKNOWN
        }

    private fun mapOperationStatus(status: InvoiceStatus): OperationStatus =
        when (status) {
            InvoiceStatus.DRAFT                 -> OperationStatus.PENDING
            InvoiceStatus.PENDING_AUTHORIZATION -> OperationStatus.RUNNING
            InvoiceStatus.IN_PROCESS            -> OperationStatus.RUNNING
            InvoiceStatus.RECEIVED              -> OperationStatus.RUNNING
            InvoiceStatus.AUTHORIZED            -> OperationStatus.ISSUED
            InvoiceStatus.REJECTED              -> OperationStatus.FAILED
            InvoiceStatus.CANCELLED             -> OperationStatus.CANCELLED
        }

    private fun toSafeDouble(value: String?): Double =
        try {
            value?.toBigDecimalOrNull()
                ?.setScale(2, RoundingMode.HALF_UP)
                ?.toDouble() ?: 0.0
        } catch (e: Exception) { 0.0 }

    private fun parseInstant(dateStr: String?): Instant =
        try { Instant.parse(dateStr) } catch (e: Exception) { Instant.now() }
}