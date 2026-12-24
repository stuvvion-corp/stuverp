package org.stuvvion.stuverp.core.port.output.crm

import org.stuvvion.stuverp.core.model.crm.Activity
import org.stuvvion.stuverp.core.model.crm.Opportunity
import java.util.UUID

interface CrmRepositoryPort {
    suspend fun insert(o: Opportunity)
    suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Opportunity?
    /** Abiertas primero; máximo 1000. */
    suspend fun list(tenantId: UUID): List<Opportunity>
    /** Persiste etapa, cliente, motivo de pérdida y pedido. */
    suspend fun update(o: Opportunity)
    suspend fun addActivity(tenantId: UUID, a: Activity)
    suspend fun activities(tenantId: UUID, opportunityId: UUID): List<Activity>
    suspend fun pendingActivities(tenantId: UUID): List<Activity>
    /** false si no existe o ya estaba hecha. */
    suspend fun complete(tenantId: UUID, activityId: UUID): Boolean
}
