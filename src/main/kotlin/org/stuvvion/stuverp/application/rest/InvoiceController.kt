package org.stuvvion.stuverp.application.rest

import kotlinx.coroutines.flow.Flow
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.invoice.InvoiceCreateRequest
import org.stuvvion.stuverp.application.dto.request.invoice.InvoiceLineItemRequest
import org.stuvvion.stuverp.application.mapper.invoice.InvoiceMapper
import org.stuvvion.stuverp.core.enums.type.InvoiceType
import org.stuvvion.stuverp.core.model.invoice.Invoice
import org.stuvvion.stuverp.core.saas.EntitlementsPort
import org.stuvvion.stuverp.core.saas.currentTenantId
import org.stuvvion.stuverp.core.service.InvoiceService
import org.stuvvion.stuverp.core.service.invoice.SequentialService
import org.stuvvion.stuverp.infrastructure.config.IssuerProperties
import jakarta.validation.Valid
import org.stuvvion.stuverp.application.dto.request.invoice.SubscriptionInvoiceRequest
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@RestController
@RequestMapping("/api/v1/invoices")
@Validated
class InvoiceController(
    private val invoiceService: InvoiceService,
    private val entitlements: EntitlementsPort,
    private val issuer: IssuerProperties,
    private val sequentialService: SequentialService
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(
        @Valid @RequestBody request: InvoiceCreateRequest
    ): Invoice {
        entitlements.requireErp(currentTenantId())
        return invoiceService.execute(request.toInvoice(issuer, sequentialService.nextSequential()))
    }

    @PutMapping("/{id}")
    suspend fun update(
        @PathVariable id: UUID,
        @Valid @RequestBody request: InvoiceCreateRequest
    ): Invoice =
        invoiceService.saveInvoice(
            request.toInvoice(issuer, sequentialService.nextSequential(), existingId = id)
        )

    @GetMapping("/{id}")
    suspend fun getById(@PathVariable id: UUID): ResponseEntity<Invoice> =
        ResponseEntity.ok(invoiceService.findById(id))

    @GetMapping("/{id}/exists")
    suspend fun exists(@PathVariable id: UUID): Boolean =
        invoiceService.checkInvoiceExists(id)

    @GetMapping
    fun getAll(
        @RequestParam(defaultValue = "0") page: Int,
        @RequestParam(defaultValue = "20") size: Int
    ): Flow<Invoice> = invoiceService.findAllPaged(page, size)

    @GetMapping("/search")
    fun searchByCustomer(@RequestParam name: String): Flow<Invoice> =
        invoiceService.searchByCustomer(name)

    @GetMapping("/filter")
    fun getByDates(
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) start: LocalDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) end: LocalDateTime
    ): Flow<Invoice> = invoiceService.findByDateRange(
        start.toInstant(ZoneOffset.UTC),
        end.toInstant(ZoneOffset.UTC)
    )

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun delete(@PathVariable id: UUID) =
        invoiceService.deleteInvoice(id)

    @PostMapping("/subscription")
    @ResponseStatus(HttpStatus.CREATED)
    suspend fun createSubscriptionInvoice(
        @RequestBody body: SubscriptionInvoiceRequest
    ): Invoice {
        val request = InvoiceCreateRequest(
            invoiceType                = InvoiceType.INVOICE,
            establishment              = issuer.establishment,
            emissionPoint              = issuer.emissionPoint,
            customerId                 = body.customerId,
            customerIdentificationType = body.customerIdentificationType,
            customerTaxId              = body.customerTaxId,
            customerName               = body.customerName,
            customerEmail              = body.customerEmail,
            lineItems                  = listOf(
                InvoiceLineItemRequest(
                    description = "Subscription plan ${body.planName}",
                    quantity    = BigDecimal.ONE,
                    unitPrice   = body.planPrice,
                    discount    = BigDecimal.ZERO,
                    vatRateCode = 4
                )
            ),
            notes = "Invoice automatically generated for plan subscription ${body.planName}"
        )
        return invoiceService.execute(
            request.toInvoice(issuer, sequentialService.nextSequential())
        )
    }

    private fun InvoiceCreateRequest.toInvoice(
        issuer: IssuerProperties,
        sequential: String,
        existingId: UUID = UUID.randomUUID()
    ): Invoice = Invoice(
        id                         = existingId,
        invoiceType                = invoiceType,
        establishment              = establishment,
        emissionPoint              = emissionPoint,
        sequential                 = sequential,
        issuerRuc                  = issuer.ruc,
        issuerName                 = issuer.name,
        issuerAddress              = issuer.address,
        issuerPhone                = issuer.phone,
        customerId                 = customerId,
        customerIdentificationType = customerIdentificationType,
        customerTaxId              = customerTaxId,
        customerName               = customerName,
        customerEmail              = customerEmail,
        customerAddress            = customerAddress,
        customerPhone              = customerPhone,
        total                      = total,
        lineItems                  = with(InvoiceMapper) { lineItems.map { it.toDomain() } },
        notes                      = notes,
        additionalInfo             = additionalInfo,
        createdAt                  = Instant.now(),
        updatedAt                  = Instant.now()
    )
}