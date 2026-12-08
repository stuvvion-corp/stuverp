package org.stuvvion.stuverp.application.mapper.enterprise

import org.stuvvion.stuverp.application.dto.request.enterprise.EnterpriseAuditLogCreateData
import org.stuvvion.stuverp.application.dto.request.enterprise.EnterpriseBackupCreateData
import org.stuvvion.stuverp.application.dto.request.enterprise.EnterpriseCreateData
import org.stuvvion.stuverp.application.dto.request.enterprise.EnterpriseMigrationCreateData
import org.stuvvion.stuverp.application.dto.response.enterprise.EnterpriseAuditLogResponse
import org.stuvvion.stuverp.application.dto.response.enterprise.EnterpriseBackupResponse
import org.stuvvion.stuverp.application.dto.response.enterprise.EnterpriseMigrationResponse
import org.stuvvion.stuverp.application.dto.response.enterprise.EnterpriseResponse

object EnterpriseMapper {

    fun toResponse(data: EnterpriseCreateData): EnterpriseResponse {
        return EnterpriseResponse(
            id = data.id,
            subdomain = data.subdomain,
            domain = data.domain,
            status = data.status,
            settings = data.settings,
            metadata = data.metadata,
            createdAt = data.createdAt,
            updatedAt = data.updatedAt,
            expiresAt = data.expiresAt
        )
    }

    fun toBackupResponse(data: EnterpriseBackupCreateData, id: String, size: Long, status: org.stuvvion.stuverp.core.enums.status.EntityStatus): EnterpriseBackupResponse {
        return EnterpriseBackupResponse(
            id = id,
            enterpriseId = data.enterpriseId,
            backupPath = data.backupPath,
            status = status,
            size = size,
            createdAt = data.createdAt
        )
    }

    fun toAuditResponse(data: EnterpriseAuditLogCreateData, id: String): EnterpriseAuditLogResponse {
        return EnterpriseAuditLogResponse(
            id = id,
            enterpriseId = data.enterpriseId,
            action = data.action,
            actorId = data.actorId,
            actorType = data.actorType,
            createdAt = data.createdAt
        )
    }

    fun toMigrationResponse(data: EnterpriseMigrationCreateData, id: String, status: org.stuvvion.stuverp.core.enums.status.OperationStatus): EnterpriseMigrationResponse {
        return EnterpriseMigrationResponse(
            id = id,
            enterpriseId = data.enterpriseId,
            version = data.version,
            status = status,
            appliedAt = System.currentTimeMillis()
        )
    }
}
