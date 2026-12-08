package org.stuvvion.stuverp.infrastructure.persistence.repository.user

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserEntity
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCUserWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: UserEntity): UserEntity {
        val id = entity.id
        val tenantId: UUID? = entity.tenantId
        val updatedAt: Instant? = entity.updatedAt
        val lastLoginAt: Instant? = entity.lastLoginAt

        writeDatabaseClient.sql(
            """
            INSERT INTO users(id, tenant_id, username, first_name, last_name, email, password_hash,
                email_verified, is_active, created_at, updated_at, last_login_at)
            VALUES (:id, :tenantId, :username, :firstName, :lastName, :email, :passwordHash,
                :emailVerified, :isActive, :createdAt, :updatedAt, :lastLoginAt)
            ON CONFLICT (id) DO UPDATE SET
                tenant_id = EXCLUDED.tenant_id,
                username = EXCLUDED.username,
                first_name = EXCLUDED.first_name,
                last_name = EXCLUDED.last_name,
                email = EXCLUDED.email,
                password_hash = EXCLUDED.password_hash,
                email_verified = EXCLUDED.email_verified,
                is_active = EXCLUDED.is_active,
                updated_at = EXCLUDED.updated_at,
                last_login_at = EXCLUDED.last_login_at
            """
        )
            .bind("id", id)
            .run { if (tenantId == null) bindNull("tenantId", UUID::class.java) else bind("tenantId", tenantId) }
            .bind("username", entity.username)
            .bind("firstName", entity.firstName)
            .bind("lastName", entity.lastName)
            .bind("email", entity.email)
            .run {
                if (entity.passwordHash == null) bindNull("passwordHash", String::class.java)
                else bind("passwordHash", entity.passwordHash)
            }
            .bind("emailVerified", entity.emailVerified)
            .bind("isActive", entity.isActive)
            .bind("createdAt", entity.createdAt)
            .run { if (updatedAt == null) bindNull("updatedAt", Instant::class.java) else bind("updatedAt", updatedAt) }
            .run { if (lastLoginAt == null) bindNull("lastLoginAt", Instant::class.java) else bind("lastLoginAt", lastLoginAt) }
            .then()
            .awaitSingleOrNull()

        return entity.copy(id = id)
    }
}