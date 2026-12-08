package org.stuvvion.stuverp.core.port.output.user

import org.stuvvion.stuverp.core.model.auth.User
import java.util.UUID

interface UserRepositoryPort {
    suspend fun findByEmail(email: String): User?
    suspend fun findById(id: UUID): User?
    suspend fun save(user: User): User
    suspend fun existsByEmail(email: String): Boolean
}