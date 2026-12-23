package org.stuvvion.stuverp.application.rest.sales

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.sales.SoStatus
import org.stuvvion.stuverp.core.service.purchasing.ReplenishmentService
import org.stuvvion.stuverp.core.service.sales.DeliveryLine
import org.stuvvion.stuverp.core.service.sales.NewSoLine
import org.stuvvion.stuverp.core.service.sales.SalesOrderService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class SoLineRequest(val itemId: UUID, @field:Positive @field:Digits(integer = 9, fraction = 3) val quantity: BigDecimal, @field:PositiveOrZero @field:Digits(integer = 9, fraction = 4) val unitPrice: BigDecimal,
    @field:DecimalMin("0") @field:DecimalMax("100") @field:Digits(integer = 3, fraction = 2) val discountPct: BigDecimal = BigDecimal.ZERO,
    @field:DecimalMin("0") @field:DecimalMax("100") @field:Digits(integer = 3, fraction = 2) val vatRate: BigDecimal)
data class QuoteRequest(val customerId: UUID, val date: LocalDate, val validUntil: LocalDate, @field:NotEmpty @field:Size(max = 200) val lines: List<@Valid SoLineRequest>)
data class DeliveryLineRequest(@field:Min(1) val lineNo: Int, @field:Positive @field:Digits(integer = 9, fraction = 3) val quantity: BigDecimal)
data class DeliveryRequest(@field:NotBlank @field:Size(max = 50) val ref: String, val warehouseId: UUID, val date: LocalDate, @field:NotEmpty @field:Size(max = 200) val lines: List<@Valid DeliveryLineRequest>)
data class SoInvoiceRequest(@field:NotBlank @field:Size(max = 40) val number: String, val date: LocalDate, @field:Pattern(regexp = "^[0-9.]{1,20}$") val revenueAccountCode: String = "4.1")

@RestController @RequestMapping("/api/v1/sales/orders")
class SalesOrderController(private val svc: SalesOrderService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED) suspend fun quote(@Valid @RequestBody r: QuoteRequest) =
        svc.quote(r.customerId, r.date, r.validUntil, r.lines.map { NewSoLine(it.itemId, it.quantity, it.unitPrice, it.discountPct, it.vatRate) })
    @GetMapping suspend fun list(@RequestParam(required = false) status: SoStatus?) = svc.orders(status)
    @GetMapping("/{id}") suspend fun get(@PathVariable id: UUID) = svc.order(id)
    @GetMapping("/{id}/availability") suspend fun availability(@PathVariable id: UUID) = svc.availability(id)
    @PostMapping("/{id}/confirm") suspend fun confirm(@PathVariable id: UUID) = svc.confirm(id)
    @PostMapping("/{id}/deliveries") suspend fun deliver(@PathVariable id: UUID, @Valid @RequestBody r: DeliveryRequest) =
        svc.deliver(id, r.ref, r.warehouseId, r.date, r.lines.map { DeliveryLine(it.lineNo, it.quantity) })
    @PostMapping("/{id}/invoice") suspend fun invoice(@PathVariable id: UUID, @Valid @RequestBody r: SoInvoiceRequest) = svc.invoice(id, r.number, r.date, r.revenueAccountCode)
    @PostMapping("/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
}

@RestController @RequestMapping("/api/v1/purchasing/replenishment")
class ReplenishmentController(private val svc: ReplenishmentService) {
    @GetMapping suspend fun suggest(@RequestParam(defaultValue = "2") coverage: BigDecimal) = svc.suggest(coverage)
    @PostMapping suspend fun generate(@RequestParam(defaultValue = "2") coverage: BigDecimal, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) date: LocalDate) = svc.generate(coverage, date)
}
