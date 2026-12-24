package org.stuvvion.stuverp.core.service.maintenance

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.erp.ErpPermission
import org.stuvvion.stuverp.core.model.gl.GlConflictException
import org.stuvvion.stuverp.core.model.gl.GlNotFoundException
import org.stuvvion.stuverp.core.model.gl.GlValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.maintenance.*
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.maintenance.MaintenanceRepositoryPort
import org.stuvvion.stuverp.core.service.erp.ErpAccessService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class SparePart(val itemId: UUID, val quantity: BigDecimal)

private const val MAINTENANCE_EXPENSE = "5.2.6"

/**
 * Mantenimiento: equipos, planes preventivos por días y órdenes de trabajo. Las órdenes preventivas se generan de los planes vencidos;
 * al completarlas salen los repuestos de bodega (a gasto) y el plan se reprograma desde la fecha real.
 */
@Service
class MaintenanceService(
    private val access: ErpAccessService,
    private val repo: MaintenanceRepositoryPort,
    private val inventory: InventoryService,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private suspend fun log(userId: UUID, tenantId: UUID, action: String, id: UUID, after: Map<String, Any?>) =
        audit.record(HrAuditEvent(UUID.randomUUID(), tenantId, userId, action, "MAINTENANCE", id, null, after, Instant.now()))

    private fun text(value: String, max: Int, what: String): String =
        value.trim().also { if (it.isEmpty() || it.length > max) throw GlValidationException("$what obligatorio (máx. $max)") }

    suspend fun createEquipment(code: String, name: String, location: String?): Equipment {
        val a = access.require(ErpPermission.MNT_WRITE)
        val c = code.trim().uppercase()
        if (!Regex("^[A-Z0-9_-]{1,20}$").matches(c)) throw GlValidationException("código inválido (A-Z, 0-9, _-, máx. 20)")
        val e = Equipment(UUID.randomUUID(), a.tenantId, c, text(name, 200, "nombre"), location?.trim()?.takeIf { it.isNotEmpty() }?.take(150))
        return uow.inTransaction {
            if (!repo.insertEquipment(e)) throw GlConflictException("Ya existe el equipo $c")
            log(a.userId, a.tenantId, "MNT_EQUIPMENT_CREATED", e.id, mapOf("code" to c)); e
        }
    }

    suspend fun equipment(): List<Equipment> = repo.equipment(access.require(ErpPermission.MNT_READ).tenantId)

    suspend fun addPlan(equipmentId: UUID, title: String, everyDays: Int, firstDue: LocalDate): MaintenancePlan {
        val a = access.require(ErpPermission.MNT_WRITE)
        if (everyDays !in 1..3650) throw GlValidationException("la frecuencia va de 1 a 3650 días")
        val plan = MaintenancePlan(UUID.randomUUID(), equipmentId, text(title, 200, "título"), everyDays, firstDue)
        return uow.inTransaction {
            repo.findEquipment(a.tenantId, equipmentId) ?: throw GlNotFoundException("Equipo no existe")
            repo.insertPlan(a.tenantId, plan); plan
        }
    }

    suspend fun report(equipmentId: UUID, description: String, dueDate: LocalDate): WorkOrder {
        val a = access.require(ErpPermission.MNT_WRITE)
        val what = text(description, 500, "descripción")
        return uow.inTransaction {
            repo.findEquipment(a.tenantId, equipmentId) ?: throw GlNotFoundException("Equipo no existe")
            open(a.tenantId, equipmentId, null, WorkType.CORRECTIVE, what, dueDate).also { log(a.userId, a.tenantId, "MNT_ORDER_CREATED", it.id, mapOf("number" to it.number)) }
        }
    }

    /** Crea las órdenes de los planes que vencen hasta [until]; repetirlo no duplica. */
    suspend fun generate(until: LocalDate): List<WorkOrder> {
        val a = access.require(ErpPermission.MNT_WRITE)
        if (until.isAfter(LocalDate.now().plusDays(365))) throw GlValidationException("fecha demasiado lejana")
        return uow.inTransaction {
            repo.duePlans(a.tenantId, until).map { p ->
                open(a.tenantId, p.equipmentId, p.id, WorkType.PREVENTIVE, p.title, p.nextDue).also { log(a.userId, a.tenantId, "MNT_ORDER_CREATED", it.id, mapOf("number" to it.number)) }
            }
        }
    }

    suspend fun orders(): List<WorkOrder> = repo.orders(access.require(ErpPermission.MNT_READ).tenantId)

    suspend fun complete(id: UUID, date: LocalDate, warehouseId: UUID?, parts: List<SparePart>, laborCost: BigDecimal, notes: String?): WorkOrder {
        val a = access.require(ErpPermission.MNT_WRITE)
        if (date.isAfter(LocalDate.now().plusDays(1))) throw GlValidationException("la fecha de cierre no puede ser futura")
        if (laborCost.signum() < 0 || laborCost.scale() > 2) throw GlValidationException("costo de mano de obra inválido")
        if (parts.isNotEmpty() && warehouseId == null) throw GlValidationException("indique la bodega de los repuestos")
        if (parts.map { it.itemId }.toSet().size != parts.size) throw GlValidationException("repuestos repetidos")
        return uow.inTransaction {
            val o = pending(a.tenantId, id)
            val cost = parts.sortedBy { it.itemId }.map { p ->
                inventory.issue(p.itemId, warehouseId!!, p.quantity, date, "OT-${o.number}", "MAINT", "wo:$id:${p.itemId}", expenseAccountCode = MAINTENANCE_EXPENSE).totalCost.abs()
            }.fold(BigDecimal.ZERO.setScale(2)) { s, v -> s + v }
            val done = o.copy(status = WorkStatus.DONE, doneDate = date, partsCost = cost, laborCost = laborCost.setScale(2), notes = notes?.trim()?.takeIf { it.isNotEmpty() }?.take(500))
            repo.update(done)
            o.planId?.let { planId -> repo.plan(a.tenantId, planId)?.let { repo.reschedule(a.tenantId, planId, date.plusDays(it.everyDays.toLong())) } }
            log(a.userId, a.tenantId, "MNT_ORDER_DONE", id, mapOf("number" to o.number, "partsCost" to cost.toPlainString())); done
        }
    }

    suspend fun cancel(id: UUID): WorkOrder {
        val a = access.require(ErpPermission.MNT_WRITE)
        return uow.inTransaction {
            val o = pending(a.tenantId, id).copy(status = WorkStatus.CANCELLED)
            repo.update(o)
            // La preventiva anulada salta a la siguiente fecha; si no, volvería a generarse enseguida.
            o.planId?.let { planId -> repo.plan(a.tenantId, planId)?.let { repo.reschedule(a.tenantId, planId, o.dueDate.plusDays(it.everyDays.toLong())) } }
            log(a.userId, a.tenantId, "MNT_ORDER_CANCELLED", id, mapOf("number" to o.number)); o
        }
    }

    private suspend fun pending(tenantId: UUID, id: UUID): WorkOrder {
        val o = repo.order(tenantId, id, true) ?: throw GlNotFoundException("Orden de trabajo no existe")
        if (o.status != WorkStatus.OPEN) throw GlConflictException("la orden ${o.number} está ${o.status}")
        return o
    }

    private suspend fun open(tenantId: UUID, equipmentId: UUID, planId: UUID?, type: WorkType, description: String, due: LocalDate): WorkOrder {
        val z = BigDecimal.ZERO.setScale(2)
        return WorkOrder(UUID.randomUUID(), tenantId, repo.nextNumber(tenantId), equipmentId, planId, type, description, due, WorkStatus.OPEN, null, z, z, null)
            .also { repo.insertOrder(it) }
    }
}
