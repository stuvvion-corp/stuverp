package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.auth.UserEntityMapper.toDomain
import org.stuvvion.stuverp.application.mapper.auth.UserEntityMapper.toEntity
import org.stuvvion.stuverp.core.model.auth.User
import org.stuvvion.stuverp.core.port.output.user.UserRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.user.R2DBCUserReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.user.R2DBCUserWriteRepository
import java.util.UUID

@Component
class UserPersistenceAdapter(
    private val writeRepo: R2DBCUserWriteRepository,
    private val readRepo: R2DBCUserReadRepository
) : UserRepositoryPort {

    override suspend fun findByEmail(email: String): User? =
        readRepo.findByEmail(email)?.toDomain()

    override suspend fun findById(id: UUID): User? =
        readRepo.findById(id)?.toDomain()

    override suspend fun save(user: User): User {
        val entity = user.toEntity()
        return writeRepo.save(entity).toDomain()
    }

    override suspend fun existsByEmail(email: String): Boolean =
        readRepo.existsByEmail(email)
}