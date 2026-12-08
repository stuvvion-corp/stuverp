package org.stuvvion.stuverp.application.dto.response.auth

import org.stuvvion.stuverp.core.model.auth.User
import java.time.Instant
import java.util.UUID

data class UserDetailDto(
    val id: UUID?,
    val email: String,
    val username: String,
    val firstName: String,
    val lastName: String,
    val isActive: Boolean,
    val emailVerified: Boolean,
    val roleIds: List<UUID>,
    val createdAt: Instant
) {
    companion object {
        fun from(user: User) = UserDetailDto(
            id = user.id,
            email = user.email,
            username = user.username,
            firstName = user.firstName,
            lastName = user.lastName,
            isActive = user.isActive,
            emailVerified = user.emailVerified,
            roleIds = user.roles.map { it.id }.toList(),
            createdAt = user.createdAt
        )
    }
}
