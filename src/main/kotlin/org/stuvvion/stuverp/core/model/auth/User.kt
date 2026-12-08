package org.stuvvion.stuverp.core.model.auth

import java.time.Instant
import java.util.UUID

data class User(
    val id: UUID? = null,
    val tenantId: UUID?,
    val username: String,
    val firstName: String,
    val lastName: String,
    val email: String,
    @field:com.fasterxml.jackson.annotation.JsonIgnore // nunca se serializa hacia clientes
    val passwordHash: String? = null,
    val emailVerified: Boolean = false,
    val isActive: Boolean = true,
    val roles: List<Role> = emptyList(),
    val createdAt: Instant = Instant.now(),
    val updatedAt: Instant? = Instant.now(),
    val lastLoginAt: Instant? = null
)