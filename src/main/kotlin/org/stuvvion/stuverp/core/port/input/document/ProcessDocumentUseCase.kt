package org.stuvvion.stuverp.core.port.input.document

interface ProcessDocumentUseCase {
    fun process(content: String)
    fun analyzeInvoice(imageBytes: ByteArray, country: String): Any
}