package org.stuvvion.stuverp.core.port.output.pos

import org.stuvvion.stuverp.core.model.pos.PosOrder
import java.util.UUID

interface PosOrderRepositoryPort {
    suspend fun save(order: PosOrder): PosOrder
    suspend fun findBySessionId(sessionId: UUID): List<PosOrder>
}