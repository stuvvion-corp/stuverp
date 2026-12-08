package org.stuvvion.stuverp.infrastructure.persistence.repository.tenant

import kotlinx.coroutines.reactive.asFlow
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.tenant.TenantEntity
import kotlinx.coroutines.reactor.awaitSingleOrNull
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCTenantReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        TenantEntity(
            id = row.get("id", UUID::class.java)!!,
            name = row.get("name", String::class.java)!!,
            databaseName = row.get("database_name", String::class.java)!!,
            createdAt = row.get("created_at", Instant::class.java)!!,
            isActive = row.get("is_active", java.lang.Boolean::class.java)!! as Boolean
        )
    }

    suspend fun findById(id: UUID): TenantEntity? {
        return readDatabaseClient.sql("SELECT * FROM tenants WHERE id = :id")
            .bind("id", id)
            .map(mapper)
            .one()
            .awaitSingleOrNull()
    }

    suspend fun findCurrent(): TenantEntity? =
        readDatabaseClient.sql("SELECT * FROM tenants WHERE is_active = true LIMIT 1")
            .map(mapper)
            .one()
            .awaitSingleOrNull()

    suspend fun findByDatabaseName(databaseName: String): TenantEntity? {
        return readDatabaseClient.sql("SELECT * FROM tenants WHERE database_name = :databaseName")
            .bind("databaseName", databaseName)
            .map(mapper)
            .one()
            .awaitSingleOrNull()
    }

    suspend fun existsById(id: UUID): Boolean {
        val count = readDatabaseClient.sql("SELECT count(id) as c FROM tenants WHERE id = :id")
            .bind("id", id)
            .map { row, _ -> row.get("c", java.lang.Long::class.java)!! as Long }
            .one()
            .awaitSingleOrNull()
        return (count ?: 0) > 0
    }

    fun findAll(): kotlinx.coroutines.flow.Flow<TenantEntity> {
        return readDatabaseClient.sql("SELECT * FROM tenants ORDER BY created_at DESC")
            .map(mapper)
            .all()
            .asFlow()
    }

    fun findAllActive(): kotlinx.coroutines.flow.Flow<TenantEntity> {
        return readDatabaseClient.sql("SELECT * FROM tenants WHERE is_active = true ORDER BY created_at DESC")
            .map(mapper)
            .all()
            .asFlow()
    }
}
