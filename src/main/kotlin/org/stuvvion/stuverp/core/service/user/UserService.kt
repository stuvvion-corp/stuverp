package org.stuvvion.stuverp.core.service.user

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.auth.User
import org.stuvvion.stuverp.core.port.input.user.ManageUserUseCase
import org.stuvvion.stuverp.core.port.output.user.UserRepositoryPort
import java.util.UUID

@Service
class UserService(
    private val userRepository: UserRepositoryPort
) : ManageUserUseCase {

    override suspend fun getUserById(id: UUID): User? {
        return userRepository.findById(id)
    }

    override suspend fun getUserByEmail(email: String): User? {
        return userRepository.findByEmail(email)
    }

    override suspend fun deactivateUser(id: UUID) {
        val user = userRepository.findById(id)
            ?: throw IllegalArgumentException("User with id $id not found")
            
        val deactivatedUser = user.copy(isActive = false)
        userRepository.save(deactivatedUser)
    }
}
