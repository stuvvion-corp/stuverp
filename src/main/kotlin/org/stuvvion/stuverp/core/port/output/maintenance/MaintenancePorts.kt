package org.stuvvion.stuverp.core.port.output.maintenance

import org.stuvvion.stuverp.core.model.maintenance.*
import java.time.LocalDate
import java.util.UUID

interface MaintenanceRepositoryPort {
    /** false si el código ya existe. */
    suspend fun insertEquipment(e: Equipment): Boolean
    suspend fun equipment(tenantId: UUID): List<Equipment>
    suspend fun findEquipment(tenantId: UUID, id: UUID): Equipment?
    suspend fun insertPlan(tenantId: UUID, p: MaintenancePlan)
    /** Planes vencidos a [until] sin una orden abierta, bloqueados hasta el fin de la transacción. */
    suspend fun duePlans(tenantId: UUID, until: LocalDate): List<MaintenancePlan>
    suspend fun plan(tenantId: UUID, id: UUID): MaintenancePlan?
    suspend fun reschedule(tenantId: UUID, planId: UUID, nextDue: LocalDate)
    suspend fun nextNumber(tenantId: UUID): Long
    suspend fun insertOrder(o: WorkOrder)
    suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): WorkOrder?
    suspend fun orders(tenantId: UUID): List<WorkOrder>
    suspend fun update(o: WorkOrder)
}
