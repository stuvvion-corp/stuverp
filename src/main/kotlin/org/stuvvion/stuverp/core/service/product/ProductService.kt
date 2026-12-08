package org.stuvvion.stuverp.core.service.product

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.product.Product
import org.stuvvion.stuverp.core.port.input.product.ManageProductUseCase
import org.stuvvion.stuverp.infrastructure.persistence.repository.product.R2DBCProductReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.product.R2DBCProductWriteRepository
import java.util.UUID

@Service
class ProductService(
    private val writeRepository: R2DBCProductWriteRepository,
    private val readRepository: R2DBCProductReadRepository
) : ManageProductUseCase {

    override suspend fun createProduct(product: Product): Product {
        return writeRepository.save(product)
    }

    override suspend fun getProduct(id: UUID, tenantId: UUID): Product? {
        val product = readRepository.findById(id) ?: return null
        return if (product.tenantId == tenantId) product else null
    }

    override suspend fun listProducts(tenantId: UUID): List<Product> {
        return readRepository.findAllByTenantId(tenantId)
    }
}