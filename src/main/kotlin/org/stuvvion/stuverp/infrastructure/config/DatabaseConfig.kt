package org.stuvvion.stuverp.infrastructure.config

import io.r2dbc.pool.ConnectionPool
import io.r2dbc.pool.ConnectionPoolConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import io.r2dbc.spi.ConnectionFactory
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Lazy
import org.springframework.context.annotation.Primary
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.init.ConnectionFactoryInitializer
import org.springframework.r2dbc.connection.init.CompositeDatabasePopulator
import org.springframework.r2dbc.connection.init.ScriptUtils
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

@Configuration
class DatabaseConfig(
    // Host/puerto PRIMARY (escritura)
    @Value("\${app.db.host}") private val host: String,
    @Value("\${app.db.port:5432}") private val port: Int,

    // Host/puerto REPLICA (lectura)
    @Value("\${app.db.replica-host:postgres-replica}") private val replicaHost: String,
    @Value("\${app.db.replica-port:5432}") private val replicaPort: Int,

    @Value("\${app.db.username}") private val username: String,
    @Value("\${app.db.password}") private val password: String,
    @Value("\${app.db.master-database}") private val masterDatabase: String,
    @Value("\${app.db.pool.max-size:20}") private val poolMaxSize: Int,
    @Value("\${app.db.pool.max-idle-minutes:30}") private val maxIdleMinutes: Long,
    @Value("\${app.db.pool.initial-size:5}") private val poolInitialSize: Int,
    /**
     * `shared` (por defecto): una sola BD; el aislamiento es por columna `tenant_id` filtrada en cada consulta.
     * `database`: BD por tenant (requiere provisionamiento completo; hoy incompleto, ver docs/ERP-SEPARACION.md ERP-F-17).
     */
    @Value("\${app.db.tenant-routing:shared}") private val tenantRouting: String,
    /** Seguridad por fila en modo `shared`. El usuario de la BD debe poder crear roles (CREATEROLE) o el rol `erp_tenant` ya existir y estarle concedido. */
    @Value("\${app.db.row-security:true}") private val rowSecurity: Boolean,
) {
    private val logger = LoggerFactory.getLogger(DatabaseConfig::class.java)

    private val tenantFactories = ConcurrentHashMap<String, ConnectionFactory>()
    private val tenantReadFactories = ConcurrentHashMap<String, ConnectionFactory>()

    // ============================
    // WRITE (postgres-primary)
    // ============================

    // Solo se crea una vez — singleton interno
    private val masterFactory: ConnectionFactory by lazy {
        buildPooledFactory(host, port, masterDatabase).also {
            logger.info("Master WRITE ConnectionFactory created for database: $masterDatabase @ $host:$port")
        }
    }

    fun masterConnectionFactory(): ConnectionFactory = masterFactory

    fun tenantConnectionFactory(tenantId: String): ConnectionFactory =
        tenantFactories.getOrPut(tenantId) {
            logger.info("Creating WRITE ConnectionFactory for tenant: $tenantId @ $host:$port")
            buildPooledFactory(host, port, tenantId)
        }

    // ============================
    // READ (postgres-replica)
    // ============================

    private val masterReadFactory: ConnectionFactory by lazy {
        buildPooledFactory(replicaHost, replicaPort, masterDatabase).also {
            logger.info("Master READ ConnectionFactory created for database: $masterDatabase @ $replicaHost:$replicaPort")
        }
    }

    fun masterReadConnectionFactory(): ConnectionFactory = masterReadFactory

    fun tenantReadConnectionFactory(tenantId: String): ConnectionFactory =
        tenantReadFactories.getOrPut(tenantId) {
            logger.info("Creating READ ConnectionFactory for tenant: $tenantId @ $replicaHost:$replicaPort")
            buildPooledFactory(replicaHost, replicaPort, tenantId)
        }

    // ============================
    // EVICTION (write + read)
    // ============================

    fun evictTenantFactory(tenantId: String) {
        tenantFactories.remove(tenantId)?.let { factory ->
            if (factory is ConnectionPool) factory.dispose()
            logger.info("Evicted WRITE ConnectionFactory for tenant: $tenantId")
        }
        tenantReadFactories.remove(tenantId)?.let { factory ->
            if (factory is ConnectionPool) factory.dispose()
            logger.info("Evicted READ ConnectionFactory for tenant: $tenantId")
        }
    }

    // ============================
    // BEANS
    // ============================

    @Bean("connectionFactory")
    @Primary
    fun connectionFactory(): ConnectionFactory =
        if (!databasePerTenant()) scoped(masterFactory) else DynamicTenantConnectionFactory(
            masterFactory = masterFactory,
            tenantFactoryResolver = ::tenantConnectionFactory
        )

    @Bean("replicaConnectionFactory")
    fun replicaConnectionFactory(): ConnectionFactory =
        if (!databasePerTenant()) scoped(masterReadFactory) else DynamicTenantConnectionFactory(
            masterFactory = masterReadFactory,
            tenantFactoryResolver = ::tenantReadConnectionFactory
        )

    /** No perezoso: con `spring.main.lazy-initialization` nadie lo pediría y las tablas de RR. HH. y contabilidad no se crearían. */
    @Bean
    @Lazy(false)
    fun initializer(): ConnectionFactoryInitializer =
        ConnectionFactoryInitializer().apply {
            setConnectionFactory(masterFactory)
            val tables = ResourceDatabasePopulator(ClassPathResource("schema.sql"), ClassPathResource("hr-schema.sql"), ClassPathResource("gl-schema.sql"))
            // Bloques con cuerpo $$: no se pueden partir por ';'.
            val security = ResourceDatabasePopulator(ClassPathResource("rls.sql"), ClassPathResource("entity.sql")).apply { setSeparator(ScriptUtils.EOF_STATEMENT_SEPARATOR) }
            setDatabasePopulator(if (rowSecurity && !databasePerTenant()) CompositeDatabasePopulator(tables, security) else tables)
        }

    // ============================
    // HELPERS
    // ============================

    private fun scoped(factory: ConnectionFactory): ConnectionFactory = if (rowSecurity) TenantScopedConnectionFactory(factory) else factory

    private fun databasePerTenant(): Boolean = when (tenantRouting.lowercase()) {
        "shared" -> false
        "database" -> true
        else -> throw IllegalStateException("app.db.tenant-routing inválido: '$tenantRouting' (shared|database)")
    }

    private fun buildPooledFactory(targetHost: String, targetPort: Int, database: String): ConnectionFactory {
        val config = PostgresqlConnectionConfiguration.builder()
            .host(targetHost)
            .port(targetPort)
            .database(database)
            .username(username)
            .password(password)
            .build()

        return ConnectionPool(
            ConnectionPoolConfiguration.builder(PostgresqlConnectionFactory(config))
                .initialSize(poolInitialSize)
                .maxSize(poolMaxSize)
                .maxIdleTime(Duration.ofMinutes(maxIdleMinutes))
                .maxCreateConnectionTime(Duration.ofSeconds(10))
                .maxAcquireTime(Duration.ofSeconds(10))
                .build()
        )
    }
}