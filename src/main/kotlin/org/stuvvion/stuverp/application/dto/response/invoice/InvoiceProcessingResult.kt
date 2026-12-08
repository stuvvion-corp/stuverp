package org.stuvvion.stuverp.application.dto.response.invoice

import org.stuvvion.stuverp.core.enums.AiProvider
import org.stuvvion.stuverp.core.enums.status.OperationStatus
import java.time.Instant

data class InvoiceProcessingResult(
    val documentId: String,
    val invoiceId: String,
    val supplierName: String,
    val totalAmount: Double,
    val currency: String,
    val issueDate: Instant,
    val taxAmount: Double,
    val extractedData: InvoiceData,
    val confidence: Double,
    val validationErrors: List<String>,
    val suggestions: List<String>,
    val processingTime: Long,
    val aiProvider: AiProvider,
    val status: OperationStatus
)