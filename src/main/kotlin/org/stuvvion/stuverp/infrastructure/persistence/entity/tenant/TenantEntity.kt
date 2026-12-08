package org.stuvvion.stuverp.infrastructure.persistence.entity.tenant

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("tenants")
data class TenantEntity(
    @Id
    val id: UUID,
    val name: String,
    val databaseName: String,
    val createdAt: Instant = Instant.now(),
    val isActive: Boolean = true
)