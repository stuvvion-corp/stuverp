package org.stuvvion.stuverp.infrastructure.persistence.adapters

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Sort
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.application.mapper.invoice.InvoiceMapper
import org.stuvvion.stuverp.core.model.invoice.Invoice
import org.stuvvion.stuverp.core.port.output.invoice.InvoiceRepositoryPort
import org.stuvvion.stuverp.infrastructure.persistence.repository.invoice.R2DBCInvoiceLineItemWriteRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.invoice.R2DBCInvoiceReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.invoice.R2DBCInvoiceWriteRepository
import java.time.Instant
import java.util.UUID

@Component
class InvoicePersistenceAdapter(
    private val writeRepository: R2DBCInvoiceWriteRepository,
    private val readRepository: R2DBCInvoiceReadRepository,
    private val lineItemWriteRepository: R2DBCInvoiceLineItemWriteRepository
) : InvoiceRepositoryPort {

    override suspend fun save(invoice: Invoice): Invoice {
        val entity = InvoiceMapper.toEntity(invoice)
        writeRepository.save(entity)
        val lineItemEntities = InvoiceMapper.toLineItemEntities(invoice.id, invoice)
        lineItemWriteRepository.saveAll(invoice.id, lineItemEntities)
        return invoice
    }

    override suspend fun findById(id: UUID): Invoice? {
        val entity = readRepository.findById(id) ?: return null
        return InvoiceMapper.toDomain(entity, emptyList())
    }

    override fun findAll(): Flow<Invoice> =
        readRepository.findAll().map { InvoiceMapper.toDomain(it, emptyList()) }

    override fun findAllPaged(page: Int, size: Int): Flow<Invoice> {
        val pageable = PageRequest.of(page, size, Sort.by("created_at").descending())
        return readRepository.findAllBy(pageable).map { InvoiceMapper.toDomain(it, emptyList()) }
    }

    override fun findByDateRange(start: Instant, end: Instant): Flow<Invoice> =
        readRepository.findAllByCreatedAtBetween(start, end)
            .map { InvoiceMapper.toDomain(it, emptyList()) }

    override fun findByCustomerName(name: String): Flow<Invoice> =
        readRepository.findAllByCustomerNameContainingIgnoreCase(name)
            .map { InvoiceMapper.toDomain(it, emptyList()) }

    override suspend fun existsById(id: UUID): Boolean =
        readRepository.existsById(id)

    override suspend fun deleteById(id: UUID) {
        lineItemWriteRepository.deleteByInvoiceId(id)
        writeRepository.deleteById(id)
    }
}