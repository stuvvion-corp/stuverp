package org.stuvvion.stuverp.core.port.output.receivables

import org.stuvvion.stuverp.core.model.receivables.*
import java.math.BigDecimal
import java.util.UUID

interface ReceivablesRepositoryPort {
    suspend fun insertCustomer(c: Customer): Boolean
    suspend fun customers(tenantId: UUID): List<Customer>
    /** [lock] = FOR UPDATE: serializa la validación de cupo de crédito del cliente. */
    suspend fun customer(tenantId: UUID, id: UUID, lock: Boolean): Customer?

    suspend fun insertInvoice(i: SalesInvoice): Boolean
    suspend fun invoiceBySource(tenantId: UUID, source: String, sourceRef: String): SalesInvoice?
    suspend fun invoice(tenantId: UUID, id: UUID, lock: Boolean): SalesInvoice?
    suspend fun invoiceByNumber(tenantId: UUID, customerId: UUID, number: String): SalesInvoice?
    suspend fun invoices(tenantId: UUID, customerId: UUID?, openOnly: Boolean): List<SalesInvoice>
    /** Facturas emitidas en el rango (sin tope de 1000): base de los reportes tributarios. */
    suspend fun invoicesBetween(tenantId: UUID, from: java.time.LocalDate, to: java.time.LocalDate): List<SalesInvoice>
    suspend fun outstandingOf(tenantId: UUID, customerId: UUID): BigDecimal
    suspend fun setInvoicePaid(tenantId: UUID, id: UUID, paid: BigDecimal)
    suspend fun insertReceipt(r: Receipt)
}
