package org.stuvvion.stuverp.infrastructure.persistence.repository.invoice

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.reactive.asFlow
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.data.domain.Pageable
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.infrastructure.persistence.entity.invoice.InvoiceEntity
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

@Repository
class R2DBCInvoiceReadRepository(
    @Qualifier("readDatabaseClient")
    private val readDatabaseClient: DatabaseClient
) {
    private val mapper = { row: io.r2dbc.spi.Row, _: io.r2dbc.spi.RowMetadata? ->
        InvoiceEntity(
            id                         = row.get("id", UUID::class.java)!!,
            invoiceType                = row.get("invoice_type", String::class.java)!!,
            establishment              = row.get("establishment", String::class.java)!!,
            emissionPoint              = row.get("emission_point", String::class.java)!!,
            sequential                 = row.get("sequential", String::class.java)!!,
            accessKey                  = row.get("access_key", String::class.java),
            authorizationNumber        = row.get("authorization_number", String::class.java),
            authorizationDate          = row.get("authorization_date", Instant::class.java),
            environment                = row.get("environment", String::class.java) ?: "PRUEBAS",
            issuerRuc                  = row.get("issuer_ruc", String::class.java)!!,
            issuerName                 = row.get("issuer_name", String::class.java)!!,
            issuerAddress              = row.get("issuer_address", String::class.java)!!,
            issuerPhone                = row.get("issuer_phone", String::class.java),
            customerId                 = row.get("customer_id", UUID::class.java)!!,
            customerIdentificationType = row.get("customer_identification_type", String::class.java)!!,
            customerTaxId              = row.get("customer_tax_id", String::class.java)!!,
            customerName               = row.get("customer_name", String::class.java)!!,
            customerEmail              = row.get("customer_email", String::class.java),
            customerAddress            = row.get("customer_address", String::class.java),
            customerPhone              = row.get("customer_phone", String::class.java),
            currency                   = row.get("currency", String::class.java) ?: "USD",
            subtotal0                  = row.get("subtotal_0", BigDecimal::class.java) ?: BigDecimal.ZERO,
            subtotal15                 = row.get("subtotal_15", BigDecimal::class.java) ?: BigDecimal.ZERO,
            subtotal12                 = row.get("subtotal_12", BigDecimal::class.java) ?: BigDecimal.ZERO,
            subtotalExempt             = row.get("subtotal_exempt", BigDecimal::class.java) ?: BigDecimal.ZERO,
            subtotalNoObject           = row.get("subtotal_no_object", BigDecimal::class.java) ?: BigDecimal.ZERO,
            totalDiscount              = row.get("total_discount", BigDecimal::class.java) ?: BigDecimal.ZERO,
            vatAmount                  = row.get("vat_amount", BigDecimal::class.java) ?: BigDecimal.ZERO,
            total                      = row.get("total", BigDecimal::class.java)!!,
            rawXml                     = row.get("raw_xml", String::class.java),
            sriResponse                = row.get("sri_response", String::class.java),
            status                     = row.get("status", String::class.java)!!,
            notes                      = row.get("notes", String::class.java),
            createdAt                  = row.get("created_at", Instant::class.java)!!,
            updatedAt                  = row.get("updated_at", Instant::class.java)!!
        )
    }

    private companion object {
        const val BASE = "SELECT * FROM invoices"
    }

    suspend fun findById(id: UUID): InvoiceEntity? =
        readDatabaseClient.sql("$BASE WHERE id = :id")
            .bind("id", id)
            .map(mapper).one().awaitSingleOrNull()

    fun findAll(): Flow<InvoiceEntity> =
        readDatabaseClient.sql(BASE).map(mapper).all().asFlow()

    fun findAllBy(pageable: Pageable): Flow<InvoiceEntity> {
        val sort = if (pageable.sort.isSorted) {
            val o = pageable.sort.first()
            "ORDER BY ${o.property} ${o.direction.name}"
        } else "ORDER BY created_at DESC"
        return readDatabaseClient.sql("$BASE $sort LIMIT :limit OFFSET :offset")
            .bind("limit", pageable.pageSize)
            .bind("offset", pageable.offset)
            .map(mapper).all().asFlow()
    }

    fun findAllByCreatedAtBetween(start: Instant, end: Instant): Flow<InvoiceEntity> =
        readDatabaseClient.sql("$BASE WHERE created_at BETWEEN :start AND :end")
            .bind("start", start).bind("end", end)
            .map(mapper).all().asFlow()

    fun findAllByCustomerNameContainingIgnoreCase(name: String): Flow<InvoiceEntity> =
        readDatabaseClient.sql("$BASE WHERE LOWER(customer_name) LIKE :name")
            .bind("name", "%${name.lowercase()}%")
            .map(mapper).all().asFlow()

    suspend fun existsById(id: UUID): Boolean {
        val count = readDatabaseClient.sql("SELECT COUNT(id) AS c FROM invoices WHERE id = :id")
            .bind("id", id)
            .map { row, _ -> row.get("c", Long::class.java) ?: 0L }
            .one().awaitSingleOrNull()
        return (count ?: 0L) > 0L
    }

    suspend fun countCurrentMonth(): Long =
        readDatabaseClient.sql(
            "SELECT COUNT(id) AS c FROM invoices " +
                    "WHERE DATE_TRUNC('month', created_at) = DATE_TRUNC('month', CURRENT_TIMESTAMP)"
        ).map { row, _ -> row.get("c", Long::class.java) ?: 0L }
            .one().awaitSingleOrNull() ?: 0L

    suspend fun countCurrentMonthByTenantId(tenantId: UUID): Long =
        readDatabaseClient.sql(
            "SELECT COUNT(id) AS c FROM invoices " +
                    "WHERE tenant_id = :tenantId " +
                    "AND DATE_TRUNC('month', created_at) = DATE_TRUNC('month', CURRENT_TIMESTAMP)"
        ).bind("tenantId", tenantId)
            .map { row, _ -> row.get("c", Long::class.java) ?: 0L }
            .one().awaitSingleOrNull() ?: 0L

    suspend fun countAll(): Long =
        readDatabaseClient.sql("SELECT COUNT(id) AS c FROM invoices")
            .map { row, _ -> row.get("c", Long::class.java) ?: 0L }
            .one().awaitSingleOrNull() ?: 0L
}