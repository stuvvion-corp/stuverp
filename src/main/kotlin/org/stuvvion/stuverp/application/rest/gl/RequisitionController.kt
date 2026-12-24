package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.purchasing.QuoteLine
import org.stuvvion.stuverp.core.service.purchasing.NewRequisitionLine
import org.stuvvion.stuverp.core.service.purchasing.RequisitionService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class RequisitionLineRequest(@field:NotNull val itemId: UUID, @field:NotNull @field:Positive val quantity: BigDecimal)
data class RequisitionRequest(@field:NotBlank @field:Size(max = 500) val reason: String, val neededBy: LocalDate? = null, @field:Size(min = 1, max = 200) @field:Valid val lines: List<RequisitionLineRequest>)
data class QuoteLineRequest(@field:Positive val lineNo: Int, @field:NotNull @field:PositiveOrZero val unitCost: BigDecimal)
data class QuoteRequest(
    @field:NotNull val supplierId: UUID, @field:NotBlank @field:Size(max = 60) val reference: String, @field:PositiveOrZero val deliveryDays: Int,
    @field:NotNull val validUntil: LocalDate, @field:Size(min = 1, max = 200) @field:Valid val lines: List<QuoteLineRequest>,
)
data class AwardRequest(@field:NotNull val quoteId: UUID, @field:Size(max = 500) val justification: String? = null)

@RestController
@RequestMapping("/api/v1/purchasing/requisitions")
class RequisitionController(private val svc: RequisitionService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@Valid @RequestBody r: RequisitionRequest) = svc.create(r.reason, r.neededBy, r.lines.map { NewRequisitionLine(it.itemId, it.quantity) })
    @GetMapping suspend fun list() = svc.list()
    @PostMapping("/{id}/approve") suspend fun approve(@PathVariable id: UUID) = svc.decide(id, true)
    @PostMapping("/{id}/reject") suspend fun reject(@PathVariable id: UUID) = svc.decide(id, false)
    @PostMapping("/{id}/quotes") @ResponseStatus(HttpStatus.CREATED)
    suspend fun quote(@PathVariable id: UUID, @Valid @RequestBody r: QuoteRequest) =
        svc.addQuote(id, r.supplierId, r.reference, r.deliveryDays, r.validUntil, r.lines.map { QuoteLine(it.lineNo, it.unitCost) })
    @GetMapping("/{id}/quotes") suspend fun comparison(@PathVariable id: UUID) = svc.comparison(id)
    @PostMapping("/{id}/award") suspend fun award(@PathVariable id: UUID, @Valid @RequestBody r: AwardRequest) = svc.award(id, r.quoteId, r.justification)
}
