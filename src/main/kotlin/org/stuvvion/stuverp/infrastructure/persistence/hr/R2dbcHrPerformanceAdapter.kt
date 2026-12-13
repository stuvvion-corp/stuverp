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
import org.stuvvion.stuverp.core.model.hr.performance.*
import org.stuvvion.stuverp.core.port.output.hr.HrPerformanceRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrPerformanceAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrPerformanceRepositoryPort {

    private val json = JsonMapper.builder().build()
    private fun jsonOf(v: Any) = Json.of(json.writeValueAsString(v))

    @Suppress("UNCHECKED_CAST")
    private fun mapOf(r: Readable, col: String): Map<String, Any?> = json.readValue(r.get(col, Json::class.java)!!.asString(), Map::class.java) as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun listOf(r: Readable, col: String): List<Any?> = json.readValue(r.get(col, Json::class.java)!!.asString(), List::class.java) as List<Any?>

    // ---------------- Ciclos ----------------

    override suspend fun findCycle(tenantId: UUID, id: UUID): ReviewCycle? =
        db.sql("SELECT * FROM hr_review_cycles WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCycle).awaitOneOrNull()

    override suspend fun listCycles(tenantId: UUID): List<ReviewCycle> =
        db.sql("SELECT * FROM hr_review_cycles WHERE tenant_id = :t ORDER BY period_start DESC").bind("t", tenantId).map(::toCycle).flow().toList()

    override suspend fun insertCycle(c: ReviewCycle) {
        bindCycle(db.sql(
            """INSERT INTO hr_review_cycles (id, tenant_id, name, model, period_start, period_end, goal_weight_pct, relation_weights, min_group_size,
                   low_below, high_from, competencies, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :name, :model, :ps, :pe, :gw, :rw, :mg, :lb, :hf, :comp, :st, :by, :v, :c, :u)"""
        ), c).bind("model", c.model.name).bind("by", c.createdBy).bind("v", c.version).bind("c", c.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCycle(c: ReviewCycle, expectedVersion: Long): ReviewCycle? {
        val n = bindCycle(db.sql(
            """UPDATE hr_review_cycles SET name = :name, model = :model, period_start = :ps, period_end = :pe, goal_weight_pct = :gw, relation_weights = :rw,
                   min_group_size = :mg, low_below = :lb, high_from = :hf, competencies = :comp, status = :st, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), c).bind("model", c.model.name).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun bindCycle(spec: DatabaseClient.GenericExecuteSpec, c: ReviewCycle) =
        spec.bind("id", c.id).bind("t", c.tenantId).bind("name", c.name).bind("ps", c.periodStart).bind("pe", c.periodEnd).bind("gw", c.goalWeightPct)
            .bind("rw", jsonOf(c.relationWeights.mapKeys { it.key.name })).bind("mg", c.minGroupSize).bind("lb", c.lowBelow).bind("hf", c.highFrom)
            .bind("comp", jsonOf(c.competencies)).bind("st", c.status.name).bind("u", c.updatedAt.toOffset())

    private fun toCycle(r: Readable) = ReviewCycle(
        r.uuid("id"), r.uuid("tenant_id"), r.string("name"), ReviewModel.valueOf(r.string("model")), r.get("period_start", LocalDate::class.java)!!,
        r.get("period_end", LocalDate::class.java)!!, r.int("goal_weight_pct"),
        mapOf(r, "relation_weights").entries.associate { Relation.valueOf(it.key) to (it.value as Number).toInt() },
        r.int("min_group_size"), r.int("low_below"), r.int("high_from"), listOf(r, "competencies").map { it.toString() },
        CycleStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- KPI ----------------

    override suspend fun findKpi(tenantId: UUID, id: UUID): Kpi? =
        db.sql("SELECT * FROM hr_kpis WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toKpi).awaitOneOrNull()

    override suspend fun kpisByPosition(tenantId: UUID, positionId: UUID, includeInactive: Boolean): List<Kpi> =
        db.sql("SELECT * FROM hr_kpis WHERE tenant_id = :t AND position_id = :p AND (active OR :all) ORDER BY code")
            .bind("t", tenantId).bind("p", positionId).bind("all", includeInactive).map(::toKpi).flow().toList()

    override suspend fun kpiCodeExists(tenantId: UUID, positionId: UUID, code: String): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_kpis WHERE tenant_id = :t AND position_id = :p AND code = :c").bind("t", tenantId).bind("p", positionId)
            .bind("c", code).map { r -> r.long("n") }.awaitOneOrNull()!! > 0

    override suspend fun insertKpi(k: Kpi) {
        db.sql("INSERT INTO hr_kpis (id, tenant_id, position_id, code, name, unit, default_target, active, created_at) VALUES (:id, :t, :p, :c, :n, :u, :dt, :a, :at)")
            .bind("id", k.id).bind("t", k.tenantId).bind("p", k.positionId).bind("c", k.code).bind("n", k.name).bind("u", k.unit)
            .bindOrNull("dt", k.defaultTarget, BigDecimal::class.java).bind("a", k.active).bind("at", k.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun setKpiActive(tenantId: UUID, id: UUID, active: Boolean) {
        db.sql("UPDATE hr_kpis SET active = :a WHERE tenant_id = :t AND id = :id").bind("a", active).bind("t", tenantId).bind("id", id).fetch().awaitRowsUpdated()
    }

    private fun toKpi(r: Readable) = Kpi(r.uuid("id"), r.uuid("tenant_id"), r.uuid("position_id"), r.string("code"), r.string("name"), r.string("unit"),
        r.decimalOrNull("default_target"), r.bool("active"), r.instant("created_at"))

    // ---------------- Metas ----------------

    override suspend fun findGoal(tenantId: UUID, id: UUID): Goal? =
        db.sql("SELECT * FROM hr_goals WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toGoal).awaitOneOrNull()

    override suspend fun goalsByEmployee(tenantId: UUID, cycleId: UUID, employeeId: UUID): List<Goal> =
        db.sql("SELECT * FROM hr_goals WHERE tenant_id = :t AND cycle_id = :c AND employee_id = :e ORDER BY created_at")
            .bind("t", tenantId).bind("c", cycleId).bind("e", employeeId).map(::toGoal).flow().toList()

    override suspend fun goalsByUnit(tenantId: UUID, cycleId: UUID, orgUnitId: UUID): List<Goal> =
        db.sql("SELECT * FROM hr_goals WHERE tenant_id = :t AND cycle_id = :c AND org_unit_id = :u ORDER BY created_at")
            .bind("t", tenantId).bind("c", cycleId).bind("u", orgUnitId).map(::toGoal).flow().toList()

    override suspend fun insertGoal(g: Goal) {
        bindGoal(db.sql(
            """INSERT INTO hr_goals (id, tenant_id, cycle_id, scope, employee_id, org_unit_id, aligned_to_goal_id, kpi_id, title, description, unit, target,
                   progress, weight, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :cy, :sc, :e, :ou, :al, :kpi, :title, :desc, :unit, :tg, :pr, :w, :st, :by, :v, :c, :u)"""
        ), g).bind("cy", g.cycleId).bind("sc", g.scope.name).bindOrNull("e", g.employeeId, UUID::class.java).bindOrNull("ou", g.orgUnitId, UUID::class.java)
            .bindOrNull("al", g.alignedToGoalId, UUID::class.java).bindOrNull("kpi", g.kpiId, UUID::class.java).bind("title", g.title)
            .bindOrNull("desc", g.description, String::class.java).bind("unit", g.unit).bind("tg", g.target).bind("w", g.weight).bind("by", g.createdBy)
            .bind("v", g.version).bind("c", g.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateGoal(g: Goal, expectedVersion: Long): Goal? {
        val n = bindGoal(db.sql(
            "UPDATE hr_goals SET progress = :pr, status = :st, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev"
        ), g).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else g.copy(version = expectedVersion + 1)
    }

    private fun bindGoal(spec: DatabaseClient.GenericExecuteSpec, g: Goal) =
        spec.bind("id", g.id).bind("t", g.tenantId).bind("pr", g.progress).bind("st", g.status.name).bind("u", g.updatedAt.toOffset())

    private fun toGoal(r: Readable) = Goal(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("cycle_id"), GoalScope.valueOf(r.string("scope")), r.uuidOrNull("employee_id"), r.uuidOrNull("org_unit_id"),
        r.uuidOrNull("aligned_to_goal_id"), r.uuidOrNull("kpi_id"), r.string("title"), r.stringOrNull("description"), r.string("unit"),
        r.decimalOrNull("target")!!, r.decimalOrNull("progress")!!, r.int("weight"), GoalStatus.valueOf(r.string("status")), r.uuid("created_by"),
        r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Evaluaciones ----------------

    override suspend fun findReview(tenantId: UUID, id: UUID): PerformanceReview? =
        db.sql("SELECT * FROM hr_performance_reviews WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toReview).awaitOneOrNull()

    override suspend fun findReview(tenantId: UUID, cycleId: UUID, employeeId: UUID): PerformanceReview? =
        db.sql("SELECT * FROM hr_performance_reviews WHERE tenant_id = :t AND cycle_id = :c AND employee_id = :e")
            .bind("t", tenantId).bind("c", cycleId).bind("e", employeeId).map(::toReview).awaitOneOrNull()

    override suspend fun reviewsByCycle(tenantId: UUID, cycleId: UUID): List<PerformanceReview> =
        db.sql("SELECT * FROM hr_performance_reviews WHERE tenant_id = :t AND cycle_id = :c ORDER BY created_at").bind("t", tenantId).bind("c", cycleId)
            .map(::toReview).flow().toList()

    override suspend fun reviewsByEmployee(tenantId: UUID, employeeId: UUID): List<PerformanceReview> =
        db.sql("SELECT * FROM hr_performance_reviews WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toReview).flow().toList()

    override suspend fun insertReview(r: PerformanceReview) {
        db.sql("INSERT INTO hr_performance_reviews (id, tenant_id, cycle_id, employee_id, status, version, created_at, updated_at) VALUES (:id, :t, :c, :e, :st, :v, :ca, :u)")
            .bind("id", r.id).bind("t", r.tenantId).bind("c", r.cycleId).bind("e", r.employeeId).bind("st", r.status.name).bind("v", r.version)
            .bind("ca", r.createdAt.toOffset()).bind("u", r.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateReview(r: PerformanceReview, expectedVersion: Long): PerformanceReview? {
        val n = db.sql(
            """UPDATE hr_performance_reviews SET status = :st, suggested_score = :ss, final_score = :fs, potential = :pot, calibration_note = :cn,
                   calibrated_by = :cb, calibrated_at = :cat, employee_comment = :ec, acknowledged_at = :aat, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ).bind("st", r.status.name).bindOrNull("ss", r.suggestedScore, BigDecimal::class.java).bindOrNull("fs", r.finalScore, BigDecimal::class.java)
            .bindOrNull("pot", r.potential, Integer::class.java).bindOrNull("cn", r.calibrationNote, String::class.java).bindOrNull("cb", r.calibratedBy, UUID::class.java)
            .bindOrNull("cat", r.calibratedAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("ec", r.employeeComment, String::class.java)
            .bindOrNull("aat", r.acknowledgedAt?.toOffset(), OffsetDateTime::class.java).bind("u", r.updatedAt.toOffset()).bind("t", r.tenantId).bind("id", r.id)
            .bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    private fun toReview(r: Readable) = PerformanceReview(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("cycle_id"), r.uuid("employee_id"), ReviewStatus.valueOf(r.string("status")), r.decimalOrNull("suggested_score"),
        r.decimalOrNull("final_score"), r.get("potential", Integer::class.java)?.toInt(), r.stringOrNull("calibration_note"), r.uuidOrNull("calibrated_by"),
        r.get("calibrated_at", OffsetDateTime::class.java)?.toInstant(), r.stringOrNull("employee_comment"),
        r.get("acknowledged_at", OffsetDateTime::class.java)?.toInstant(), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Respuestas ----------------

    override suspend fun findResponse(tenantId: UUID, id: UUID): ReviewResponse? =
        db.sql("SELECT * FROM hr_review_responses WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toResponse).awaitOneOrNull()

    override suspend fun responsesByReview(tenantId: UUID, reviewId: UUID): List<ReviewResponse> =
        db.sql("SELECT * FROM hr_review_responses WHERE tenant_id = :t AND review_id = :r ORDER BY relation, id").bind("t", tenantId).bind("r", reviewId)
            .map(::toResponse).flow().toList()

    override suspend fun pendingByReviewer(tenantId: UUID, reviewerId: UUID): List<ReviewResponse> =
        db.sql("SELECT * FROM hr_review_responses WHERE tenant_id = :t AND reviewer_id = :r AND status = 'PENDING' ORDER BY id").bind("t", tenantId)
            .bind("r", reviewerId).map(::toResponse).flow().toList()

    override suspend fun insertResponse(r: ReviewResponse) {
        db.sql("INSERT INTO hr_review_responses (id, tenant_id, review_id, reviewer_id, relation, status, ratings) VALUES (:id, :t, :rv, :rr, :rel, :st, :ra)")
            .bind("id", r.id).bind("t", r.tenantId).bind("rv", r.reviewId).bind("rr", r.reviewerId).bind("rel", r.relation.name).bind("st", r.status.name)
            .bind("ra", jsonOf(r.ratings)).fetch().awaitRowsUpdated()
    }

    override suspend fun updateResponse(r: ReviewResponse) {
        db.sql("UPDATE hr_review_responses SET status = :st, ratings = :ra, comments = :cm, submitted_at = :sa WHERE tenant_id = :t AND id = :id")
            .bind("st", r.status.name).bind("ra", jsonOf(r.ratings)).bindOrNull("cm", r.comments, String::class.java)
            .bindOrNull("sa", r.submittedAt?.toOffset(), OffsetDateTime::class.java).bind("t", r.tenantId).bind("id", r.id).fetch().awaitRowsUpdated()
    }

    private fun toResponse(r: Readable) = ReviewResponse(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("review_id"), r.uuid("reviewer_id"), Relation.valueOf(r.string("relation")), ResponseStatus.valueOf(r.string("status")),
        mapOf(r, "ratings").mapValues { (it.value as Number).toInt() }, r.stringOrNull("comments"), r.get("submitted_at", OffsetDateTime::class.java)?.toInstant(),
    )

    // ---------------- Planes ----------------

    override suspend fun findPlan(tenantId: UUID, id: UUID): ImprovementPlan? =
        db.sql("SELECT * FROM hr_improvement_plans WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toPlan).awaitOneOrNull()

    override suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID): List<ImprovementPlan> =
        db.sql("SELECT * FROM hr_improvement_plans WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toPlan).flow().toList()

    override suspend fun insertPlan(p: ImprovementPlan) {
        db.sql(
            """INSERT INTO hr_improvement_plans (id, tenant_id, employee_id, review_id, reason, start_date, due_date, status, outcome, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :e, :rv, :rs, :sd, :dd, :st, :oc, :by, :v, :c, :u)"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("e", p.employeeId).bindOrNull("rv", p.reviewId, UUID::class.java).bind("rs", p.reason).bind("sd", p.startDate)
            .bind("dd", p.dueDate).bind("st", p.status.name).bindOrNull("oc", p.outcome, String::class.java).bind("by", p.createdBy).bind("v", p.version)
            .bind("c", p.createdAt.toOffset()).bind("u", p.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updatePlan(p: ImprovementPlan, expectedVersion: Long): ImprovementPlan? {
        val n = db.sql("UPDATE hr_improvement_plans SET status = :st, outcome = :oc, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("st", p.status.name).bindOrNull("oc", p.outcome, String::class.java).bind("u", p.updatedAt.toOffset()).bind("t", p.tenantId).bind("id", p.id)
            .bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun toPlan(r: Readable) = ImprovementPlan(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuidOrNull("review_id"), r.string("reason"), r.get("start_date", LocalDate::class.java)!!,
        r.get("due_date", LocalDate::class.java)!!, PlanStatus.valueOf(r.string("status")), r.stringOrNull("outcome"), r.uuid("created_by"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun actions(tenantId: UUID, planId: UUID): List<ImprovementAction> =
        db.sql("SELECT * FROM hr_improvement_actions WHERE tenant_id = :t AND plan_id = :p ORDER BY due_date, id").bind("t", tenantId).bind("p", planId).map { r ->
            ImprovementAction(r.uuid("id"), r.uuid("tenant_id"), r.uuid("plan_id"), r.string("description"), r.get("due_date", LocalDate::class.java)!!,
                r.get("done_at", OffsetDateTime::class.java)?.toInstant(), r.stringOrNull("done_note"))
        }.flow().toList()

    override suspend fun insertAction(a: ImprovementAction) {
        db.sql("INSERT INTO hr_improvement_actions (id, tenant_id, plan_id, description, due_date) VALUES (:id, :t, :p, :d, :dd)")
            .bind("id", a.id).bind("t", a.tenantId).bind("p", a.planId).bind("d", a.description).bind("dd", a.dueDate).fetch().awaitRowsUpdated()
    }

    override suspend fun updateAction(a: ImprovementAction) {
        db.sql("UPDATE hr_improvement_actions SET done_at = :d, done_note = :n WHERE tenant_id = :t AND id = :id")
            .bindOrNull("d", a.doneAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("n", a.doneNote, String::class.java).bind("t", a.tenantId).bind("id", a.id)
            .fetch().awaitRowsUpdated()
    }
}
