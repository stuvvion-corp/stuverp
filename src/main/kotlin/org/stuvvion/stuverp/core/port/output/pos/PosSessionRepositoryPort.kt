package org.stuvvion.stuverp.core.port.output.pos

import org.stuvvion.stuverp.core.model.pos.PosSession
import java.util.UUID

interface PosSessionRepositoryPort {
    suspend fun save(session: PosSession): PosSession
    suspend fun findById(id: UUID): PosSession?
}