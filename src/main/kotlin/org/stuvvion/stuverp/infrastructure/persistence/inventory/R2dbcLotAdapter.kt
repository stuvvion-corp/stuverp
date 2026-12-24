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
import org.stuvvion.stuverp.core.port.output.inventory.LotRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcLotAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : LotRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.str(c: String) = get(c, String::class.java)!!
    private fun toLot(r: Readable) = Lot(r.uuid("id"), r.uuid("item_id"), r.str("code"), r.get("expiry", LocalDate::class.java), r.get("blocked", java.lang.Boolean::class.java)!!.booleanValue())
    private fun toBalance(r: Readable) = LotBalance(toLot(r), r.uuid("warehouse_id"), r.dec("quantity"))
    private val balanceSql = "SELECT l.id, l.item_id, l.code, l.expiry, l.blocked, s.warehouse_id, s.quantity FROM inv_lot_stock s JOIN inv_lots l ON l.id = s.lot_id WHERE s.tenant_id = :t AND s.quantity > 0"

    override suspend fun lockOrCreate(tenantId: UUID, itemId: UUID, code: String, expiry: LocalDate?): Lot =
        db.sql("INSERT INTO inv_lots (id, tenant_id, item_id, code, expiry) VALUES (:id, :t, :i, :c, :e) ON CONFLICT (tenant_id, item_id, code) DO UPDATE SET code = excluded.code RETURNING id, item_id, code, expiry, blocked")
            .bind("id", UUID.randomUUID()).bind("t", tenantId).bind("i", itemId).bind("c", code)
            .let { if (expiry == null) it.bindNull("e", LocalDate::class.java) else it.bind("e", expiry) }.map(::toLot).awaitOneOrNull()!!

    override suspend fun onHand(tenantId: UUID, lotId: UUID): BigDecimal =
        db.sql("SELECT COALESCE(SUM(quantity), 0) AS q FROM inv_lot_stock WHERE tenant_id = :t AND lot_id = :l").bind("t", tenantId).bind("l", lotId).map { r -> r.dec("q") }.awaitOneOrNull()!!

    override suspend fun balances(tenantId: UUID, itemId: UUID, warehouseId: UUID?): List<LotBalance> =
        db.sql("$balanceSql AND l.item_id = :i AND (CAST(:w AS UUID) IS NULL OR s.warehouse_id = :w) ORDER BY l.expiry NULLS LAST, l.code").bind("t", tenantId).bind("i", itemId)
            .let { if (warehouseId == null) it.bindNull("w", UUID::class.java) else it.bind("w", warehouseId) }.map(::toBalance).flow().toList()

    override suspend fun apply(tenantId: UUID, movementId: UUID, lotId: UUID, warehouseId: UUID, delta: BigDecimal) {
        // UPDATE y luego INSERT: un upsert con saldo negativo violaría el CHECK antes de resolver el conflicto.
        val updated = db.sql("UPDATE inv_lot_stock SET quantity = quantity + :q WHERE tenant_id = :t AND lot_id = :l AND warehouse_id = :w")
            .bind("t", tenantId).bind("l", lotId).bind("w", warehouseId).bind("q", delta).fetch().awaitRowsUpdated()
        if (updated == 0L) db.sql("INSERT INTO inv_lot_stock (tenant_id, lot_id, warehouse_id, quantity) VALUES (:t, :l, :w, :q)")
            .bind("t", tenantId).bind("l", lotId).bind("w", warehouseId).bind("q", delta).fetch().awaitRowsUpdated()
        db.sql("INSERT INTO inv_movement_lots (tenant_id, movement_id, lot_id, quantity) VALUES (:t, :m, :l, :q)")
            .bind("t", tenantId).bind("m", movementId).bind("l", lotId).bind("q", delta).fetch().awaitRowsUpdated()
    }

    override suspend fun movementLots(tenantId: UUID, movementId: UUID): List<LotQuantity> =
        db.sql("SELECT l.code, l.expiry, m.quantity FROM inv_movement_lots m JOIN inv_lots l ON l.id = m.lot_id WHERE m.tenant_id = :t AND m.movement_id = :m")
            .bind("t", tenantId).bind("m", movementId).map { r -> LotQuantity(r.str("code"), r.dec("quantity"), r.get("expiry", LocalDate::class.java)) }.flow().toList()

    override suspend fun expiring(tenantId: UUID, until: LocalDate): List<LotBalance> =
        db.sql("$balanceSql AND l.expiry <= :u ORDER BY l.expiry, l.code LIMIT 500").bind("t", tenantId).bind("u", until).map(::toBalance).flow().toList()

    override suspend fun trace(tenantId: UUID, lotId: UUID): List<LotTrace> =
        db.sql("""SELECT v.id, v.number, v.type, v.move_date, v.reference, v.warehouse_id, m.quantity FROM inv_movement_lots m
                  JOIN inv_movements v ON v.id = m.movement_id WHERE m.tenant_id = :t AND m.lot_id = :l ORDER BY v.number LIMIT 1000""")
            .bind("t", tenantId).bind("l", lotId).map { r ->
                LotTrace(r.uuid("id"), r.get("number", java.lang.Long::class.java)!!.toLong(), MovementType.valueOf(r.str("type")), r.get("move_date", LocalDate::class.java)!!,
                    r.get("reference", String::class.java), r.uuid("warehouse_id"), r.dec("quantity"))
            }.flow().toList()

    override suspend fun find(tenantId: UUID, itemId: UUID, code: String): Lot? =
        db.sql("SELECT * FROM inv_lots WHERE tenant_id = :t AND item_id = :i AND code = :c").bind("t", tenantId).bind("i", itemId).bind("c", code).map(::toLot).awaitOneOrNull()

    override suspend fun setBlocked(tenantId: UUID, lotId: UUID, blocked: Boolean) {
        db.sql("UPDATE inv_lots SET blocked = :b WHERE tenant_id = :t AND id = :id").bind("b", blocked).bind("t", tenantId).bind("id", lotId).fetch().awaitRowsUpdated()
    }

    override suspend fun setTracking(tenantId: UUID, itemId: UUID, tracking: Tracking) {
        db.sql("UPDATE inv_items SET tracking = :k WHERE tenant_id = :t AND id = :i").bind("k", tracking.name).bind("t", tenantId).bind("i", itemId).fetch().awaitRowsUpdated()
    }
}
