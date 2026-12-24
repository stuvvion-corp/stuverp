package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.crm.ActivityType
import org.stuvvion.stuverp.core.model.crm.Stage
import org.stuvvion.stuverp.core.service.crm.CrmService
import org.stuvvion.stuverp.core.service.crm.NewOpportunity
import org.stuvvion.stuverp.core.service.sales.NewSoLine
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class OpportunityRequest(
    @field:NotBlank @field:Size(max = 200) val title: String, val customerId: UUID? = null, @field:Size(max = 150) val contactName: String? = null,
    @field:Email @field:Size(max = 150) val contactEmail: String? = null, @field:Size(max = 30) val contactPhone: String? = null,
    @field:NotNull @field:PositiveOrZero val amount: BigDecimal, val expectedClose: LocalDate? = null,
)
data class StageRequest(@field:NotNull val stage: Stage, @field:Size(max = 300) val lostReason: String? = null)
data class ActivityRequest(@field:NotNull val type: ActivityType, @field:NotBlank @field:Size(max = 1000) val note: String, val dueDate: LocalDate? = null)
data class CrmQuoteLine(
    @field:NotNull val itemId: UUID, @field:NotNull @field:Positive val quantity: BigDecimal, @field:NotNull @field:PositiveOrZero val unitPrice: BigDecimal,
    @field:PositiveOrZero val discountPct: BigDecimal = BigDecimal.ZERO, @field:NotNull @field:PositiveOrZero val vatRate: BigDecimal,
)
data class CrmQuoteRequest(val customerId: UUID? = null, @field:NotNull val validUntil: LocalDate, @field:Size(min = 1, max = 200) @field:Valid val lines: List<CrmQuoteLine>)

@RestController
@RequestMapping("/api/v1/crm")
class CrmController(private val crm: CrmService) {
    @PostMapping("/opportunities") @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@Valid @RequestBody r: OpportunityRequest) =
        crm.create(NewOpportunity(r.title, r.customerId, r.contactName, r.contactEmail, r.contactPhone, r.amount, r.expectedClose))
    @GetMapping("/opportunities") suspend fun list() = crm.list()
    @PutMapping("/opportunities/{id}/stage") suspend fun stage(@PathVariable id: UUID, @Valid @RequestBody r: StageRequest) = crm.move(id, r.stage, r.lostReason)
    @PostMapping("/opportunities/{id}/activities") @ResponseStatus(HttpStatus.CREATED)
    suspend fun activity(@PathVariable id: UUID, @Valid @RequestBody r: ActivityRequest) = crm.addActivity(id, r.type, r.note, r.dueDate)
    @GetMapping("/opportunities/{id}/activities") suspend fun activities(@PathVariable id: UUID) = crm.activities(id)
    @PostMapping("/activities/{id}/done") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun done(@PathVariable id: UUID) = crm.complete(id)
    @PostMapping("/opportunities/{id}/quote") @ResponseStatus(HttpStatus.CREATED)
    suspend fun quote(@PathVariable id: UUID, @Valid @RequestBody r: CrmQuoteRequest) =
        crm.quote(id, r.customerId, r.validUntil, r.lines.map { NewSoLine(it.itemId, it.quantity, it.unitPrice, it.discountPct, it.vatRate) })
    @GetMapping("/pipeline") suspend fun pipeline() = crm.pipeline()
    @GetMapping("/follow-ups") suspend fun followUps() = crm.followUps()
}
