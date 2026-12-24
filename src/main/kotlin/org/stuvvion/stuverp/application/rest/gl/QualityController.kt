package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.quality.Check
import org.stuvvion.stuverp.core.service.quality.QualityService
import java.math.BigDecimal
import java.util.UUID

data class CheckRequest(@field:NotBlank @field:Size(max = 150) val name: String, @field:NotNull val passed: Boolean, @field:Size(max = 300) val note: String? = null)
data class InspectionRequest(
    @field:NotNull val itemId: UUID, @field:Size(max = 60) val lotCode: String? = null, @field:NotBlank @field:Size(max = 100) val reference: String,
    @field:NotNull @field:Positive val quantity: BigDecimal, @field:Size(min = 1, max = 100) @field:Valid val checks: List<CheckRequest>,
)
data class CloseNonConformityRequest(@field:NotBlank @field:Size(max = 1000) val correctiveAction: String, val releaseLot: Boolean = false)

@RestController
@RequestMapping("/api/v1/quality")
class QualityController(private val svc: QualityService) {
    @PostMapping("/inspections") @ResponseStatus(HttpStatus.CREATED)
    suspend fun inspect(@Valid @RequestBody r: InspectionRequest) =
        svc.inspect(r.itemId, r.lotCode, r.reference, r.quantity, r.checks.map { Check(it.name, it.passed, it.note) })
    @GetMapping("/inspections") suspend fun inspections() = svc.inspections()
    @GetMapping("/nonconformities") suspend fun nonConformities() = svc.nonConformities()
    @PostMapping("/nonconformities/{id}/close")
    suspend fun close(@PathVariable id: UUID, @Valid @RequestBody r: CloseNonConformityRequest) = svc.close(id, r.correctiveAction, r.releaseLot)
}
