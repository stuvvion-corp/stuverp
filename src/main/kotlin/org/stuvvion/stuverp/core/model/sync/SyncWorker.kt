package org.stuvvion.stuverp.core.model.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.enums.status.SyncStatus
import org.stuvvion.stuverp.core.port.output.fiscal.FiscalServiceNotConfiguredException
import org.stuvvion.stuverp.infrastructure.persistence.entity.sync.QueuedDocumentEntity
import org.stuvvion.stuverp.infrastructure.persistence.repository.sync.R2DBCSyncQueueReadRepository
import org.stuvvion.stuverp.infrastructure.persistence.repository.sync.R2DBCSyncQueueWriteRepository
import java.time.Instant

@Service
class SyncWorker(
    private val syncReadRepository: R2DBCSyncQueueReadRepository,
    private val syncWriteRepository: R2DBCSyncQueueWriteRepository
) {
    private val logger = LoggerFactory.getLogger(SyncWorker::class.java)
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    companion object {
        const val MAX_RETRIES = 5
        const val BATCH_SIZE = 50
        val PURGE_OLDER_THAN: java.time.Duration = java.time.Duration.ofDays(7)
    }

    @Scheduled(fixedDelay = 30_000)
    fun processOfflineQueue() {
        scope.launch {
            logger.info("[SYNC-WORKER] Checking for pending offline documents...")
            val documents = syncReadRepository.findRetryable(MAX_RETRIES, BATCH_SIZE)

            if (documents.isEmpty()) {
                logger.debug("[SYNC-WORKER] No documents to process.")
                return@launch
            }

            logger.info("[SYNC-WORKER] Found ${documents.size} document(s) to process.")
            documents.forEach { process(it) }

            val deadLetters = syncReadRepository.countDeadLetters(MAX_RETRIES)
            if (deadLetters > 0) {
                logger.error("[SYNC-WORKER] Dead-letter queue has $deadLetters document(s) — manual review required.")
            }
        }
    }

    @Scheduled(cron = "0 0 3 * * *")
    fun purgeCompleted() {
        scope.launch {
            val cutoff = Instant.now().minus(PURGE_OLDER_THAN)
            syncWriteRepository.purgeCompleted(cutoff)
            logger.info("[SYNC-WORKER] Purged completed documents older than $cutoff")
        }
    }

    private suspend fun process(entity: QueuedDocumentEntity) {
        logger.info("[SYNC-WORKER] Processing ${entity.id} type=${entity.type} attempt=${entity.retryCount + 1}")

        syncWriteRepository.updateStatus(
            id = entity.id,
            status = SyncStatus.PROCESSING.name
        )

        try {
            dispatch(entity)

            syncWriteRepository.markCompleted(entity.id)
            logger.info("[SYNC-WORKER] Document ${entity.id} completed successfully.")

        } catch (ex: Exception) {
            val newRetryCount = entity.retryCount + 1
            val isFinal = newRetryCount >= MAX_RETRIES

            syncWriteRepository.updateAfterFailure(
                id = entity.id,
                status = SyncStatus.FAILED.name,
                retryCount = newRetryCount,
                lastAttempt = Instant.now(),
                errorMessage = ex.message?.take(500)
            )

            if (isFinal) {
                logger.error("[SYNC-WORKER] Dead-letter: ${entity.id} after $MAX_RETRIES attempts — ${ex.message}")
            } else {
                logger.warn("[SYNC-WORKER] Failed attempt $newRetryCount/$MAX_RETRIES for ${entity.id} — ${ex.message}")
            }
        }
    }

    private suspend fun dispatch(entity: QueuedDocumentEntity) {
        when (entity.type) {
            "INVOICE"     -> dispatchInvoice(entity)
            "POS_ORDER"   -> dispatchPosOrder(entity)
            "RETENTION"   -> dispatchRetention(entity)
            "CREDIT_NOTE" -> dispatchCreditNote(entity)
            else          -> throw IllegalArgumentException("Unknown SyncType: ${entity.type}")
        }
    }

    /**
     * El ERP ya no firma ni envía al SRI: eso es de STUVVION Facturación Electrónica (stuvfact).
     * Hasta integrar ese servicio (docs/ERP-SEPARACION.md §4) los ítems fallan de forma EXPLÍCITA y quedan
     * reintentables / en dead-letter; nada se marca como enviado.
     * Prerrequisito de la integración: `queued_documents` no tiene tenant_id y este worker corre sin contexto de tenant.
     */
    private suspend fun dispatchInvoice(entity: QueuedDocumentEntity): Nothing = notIntegrated("INVOICE", entity)
    private suspend fun dispatchPosOrder(entity: QueuedDocumentEntity): Nothing = notIntegrated("POS_ORDER", entity)
    private suspend fun dispatchRetention(entity: QueuedDocumentEntity): Nothing = notIntegrated("RETENTION", entity)
    private suspend fun dispatchCreditNote(entity: QueuedDocumentEntity): Nothing = notIntegrated("CREDIT_NOTE", entity)

    @Suppress("UNUSED_PARAMETER")
    private fun notIntegrated(type: String, entity: QueuedDocumentEntity): Nothing =
        throw FiscalServiceNotConfiguredException("$type ${entity.documentId}: integración con Facturación pendiente")
}
