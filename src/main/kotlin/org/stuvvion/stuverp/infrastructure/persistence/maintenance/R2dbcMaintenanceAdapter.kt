package org.stuvvion.stuverp.infrastructure.persistence.maintenance

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.maintenance.*
import org.stuvvion.stuverp.core.port.output.maintenance.MaintenanceRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcMaintenanceAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : MaintenanceRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.text(c: String) = get(c, String::class.java)!!
    private fun Readable.dec(c: String) = get(c, BigDecimal::class.java)!!
    private fun Readable.date(c: String) = get(c, LocalDate::class.java)!!
    private fun <T : Any> DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: T?, type: Class<T>) =
        if (value == null) bindNull(name, type) else bind(name, value)

    private fun toEquipment(r: Readable) = Equipment(r.uuid("id"), r.uuid("tenant_id"), r.text("code"), r.text("name"), r.get("location", String::class.java))
    private fun toPlan(r: Readable) = MaintenancePlan(r.uuid("id"), r.uuid("equipment_id"), r.text("title"), r.get("every_days", Integer::class.java)!!.toInt(), r.date("next_due"))
    private fun toOrder(r: Readable) = WorkOrder(r.uuid("id"), r.uuid("tenant_id"), r.get("number", java.lang.Long::class.java)!!.toLong(), r.uuid("equipment_id"),
        r.get("plan_id", UUID::class.java), WorkType.valueOf(r.text("type")), r.text("description"), r.date("due_date"), WorkStatus.valueOf(r.text("status")),
        r.get("done_date", LocalDate::class.java), r.dec("parts_cost"), r.dec("labor_cost"), r.get("notes", String::class.java))

    override suspend fun insertEquipment(e: Equipment): Boolean =
        db.sql("INSERT INTO mnt_equipment (id, tenant_id, code, name, location) VALUES (:id, :t, :c, :n, :l) ON CONFLICT (tenant_id, code) DO NOTHING")
            .bind("id", e.id).bind("t", e.tenantId).bind("c", e.code).bind("n", e.name).bindOrNull("l", e.location, String::class.java).fetch().awaitRowsUpdated() > 0

    override suspend fun equipment(tenantId: UUID): List<Equipment> =
        db.sql("SELECT * FROM mnt_equipment WHERE tenant_id = :t ORDER BY code LIMIT 1000").bind("t", tenantId).map(::toEquipment).flow().toList()

    override suspend fun findEquipment(tenantId: UUID, id: UUID): Equipment? =
        db.sql("SELECT * FROM mnt_equipment WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toEquipment).awaitOneOrNull()

    override suspend fun insertPlan(tenantId: UUID, p: MaintenancePlan) {
        db.sql("INSERT INTO mnt_plans (id, tenant_id, equipment_id, title, every_days, next_due) VALUES (:id, :t, :e, :n, :d, :x)")
            .bind("id", p.id).bind("t", tenantId).bind("e", p.equipmentId).bind("n", p.title).bind("d", p.everyDays).bind("x", p.nextDue).fetch().awaitRowsUpdated()
    }

    // El join con mnt_equipment limita a la entidad legal elegida. FOR UPDATE serializa dos generaciones a la vez.
    override suspend fun duePlans(tenantId: UUID, until: LocalDate): List<MaintenancePlan> =
        db.sql("""SELECT p.* FROM mnt_plans p JOIN mnt_equipment e ON e.id = p.equipment_id WHERE p.tenant_id = :t AND p.next_due <= :u
                  AND NOT EXISTS (SELECT 1 FROM mnt_work_orders o WHERE o.plan_id = p.id AND o.status = 'OPEN') ORDER BY p.next_due FOR UPDATE OF p""")
            .bind("t", tenantId).bind("u", until).map(::toPlan).flow().toList()

    override suspend fun plan(tenantId: UUID, id: UUID): MaintenancePlan? =
        db.sql("SELECT * FROM mnt_plans WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toPlan).awaitOneOrNull()

    override suspend fun reschedule(tenantId: UUID, planId: UUID, nextDue: LocalDate) {
        db.sql("UPDATE mnt_plans SET next_due = :d WHERE tenant_id = :t AND id = :id").bind("d", nextDue).bind("t", tenantId).bind("id", planId).fetch().awaitRowsUpdated()
    }

    override suspend fun nextNumber(tenantId: UUID): Long =
        db.sql("INSERT INTO mnt_counters (tenant_id, last_number) VALUES (:t, 1) ON CONFLICT (tenant_id) DO UPDATE SET last_number = mnt_counters.last_number + 1 RETURNING last_number")
            .bind("t", tenantId).map { r -> r.get("last_number", java.lang.Long::class.java)!!.toLong() }.awaitOneOrNull()!!

    override suspend fun insertOrder(o: WorkOrder) {
        db.sql("""INSERT INTO mnt_work_orders (id, tenant_id, number, equipment_id, plan_id, type, description, due_date, status, parts_cost, labor_cost)
                  VALUES (:id, :t, :n, :e, :p, :k, :d, :x, :s, 0, 0)""")
            .bind("id", o.id).bind("t", o.tenantId).bind("n", o.number).bind("e", o.equipmentId).bind("k", o.type.name).bind("d", o.description)
            .bind("x", o.dueDate).bind("s", o.status.name).bindOrNull("p", o.planId, UUID::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun order(tenantId: UUID, id: UUID, lock: Boolean): WorkOrder? =
        db.sql("SELECT * FROM mnt_work_orders WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toOrder).awaitOneOrNull()

    override suspend fun orders(tenantId: UUID): List<WorkOrder> =
        db.sql("SELECT * FROM mnt_work_orders WHERE tenant_id = :t ORDER BY status <> 'OPEN', due_date LIMIT 500").bind("t", tenantId).map(::toOrder).flow().toList()

    override suspend fun update(o: WorkOrder) {
        db.sql("UPDATE mnt_work_orders SET status = :s, done_date = :d, parts_cost = :p, labor_cost = :l, notes = :n WHERE tenant_id = :t AND id = :id")
            .bind("s", o.status.name).bind("p", o.partsCost).bind("l", o.laborCost).bind("t", o.tenantId).bind("id", o.id)
            .bindOrNull("d", o.doneDate, LocalDate::class.java).bindOrNull("n", o.notes, String::class.java).fetch().awaitRowsUpdated()
    }
}
