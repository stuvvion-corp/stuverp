package org.stuvvion.stuverp.infrastructure.persistence.repository.invoice

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.invoice.InvoiceLineItemEntity
import java.util.UUID

@Repository
class R2DBCInvoiceLineItemWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun saveAll(invoiceId: UUID, items: List<InvoiceLineItemEntity>) {
        deleteByInvoiceId(invoiceId)
        items.forEach { item ->
            writeDatabaseClient.sql(
                """
                INSERT INTO invoice_line_items (
                    id, invoice_id, description, quantity,
                    unit_price, discount, tax_type, subtotal
                ) VALUES (
                    :id, :invoiceId, :description, :quantity,
                    :unitPrice, :discount, :taxType, :subtotal
                )
                """
            )
                .bind("id", item.id)
                .bind("invoiceId", item.invoiceId)
                .bind("description", item.description)
                .bind("quantity", item.quantity)
                .bind("unitPrice", item.unitPrice)
                .bind("discount", item.discount)
                .bind("taxType", item.taxType)
                .bind("subtotal", item.subtotal)
                .then().awaitSingleOrNull()
        }
    }

    suspend fun deleteByInvoiceId(invoiceId: UUID) {
        writeDatabaseClient.sql("DELETE FROM invoice_line_items WHERE invoice_id = :invoiceId")
            .bind("invoiceId", invoiceId)
            .then().awaitSingleOrNull()
    }
}