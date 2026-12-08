package org.stuvvion.stuverp.core.service.tenant

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.infrastructure.config.DatabaseConfig
import org.stuvvion.stuverp.infrastructure.persistence.entity.tenant.TenantEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.tenant.R2DBCTenantWriteRepository
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import java.util.UUID

@Service
class TenantProvisioningService(
    private val writeRepository: R2DBCTenantWriteRepository,
    private val databaseConfig: DatabaseConfig
) {
    private val logger = LoggerFactory.getLogger(TenantProvisioningService::class.java)

    fun provisionTenant(name: String): Mono<UUID> {
        val tenantId = UUID.randomUUID()
        val dbName = "tenant_${tenantId.toString().replace("-", "")}"

        require(name.isNotBlank()) { "Tenant name cannot be blank" }

        return createDatabase(dbName)
            .then(applySchema(dbName))
            .then(
                reactor.core.publisher.Mono.defer {
                    kotlinx.coroutines.reactor.mono {
                        writeRepository.save(
                            TenantEntity(
                                id = tenantId,
                                name = name,
                                databaseName = dbName
                            )
                        )
                    }
                }.then()
            )
            .thenReturn(tenantId)
            .doOnSuccess { logger.info("Tenant '$name' provisioned with DB '$dbName'") }
            .doOnError { logger.error("Failed to provision tenant '$name'", it) }
    }

    private fun createDatabase(dbName: String): Mono<Void> {
        val masterFactory = databaseConfig.masterConnectionFactory()

        return Mono.from(masterFactory.create())
            .flatMap { connection ->
                Flux.from(
                    connection.createStatement("CREATE DATABASE \"$dbName\"").execute()
                )
                    .flatMap { it.rowsUpdated }
                    .then()
                    .onErrorResume { e ->
                        if (e.message?.contains("already exists", ignoreCase = true) == true) {
                            logger.warn("Database '$dbName' already exists — skipping")
                            Mono.empty()
                        } else {
                            Mono.error(IllegalStateException("Failed to create database '$dbName'", e))
                        }
                    }
                    // ✅ usando flatMap en lugar de doFinally para cerrar correctamente
                    .then(Mono.from(connection.close()))
                    .onErrorResume { e ->
                        Mono.from(connection.close()).then(Mono.error(e))
                    }
            }
    }

    private fun applySchema(dbName: String): Mono<Void> {
        val tenantFactory = databaseConfig.tenantConnectionFactory(dbName)

        return Mono.from(tenantFactory.create())
            .flatMap { connection ->
                // Leer schema desde resources, no desde filesystem absoluto
                val schemaSql = this::class.java.classLoader
                    .getResourceAsStream("tenant-schema.sql")
                    ?.bufferedReader()
                    ?.readText()
                    ?: error("tenant-schema.sql not found in resources")

                Flux.from(
                    connection.createStatement(schemaSql).execute()
                )
                    .flatMap { it.rowsUpdated }
                    .then()
                    .then(Mono.from(connection.close()))
                    .onErrorResume { e ->
                        Mono.from(connection.close()).then(Mono.error(e))
                    }
            }
            .doOnSuccess { logger.info("Schema applied to '$dbName'") }
    }
}