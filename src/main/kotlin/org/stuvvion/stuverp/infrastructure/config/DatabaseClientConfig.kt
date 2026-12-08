package org.stuvvion.stuverp.infrastructure.config

import io.r2dbc.spi.ConnectionFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.r2dbc.core.R2dbcEntityTemplate
import org.springframework.r2dbc.core.DatabaseClient

/**
 * Expone los beans `readDatabaseClient` y `writeDatabaseClient` que consumen
 * los repositorios "manuales" (constructor con DatabaseClient inyectado).
 *
 * - writeDatabaseClient -> ConnectionFactory "connectionFactory" (@Primary, DatabaseConfig)
 *   enruta por tenant hacia postgres-primary.
 * - readDatabaseClient  -> ConnectionFactory "replicaConnectionFactory" (DatabaseConfig)
 *   enruta por tenant hacia postgres-replica (streaming replication, solo lectura).
 *
 * IMPORTANTE: al definir estos 2 beans DatabaseClient explícitos, Spring Boot
 * deja de autoconfigurar el bean por defecto `r2dbcEntityTemplate` (porque
 * su autoconfiguración solo actúa si NO hay ya un DatabaseClient definido).
 * Por eso lo definimos aquí a mano, para los repos "clásicos" de Spring Data
 * R2DBC (interfaces que extienden R2dbcRepository, generadas automáticamente
 * por Spring — a diferencia de los repos "manuales" de arriba).
 */
@Configuration
class DatabaseClientConfig {

    @Bean("writeDatabaseClient")
    fun writeDatabaseClient(
        @Qualifier("connectionFactory") connectionFactory: ConnectionFactory
    ): DatabaseClient = DatabaseClient.create(connectionFactory)

    @Bean("readDatabaseClient")
    fun readDatabaseClient(
        @Qualifier("replicaConnectionFactory") connectionFactory: ConnectionFactory
    ): DatabaseClient = DatabaseClient.create(connectionFactory)

    @Bean("r2dbcEntityTemplate")
    fun r2dbcEntityTemplate(
        @Qualifier("connectionFactory") connectionFactory: ConnectionFactory
    ): R2dbcEntityTemplate = R2dbcEntityTemplate(connectionFactory)
}