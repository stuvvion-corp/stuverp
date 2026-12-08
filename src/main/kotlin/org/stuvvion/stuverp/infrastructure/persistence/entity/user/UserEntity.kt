package org.stuvvion.stuverp.infrastructure.persistence.entity.user

import org.springframework.data.annotation.Id
import org.springframework.data.relational.core.mapping.Column
import org.springframework.data.relational.core.mapping.Table
import org.stuvvion.stuverp.core.model.auth.User
import java.time.Instant
import java.util.UUID

@Table("users")
data class UserEntity(
    @Id val id: UUID = UUID.randomUUID(),
    @Column("tenant_id") val tenantId: UUID?,
    val username: String,
    @Column("first_name") val firstName: String,
    @Column("last_name") val lastName: String,
    val email: String,
    @Column("password_hash") val passwordHash: String?,
    @Column("email_verified") val emailVerified: Boolean = false,
    @Column("is_active") val isActive: Boolean = true,
    @Column("created_at") val createdAt: Instant = Instant.now(),
    @Column("updated_at") val updatedAt: Instant? = null,
    @Column("last_login_at") val lastLoginAt: Instant? = null
) {
    fun toDomain() = User(
        id = id,
        tenantId = tenantId,
        username = username,
        firstName = firstName,
        lastName = lastName,
        email = email,
        passwordHash = passwordHash,
        emailVerified = emailVerified,
        isActive = isActive,
        roles = emptyList(),
        createdAt = createdAt,
        updatedAt = updatedAt,
        lastLoginAt = lastLoginAt
    )

    companion object {
        fun fromDomain(d: User) = UserEntity(
            id = d.id ?: UUID.randomUUID(),
            tenantId = d.tenantId,
            username = d.username,
            firstName = d.firstName,
            lastName = d.lastName,
            email = d.email,
            passwordHash = d.passwordHash,
            emailVerified = d.emailVerified,
            isActive = d.isActive,
            createdAt = d.createdAt,
            updatedAt = d.updatedAt,
            lastLoginAt = d.lastLoginAt
        )
    }
}