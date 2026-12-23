package org.stuvvion.stuverp.core.port.output.org

import org.stuvvion.stuverp.core.model.org.Branch
import org.stuvvion.stuverp.core.model.org.LegalEntity
import java.util.UUID

interface OrgRepositoryPort {
    /** false si ya existe el código o la identificación tributaria dentro del tenant. */
    suspend fun insertEntity(e: LegalEntity): Boolean
    suspend fun entity(tenantId: UUID, id: UUID): LegalEntity?
    suspend fun entities(tenantId: UUID): List<LegalEntity>
    suspend fun setEntityActive(tenantId: UUID, id: UUID, active: Boolean)
    suspend fun insertBranch(b: Branch): Boolean
    suspend fun branches(tenantId: UUID, legalEntityId: UUID): List<Branch>
}
