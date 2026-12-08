package org.stuvvion.stuverp.infrastructure.persistence.repository.product

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.product.Product
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.asFlow
import java.util.UUID

@Repository
class R2DBCProductReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        Product(
            id = row.get("id", UUID::class.java)!!,
            tenantId = row.get("tenant_id", UUID::class.java)!!,
            code = row.get("code", String::class.java)!!,
            name = row.get("name", String::class.java)!!,
            price = row.get("price", java.lang.Double::class.java)!! as Double,
            category = row.get("category", String::class.java)!!,
            taxRate = row.get("tax_rate", java.lang.Double::class.java)!! as Double,
            isActive = row.get("is_active", java.lang.Boolean::class.java) as? Boolean ?: true
        )
    }

    suspend fun findById(id: UUID): Product? =
        readDatabaseClient.sql("SELECT * FROM products WHERE id = :id")
            .bind("id", id).map(mapper).one().awaitSingleOrNull()

    suspend fun findAllByTenantId(tenantId: UUID): List<Product> =
        readDatabaseClient.sql("SELECT * FROM products WHERE tenant_id = :tenantId ORDER BY name")
            .bind("tenantId", tenantId).map(mapper).all().asFlow().toList()
}