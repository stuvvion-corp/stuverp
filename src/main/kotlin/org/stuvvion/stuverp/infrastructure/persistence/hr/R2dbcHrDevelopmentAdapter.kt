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
import org.stuvvion.stuverp.core.model.hr.development.*
import org.stuvvion.stuverp.core.port.output.hr.HrDevelopmentRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

@Component
class R2dbcHrDevelopmentAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrDevelopmentRepositoryPort {

    private val json = JsonMapper.builder().build()
    private fun jsonOf(v: Any) = Json.of(json.writeValueAsString(v))
    private fun Readable.json(col: String): Any = json.readValue(get(col, Json::class.java)!!.asString(), Any::class.java)
    private fun Readable.date(col: String): LocalDate = get(col, LocalDate::class.java)!!
    private fun Readable.intOrNull(col: String): Int? = get(col, Integer::class.java)?.toInt()

    // ---------------- Requisitos ----------------

    override suspend fun requirements(tenantId: UUID, positionId: UUID): List<PositionRequirement> =
        db.sql("SELECT competency, required_level, critical FROM hr_position_requirements WHERE tenant_id = :t AND position_id = :p ORDER BY competency")
            .bind("t", tenantId).bind("p", positionId)
            .map { r -> PositionRequirement(r.string("competency"), r.int("required_level"), r.bool("critical")) }.flow().toList()

    override suspend fun replaceRequirements(tenantId: UUID, positionId: UUID, requirements: List<PositionRequirement>) {
        db.sql("DELETE FROM hr_position_requirements WHERE tenant_id = :t AND position_id = :p").bind("t", tenantId).bind("p", positionId).fetch().awaitRowsUpdated()
        requirements.forEach {
            db.sql("INSERT INTO hr_position_requirements (tenant_id, position_id, competency, required_level, critical) VALUES (:t, :p, :c, :l, :cr)")
                .bind("t", tenantId).bind("p", positionId).bind("c", it.competency).bind("l", it.requiredLevel).bind("cr", it.critical).fetch().awaitRowsUpdated()
        }
    }

    // ---------------- Cursos ----------------

