package org.stuvvion.stuverp.core.port.input.product

import org.stuvvion.stuverp.core.model.product.Product
import java.util.UUID

interface ManageProductUseCase {
    suspend fun createProduct(product: Product): Product
    suspend fun getProduct(id: UUID, tenantId: UUID): Product?
    suspend fun listProducts(tenantId: UUID): List<Product>
}