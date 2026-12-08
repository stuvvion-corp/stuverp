package org.stuvvion.stuverp.infrastructure.persistence.repository.invoice

import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.invoice.InvoiceEntity
import java.util.UUID

@Repository
class R2DBCInvoiceWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(entity: InvoiceEntity): InvoiceEntity {
        writeDatabaseClient.sql(
            """
            INSERT INTO invoices (
                id, invoice_type, establishment, emission_point, sequential,
                access_key, authorization_number, authorization_date, environment,
                issuer_ruc, issuer_name, issuer_address, issuer_phone,
                customer_id, customer_identification_type, customer_tax_id,
                customer_name, customer_email, customer_address, customer_phone,
                currency, subtotal_0, subtotal_15, subtotal_12,
                subtotal_exempt, subtotal_no_object, total_discount,
                vat_amount, total, raw_xml, sri_response, status, notes,
                created_at, updated_at
            ) VALUES (
                :id, :invoiceType, :establishment, :emissionPoint, :sequential,
                :accessKey, :authorizationNumber, :authorizationDate, :environment,
                :issuerRuc, :issuerName, :issuerAddress, :issuerPhone,
                :customerId, :customerIdentificationType, :customerTaxId,
                :customerName, :customerEmail, :customerAddress, :customerPhone,
                :currency, :subtotal0, :subtotal15, :subtotal12,
                :subtotalExempt, :subtotalNoObject, :totalDiscount,
                :vatAmount, :total, :rawXml, :sriResponse, :status, :notes,
                :createdAt, :updatedAt
            )
            ON CONFLICT (id) DO UPDATE SET
                invoice_type = EXCLUDED.invoice_type,
                establishment = EXCLUDED.establishment,
                emission_point = EXCLUDED.emission_point,
                sequential = EXCLUDED.sequential,
                access_key = EXCLUDED.access_key,
                authorization_number = EXCLUDED.authorization_number,
                authorization_date = EXCLUDED.authorization_date,
                environment = EXCLUDED.environment,
                issuer_ruc = EXCLUDED.issuer_ruc,
                issuer_name = EXCLUDED.issuer_name,
                issuer_address = EXCLUDED.issuer_address,
                issuer_phone = EXCLUDED.issuer_phone,
                customer_id = EXCLUDED.customer_id,
                customer_identification_type = EXCLUDED.customer_identification_type,
                customer_tax_id = EXCLUDED.customer_tax_id,
                customer_name = EXCLUDED.customer_name,
                customer_email = EXCLUDED.customer_email,
                customer_address = EXCLUDED.customer_address,
                customer_phone = EXCLUDED.customer_phone,
                currency = EXCLUDED.currency,
                subtotal_0 = EXCLUDED.subtotal_0,
                subtotal_15 = EXCLUDED.subtotal_15,
                subtotal_12 = EXCLUDED.subtotal_12,
                subtotal_exempt = EXCLUDED.subtotal_exempt,
                subtotal_no_object = EXCLUDED.subtotal_no_object,
                total_discount = EXCLUDED.total_discount,
                vat_amount = EXCLUDED.vat_amount,
                total = EXCLUDED.total,
                raw_xml = EXCLUDED.raw_xml,
                sri_response = EXCLUDED.sri_response,
                status = EXCLUDED.status,
                notes = EXCLUDED.notes,
                updated_at = EXCLUDED.updated_at
            """
        )
            .bind("id", entity.id)
            .bind("invoiceType", entity.invoiceType)
            .bind("establishment", entity.establishment)
            .bind("emissionPoint", entity.emissionPoint)
            .bind("sequential", entity.sequential)
            .bindNullable("accessKey", entity.accessKey)
            .bindNullable("authorizationNumber", entity.authorizationNumber)
            .bindNullable("authorizationDate", entity.authorizationDate)
            .bind("environment", entity.environment)
            .bind("issuerRuc", entity.issuerRuc)
            .bind("issuerName", entity.issuerName)
            .bind("issuerAddress", entity.issuerAddress)
            .bindNullable("issuerPhone", entity.issuerPhone)
            .bind("customerId", entity.customerId)
            .bind("customerIdentificationType", entity.customerIdentificationType)
            .bind("customerTaxId", entity.customerTaxId)
            .bind("customerName", entity.customerName)
            .bindNullable("customerEmail", entity.customerEmail)
            .bindNullable("customerAddress", entity.customerAddress)
            .bindNullable("customerPhone", entity.customerPhone)
            .bind("currency", entity.currency)
            .bind("subtotal0", entity.subtotal0)
            .bind("subtotal15", entity.subtotal15)
            .bind("subtotal12", entity.subtotal12)
            .bind("subtotalExempt", entity.subtotalExempt)
            .bind("subtotalNoObject", entity.subtotalNoObject)
            .bind("totalDiscount", entity.totalDiscount)
            .bind("vatAmount", entity.vatAmount)
            .bind("total", entity.total)
            .bindNullable("rawXml", entity.rawXml)
            .bindNullable("sriResponse", entity.sriResponse)
            .bind("status", entity.status)
            .bindNullable("notes", entity.notes)
            .bind("createdAt", entity.createdAt)
            .bind("updatedAt", entity.updatedAt)
            .then()
            .awaitSingleOrNull()
        return entity
    }

    suspend fun deleteById(id: UUID) {
        writeDatabaseClient.sql("DELETE FROM invoices WHERE id = :id")
            .bind("id", id)
            .then().awaitSingleOrNull()
    }

    private fun DatabaseClient.GenericExecuteSpec.bindNullable(name: String, value: Any?): DatabaseClient.GenericExecuteSpec =
        if (value != null) bind(name, value) else bindNull(name, Any::class.java)
}