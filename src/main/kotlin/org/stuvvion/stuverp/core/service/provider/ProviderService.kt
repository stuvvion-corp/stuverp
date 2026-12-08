package org.stuvvion.stuverp.core.service.provider

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.provider.Provider
import org.stuvvion.stuverp.core.port.input.provider.ManageProviderUseCase
import org.stuvvion.stuverp.infrastructure.persistence.repository.provider.R2DBCProviderReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.provider.R2DBCProviderWriteRepository
import java.util.UUID

@Service
class ProviderService(
    private val writeRepository: R2DBCProviderWriteRepository,
    private val readRepository: R2DBCProviderReadRepository
) : ManageProviderUseCase {

    override suspend fun createProvider(provider: Provider): Provider {
        return writeRepository.save(provider)
    }

    override suspend fun getProvider(id: UUID): Provider? {
        return readRepository.findById(id)
    }

    override suspend fun listProviders(): List<Provider> {
        return readRepository.findAll()
    }
}
