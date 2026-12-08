package org.stuvvion.stuverp.application.dto.response.document.batch

import org.stuvvion.stuverp.application.dto.response.invoice.InvoiceProcessingResult

data class BatchProcessingResult(
    val successful: List<InvoiceProcessingResult>,
    val failed: List<ProcessingError>,
    val summary: ProcessingSummary
)