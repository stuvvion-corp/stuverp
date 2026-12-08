package org.stuvvion.stuverp.core.service

import kotlinx.coroutines.flow.Flow
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.stuvvion.stuverp.core.model.invoice.Invoice
import org.stuvvion.stuverp.core.port.input.invoice.CreateInvoiceUseCase
import org.stuvvion.stuverp.core.port.input.invoice.GetInvoiceUseCase
import org.stuvvion.stuverp.core.port.output.cache.CachePort
import org.stuvvion.stuverp.core.port.output.invoice.InvoiceRepositoryPort
import org.stuvvion.stuverp.shared.exception.InvoiceNotFoundException
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.system.measureTimeMillis

@Service
class InvoiceService(
    private val invoiceRepositoryPort: InvoiceRepositoryPort,
    private val cache: CachePort
) : CreateInvoiceUseCase, GetInvoiceUseCase {

    private val logger = LoggerFactory.getLogger(InvoiceService::class.java)

    companion object {
        private const val CACHE_PREFIX = "invoice:"
        private val CACHE_TTL = Duration.ofMinutes(30)
    }

    @Transactional
    override suspend fun execute(invoice: Invoice): Invoice {
        val saved = invoiceRepositoryPort.save(invoice)
        cache.put("$CACHE_PREFIX${saved.id}", saved, CACHE_TTL)
        logger.info("Invoice created: ${saved.id}")
        return saved
    }

    @Transactional
    suspend fun saveInvoice(invoice: Invoice): Invoice {
        val saved = invoiceRepositoryPort.save(invoice)
        cache.put("$CACHE_PREFIX${saved.id}", saved, CACHE_TTL)
        logger.info("Invoice updated: ${saved.id}")
        return saved
    }

    @Transactional
    suspend fun deleteInvoice(id: UUID) {
        if (!invoiceRepositoryPort.existsById(id)) throw InvoiceNotFoundException(id)
        invoiceRepositoryPort.deleteById(id)
        cache.evict("$CACHE_PREFIX$id")
        logger.info("Invoice deleted: $id")
    }

    @Transactional(readOnly = true)
    override suspend fun findById(id: UUID): Invoice {
        val cacheKey = "$CACHE_PREFIX$id"
        var invoice: Invoice?
        val cacheTime = measureTimeMillis { invoice = cache.get(cacheKey, Invoice::class.java) }
        if (invoice != null) {
            logger.info("[CACHE HIT] Invoice $id in ${cacheTime}ms")
            return invoice
        }
        val dbTime = measureTimeMillis { invoice = invoiceRepositoryPort.findById(id) }
        if (invoice != null) {
            logger.info("[DB HIT] Invoice $id in ${dbTime}ms")
            cache.put(cacheKey, invoice, CACHE_TTL)
            return invoice
        }
        throw InvoiceNotFoundException(id)
    }

    @Transactional(readOnly = true)
    override fun findAllPaged(page: Int, size: Int): Flow<Invoice> =
        invoiceRepositoryPort.findAllPaged(page, size)

    @Transactional(readOnly = true)
    override fun findByDateRange(start: Instant, end: Instant): Flow<Invoice> =
        invoiceRepositoryPort.findByDateRange(start, end)

    @Transactional(readOnly = true)
    suspend fun checkInvoiceExists(id: UUID): Boolean {
        if (cache.get("$CACHE_PREFIX$id", Invoice::class.java) != null) return true
        return invoiceRepositoryPort.existsById(id)
    }

    @Transactional(readOnly = true)
    fun searchByCustomer(name: String): Flow<Invoice> =
        invoiceRepositoryPort.findByCustomerName(name)
}