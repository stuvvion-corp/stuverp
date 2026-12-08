package org.stuvvion.stuverp.core.port.input.ai

import org.stuvvion.stuverp.core.ai.model.InvoiceExtractionResult

interface ExtractInvoiceUseCase {
    suspend fun extract(imageBytes: ByteArray, country: String): InvoiceExtractionResult
}