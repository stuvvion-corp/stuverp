package org.stuvvion.stuverp.application.rest.operations

import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.request.operations.BomCreateRequest
import org.stuvvion.stuverp.application.dto.request.operations.ProductionOrderCreateRequest
import org.stuvvion.stuverp.application.dto.response.product.OperationStatusResponse
import org.stuvvion.stuverp.core.model.production.BillOfMaterials
import org.stuvvion.stuverp.core.model.production.BOMComponent
import org.stuvvion.stuverp.core.model.production.ProductionOrder
import org.stuvvion.stuverp.core.model.procurement.PurchaseOrder
import org.stuvvion.stuverp.core.port.input.operations.ManageManufacturingUseCase
import org.stuvvion.stuverp.core.port.input.operations.ManageProcurementUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import java.util.UUID

@RestController
@RequestMapping("/api/v1/operations")
class OperationsController(
    private val manufacturingUseCase: ManageManufacturingUseCase,
    private val procurementUseCase: ManageProcurementUseCase
) {

    @PostMapping("/boms")
    suspend fun createBom(@Valid @RequestBody request: BomCreateRequest): ResponseEntity<BillOfMaterials> {
        val bom = BillOfMaterials(
            tenantId = currentTenantId(),
            name = request.name,
            finishedProductId = request.finishedProductId,
            components = request.components.map {
                BOMComponent(
                    rawProductId = it.rawProductId,
                    quantity = it.quantity,
                    unitOfMeasure = it.unitOfMeasure
                )
            }
        )
        val createdBom = manufacturingUseCase.createBom(bom)
        return ResponseEntity.status(HttpStatus.CREATED).body(createdBom)
    }

    @GetMapping("/boms")
    suspend fun listBoms(): ResponseEntity<List<BillOfMaterials>> =
        ResponseEntity.ok(manufacturingUseCase.listBoms(currentTenantId()))

    @GetMapping("/boms/{id}")
    suspend fun getBom(@PathVariable id: UUID): ResponseEntity<BillOfMaterials> {
        return manufacturingUseCase.getBom(id, currentTenantId())
            ?.let { ResponseEntity.ok(it) }
            ?: ResponseEntity.notFound().build()
    }

    @PostMapping("/production/orders")
    suspend fun createOrder(@Valid @RequestBody request: ProductionOrderCreateRequest): ResponseEntity<ProductionOrder> {
        val order = manufacturingUseCase.createOrder(request.bomId, request.quantity, currentTenantId())
        return ResponseEntity.status(HttpStatus.CREATED).body(order)
    }

    @PostMapping("/production/orders/{id}/start")
    suspend fun startOrder(@PathVariable id: UUID): ResponseEntity<OperationStatusResponse> {
        val success = manufacturingUseCase.startOrder(id, currentTenantId())
        return ResponseEntity.ok(OperationStatusResponse(success, if (success) "Production started" else "Could not start production"))
    }

    @PostMapping("/production/orders/{id}/complete")
    suspend fun completeOrder(@PathVariable id: UUID): ResponseEntity<OperationStatusResponse> {
        val success = manufacturingUseCase.completeOrder(id, currentTenantId())
        return ResponseEntity.ok(OperationStatusResponse(success, if (success) "Production completed" else "Could not complete production"))
    }

    @GetMapping("/production/orders")
    suspend fun listOrders(): ResponseEntity<List<ProductionOrder>> =
        ResponseEntity.ok(manufacturingUseCase.listOrders(currentTenantId()))

    @PostMapping("/procurement/orders/from-quote/{quoteId}")
    suspend fun poFromQuote(@PathVariable quoteId: UUID): ResponseEntity<PurchaseOrder> {
        val po = procurementUseCase.createPOFromQuote(quoteId, currentTenantId())
        return ResponseEntity.ok(po)
    }

    @GetMapping("/procurement/orders")
    suspend fun listPurchaseOrders(): ResponseEntity<List<PurchaseOrder>> =
        ResponseEntity.ok(procurementUseCase.listPurchaseOrders(currentTenantId()))

    /** Retirado: solo cambiaba un estado sin mover inventario ni contabilidad. La recepción real es POST /api/v1/purchasing/orders/{id}/receipts. */
    @PostMapping("/procurement/orders/{id}/receive")
    suspend fun receivePO(@PathVariable id: UUID): ResponseEntity<OperationStatusResponse> =
        ResponseEntity.status(410).body(OperationStatusResponse(false, "Endpoint retirado: use POST /api/v1/purchasing/orders/{id}/receipts"))
}
