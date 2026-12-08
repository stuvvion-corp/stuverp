package org.stuvvion.stuverp.core.port.input.provider

import org.stuvvion.stuverp.core.model.provider.Provider
import java.util.UUID

interface ManageProviderUseCase {
    suspend fun createProvider(provider: Provider): Provider
    suspend fun getProvider(id: UUID): Provider?
    suspend fun listProviders(): List<Provider>
}
