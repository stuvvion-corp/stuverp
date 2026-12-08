package org.stuvvion.stuverp.application.rest

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.provider.Provider
import org.stuvvion.stuverp.core.port.input.provider.ManageProviderUseCase
import java.util.UUID

@RestController
@RequestMapping("/api/v1/providers")
class ProviderController(
    private val manageProviderUseCase: ManageProviderUseCase
) {

    @PostMapping
    suspend fun createProvider(@RequestBody provider: Provider): ResponseEntity<Provider> {
        val created = manageProviderUseCase.createProvider(
            provider.copy(id = provider.id ?: UUID.randomUUID())
        )
        return ResponseEntity.status(HttpStatus.CREATED).body(created)
    }

    @GetMapping("/{id}")
    suspend fun getProvider(@PathVariable id: UUID): ResponseEntity<Provider> {
        val provider = manageProviderUseCase.getProvider(id)
        return if (provider != null) {
            ResponseEntity.ok(provider)
        } else {
            ResponseEntity.notFound().build()
        }
    }

    @GetMapping
    suspend fun listProviders(): ResponseEntity<List<Provider>> {
        val providers = manageProviderUseCase.listProviders()
        return ResponseEntity.ok(providers)
    }
}
