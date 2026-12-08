package org.stuvvion.stuverp.application.mapper.auth

import org.stuvvion.stuverp.core.model.auth.User
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserEntity
import java.util.UUID

object UserEntityMapper {

    fun UserEntity.toDomain(): User = User(
        id = this.id,
        tenantId = this.tenantId,
        username = this.username,
        firstName = this.firstName,
        lastName = this.lastName,
        email = this.email,
        passwordHash = this.passwordHash,
        emailVerified = this.emailVerified,
        isActive = this.isActive,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        lastLoginAt = this.lastLoginAt
    )

    fun User.toEntity(): UserEntity = UserEntity(
        id = this.id ?: UUID.randomUUID(),
        username = this.username,
        firstName = this.firstName,
        lastName = this.lastName,
        email = this.email,
        // La identidad y las credenciales viven en Management (ADR-006): el ERP no guarda contraseñas (ERP-F-09).
        passwordHash = null,
        emailVerified = this.emailVerified,
        isActive = this.isActive,
        tenantId = this.tenantId,
        createdAt = this.createdAt,
        updatedAt = this.updatedAt,
        lastLoginAt = this.lastLoginAt
    )
}