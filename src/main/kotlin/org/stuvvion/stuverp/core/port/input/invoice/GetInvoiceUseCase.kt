package org.stuvvion.stuverp.core.port.input.invoice

import kotlinx.coroutines.flow.Flow
import org.stuvvion.stuverp.core.model.invoice.Invoice
import java.time.Instant
import java.util.UUID

interface GetInvoiceUseCase {
    suspend fun findById(id: UUID): Invoice
    fun findAllPaged(page: Int, size: Int): Flow<Invoice>
    fun findByDateRange(start: Instant, end: Instant): Flow<Invoice>
}