package org.stuvvion.stuverp.core.port.input.customer

import org.stuvvion.stuverp.core.model.customer.Customer
import java.util.UUID

interface ManageCustomerUseCase {
    suspend fun createCustomer(customer: Customer): Customer
    suspend fun getCustomer(id: UUID, tenantId: UUID): Customer?
    suspend fun listCustomers(tenantId: UUID): List<Customer>
    suspend fun updateCustomer(customer: Customer): Customer
    suspend fun deactivateCustomer(id: UUID, tenantId: UUID): Customer
}