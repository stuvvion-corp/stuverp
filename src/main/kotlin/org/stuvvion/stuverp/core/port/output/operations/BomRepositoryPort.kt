package org.stuvvion.stuverp.core.port.output.operations

import org.stuvvion.stuverp.core.model.production.Bom
import java.util.UUID

interface BomRepositoryPort {
    suspend fun save(bom: Bom): Bom
    suspend fun findById(id: UUID, tenantId: UUID): Bom?
    suspend fun findAll(tenantId: UUID): List<Bom>
}