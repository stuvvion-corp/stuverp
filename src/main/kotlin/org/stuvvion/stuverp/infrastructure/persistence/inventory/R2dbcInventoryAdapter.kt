package org.stuvvion.stuverp.infrastructure.persistence.inventory

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.inventory.*
import org.stuvvion.stuverp.core.port.output.inventory.InventoryRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

/** Toda consulta filtra por tenant_id. lockStock usa FOR UPDATE: debe llamarse dentro de una transacción. */
@Component
class R2dbcInventoryAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : InventoryRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.bool(c: String) = get(c, java.lang.Boolean::class.java)!!.booleanValue()

    private fun toWh(r: Readable) = InvWarehouse(r.uuid("id"), r.uuid("tenant_id"), r.str("code"), r.str("name"), r.bool("active"))
    private fun toItem(r: Readable) = InvItem(r.uuid("id"), r.uuid("tenant_id"), r.str("sku"), r.str("name"), r.str("unit"), r.dec("min_stock"), r.bool("active"), Tracking.valueOf(r.str("tracking")))
    private fun toStock(r: Readable) = StockRow(r.uuid("item_id"), r.uuid("warehouse_id"), r.dec("quantity"), r.dec("avg_cost"))
    private fun toMov(r: Readable) = InvMovement(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.uuid("item_id"), r.uuid("warehouse_id"),
        MovementType.valueOf(r.str("type")), r.dec("quantity"), r.dec("unit_cost"), r.dec("total_cost"), r.get("move_date", LocalDate::class.java)!!, r.get("reference", String::class.java),
        r.str("source"), r.get("source_ref", String::class.java), r.get("transfer_id", UUID::class.java), r.uuid("created_by"), r.get("created_at", OffsetDateTime::class.java)!!.toInstant())

    override suspend fun insertWarehouse(w: InvWarehouse) =
        db.sql("INSERT INTO inv_warehouses (id, tenant_id, code, name, active) VALUES (:id, :t, :c, :n, :a) ON CONFLICT (tenant_id, code) DO NOTHING")
            .bind("id", w.id).bind("t", w.tenantId).bind("c", w.code).bind("n", w.name).bind("a", w.active).fetch().awaitRowsUpdated() > 0
    override suspend fun warehouses(tenantId: UUID) = db.sql("SELECT * FROM inv_warehouses WHERE tenant_id = :t ORDER BY code").bind("t", tenantId).map(::toWh).flow().toList()
    override suspend fun warehouse(tenantId: UUID, id: UUID) = db.sql("SELECT * FROM inv_warehouses WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toWh).awaitOneOrNull()

    override suspend fun insertItem(i: InvItem) =
        db.sql("INSERT INTO inv_items (id, tenant_id, sku, name, unit, min_stock, active) VALUES (:id, :t, :s, :n, :u, :m, :a) ON CONFLICT (tenant_id, sku) DO NOTHING")
            .bind("id", i.id).bind("t", i.tenantId).bind("s", i.sku).bind("n", i.name).bind("u", i.unit).bind("m", i.minStock).bind("a", i.active).fetch().awaitRowsUpdated() > 0
    override suspend fun items(tenantId: UUID, includeInactive: Boolean) =
        db.sql("SELECT * FROM inv_items WHERE tenant_id = :t AND (:all OR active) ORDER BY sku").bind("t", tenantId).bind("all", includeInactive).map(::toItem).flow().toList()
    override suspend fun item(tenantId: UUID, id: UUID) = db.sql("SELECT * FROM inv_items WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toItem).awaitOneOrNull()

    override suspend fun lockStock(tenantId: UUID, itemId: UUID, warehouseId: UUID): StockRow {
        db.sql("INSERT INTO inv_stock (tenant_id, item_id, warehouse_id) VALUES (:t, :i, :w) ON CONFLICT (item_id, warehouse_id) DO NOTHING")
            .bind("t", tenantId).bind("i", itemId).bind("w", warehouseId).fetch().awaitRowsUpdated()
        return db.sql("SELECT * FROM inv_stock WHERE tenant_id = :t AND item_id = :i AND warehouse_id = :w FOR UPDATE")
            .bind("t", tenantId).bind("i", itemId).bind("w", warehouseId).map(::toStock).awaitOneOrNull()!!
    }
    override suspend fun saveStock(tenantId: UUID, row: StockRow) {
        db.sql("UPDATE inv_stock SET quantity = :q, avg_cost = :c WHERE tenant_id = :t AND item_id = :i AND warehouse_id = :w")
            .bind("q", row.quantity).bind("c", row.avgCost).bind("t", tenantId).bind("i", row.itemId).bind("w", row.warehouseId).fetch().awaitRowsUpdated()
    }
    override suspend fun stock(tenantId: UUID, itemId: UUID?, warehouseId: UUID?) =
        db.sql("""SELECT * FROM inv_stock WHERE tenant_id = :t AND (CAST(:i AS UUID) IS NULL OR item_id = :i) AND (CAST(:w AS UUID) IS NULL OR warehouse_id = :w)""")
            .bind("t", tenantId)
            .let { if (itemId == null) it.bindNull("i", UUID::class.java) else it.bind("i", itemId) }
            .let { if (warehouseId == null) it.bindNull("w", UUID::class.java) else it.bind("w", warehouseId) }
            .map(::toStock).flow().toList()

    override suspend fun nextMovementNumber(tenantId: UUID): Long =
        db.sql("""INSERT INTO inv_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = inv_counters.last_number + 1 RETURNING last_number""")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!

    override suspend fun insertMovement(m: InvMovement) {
        db.sql("""INSERT INTO inv_movements (id, tenant_id, number, item_id, warehouse_id, type, quantity, unit_cost, total_cost, move_date, reference, source, source_ref, transfer_id, created_by, created_at)
                  VALUES (:id, :t, :n, :i, :w, :ty, :q, :uc, :tc, :d, :r, :s, :sr, :tr, :cb, :ca)""")
            .bind("id", m.id).bind("t", m.tenantId).bind("n", m.number).bind("i", m.itemId).bind("w", m.warehouseId).bind("ty", m.type.name).bind("q", m.quantity)
            .bind("uc", m.unitCost).bind("tc", m.totalCost).bind("d", m.date).bind("s", m.source).bind("cb", m.createdBy)
            .let { if (m.reference == null) it.bindNull("r", String::class.java) else it.bind("r", m.reference) }
            .let { if (m.sourceRef == null) it.bindNull("sr", String::class.java) else it.bind("sr", m.sourceRef) }
            .let { if (m.transferId == null) it.bindNull("tr", UUID::class.java) else it.bind("tr", m.transferId) }
            .bind("ca", OffsetDateTime.ofInstant(m.createdAt, java.time.ZoneOffset.UTC)).fetch().awaitRowsUpdated()
    }
    override suspend fun movementBySource(tenantId: UUID, source: String, sourceRef: String) =
        db.sql("SELECT * FROM inv_movements WHERE tenant_id = :t AND source = :s AND source_ref = :r").bind("t", tenantId).bind("s", source).bind("r", sourceRef).map(::toMov).awaitOneOrNull()
    override suspend fun kardex(tenantId: UUID, itemId: UUID, warehouseId: UUID?, from: LocalDate, to: LocalDate, limit: Int) =
        db.sql("""SELECT * FROM inv_movements WHERE tenant_id = :t AND item_id = :i AND (CAST(:w AS UUID) IS NULL OR warehouse_id = :w) AND move_date BETWEEN :f AND :to
                  ORDER BY move_date, number LIMIT :l""").bind("t", tenantId).bind("i", itemId).bind("f", from).bind("to", to).bind("l", limit)
            .let { if (warehouseId == null) it.bindNull("w", UUID::class.java) else it.bind("w", warehouseId) }
            .map(::toMov).flow().toList()
}
