package org.stuvvion.stuverp.core.port.output.project

import org.stuvvion.stuverp.core.model.project.*
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

interface ProjectRepositoryPort {
    /** false si el código ya existe. */
    suspend fun insert(p: Project): Boolean
    suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Project?
    suspend fun list(tenantId: UUID): List<Project>
    suspend fun setStatus(tenantId: UUID, id: UUID, status: ProjectStatus)
    suspend fun costCenterExists(tenantId: UUID, id: UUID): Boolean
    suspend fun insertTask(tenantId: UUID, t: ProjectTask)
    /** Con las horas registradas. */
    suspend fun tasks(tenantId: UUID, projectId: UUID): List<ProjectTask>
    suspend fun task(tenantId: UUID, taskId: UUID): ProjectTask?
    suspend fun setTaskStatus(tenantId: UUID, taskId: UUID, status: TaskStatus)
    /** Horas de la persona ese día en todos los proyectos; serializa sus registros hasta el fin de la transacción. */
    suspend fun lockDayHours(tenantId: UUID, userId: UUID, date: LocalDate): BigDecimal
    suspend fun insertTime(tenantId: UUID, e: TimeEntry)
    suspend fun time(tenantId: UUID, projectId: UUID): List<TimeEntry>
    /** Gasto neto (cuentas de gasto) imputado al centro de costo. */
    suspend fun ledgerCost(tenantId: UUID, costCenterId: UUID): BigDecimal
}
