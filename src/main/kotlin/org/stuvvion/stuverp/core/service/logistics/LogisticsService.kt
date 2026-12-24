package org.stuvvion.stuverp.core.service.logistics

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.logistics.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.logistics.LogisticsRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Logística: agrupa entregas de venta en envíos con transportista y sigue su estado. No mueve inventario (lo hace la entrega) ni contabiliza
 * el flete (llega como factura del transportista por compras). La guía de remisión electrónica pertenece a facturación.
 */
@Service
class LogisticsService(
    private val access: ErpAccessService,
    private val repo: LogisticsRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "LOGISTICS", id, null, after, Instant.now()))

    private fun optional(value: String?, max: Int): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.take(max)

    suspend fun createCarrier(identification: String, name: String): Carrier {
        val a = access.require(ErpPermission.LOG_WRITE)
        val doc = identification.trim()
        if (!Regex("^[A-Za-z0-9-]{5,20}$").matches(doc)) throw GlValidationException("identificación del transportista inválida")
        val c = Carrier(UUID.randomUUID(), a.tenantId, doc, name.trim().also { if (it.isEmpty() || it.length > 200) throw GlValidationException("nombre obligatorio (máx. 200)") })
        return uow.inTransaction {
            if (!repo.insertCarrier(c)) throw GlConflictException("Ya existe el transportista $doc")
            log(a.userId, a.tenantId, "LOG_CARRIER_CREATED", c.id, mapOf("name" to c.name)); c
        }
    }

    suspend fun carriers(): List<Carrier> = repo.carriers(access.require(ErpPermission.LOG_READ).tenantId)
    suspend fun pendingDeliveries(): List<PendingDelivery> = repo.pendingDeliveries(access.require(ErpPermission.LOG_READ).tenantId)
    suspend fun shipments(): List<Shipment> = repo.list(access.require(ErpPermission.LOG_READ).tenantId)

    suspend fun plan(carrierId: UUID, deliveryIds: List<UUID>, destination: String, plannedDate: LocalDate, plate: String?, driver: String?, freightCost: BigDecimal): Shipment {
        val a = access.require(ErpPermission.LOG_WRITE)
        val ids = deliveryIds.distinct()
        if (ids.isEmpty() || ids.size > 200) throw GlValidationException("el envío lleva de 1 a 200 entregas")
        val to = destination.trim()
        if (to.isEmpty() || to.length > 300) throw GlValidationException("destino obligatorio (máx. 300)")
        if (freightCost.signum() < 0 || freightCost.scale() > 2) throw GlValidationException("flete inválido")
        return uow.inTransaction {
            repo.carrier(a.tenantId, carrierId) ?: throw GlNotFoundException("Transportista no existe")
            ids.forEach { if (!repo.deliveryExists(a.tenantId, it)) throw GlNotFoundException("Entrega $it no existe") }
            val s = Shipment(UUID.randomUUID(), a.tenantId, repo.nextNumber(a.tenantId), carrierId, optional(plate, 10)?.uppercase(), optional(driver, 120), to,
                plannedDate, freightCost.setScale(2), ShipmentStatus.PLANNED, ids.sorted(), null, null, null, null)
            if (!repo.insert(s)) throw GlConflictException("alguna entrega ya va en otro envío")
            log(a.userId, a.tenantId, "LOG_SHIPMENT_PLANNED", s.id, mapOf("number" to s.number)); s
        }
    }

    suspend fun dispatch(id: UUID, date: LocalDate): Shipment = move(id, ShipmentStatus.PLANNED, "LOG_SHIPMENT_DISPATCHED", false) {
        it.copy(status = ShipmentStatus.DISPATCHED, dispatchedDate = date)
    }

    suspend fun deliver(id: UUID, date: LocalDate, receivedBy: String): Shipment {
        val who = optional(receivedBy, 120) ?: throw GlValidationException("indique quién recibió")
        return move(id, ShipmentStatus.DISPATCHED, "LOG_SHIPMENT_DELIVERED", false) {
            if (date.isBefore(it.dispatchedDate)) throw GlValidationException("la entrega no puede ser anterior al despacho")
            it.copy(status = ShipmentStatus.DELIVERED, deliveredDate = date, receivedBy = who)
        }
    }

    /** No se pudo entregar: las entregas vuelven a pendientes para reprogramarlas. */
    suspend fun fail(id: UUID, reason: String): Shipment {
        val why = optional(reason, 300) ?: throw GlValidationException("indique el motivo")
        return move(id, ShipmentStatus.DISPATCHED, "LOG_SHIPMENT_FAILED", true) { it.copy(status = ShipmentStatus.FAILED, note = why) }
    }

    suspend fun cancel(id: UUID): Shipment = move(id, ShipmentStatus.PLANNED, "LOG_SHIPMENT_CANCELLED", true) { it.copy(status = ShipmentStatus.CANCELLED) }

    private suspend fun move(id: UUID, from: ShipmentStatus, action: String, release: Boolean, change: (Shipment) -> Shipment): Shipment {
        val a = access.require(ErpPermission.LOG_WRITE)
        return uow.inTransaction {
            val s = repo.find(a.tenantId, id) ?: throw GlNotFoundException("Envío no existe")
            if (s.status != from) throw GlConflictException("el envío ${s.number} está ${s.status}")
            change(s).also { repo.update(it, release); log(a.userId, a.tenantId, action, id, mapOf("number" to it.number)) }
        }
    }
}
