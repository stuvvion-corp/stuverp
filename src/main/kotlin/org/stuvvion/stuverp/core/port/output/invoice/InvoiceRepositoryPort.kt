package org.stuvvion.stuverp.core.port.output.invoice

import kotlinx.coroutines.flow.Flow
import org.stuvvion.stuverp.core.model.invoice.Invoice
import java.time.Instant
import java.util.UUID

interface InvoiceRepositoryPort {
    suspend fun save(invoice: Invoice): Invoice
    suspend fun findById(id: UUID): Invoice?
    suspend fun existsById(id: UUID): Boolean
    suspend fun deleteById(id: UUID)
    fun findAll(): Flow<Invoice>
    fun findAllPaged(page: Int, size: Int): Flow<Invoice>
    fun findByDateRange(start: Instant, end: Instant): Flow<Invoice>
    fun findByCustomerName(name: String): Flow<Invoice>
}