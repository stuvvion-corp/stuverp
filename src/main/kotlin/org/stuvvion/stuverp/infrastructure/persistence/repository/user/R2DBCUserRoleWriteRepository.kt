package org.stuvvion.stuverp.infrastructure.persistence.repository.user

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserRoleEntity
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCUserRoleWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val db: DatabaseClient
) {

    suspend fun save(entity: UserRoleEntity): UserRoleEntity {
        val id = entity.id ?: UUID.randomUUID()
        db.sql("""
            INSERT INTO user_roles(id, user_id, role_id, assigned_at, assigned_by)
            VALUES (:id, :userId, :roleId, :assignedAt, :assignedBy)
            ON CONFLICT (user_id, role_id) DO NOTHING
        """)
            .bind("id", id)
            .bind("userId", entity.userId)
            .bind("roleId", entity.roleId)
            .bind("assignedAt", entity.assignedAt ?: Instant.now())
            .run { if (entity.assignedBy == null) bindNull("assignedBy", String::class.java) else bind("assignedBy", entity.assignedBy) }
            .then().awaitSingleOrNull()
        return entity.copy(id = id)
    }

    suspend fun delete(userId: UUID, roleId: UUID) {
        db.sql("DELETE FROM user_roles WHERE user_id = :userId AND role_id = :roleId")
            .bind("userId", userId)
            .bind("roleId", roleId)
            .then().awaitSingleOrNull()
    }
}