package org.stuvvion.stuverp.infrastructure.persistence.tax

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.purchasing.PurchaseAtsData
import org.stuvvion.stuverp.core.port.output.purchasing.AtsDataPort
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcAtsDataAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : AtsDataPort {
    private val json = JsonMapper.builder().findAndAddModules().build()

    override suspend fun save(tenantId: UUID, billId: UUID, data: PurchaseAtsData) {
        db.sql("""INSERT INTO tax_purchase_ats (bill_id, tenant_id, data) VALUES (:b, :t, :d)
                  ON CONFLICT (bill_id) DO UPDATE SET data = EXCLUDED.data WHERE tax_purchase_ats.tenant_id = EXCLUDED.tenant_id""")
            .bind("b", billId).bind("t", tenantId).bind("d", json.writeValueAsString(data)).fetch().awaitRowsUpdated()
    }

    override suspend fun find(tenantId: UUID, billIds: Collection<UUID>): Map<UUID, PurchaseAtsData> = buildMap {
        for (id in billIds) {
            db.sql("SELECT data FROM tax_purchase_ats WHERE tenant_id = :t AND bill_id = :b").bind("t", tenantId).bind("b", id)
                .map { r -> r.get("data", String::class.java)!! }.awaitOneOrNull()?.let { put(id, json.readValue(it, PurchaseAtsData::class.java)) }
        }
    }
}
