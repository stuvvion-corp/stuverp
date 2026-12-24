package org.stuvvion.stuverp.infrastructure.persistence.crm

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.crm.*
import org.stuvvion.stuverp.core.port.output.crm.CrmRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

/** Toda consulta filtra por tenant_id. */
@Component
class R2dbcCrmAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : CrmRepositoryPort {
    private fun Readable.uuid(c: String) = get(c, UUID::class.java)!!
    private fun Readable.text(c: String) = get(c, String::class.java)
    private fun <T : Any> DatabaseClient.GenericExecuteSpec.bindOrNull(name: String, value: T?, type: Class<T>) =
        if (value == null) bindNull(name, type) else bind(name, value)

    private fun toOpportunity(r: Readable) = Opportunity(r.uuid("id"), r.uuid("tenant_id"), r.text("title")!!, r.get("customer_id", UUID::class.java),
        r.text("contact_name"), r.text("contact_email"), r.text("contact_phone"), Stage.valueOf(r.text("stage")!!), r.get("amount", BigDecimal::class.java)!!,
        r.get("expected_close", LocalDate::class.java), r.text("lost_reason"), r.get("order_id", UUID::class.java), r.uuid("created_by"))

    private fun toActivity(r: Readable) = Activity(r.uuid("id"), r.uuid("opportunity_id"), ActivityType.valueOf(r.text("type")!!), r.text("note")!!,
        r.get("due_date", LocalDate::class.java), r.get("done_at", OffsetDateTime::class.java)?.toInstant(), r.uuid("created_by"))

    override suspend fun insert(o: Opportunity) {
        db.sql("""INSERT INTO crm_opportunities (id, tenant_id, title, customer_id, contact_name, contact_email, contact_phone, stage, amount, expected_close, created_by)
                  VALUES (:id, :t, :ti, :c, :n, :e, :p, :s, :a, :x, :u)""")
            .bind("id", o.id).bind("t", o.tenantId).bind("ti", o.title).bind("s", o.stage.name).bind("a", o.amount).bind("u", o.createdBy)
            .bindOrNull("c", o.customerId, UUID::class.java).bindOrNull("n", o.contactName, String::class.java).bindOrNull("e", o.contactEmail, String::class.java)
            .bindOrNull("p", o.contactPhone, String::class.java).bindOrNull("x", o.expectedClose, LocalDate::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun find(tenantId: UUID, id: UUID, lock: Boolean): Opportunity? =
        db.sql("SELECT * FROM crm_opportunities WHERE tenant_id = :t AND id = :id" + if (lock) " FOR UPDATE" else "").bind("t", tenantId).bind("id", id).map(::toOpportunity).awaitOneOrNull()

    override suspend fun list(tenantId: UUID): List<Opportunity> =
        db.sql("SELECT * FROM crm_opportunities WHERE tenant_id = :t ORDER BY stage IN ('WON','LOST'), expected_close NULLS LAST, amount DESC LIMIT 1000")
            .bind("t", tenantId).map(::toOpportunity).flow().toList()

    override suspend fun update(o: Opportunity) {
        db.sql("UPDATE crm_opportunities SET stage = :s, customer_id = :c, lost_reason = :r, order_id = :o WHERE tenant_id = :t AND id = :id")
            .bind("s", o.stage.name).bind("t", o.tenantId).bind("id", o.id)
            .bindOrNull("c", o.customerId, UUID::class.java).bindOrNull("r", o.lostReason, String::class.java).bindOrNull("o", o.orderId, UUID::class.java)
            .fetch().awaitRowsUpdated()
    }

    override suspend fun addActivity(tenantId: UUID, a: Activity) {
        db.sql("INSERT INTO crm_activities (id, tenant_id, opportunity_id, type, note, due_date, done_at, created_by) VALUES (:id, :t, :o, :k, :n, :d, :x, :u)")
            .bind("id", a.id).bind("t", tenantId).bind("o", a.opportunityId).bind("k", a.type.name).bind("n", a.note).bind("u", a.createdBy)
            .bindOrNull("d", a.dueDate, LocalDate::class.java).bindOrNull("x", a.doneAt?.atOffset(ZoneOffset.UTC), OffsetDateTime::class.java).fetch().awaitRowsUpdated()
    }

    override suspend fun activities(tenantId: UUID, opportunityId: UUID): List<Activity> =
        db.sql("SELECT * FROM crm_activities WHERE tenant_id = :t AND opportunity_id = :o ORDER BY done_at IS NOT NULL, due_date NULLS LAST, id LIMIT 500")
            .bind("t", tenantId).bind("o", opportunityId).map(::toActivity).flow().toList()

    override suspend fun pendingActivities(tenantId: UUID): List<Activity> =
        db.sql("SELECT * FROM crm_activities WHERE tenant_id = :t AND done_at IS NULL LIMIT 5000").bind("t", tenantId).map(::toActivity).flow().toList()

    override suspend fun complete(tenantId: UUID, activityId: UUID): Boolean =
        db.sql("UPDATE crm_activities SET done_at = NOW() WHERE tenant_id = :t AND id = :id AND done_at IS NULL").bind("t", tenantId).bind("id", activityId).fetch().awaitRowsUpdated() > 0
}
