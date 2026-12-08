package org.stuvvion.stuverp.infrastructure.persistence.repository.customer

import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Repository
import org.stuvvion.stuverp.core.model.customer.Customer
import kotlinx.coroutines.reactor.awaitSingleOrNull

@Repository
class R2DBCCustomerWriteRepository(
    @Qualifier("writeDatabaseClient")
    private val writeDatabaseClient: DatabaseClient
) {
    suspend fun save(customer: Customer): Customer {
        val taxId: String? = customer.taxId
        val tradeName: String? = customer.tradeName
        val phone: String? = customer.phone
        val street: String? = customer.street
        val city: String? = customer.city
        val state: String? = customer.state
        val postalCode: String? = customer.postalCode

        writeDatabaseClient.sql(
            """
            INSERT INTO customers(id, tenant_id, identification_type, tax_id, name, trade_name,
                email, phone, street, city, state, country, postal_code, customer_type,
                is_accounting_obligated, retains_vat, retains_income_tax, is_active, created_at, updated_at)
            VALUES (:id, :tenantId, :identificationType, :taxId, :name, :tradeName,
                :email, :phone, :street, :city, :state, :country, :postalCode, :customerType,
                :isAccountingObligated, :retainsVat, :retainsIncomeTax, :isActive, :createdAt, :updatedAt)
            ON CONFLICT (id) DO UPDATE SET
                name = EXCLUDED.name, trade_name = EXCLUDED.trade_name, email = EXCLUDED.email,
                phone = EXCLUDED.phone, street = EXCLUDED.street, city = EXCLUDED.city,
                state = EXCLUDED.state, country = EXCLUDED.country, postal_code = EXCLUDED.postal_code,
                customer_type = EXCLUDED.customer_type, is_accounting_obligated = EXCLUDED.is_accounting_obligated,
                retains_vat = EXCLUDED.retains_vat, retains_income_tax = EXCLUDED.retains_income_tax,
                is_active = EXCLUDED.is_active, updated_at = EXCLUDED.updated_at
            """
        )
            .bind("id", customer.id)
            .bind("tenantId", customer.tenantId)
            .bind("identificationType", customer.identificationType.name)
            .run { if (taxId == null) bindNull("taxId", String::class.java) else bind("taxId", taxId) }
            .bind("name", customer.name)
            .run { if (tradeName == null) bindNull("tradeName", String::class.java) else bind("tradeName", tradeName) }
            .bind("email", customer.email)
            .run { if (phone == null) bindNull("phone", String::class.java) else bind("phone", phone) }
            .run { if (street == null) bindNull("street", String::class.java) else bind("street", street) }
            .run { if (city == null) bindNull("city", String::class.java) else bind("city", city) }
            .run { if (state == null) bindNull("state", String::class.java) else bind("state", state) }
            .bind("country", customer.country)
            .run { if (postalCode == null) bindNull("postalCode", String::class.java) else bind("postalCode", postalCode) }
            .bind("customerType", customer.customerType.name)
            .bind("isAccountingObligated", customer.isAccountingObligated)
            .bind("retainsVat", customer.retainsVat)
            .bind("retainsIncomeTax", customer.retainsIncomeTax)
            .bind("isActive", customer.isActive)
            .bind("createdAt", customer.createdAt)
            .bind("updatedAt", customer.updatedAt)
            .then()
            .awaitSingleOrNull()

        return customer
    }
}