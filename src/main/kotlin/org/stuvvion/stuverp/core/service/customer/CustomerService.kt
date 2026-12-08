package org.stuvvion.stuverp.core.service.customer

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.customer.Customer
import org.stuvvion.stuverp.core.port.input.customer.ManageCustomerUseCase
import org.stuvvion.stuverp.infrastructure.persistence.repository.customer.R2DBCCustomerReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.customer.R2DBCCustomerWriteRepository
import java.util.UUID

@Service
class CustomerService(
    private val writeRepository: R2DBCCustomerWriteRepository,
    private val readRepository: R2DBCCustomerReadRepository
) : ManageCustomerUseCase {

    override suspend fun createCustomer(customer: Customer): Customer {
        return writeRepository.save(customer)
    }

    override suspend fun getCustomer(id: UUID, tenantId: UUID): Customer? {
        val customer = readRepository.findById(id) ?: return null
        return if (customer.tenantId == tenantId) customer else null
    }

    override suspend fun listCustomers(tenantId: UUID): List<Customer> {
        return readRepository.findAllByTenantId(tenantId)
    }

    override suspend fun updateCustomer(customer: Customer): Customer {
        return writeRepository.save(customer)
    }

    override suspend fun deactivateCustomer(id: UUID, tenantId: UUID): Customer {
        val existing = getCustomer(id, tenantId)
            ?: throw IllegalArgumentException("Customer not found for tenant: $id")
        return writeRepository.save(existing.copy(isActive = false))
    }
}