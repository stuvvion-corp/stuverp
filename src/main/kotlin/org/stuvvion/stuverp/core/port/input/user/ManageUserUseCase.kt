package org.stuvvion.stuverp.core.port.input.user

import org.stuvvion.stuverp.core.model.auth.User
import java.util.UUID

interface ManageUserUseCase {
    suspend fun getUserById(id: UUID): User?
    suspend fun getUserByEmail(email: String): User?
    suspend fun deactivateUser(id: UUID)
}