    override suspend fun findCourse(tenantId: UUID, id: UUID): TrainingCourse? =
        db.sql("SELECT * FROM hr_training_courses WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCourse).awaitOneOrNull()

    override suspend fun listCourses(tenantId: UUID, includeInactive: Boolean): List<TrainingCourse> =
        db.sql("SELECT * FROM hr_training_courses WHERE tenant_id = :t AND (active OR :all) ORDER BY code").bind("t", tenantId).bind("all", includeInactive)
            .map(::toCourse).flow().toList()

    override suspend fun courseCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_training_courses WHERE tenant_id = :t AND code = :c AND (CAST(:x AS UUID) IS NULL OR id <> :x)")
            .bind("t", tenantId).bind("c", code).bindOrNull("x", excludeId, UUID::class.java).map { r -> r.long("n") }.awaitOneOrNull()!! > 0

    override suspend fun insertCourse(c: TrainingCourse) {
        bindCourse(db.sql(
            """INSERT INTO hr_training_courses (id, tenant_id, code, name, description, provider, modality, hours, competencies, certification_issuer,
                   certification_validity_months, active, version, created_at, updated_at)
               VALUES (:id, :t, :code, :name, :d, :p, :m, :h, :comp, :ci, :cv, :a, :v, :c, :u)"""
        ), c).bind("v", c.version).bind("c", c.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCourse(c: TrainingCourse, expectedVersion: Long): TrainingCourse? {
        val n = bindCourse(db.sql(
            """UPDATE hr_training_courses SET code = :code, name = :name, description = :d, provider = :p, modality = :m, hours = :h, competencies = :comp,
                   certification_issuer = :ci, certification_validity_months = :cv, active = :a, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), c).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun bindCourse(s: DatabaseClient.GenericExecuteSpec, c: TrainingCourse) =
        s.bind("id", c.id).bind("t", c.tenantId).bind("code", c.code).bind("name", c.name).bindOrNull("d", c.description, String::class.java)
            .bindOrNull("p", c.provider, String::class.java).bind("m", c.modality.name).bind("h", c.hours).bind("comp", jsonOf(c.competencies))
            .bindOrNull("ci", c.certificationIssuer, String::class.java).bindOrNull("cv", c.certificationValidityMonths, Integer::class.java)
            .bind("a", c.active).bind("u", c.updatedAt.toOffset())

    @Suppress("UNCHECKED_CAST")
    private fun toCourse(r: Readable) = TrainingCourse(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), r.stringOrNull("description"), r.stringOrNull("provider"),
        TrainingModality.valueOf(r.string("modality")), r.decimalOrNull("hours")!!,
        (r.json("competencies") as Map<String, Any?>).mapValues { (it.value as Number).toInt() },
        r.stringOrNull("certification_issuer"), r.intOrNull("certification_validity_months"), r.bool("active"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Convocatorias ----------------

    override suspend fun findSession(tenantId: UUID, id: UUID): TrainingSession? =
        db.sql("SELECT * FROM hr_training_sessions WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSession).awaitOneOrNull()

    override suspend fun sessions(tenantId: UUID, courseId: UUID?, status: SessionStatus?): List<TrainingSession> =
        db.sql("""SELECT * FROM hr_training_sessions WHERE tenant_id = :t AND (CAST(:c AS UUID) IS NULL OR course_id = :c)
                  AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY start_date DESC""")
            .bind("t", tenantId).bindOrNull("c", courseId, UUID::class.java).bindOrNull("s", status?.name, String::class.java).map(::toSession).flow().toList()

    override suspend fun insertSession(s: TrainingSession) {
        bindSession(db.sql(
            """INSERT INTO hr_training_sessions (id, tenant_id, course_id, start_date, end_date, capacity, location, instructor, cost_per_participant,
                   min_attendance_pct, passing_score, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :course, :sd, :ed, :cap, :loc, :ins, :cost, :att, :ps, :st, :by, :v, :c, :u)"""
        ), s).bind("course", s.courseId).bind("by", s.createdBy).bind("v", s.version).bind("c", s.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateSession(s: TrainingSession, expectedVersion: Long): TrainingSession? {
        val n = bindSession(db.sql(
            """UPDATE hr_training_sessions SET start_date = :sd, end_date = :ed, capacity = :cap, location = :loc, instructor = :ins, cost_per_participant = :cost,
                   min_attendance_pct = :att, passing_score = :ps, status = :st, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), s).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else s.copy(version = expectedVersion + 1)
    }

    private fun bindSession(q: DatabaseClient.GenericExecuteSpec, s: TrainingSession) =
        q.bind("id", s.id).bind("t", s.tenantId).bind("sd", s.startDate).bind("ed", s.endDate).bind("cap", s.capacity)
            .bindOrNull("loc", s.location, String::class.java).bindOrNull("ins", s.instructor, String::class.java)
            .bindOrNull("cost", s.costPerParticipant, BigDecimal::class.java).bind("att", s.minAttendancePct)
            .bindOrNull("ps", s.passingScore, BigDecimal::class.java).bind("st", s.status.name).bind("u", s.updatedAt.toOffset())

    private fun toSession(r: Readable) = TrainingSession(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("course_id"), r.date("start_date"), r.date("end_date"), r.int("capacity"), r.stringOrNull("location"),
        r.stringOrNull("instructor"), r.decimalOrNull("cost_per_participant"), r.int("min_attendance_pct"), r.decimalOrNull("passing_score"),
        SessionStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Inscripciones ----------------

    override suspend fun findEnrollment(tenantId: UUID, id: UUID): TrainingEnrollment? =
        db.sql("SELECT * FROM hr_training_enrollments WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toEnrollment).awaitOneOrNull()

    override suspend fun enrollmentsBySession(tenantId: UUID, sessionId: UUID): List<TrainingEnrollment> =
        db.sql("SELECT * FROM hr_training_enrollments WHERE tenant_id = :t AND session_id = :s ORDER BY created_at").bind("t", tenantId).bind("s", sessionId)
            .map(::toEnrollment).flow().toList()

    override suspend fun enrollmentsByEmployee(tenantId: UUID, employeeId: UUID): List<TrainingEnrollment> =
        db.sql("SELECT * FROM hr_training_enrollments WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toEnrollment).flow().toList()

    override suspend fun pendingEnrollments(tenantId: UUID): List<TrainingEnrollment> =
        db.sql("SELECT * FROM hr_training_enrollments WHERE tenant_id = :t AND status = 'REQUESTED' ORDER BY created_at").bind("t", tenantId)
            .map(::toEnrollment).flow().toList()

    override suspend fun insertEnrollment(e: TrainingEnrollment) {
        bindEnrollment(db.sql(
            """INSERT INTO hr_training_enrollments (id, tenant_id, session_id, employee_id, status, reason, requested_by, decided_by, decision_comment,
                   attendance_pct, score, certification_id, version, created_at, updated_at)
               VALUES (:id, :t, :s, :e, :st, :r, :rb, :db, :dc, :att, :sc, :cert, :v, :c, :u)"""
        ), e).bind("s", e.sessionId).bind("e", e.employeeId).bindOrNull("r", e.reason, String::class.java).bind("rb", e.requestedBy)
            .bind("v", e.version).bind("c", e.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateEnrollment(e: TrainingEnrollment, expectedVersion: Long): TrainingEnrollment? {
        val n = bindEnrollment(db.sql(
            """UPDATE hr_training_enrollments SET status = :st, decided_by = :db, decision_comment = :dc, attendance_pct = :att, score = :sc,
                   certification_id = :cert, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), e).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else e.copy(version = expectedVersion + 1)
    }

    private fun bindEnrollment(q: DatabaseClient.GenericExecuteSpec, e: TrainingEnrollment) =
        q.bind("id", e.id).bind("t", e.tenantId).bind("st", e.status.name).bindOrNull("db", e.decidedBy, UUID::class.java)
            .bindOrNull("dc", e.decisionComment, String::class.java).bindOrNull("att", e.attendancePct, Integer::class.java)
            .bindOrNull("sc", e.score, BigDecimal::class.java).bindOrNull("cert", e.certificationId, UUID::class.java).bind("u", e.updatedAt.toOffset())

    private fun toEnrollment(r: Readable) = TrainingEnrollment(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("session_id"), r.uuid("employee_id"), EnrollmentStatus.valueOf(r.string("status")), r.stringOrNull("reason"),
        r.uuid("requested_by"), r.uuidOrNull("decided_by"), r.stringOrNull("decision_comment"), r.intOrNull("attendance_pct"), r.decimalOrNull("score"),
        r.uuidOrNull("certification_id"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun trainingHours(tenantId: UUID, from: LocalDate, to: LocalDate): Map<UUID, BigDecimal> =
        db.sql(
            """SELECT e.employee_id, SUM(c.hours) AS h FROM hr_training_enrollments e
                 JOIN hr_training_sessions s ON s.id = e.session_id AND s.tenant_id = e.tenant_id
                 JOIN hr_training_courses c ON c.id = s.course_id AND c.tenant_id = s.tenant_id
               WHERE e.tenant_id = :t AND e.status = 'PASSED' AND s.end_date BETWEEN :f AND :to GROUP BY e.employee_id"""
        ).bind("t", tenantId).bind("f", from).bind("to", to).map { r -> r.uuid("employee_id") to r.decimalOrNull("h")!! }.flow().toList().toMap()

    // ---------------- Rutas y planes de carrera ----------------

    override suspend fun findPath(tenantId: UUID, id: UUID): CareerPath? =
        db.sql("SELECT * FROM hr_career_paths WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toPath).awaitOneOrNull()

    override suspend fun listPaths(tenantId: UUID, includeInactive: Boolean): List<CareerPath> =
        db.sql("SELECT * FROM hr_career_paths WHERE tenant_id = :t AND (active OR :all) ORDER BY name").bind("t", tenantId).bind("all", includeInactive)
            .map(::toPath).flow().toList()

    override suspend fun insertPath(p: CareerPath) {
        db.sql("INSERT INTO hr_career_paths (id, tenant_id, name, description, steps, active, version, created_at, updated_at) VALUES (:id, :t, :n, :d, :s, :a, :v, :c, :u)")
            .bind("id", p.id).bind("t", p.tenantId).bind("n", p.name).bindOrNull("d", p.description, String::class.java).bind("s", stepsJson(p.steps))
            .bind("a", p.active).bind("v", p.version).bind("c", p.createdAt.toOffset()).bind("u", p.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updatePath(p: CareerPath, expectedVersion: Long): CareerPath? {
        val n = db.sql("UPDATE hr_career_paths SET name = :n, description = :d, steps = :s, active = :a, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("id", p.id).bind("t", p.tenantId).bind("n", p.name).bindOrNull("d", p.description, String::class.java).bind("s", stepsJson(p.steps))
            .bind("a", p.active).bind("u", p.updatedAt.toOffset()).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun stepsJson(steps: List<CareerStep>) = jsonOf(steps.map { mapOf("positionId" to it.positionId.toString(), "minMonthsInPrevious" to it.minMonthsInPrevious) })

    @Suppress("UNCHECKED_CAST")
    private fun toPath(r: Readable) = CareerPath(
        r.uuid("id"), r.uuid("tenant_id"), r.string("name"), r.stringOrNull("description"),
        (r.json("steps") as List<Map<String, Any?>>).map { CareerStep(UUID.fromString(it["positionId"].toString()), (it["minMonthsInPrevious"] as Number).toInt()) },
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun findCareerPlan(tenantId: UUID, id: UUID): CareerPlan? =
        db.sql("SELECT * FROM hr_career_plans WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCareerPlan).awaitOneOrNull()

    override suspend fun careerPlansByEmployee(tenantId: UUID, employeeId: UUID): List<CareerPlan> =
        db.sql("SELECT * FROM hr_career_plans WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toCareerPlan).flow().toList()

    override suspend fun insertCareerPlan(p: CareerPlan) {
        db.sql(
            """INSERT INTO hr_career_plans (id, tenant_id, employee_id, path_id, target_position_id, mentor_id, target_date, notes, status, outcome, created_by,
                   version, created_at, updated_at) VALUES (:id, :t, :e, :p, :tp, :m, :td, :n, :st, :o, :by, :v, :c, :u)"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("e", p.employeeId).bind("p", p.pathId).bind("tp", p.targetPositionId)
            .bindOrNull("m", p.mentorId, UUID::class.java).bind("td", p.targetDate).bindOrNull("n", p.notes, String::class.java).bind("st", p.status.name)
            .bindOrNull("o", p.outcome, String::class.java).bind("by", p.createdBy).bind("v", p.version).bind("c", p.createdAt.toOffset())
            .bind("u", p.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCareerPlan(p: CareerPlan, expectedVersion: Long): CareerPlan? {
        val n = db.sql("UPDATE hr_career_plans SET status = :st, outcome = :o, notes = :n, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("st", p.status.name).bindOrNull("o", p.outcome, String::class.java).bindOrNull("n", p.notes, String::class.java).bind("u", p.updatedAt.toOffset())
            .bind("t", p.tenantId).bind("id", p.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun toCareerPlan(r: Readable) = CareerPlan(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.uuid("path_id"), r.uuid("target_position_id"), r.uuidOrNull("mentor_id"), r.date("target_date"),
        r.stringOrNull("notes"), CareerPlanStatus.valueOf(r.string("status")), r.stringOrNull("outcome"), r.uuid("created_by"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Sucesión ----------------

    override suspend fun findSuccession(tenantId: UUID, id: UUID): SuccessionPlan? =
        db.sql("SELECT * FROM hr_succession_plans WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSuccession).awaitOneOrNull()

    override suspend fun listSuccession(tenantId: UUID, status: SuccessionStatus?): List<SuccessionPlan> =
        db.sql("SELECT * FROM hr_succession_plans WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toSuccession).flow().toList()

    override suspend fun activeSuccessionFor(tenantId: UUID, positionId: UUID): SuccessionPlan? =
        db.sql("SELECT * FROM hr_succession_plans WHERE tenant_id = :t AND position_id = :p AND status = 'ACTIVE'").bind("t", tenantId).bind("p", positionId)
            .map(::toSuccession).awaitOneOrNull()

    override suspend fun insertSuccession(p: SuccessionPlan) {
        db.sql(
            """INSERT INTO hr_succession_plans (id, tenant_id, position_id, criticality, vacancy_risk, notes, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :p, :cr, :vr, :n, :st, :by, :v, :c, :u)"""
        ).bind("id", p.id).bind("t", p.tenantId).bind("p", p.positionId).bind("cr", p.criticality.name).bind("vr", p.vacancyRisk.name)
            .bindOrNull("n", p.notes, String::class.java).bind("st", p.status.name).bind("by", p.createdBy).bind("v", p.version)
            .bind("c", p.createdAt.toOffset()).bind("u", p.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateSuccession(p: SuccessionPlan, expectedVersion: Long): SuccessionPlan? {
        val n = db.sql("""UPDATE hr_succession_plans SET criticality = :cr, vacancy_risk = :vr, notes = :n, status = :st, version = version + 1, updated_at = :u
                          WHERE tenant_id = :t AND id = :id AND version = :ev""")
            .bind("cr", p.criticality.name).bind("vr", p.vacancyRisk.name).bindOrNull("n", p.notes, String::class.java).bind("st", p.status.name)
            .bind("u", p.updatedAt.toOffset()).bind("t", p.tenantId).bind("id", p.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun toSuccession(r: Readable) = SuccessionPlan(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("position_id"), Level3.valueOf(r.string("criticality")), Level3.valueOf(r.string("vacancy_risk")),
        r.stringOrNull("notes"), SuccessionStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun candidates(tenantId: UUID, planId: UUID): List<SuccessionCandidate> =
        db.sql("SELECT * FROM hr_succession_candidates WHERE tenant_id = :t AND plan_id = :p ORDER BY created_at").bind("t", tenantId).bind("p", planId)
            .map { r ->
                SuccessionCandidate(r.uuid("id"), r.uuid("tenant_id"), r.uuid("plan_id"), r.uuid("employee_id"), Readiness.valueOf(r.string("readiness")),
                    r.string("justification"), r.uuid("nominated_by"), r.bool("active"), r.instant("created_at"), r.instant("updated_at"))
            }.flow().toList()

    override suspend fun insertCandidate(c: SuccessionCandidate) {
        db.sql(
            """INSERT INTO hr_succession_candidates (id, tenant_id, plan_id, employee_id, readiness, justification, nominated_by, active, created_at, updated_at)
               VALUES (:id, :t, :p, :e, :r, :j, :by, :a, :c, :u)"""
        ).bind("id", c.id).bind("t", c.tenantId).bind("p", c.planId).bind("e", c.employeeId).bind("r", c.readiness.name).bind("j", c.justification)
            .bind("by", c.nominatedBy).bind("a", c.active).bind("c", c.createdAt.toOffset()).bind("u", c.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCandidate(c: SuccessionCandidate) {
        db.sql("UPDATE hr_succession_candidates SET readiness = :r, justification = :j, nominated_by = :by, active = :a, updated_at = :u WHERE tenant_id = :t AND id = :id")
            .bind("r", c.readiness.name).bind("j", c.justification).bind("by", c.nominatedBy).bind("a", c.active).bind("u", c.updatedAt.toOffset())
            .bind("t", c.tenantId).bind("id", c.id).fetch().awaitRowsUpdated()
    }
}
