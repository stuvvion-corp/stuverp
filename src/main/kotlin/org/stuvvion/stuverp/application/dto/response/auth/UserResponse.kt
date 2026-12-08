package org.stuvvion.stuverp.application.dto.response.auth

import org.stuvvion.stuverp.core.model.auth.User
import java.time.Instant
import java.util.UUID

data class UserResponse(
    val id: UUID?,
    val email: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val emailVerified: Boolean,
    val roleIds: List<UUID>,
    val createdAt: Instant,
    val updatedAt: Instant?
) {
    companion object {
        fun from(user: User) = UserResponse(
            id = user.id,
            email = user.email,
            username = user.username,
            firstName = user.firstName,
            lastName = user.lastName,
            emailVerified = user.emailVerified,
            roleIds = user.roles.map { it.id }.toList(),
            createdAt = user.createdAt,
            updatedAt = user.updatedAt
        )
    }
}
