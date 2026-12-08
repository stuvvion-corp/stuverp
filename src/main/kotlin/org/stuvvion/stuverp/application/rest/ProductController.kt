package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.product.Product
import org.stuvvion.stuverp.core.port.input.product.ManageProductUseCase
import org.stuvvion.stuverp.core.saas.currentTenantId
import java.util.UUID

@RestController
@RequestMapping("/api/v1/products")
class ProductController(
    private val manageProductUseCase: ManageProductUseCase
) {

    @PostMapping
    suspend fun createProduct(@RequestBody product: Product): ResponseEntity<Product> {
        val created = manageProductUseCase.createProduct(
            product.copy(
                id = product.id ?: UUID.randomUUID(),
                tenantId = currentTenantId()
            )
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(created)
    }

    @GetMapping("/{id}")
    suspend fun getProduct(@PathVariable id: UUID): ResponseEntity<Product> {
        val product = manageProductUseCase.getProduct(id, currentTenantId())
        return if (product != null) {
            ResponseEntity.ok(product)
        } else {
            ResponseEntity.notFound().build()
        }
    }

    @GetMapping
    suspend fun listProducts(): ResponseEntity<List<Product>> {
        val products = manageProductUseCase.listProducts(currentTenantId())
        return ResponseEntity.ok(products)
    }
}