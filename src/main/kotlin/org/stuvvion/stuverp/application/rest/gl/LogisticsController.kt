package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.logistics.LogisticsService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class CarrierRequest(@field:NotBlank @field:Size(max = 20) val identification: String, @field:NotBlank @field:Size(max = 200) val name: String)
data class ShipmentRequest(
    @field:NotNull val carrierId: UUID, @field:Size(min = 1, max = 200) val deliveryIds: List<UUID>, @field:NotBlank @field:Size(max = 300) val destination: String,
    @field:NotNull val plannedDate: LocalDate, @field:Size(max = 10) val plate: String? = null, @field:Size(max = 120) val driver: String? = null,
    @field:PositiveOrZero val freightCost: BigDecimal = BigDecimal.ZERO,
)
data class ShipmentDateRequest(@field:NotNull val date: LocalDate)
data class ShipmentDeliveredRequest(@field:NotNull val date: LocalDate, @field:NotBlank @field:Size(max = 120) val receivedBy: String)
data class ShipmentFailedRequest(@field:NotBlank @field:Size(max = 300) val reason: String)

@RestController
@RequestMapping("/api/v1/logistics")
class LogisticsController(private val svc: LogisticsService) {
    @PostMapping("/carriers") @ResponseStatus(HttpStatus.CREATED)
    suspend fun carrier(@Valid @RequestBody r: CarrierRequest) = svc.createCarrier(r.identification, r.name)
    @GetMapping("/carriers") suspend fun carriers() = svc.carriers()
    @GetMapping("/deliveries/pending") suspend fun pending() = svc.pendingDeliveries()
    @PostMapping("/shipments") @ResponseStatus(HttpStatus.CREATED)
    suspend fun plan(@Valid @RequestBody r: ShipmentRequest) = svc.plan(r.carrierId, r.deliveryIds, r.destination, r.plannedDate, r.plate, r.driver, r.freightCost)
    @GetMapping("/shipments") suspend fun shipments() = svc.shipments()
    @PostMapping("/shipments/{id}/dispatch") suspend fun dispatch(@PathVariable id: UUID, @Valid @RequestBody r: ShipmentDateRequest) = svc.dispatch(id, r.date)
    @PostMapping("/shipments/{id}/deliver")
    suspend fun deliver(@PathVariable id: UUID, @Valid @RequestBody r: ShipmentDeliveredRequest) = svc.deliver(id, r.date, r.receivedBy)
    @PostMapping("/shipments/{id}/fail") suspend fun fail(@PathVariable id: UUID, @Valid @RequestBody r: ShipmentFailedRequest) = svc.fail(id, r.reason)
    @PostMapping("/shipments/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
}
