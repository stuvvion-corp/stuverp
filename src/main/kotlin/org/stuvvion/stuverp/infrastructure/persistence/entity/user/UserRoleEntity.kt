package org.stuvvion.stuverp.infrastructure.persistence.entity.user

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import java.time.Instant
import java.util.UUID

@Table("user_roles")
data class UserRoleEntity(
    @Id val id: UUID? = null,
    @Column("user_id") val userId: UUID,
    @Column("role_id") val roleId: UUID,
    val assignedAt: Instant = Instant.now(),
    val assignedBy: String? = null
)