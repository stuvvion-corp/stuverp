package org.stuvvion.stuverp.core.port.output.erp

import org.stuvvion.stuverp.core.model.erp.ErpRole
import org.stuvvion.stuverp.core.model.erp.ErpRoleGrant
import java.util.UUID

interface ErpRoleGrantPort {
    suspend fun rolesOf(tenantId: UUID, userId: UUID): Set<ErpRole>
    suspend fun list(tenantId: UUID): List<ErpRoleGrant>
    suspend fun grant(g: ErpRoleGrant): Boolean
    suspend fun revoke(tenantId: UUID, userId: UUID, role: ErpRole): Boolean
}
