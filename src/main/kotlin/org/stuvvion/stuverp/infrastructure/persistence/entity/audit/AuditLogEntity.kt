package org.stuvvion.stuverp.infrastructure.persistence.entity.audit

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("audit_logs")
data class AuditLogEntity(
    @Id val id: UUID,
    @Column("tenant_id")
    val tenantId: UUID,
    @Column("user_id")
    val userId: UUID,
    val action: String,
    @Column("resource_type")
    val resourceType: String,
    @Column("resource_id")
    val resourceId: String?,
    val details: String?,
    @Column("ip_address")
    val ipAddress: String?,
    @Column("created_at")
    val createdAt: Instant = Instant.now()
)