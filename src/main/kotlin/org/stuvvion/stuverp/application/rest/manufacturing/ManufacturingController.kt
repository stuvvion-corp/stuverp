package org.stuvvion.stuverp.application.rest.manufacturing

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.manufacturing.MfgBomLine
import org.stuvvion.stuverp.core.model.manufacturing.MfgStatus
import org.stuvvion.stuverp.core.service.manufacturing.ManufacturingService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class BomLineRequest(val itemId: UUID, @field:Positive @field:Digits(integer = 9, fraction = 3) val quantity: BigDecimal,
    @field:DecimalMin("0") @field:DecimalMax("100") @field:Digits(integer = 3, fraction = 2) val scrapPct: BigDecimal = BigDecimal.ZERO)
data class BomRequest(@field:NotBlank @field:Size(max = 150) val name: String, val itemId: UUID, @field:Positive @field:Digits(integer = 9, fraction = 3) val outputQty: BigDecimal = BigDecimal.ONE,
    @field:NotEmpty @field:Size(max = 200) val lines: List<@Valid BomLineRequest>)
data class PlanRequest(val bomId: UUID, @field:Positive @field:Digits(integer = 9, fraction = 3) val quantity: BigDecimal, val dueDate: LocalDate)
data class ProductionReportRequest(@field:NotBlank @field:Size(max = 20) val ref: String, val warehouseId: UUID, @field:Positive @field:Digits(integer = 9, fraction = 3) val quantity: BigDecimal, val date: LocalDate,
    @field:PositiveOrZero @field:Digits(integer = 12, fraction = 2) val conversionCost: BigDecimal = BigDecimal.ZERO, @field:Pattern(regexp = "^[0-9.]{1,20}$") val absorptionAccount: String? = null)

@RestController @RequestMapping("/api/v1/manufacturing")
class ManufacturingController(private val svc: ManufacturingService) {
    @GetMapping("/boms") suspend fun boms() = svc.boms()
    @PostMapping("/boms") @ResponseStatus(HttpStatus.CREATED) suspend fun createBom(@Valid @RequestBody r: BomRequest) =
        svc.createBom(r.name, r.itemId, r.outputQty, r.lines.map { MfgBomLine(it.itemId, it.quantity, it.scrapPct) })
    @PutMapping("/boms/{id}/active/{active}") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun setActive(@PathVariable id: UUID, @PathVariable active: Boolean) = svc.setBomActive(id, active)

    @GetMapping("/orders") suspend fun orders(@RequestParam(required = false) status: MfgStatus?) = svc.orders(status)
    @PostMapping("/orders") @ResponseStatus(HttpStatus.CREATED) suspend fun plan(@Valid @RequestBody r: PlanRequest) = svc.plan(r.bomId, r.quantity, r.dueDate)
    @GetMapping("/orders/{id}") suspend fun order(@PathVariable id: UUID) = svc.order(id)
    @GetMapping("/orders/{id}/materials") suspend fun materials(@PathVariable id: UUID) = svc.materials(id)
    @GetMapping("/orders/{id}/reports") suspend fun reports(@PathVariable id: UUID) = svc.reports(id)
    @PostMapping("/orders/{id}/release") suspend fun release(@PathVariable id: UUID) = svc.release(id)
    @PostMapping("/orders/{id}/close") suspend fun close(@PathVariable id: UUID) = svc.close(id)
    @PostMapping("/orders/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
    @PostMapping("/orders/{id}/reports") @ResponseStatus(HttpStatus.CREATED) suspend fun report(@PathVariable id: UUID, @Valid @RequestBody r: ProductionReportRequest) =
        svc.report(id, r.ref, r.warehouseId, r.quantity, r.date, r.conversionCost, r.absorptionAccount)
}
