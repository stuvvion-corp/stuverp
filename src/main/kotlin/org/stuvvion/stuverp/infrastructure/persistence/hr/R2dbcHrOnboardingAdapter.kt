package org.stuvvion.stuverp.infrastructure.persistence.hr

import io.r2dbc.postgresql.codec.Json
import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.awaitRowsUpdated
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.onboarding.*
import org.stuvvion.stuverp.core.port.output.hr.HrOnboardingRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrOnboardingAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrOnboardingRepositoryPort {

    private val json = JsonMapper.builder().build()
    private fun Readable.date(col: String): LocalDate = get(col, LocalDate::class.java)!!
    private fun Readable.instantOrNull(col: String): Instant? = get(col, OffsetDateTime::class.java)?.toInstant()

    // ---------------- Plantillas ----------------

    override suspend fun findTemplate(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM hr_onboarding_templates WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toTemplate).awaitOneOrNull()

    override suspend fun templates(tenantId: UUID, includeInactive: Boolean) =
        db.sql("SELECT * FROM hr_onboarding_templates WHERE tenant_id = :t AND (:all OR active) ORDER BY code").bind("t", tenantId).bind("all", includeInactive)
            .map(::toTemplate).flow().toList()

    override suspend fun templateCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        db.sql("SELECT 1 AS x FROM hr_onboarding_templates WHERE tenant_id = :t AND code = :c AND (CAST(:e AS UUID) IS NULL OR id <> :e)")
            .bind("t", tenantId).bind("c", code).bindOrNull("e", excludeId, UUID::class.java).map { r -> r.int("x") }.awaitOneOrNull() != null

    override suspend fun insertTemplate(t: OnboardingTemplate) {
        db.sql("""INSERT INTO hr_onboarding_templates (id, tenant_id, code, name, position_id, items, active, version, created_at, updated_at)
                  VALUES (:id, :t, :c, :n, :p, :i, :a, :v, :ca, :ua)""")
            .bind("id", t.id).bind("t", t.tenantId).bind("c", t.code).bind("n", t.name).bindOrNull("p", t.positionId, UUID::class.java)
            .bind("i", Json.of(json.writeValueAsString(t.items))).bind("a", t.active).bind("v", t.version).bind("ca", t.createdAt.toOffset()).bind("ua", t.updatedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateTemplate(t: OnboardingTemplate, expectedVersion: Long): OnboardingTemplate? {
        val n = db.sql("""UPDATE hr_onboarding_templates SET code = :c, name = :n, position_id = :p, items = :i, active = :a, version = version + 1, updated_at = :ua
                          WHERE tenant_id = :t AND id = :id AND version = :ev""")
            .bind("c", t.code).bind("n", t.name).bindOrNull("p", t.positionId, UUID::class.java).bind("i", Json.of(json.writeValueAsString(t.items)))
            .bind("a", t.active).bind("ua", t.updatedAt.toOffset()).bind("t", t.tenantId).bind("id", t.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    @Suppress("UNCHECKED_CAST")
    private fun toTemplate(r: Readable) = OnboardingTemplate(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), r.uuidOrNull("position_id"),
        (json.readValue(r.get("items", Json::class.java)!!.asString(), List::class.java) as List<Map<String, Any?>>).map {
            OnboardingItem(it["title"] as String, OnboardingCategory.valueOf(it["category"] as String), OnboardingAssignee.valueOf(it["assignee"] as String),
                (it["dueDays"] as Number).toInt(), it["description"] as String?)
        },
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Planes ----------------

    override suspend fun findPlan(tenantId: UUID, id: UUID) =
        db.sql("SELECT * FROM hr_onboarding_plans WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toPlan).awaitOneOrNull()

    override suspend fun activePlan(tenantId: UUID, employeeId: UUID) =
        db.sql("SELECT * FROM hr_onboarding_plans WHERE tenant_id = :t AND employee_id = :e AND status = 'ACTIVE'").bind("t", tenantId).bind("e", employeeId)
            .map(::toPlan).awaitOneOrNull()

    override suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID) =
        db.sql("SELECT * FROM hr_onboarding_plans WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toPlan).flow().toList()

    override suspend fun plans(tenantId: UUID, status: OnboardingStatus?) =
        db.sql("SELECT * FROM hr_onboarding_plans WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC LIMIT 500")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toPlan).flow().toList()

    override suspend fun insertPlan(p: OnboardingPlan) {
        db.sql("""INSERT INTO hr_onboarding_plans (id, tenant_id, employee_id, template_id, start_date, status, started_by, version, created_at, updated_at)
                  VALUES (:id, :t, :e, :tp, :sd, :s, :sb, :v, :ca, :ua)""")
            .bind("id", p.id).bind("t", p.tenantId).bind("e", p.employeeId).bindOrNull("tp", p.templateId, UUID::class.java).bind("sd", p.startDate)
            .bind("s", p.status.name).bind("sb", p.startedBy).bind("v", p.version).bind("ca", p.createdAt.toOffset()).bind("ua", p.updatedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updatePlan(p: OnboardingPlan, expectedVersion: Long): OnboardingPlan? {
        val n = db.sql("""UPDATE hr_onboarding_plans SET status = :s, completed_at = :c, cancel_reason = :r, version = version + 1, updated_at = :u
                          WHERE tenant_id = :t AND id = :id AND version = :ev""")
            .bind("s", p.status.name).bindOrNull("c", p.completedAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("r", p.cancelReason, String::class.java)
            .bind("u", p.updatedAt.toOffset()).bind("t", p.tenantId).bind("id", p.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun toPlan(r: Readable) = OnboardingPlan(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuidOrNull("template_id"), r.date("start_date"), OnboardingStatus.valueOf(r.string("status")),
        r.uuid("started_by"), r.instantOrNull("completed_at"), r.stringOrNull("cancel_reason"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Tareas ----------------

    override suspend fun tasks(tenantId: UUID, planId: UUID) =
        db.sql("SELECT * FROM hr_onboarding_tasks WHERE tenant_id = :t AND plan_id = :p ORDER BY due_date, created_at, title").bind("t", tenantId).bind("p", planId)
            .map(::toTask).flow().toList()

    override suspend fun insertTasks(tasks: List<OnboardingTask>) {
        tasks.forEach { k ->
            db.sql("""INSERT INTO hr_onboarding_tasks (id, tenant_id, plan_id, employee_id, title, description, category, assignee, due_date, done, version, created_at)
                      VALUES (:id, :t, :p, :e, :ti, :d, :c, :a, :dd, FALSE, 0, :ca)""")
                .bind("id", k.id).bind("t", k.tenantId).bind("p", k.planId).bind("e", k.employeeId).bind("ti", k.title).bindOrNull("d", k.description, String::class.java)
                .bind("c", k.category.name).bind("a", k.assignee.name).bind("dd", k.dueDate).bind("ca", k.createdAt.toOffset()).fetch().awaitRowsUpdated()
        }
    }

    override suspend fun updateTask(t: OnboardingTask, expectedVersion: Long): OnboardingTask? {
        val n = db.sql("""UPDATE hr_onboarding_tasks SET done = :d, notes = :n, done_by = :b, done_at = :a, version = version + 1
                          WHERE tenant_id = :t AND id = :id AND version = :ev""")
            .bind("d", t.done).bindOrNull("n", t.notes, String::class.java).bindOrNull("b", t.doneBy, UUID::class.java)
            .bindOrNull("a", t.doneAt?.toOffset(), OffsetDateTime::class.java).bind("t", t.tenantId).bind("id", t.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    override suspend fun overdueTasks(tenantId: UUID, before: LocalDate) =
        db.sql("""SELECT k.* FROM hr_onboarding_tasks k JOIN hr_onboarding_plans p ON p.id = k.plan_id
                  WHERE k.tenant_id = :t AND p.status = 'ACTIVE' AND NOT k.done AND k.due_date < :d ORDER BY k.due_date LIMIT 500""")
            .bind("t", tenantId).bind("d", before).map(::toTask).flow().toList()

    private fun toTask(r: Readable) = OnboardingTask(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("plan_id"), r.uuid("employee_id"), r.string("title"), r.stringOrNull("description"),
        OnboardingCategory.valueOf(r.string("category")), OnboardingAssignee.valueOf(r.string("assignee")), r.date("due_date"), r.bool("done"),
        r.stringOrNull("notes"), r.uuidOrNull("done_by"), r.instantOrNull("done_at"), r.long("version"), r.instant("created_at"),
    )
}
