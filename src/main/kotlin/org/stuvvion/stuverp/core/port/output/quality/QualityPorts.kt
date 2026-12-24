package org.stuvvion.stuverp.core.port.output.quality

import org.stuvvion.stuverp.core.model.quality.Inspection
import org.stuvvion.stuverp.core.model.quality.NonConformity
import java.util.UUID

interface QualityRepositoryPort {
    suspend fun insertInspection(i: Inspection)
    suspend fun inspections(tenantId: UUID): List<Inspection>
    suspend fun insert(n: NonConformity)
    suspend fun nonConformities(tenantId: UUID): List<NonConformity>
    suspend fun nonConformity(tenantId: UUID, id: UUID): NonConformity?
    suspend fun update(n: NonConformity)
    /** ¿Queda otra no conformidad abierta sobre el lote? */
    suspend fun hasOpen(tenantId: UUID, lotId: UUID, except: UUID): Boolean
}
