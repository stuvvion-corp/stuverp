package org.stuvvion.stuverp.infrastructure.persistence.repository.user

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.user.UserEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCUserReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        UserEntity(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java),
            username = row.get("username", String::class.java)!!,
            firstName = row.get("first_name", String::class.java)!!,
            lastName = row.get("last_name", String::class.java)!!,
            email = row.get("email", String::class.java)!!,
            passwordHash = row.get("password_hash", String::class.java),
            emailVerified = row.get("email_verified", java.lang.Boolean::class.java)!! as Boolean,
            isActive = row.get("is_active", java.lang.Boolean::class.java)!! as Boolean,
            createdAt = row.get("created_at", Instant::class.java)!!,
            updatedAt = row.get("updated_at", Instant::class.java),
            lastLoginAt = row.get("last_login_at", Instant::class.java)
        )
    }

    suspend fun findById(id: UUID): UserEntity? =
        readDatabaseClient.sql("SELECT * FROM users WHERE id = :id")
            .bind("id", id).map(mapper).one().awaitSingleOrNull()

    suspend fun findByEmail(email: String): UserEntity? =
        readDatabaseClient.sql("SELECT * FROM users WHERE email = :email")
            .bind("email", email).map(mapper).one().awaitSingleOrNull()

    suspend fun existsByEmail(email: String): Boolean {
        val count = readDatabaseClient.sql("SELECT count(id) as c FROM users WHERE email = :email")
            .bind("email", email)
            .map { row, _ -> row.get("c", java.lang.Long::class.java)!! as Long }
            .one().awaitSingleOrNull()
        return (count ?: 0) > 0
    }

    suspend fun countAll(): Long =
        readDatabaseClient.sql("SELECT COUNT(id) AS c FROM users WHERE is_active = true")
            .map { row, _ -> row.get("c", Long::class.java) ?: 0L }
            .one().awaitSingleOrNull() ?: 0L

    suspend fun countByTenantId(tenantId: UUID): Long {
        val count = readDatabaseClient.sql("SELECT count(id) as c FROM users WHERE tenant_id = :tenantId AND is_active = true")
            .bind("tenantId", tenantId)
            .map { row, _ -> row.get("c", java.lang.Long::class.java)!! as Long }
            .one().awaitSingleOrNull()
        return count ?: 0
    }
}