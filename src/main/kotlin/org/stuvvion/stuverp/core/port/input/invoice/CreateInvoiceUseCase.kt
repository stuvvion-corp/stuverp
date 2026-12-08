package org.stuvvion.stuverp.core.port.input.invoice

import org.stuvvion.stuverp.core.model.invoice.Invoice

interface CreateInvoiceUseCase {
    suspend fun execute(invoice: Invoice): Invoice
}