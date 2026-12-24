package org.stuvvion.stuverp.infrastructure.persistence.logistics

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.logistics.*
import org.stuvvion.stuverp.core.port.output.logistics.LogisticsRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. El join con so_orders y log_shipments limita a la entidad legal elegida. */
@Component
class R2dbcLogisticsAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : LogisticsRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.text(c: String) = get(c, String::class.java)!!
    private fun Readable.long(c: String) = get(c, java.lang.Long::class.java)!!.toLong()
    private fun <T : Any> DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: T?, type: Class<T>) =
        if (value == null) bindNull(name, type) else bind(name, value)

    private fun toCarrier(r: Readable) = Carrier(r.uuid("id"), r.uuid("tenant_id"), r.text("identification"), r.text("name"))
    private fun toShipment(r: Readable) = Shipment(r.uuid("id"), r.uuid("tenant_id"), r.long("number"), r.uuid("carrier_id"), r.get("plate", String::class.java),
        r.get("driver", String::class.java), r.text("destination"), r.get("planned_date", LocalDate::class.java)!!, r.get("freight_cost", BigDecimal::class.java)!!,
        ShipmentStatus.valueOf(r.text("status")), emptyList(), r.get("dispatched_date", LocalDate::class.java), r.get("delivered_date", LocalDate::class.java),
        r.get("received_by", String::class.java), r.get("note", String::class.java))

    override suspend fun insertCarrier(c: Carrier): Boolean =
        db.sql("INSERT INTO log_carriers (id, tenant_id, identification, name) VALUES (:id, :t, :d, :n) ON CONFLICT (tenant_id, identification) DO NOTHING")
            .bind("id", c.id).bind("t", c.tenantId).bind("d", c.identification).bind("n", c.name).fetch().awaitRowsUpdated() > 0

    override suspend fun carriers(tenantId: UUID): List<Carrier> =
        db.sql("SELECT * FROM log_carriers WHERE tenant_id = :t ORDER BY name LIMIT 1000").bind("t", tenantId).map(::toCarrier).flow().toList()

    override suspend fun carrier(tenantId: UUID, id: UUID): Carrier? =
        db.sql("SELECT * FROM log_carriers WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCarrier).awaitOneOrNull()

    override suspend fun pendingDeliveries(tenantId: UUID): List<PendingDelivery> =
        db.sql("""SELECT d.id, d.ref, o.number, c.name FROM so_deliveries d JOIN so_orders o ON o.id = d.order_id JOIN ar_customers c ON c.id = o.customer_id
                  WHERE d.tenant_id = :t AND NOT EXISTS (SELECT 1 FROM log_shipment_lines l WHERE l.delivery_id = d.id AND l.active)
                  ORDER BY o.number, d.ref LIMIT 500""")
            .bind("t", tenantId).map { r -> PendingDelivery(r.uuid("id"), r.long("number"), r.text("name"), r.text("ref")) }.flow().toList()

    override suspend fun deliveryExists(tenantId: UUID, deliveryId: UUID): Boolean =
        db.sql("SELECT d.id FROM so_deliveries d JOIN so_orders o ON o.id = d.order_id WHERE d.tenant_id = :t AND d.id = :id")
            .bind("t", tenantId).bind("id", deliveryId).map { r -> r.uuid("id") }.awaitOneOrNull() != null

    override suspend fun nextNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO log_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = log_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.long("last_number") }.awaitOneOrNull()!!

    override suspend fun insert(s: Shipment): Boolean {
        db.sql("""INSERT INTO log_shipments (id, tenant_id, number, carrier_id, plate, driver, destination, planned_date, freight_cost, status)
                  VALUES (:id, :t, :n, :c, :p, :r, :d, :x, :f, :s)""")
            .bind("id", s.id).bind("t", s.tenantId).bind("n", s.number).bind("c", s.carrierId).bind("d", s.destination).bind("x", s.plannedDate)
            .bind("f", s.freightCost).bind("s", s.status.name).bindOrNull("p", s.plate, String::class.java).bindOrNull("r", s.driver, String::class.java)
            .fetch().awaitRowsUpdated()
        return s.deliveryIds.all { delivery ->
            db.sql("INSERT INTO log_shipment_lines (tenant_id, shipment_id, delivery_id, active) VALUES (:t, :s, :d, TRUE) ON CONFLICT DO NOTHING")
                .bind("t", s.tenantId).bind("s", s.id).bind("d", delivery).fetch().awaitRowsUpdated() > 0
        }
    }

    private suspend fun lines(tenantId: UUID, shipmentId: UUID): List<UUID> =
        db.sql("SELECT delivery_id FROM log_shipment_lines WHERE tenant_id = :t AND shipment_id = :s ORDER BY delivery_id")
            .bind("t", tenantId).bind("s", shipmentId).map { r -> r.uuid("delivery_id") }.flow().toList()

    override suspend fun find(tenantId: UUID, id: UUID): Shipment? =
        db.sql("SELECT * FROM log_shipments WHERE tenant_id = :t AND id = :id FOR UPDATE").bind("t", tenantId).bind("id", id).map(::toShipment)
            .awaitOneOrNull()?.let { it.copy(deliveryIds = lines(tenantId, id)) }

    override suspend fun list(tenantId: UUID): List<Shipment> =
        db.sql("SELECT * FROM log_shipments WHERE tenant_id = :t ORDER BY number DESC LIMIT 200").bind("t", tenantId).map(::toShipment).flow().toList()
            .map { it.copy(deliveryIds = lines(tenantId, it.id)) }

    override suspend fun update(s: Shipment, release: Boolean) {
        db.sql("UPDATE log_shipments SET status = :s, dispatched_date = :d, delivered_date = :e, received_by = :r, note = :n WHERE tenant_id = :t AND id = :id")
            .bind("s", s.status.name).bind("t", s.tenantId).bind("id", s.id).bindOrNull("d", s.dispatchedDate, LocalDate::class.java)
            .bindOrNull("e", s.deliveredDate, LocalDate::class.java).bindOrNull("r", s.receivedBy, String::class.java).bindOrNull("n", s.note, String::class.java)
            .fetch().awaitRowsUpdated()
        if (release) db.sql("UPDATE log_shipment_lines SET active = FALSE WHERE tenant_id = :t AND shipment_id = :id").bind("t", s.tenantId).bind("id", s.id)
            .fetch().awaitRowsUpdated()
    }
}
