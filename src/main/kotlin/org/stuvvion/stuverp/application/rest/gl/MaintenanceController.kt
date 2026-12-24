package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.maintenance.MaintenanceService
import org.stuvvion.stuverp.core.service.maintenance.SparePart
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class EquipmentRequest(@field:NotBlank @field:Size(max = 20) val code: String, @field:NotBlank @field:Size(max = 200) val name: String, @field:Size(max = 150) val location: String? = null)
data class PlanRequest(@field:NotBlank @field:Size(max = 200) val title: String, @field:Positive val everyDays: Int, @field:NotNull val firstDue: LocalDate)
data class FaultRequest(@field:NotNull val equipmentId: UUID, @field:NotBlank @field:Size(max = 500) val description: String, @field:NotNull val dueDate: LocalDate)
data class SparePartRequest(@field:NotNull val itemId: UUID, @field:NotNull @field:Positive val quantity: BigDecimal)
data class WorkDoneRequest(
    @field:NotNull val date: LocalDate, val warehouseId: UUID? = null, @field:Size(max = 100) @field:Valid val parts: List<SparePartRequest> = emptyList(),
    @field:PositiveOrZero val laborCost: BigDecimal = BigDecimal.ZERO, @field:Size(max = 500) val notes: String? = null,
)

@RestController
@RequestMapping("/api/v1/maintenance")
class MaintenanceController(private val svc: MaintenanceService) {
    @PostMapping("/equipment") @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@Valid @RequestBody r: EquipmentRequest) = svc.createEquipment(r.code, r.name, r.location)
    @GetMapping("/equipment") suspend fun equipment() = svc.equipment()
    @PostMapping("/equipment/{id}/plans") @ResponseStatus(HttpStatus.CREATED)
    suspend fun plan(@PathVariable id: UUID, @Valid @RequestBody r: PlanRequest) = svc.addPlan(id, r.title, r.everyDays, r.firstDue)
    @PostMapping("/work-orders") @ResponseStatus(HttpStatus.CREATED)
    suspend fun report(@Valid @RequestBody r: FaultRequest) = svc.report(r.equipmentId, r.description, r.dueDate)
    @PostMapping("/work-orders/generate") suspend fun generate(@RequestParam until: LocalDate) = svc.generate(until)
    @GetMapping("/work-orders") suspend fun orders() = svc.orders()
    @PostMapping("/work-orders/{id}/complete")
    suspend fun complete(@PathVariable id: UUID, @Valid @RequestBody r: WorkDoneRequest) =
        svc.complete(id, r.date, r.warehouseId, r.parts.map { SparePart(it.itemId, it.quantity) }, r.laborCost, r.notes)
    @PostMapping("/work-orders/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
}
