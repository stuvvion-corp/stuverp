package org.stuvvion.stuverp.infrastructure.persistence.repository.product

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.product.Product
import kotlinx.coroutines.reactor.awaitSingleOrNull

@Repository
class R2DBCProductWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(product: Product): Product {
        writeDatabaseClient.sql(
            """
            INSERT INTO products(id, tenant_id, code, name, price, category, tax_rate, is_active)
            VALUES (:id, :tenantId, :code, :name, :price, :category, :taxRate, :isActive)
            ON CONFLICT (id) DO UPDATE SET
                code = EXCLUDED.code, name = EXCLUDED.name, price = EXCLUDED.price,
                category = EXCLUDED.category, tax_rate = EXCLUDED.tax_rate, is_active = EXCLUDED.is_active
            """
        )
            .bind("id", product.id)
            .bind("tenantId", product.tenantId)
            .bind("code", product.code)
            .bind("name", product.name)
            .bind("price", product.price)
            .bind("category", product.category)
            .bind("taxRate", product.taxRate)
            .bind("isActive", product.isActive)
            .then()
            .awaitSingleOrNull()
        return product
    }
}