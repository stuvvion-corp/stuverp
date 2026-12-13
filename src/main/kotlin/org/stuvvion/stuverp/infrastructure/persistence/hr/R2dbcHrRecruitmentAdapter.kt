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
import org.stuvvion.stuverp.core.model.hr.employee.IdType
import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.port.output.hr.HrRecruitmentRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrRecruitmentAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrRecruitmentRepositoryPort {

    private val json = JsonMapper.builder().build()

    // ---------------- Solicitudes ----------------

    override suspend fun findRequisition(tenantId: UUID, id: UUID): JobRequisition? =
        db.sql("SELECT * FROM hr_job_requisitions WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRequisition).awaitOneOrNull()

    override suspend fun listRequisitions(tenantId: UUID, status: RequisitionStatus?): List<JobRequisition> =
        db.sql("SELECT * FROM hr_job_requisitions WHERE tenant_id = :t AND (CAST(:s AS varchar) IS NULL OR status = :s) ORDER BY created_at DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toRequisition).flow().toList()

    override suspend fun insertRequisition(r: JobRequisition) {
        bindRequisition(db.sql(
            """INSERT INTO hr_job_requisitions (id, tenant_id, position_id, org_unit_id, openings, justification, contract_type, salary_min, salary_max,
                   competencies, status, area_approved_by, area_approved_at, budget_approved_by, budget_approved_at, decision_comment, requested_by,
                   version, created_at, updated_at)
               VALUES (:id, :t, :pos, :unit, :op, :just, :ct, :smin, :smax, :comp, :st, :aby, :aat, :bby, :bat, :dc, :rby, :v, :c, :u)"""
        ), r).bind("pos", r.positionId).bind("unit", r.orgUnitId).bind("rby", r.requestedBy).bind("v", r.version).bind("c", r.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateRequisition(r: JobRequisition, expectedVersion: Long): JobRequisition? {
        val n = bindRequisition(db.sql(
            """UPDATE hr_job_requisitions SET openings = :op, justification = :just, contract_type = :ct, salary_min = :smin, salary_max = :smax,
                   competencies = :comp, status = :st, area_approved_by = :aby, area_approved_at = :aat, budget_approved_by = :bby,
                   budget_approved_at = :bat, decision_comment = :dc, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), r).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    private fun bindRequisition(spec: DatabaseClient.GenericExecuteSpec, r: JobRequisition) =
        spec.bind("id", r.id).bind("t", r.tenantId).bind("op", r.openings).bind("just", r.justification).bind("ct", r.contractType)
            .bind("smin", r.salaryMin).bind("smax", r.salaryMax).bind("comp", jsonOf(r.competencies.map { mapOf("name" to it.name, "minLevel" to it.minLevel) }))
            .bind("st", r.status.name).bindOrNull("aby", r.areaApprovedBy, UUID::class.java).bindOrNull("aat", r.areaApprovedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("bby", r.budgetApprovedBy, UUID::class.java).bindOrNull("bat", r.budgetApprovedAt?.toOffset(), OffsetDateTime::class.java)
            .bindOrNull("dc", r.decisionComment, String::class.java).bind("u", r.updatedAt.toOffset())

    private fun toRequisition(r: Readable) = JobRequisition(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("position_id"), r.uuid("org_unit_id"), r.int("openings"), r.string("justification"),
        r.string("contract_type"), r.decimalOrNull("salary_min")!!, r.decimalOrNull("salary_max")!!,
        listOf(r, "competencies").map { RequiredCompetency(it["name"].toString(), (it["minLevel"] as Number).toInt()) },
        RequisitionStatus.valueOf(r.string("status")), r.uuidOrNull("area_approved_by"), r.instantOrNull("area_approved_at"),
        r.uuidOrNull("budget_approved_by"), r.instantOrNull("budget_approved_at"), r.stringOrNull("decision_comment"), r.uuid("requested_by"),
        r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun openingsCommitted(tenantId: UUID, requisitionId: UUID): Int =
        db.sql("SELECT COALESCE(SUM(CASE WHEN status = 'CLOSED' THEN filled ELSE openings END), 0) AS n FROM hr_vacancies WHERE tenant_id = :t AND requisition_id = :r")
            .bind("t", tenantId).bind("r", requisitionId).map { r -> r.long("n").toInt() }.awaitOneOrNull() ?: 0

    // ---------------- Vacantes ----------------

    override suspend fun findVacancy(tenantId: UUID, id: UUID): Vacancy? =
        db.sql("SELECT * FROM hr_vacancies WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toVacancy).awaitOneOrNull()

    override suspend fun listVacancies(tenantId: UUID, status: VacancyStatus?): List<Vacancy> =
        db.sql("SELECT * FROM hr_vacancies WHERE tenant_id = :t AND (CAST(:s AS varchar) IS NULL OR status = :s) ORDER BY created_at DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toVacancy).flow().toList()

    override suspend fun insertVacancy(v: Vacancy) {
        bindVacancy(db.sql(
            """INSERT INTO hr_vacancies (id, tenant_id, requisition_id, position_id, org_unit_id, title, description, requirements, openings, filled,
                   contract_type, published, closes_on, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :req, :pos, :unit, :title, :desc, :reqs, :op, :filled, :ct, :pub, :closes, :st, :by, :v, :c, :u)"""
        ), v).bind("req", v.requisitionId).bind("pos", v.positionId).bind("unit", v.orgUnitId).bind("ct", v.contractType).bind("by", v.createdBy)
            .bind("v", v.version).bind("c", v.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateVacancy(v: Vacancy, expectedVersion: Long): Vacancy? {
        val n = bindVacancy(db.sql(
            """UPDATE hr_vacancies SET title = :title, description = :desc, requirements = :reqs, openings = :op, filled = :filled, published = :pub,
                   closes_on = :closes, status = :st, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), v).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else v.copy(version = expectedVersion + 1)
    }

    private fun bindVacancy(spec: DatabaseClient.GenericExecuteSpec, v: Vacancy) =
        spec.bind("id", v.id).bind("t", v.tenantId).bind("title", v.title).bindOrNull("desc", v.description, String::class.java)
            .bindOrNull("reqs", v.requirements, String::class.java).bind("op", v.openings).bind("filled", v.filled).bind("pub", v.published)
            .bindOrNull("closes", v.closesOn, LocalDate::class.java).bind("st", v.status.name).bind("u", v.updatedAt.toOffset())

    private fun toVacancy(r: Readable) = Vacancy(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("requisition_id"), r.uuid("position_id"), r.uuid("org_unit_id"), r.string("title"),
        r.stringOrNull("description"), r.stringOrNull("requirements"), r.int("openings"), r.int("filled"), r.string("contract_type"),
        r.bool("published"), r.get("closes_on", LocalDate::class.java), VacancyStatus.valueOf(r.string("status")), r.uuid("created_by"),
        r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Etapas ----------------

    override suspend fun stages(tenantId: UUID): List<PipelineStage> =
        db.sql("SELECT * FROM hr_pipeline_stages WHERE tenant_id = :t ORDER BY position, code").bind("t", tenantId).map { r ->
            PipelineStage(r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), StageKind.valueOf(r.string("kind")), r.int("position"), r.bool("active"))
        }.flow().toList()

    override suspend fun insertStage(s: PipelineStage) {
        db.sql("INSERT INTO hr_pipeline_stages (id, tenant_id, code, name, kind, position, active) VALUES (:id, :t, :code, :name, :kind, :pos, :a)")
            .bind("id", s.id).bind("t", s.tenantId).bind("code", s.code).bind("name", s.name).bind("kind", s.kind.name).bind("pos", s.position)
            .bind("a", s.active).fetch().awaitRowsUpdated()
    }

    override suspend fun updateStage(s: PipelineStage) {
        db.sql("UPDATE hr_pipeline_stages SET name = :name, position = :pos, active = :a WHERE tenant_id = :t AND id = :id")
            .bind("name", s.name).bind("pos", s.position).bind("a", s.active).bind("t", s.tenantId).bind("id", s.id).fetch().awaitRowsUpdated()
    }

    // ---------------- Candidatos ----------------

    override suspend fun findCandidate(tenantId: UUID, id: UUID): Candidate? =
        db.sql("SELECT * FROM hr_candidates WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCandidate).awaitOneOrNull()

    override suspend fun searchCandidates(tenantId: UUID, text: String?, limit: Int, offset: Int): List<Candidate> =
        db.sql(
            """SELECT * FROM hr_candidates WHERE tenant_id = :t AND NOT anonymized
                 AND (CAST(:q AS varchar) IS NULL OR (first_name || ' ' || last_name) ILIKE :like OR id_number = :q OR email = LOWER(:q)
                      OR summary ILIKE :like OR competencies::text ILIKE :like)
               ORDER BY updated_at DESC LIMIT :l OFFSET :o"""
        ).bind("t", tenantId).bindOrNull("q", text, String::class.java)
            .bindOrNull("like", text?.let { "%" + it.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }, String::class.java)
            .bind("l", limit).bind("o", offset).map(::toCandidate).flow().toList()

    override suspend fun candidateByIdNumber(tenantId: UUID, idNumber: String): Candidate? =
        db.sql("SELECT * FROM hr_candidates WHERE tenant_id = :t AND id_number = :n").bind("t", tenantId).bind("n", idNumber).map(::toCandidate).awaitOneOrNull()

    override suspend fun candidatesExpiredBy(tenantId: UUID, date: LocalDate): List<Candidate> =
        db.sql("SELECT * FROM hr_candidates WHERE tenant_id = :t AND NOT anonymized AND retention_until < :d ORDER BY retention_until LIMIT 1000")
            .bind("t", tenantId).bind("d", date).map(::toCandidate).flow().toList()

    override suspend fun insertCandidate(c: Candidate) {
        bindCandidate(db.sql(
            """INSERT INTO hr_candidates (id, tenant_id, first_name, last_name, id_type, id_number, email, phone, source, summary, competencies,
                   consent_at, consent_version, retention_until, anonymized, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :fn, :ln, :it, :in, :em, :ph, :src, :sum, :comp, :cat, :cv, :ret, :an, :by, :v, :c, :u)"""
        ), c).bind("cat", c.consentAt.toOffset()).bind("cv", c.consentVersion).bind("ret", c.retentionUntil).bind("by", c.createdBy)
            .bind("v", c.version).bind("c", c.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCandidate(c: Candidate, expectedVersion: Long): Candidate? {
        val n = bindCandidate(db.sql(
            """UPDATE hr_candidates SET first_name = :fn, last_name = :ln, id_type = :it, id_number = :in, email = :em, phone = :ph, source = :src,
                   summary = :sum, competencies = :comp, anonymized = :an, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), c).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun bindCandidate(spec: DatabaseClient.GenericExecuteSpec, c: Candidate) =
        spec.bind("id", c.id).bind("t", c.tenantId).bind("fn", c.firstName).bind("ln", c.lastName).bindOrNull("it", c.idType?.name, String::class.java)
            .bindOrNull("in", c.idNumber, String::class.java).bindOrNull("em", c.email, String::class.java).bindOrNull("ph", c.phone, String::class.java)
            .bind("src", c.source).bindOrNull("sum", c.summary, String::class.java)
            .bind("comp", jsonOf(c.competencies.map { mapOf("name" to it.name, "level" to it.level) })).bind("an", c.anonymized).bind("u", c.updatedAt.toOffset())

    private fun toCandidate(r: Readable) = Candidate(
        r.uuid("id"), r.uuid("tenant_id"), r.string("first_name"), r.string("last_name"), r.stringOrNull("id_type")?.let { IdType.valueOf(it) },
        r.stringOrNull("id_number"), r.stringOrNull("email"), r.stringOrNull("phone"), r.string("source"), r.stringOrNull("summary"),
        listOf(r, "competencies").map { CandidateCompetency(it["name"].toString(), (it["level"] as Number).toInt()) },
        r.instant("consent_at"), r.string("consent_version"), r.get("retention_until", LocalDate::class.java)!!, r.bool("anonymized"),
        r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun candidateDocuments(tenantId: UUID, candidateId: UUID): List<CandidateDocument> =
        db.sql("SELECT * FROM hr_candidate_documents WHERE tenant_id = :t AND candidate_id = :c ORDER BY uploaded_at").bind("t", tenantId).bind("c", candidateId)
            .map { r ->
                CandidateDocument(r.uuid("id"), r.uuid("tenant_id"), r.uuid("candidate_id"), CandidateDocumentKind.valueOf(r.string("kind")), r.string("file_name"),
                    r.string("content_type"), r.long("size_bytes"), r.string("sha256"), r.string("storage_key"), r.uuid("uploaded_by"), r.instant("uploaded_at"))
            }.flow().toList()

    override suspend fun insertCandidateDocument(d: CandidateDocument) {
        db.sql(
            """INSERT INTO hr_candidate_documents (id, tenant_id, candidate_id, kind, file_name, content_type, size_bytes, sha256, storage_key, uploaded_by, uploaded_at)
               VALUES (:id, :t, :c, :k, :fn, :ct, :sz, :sha, :key, :by, :at)"""
        ).bind("id", d.id).bind("t", d.tenantId).bind("c", d.candidateId).bind("k", d.kind.name).bind("fn", d.fileName).bind("ct", d.contentType)
            .bind("sz", d.sizeBytes).bind("sha", d.sha256).bind("key", d.storageKey).bind("by", d.uploadedBy).bind("at", d.uploadedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun deleteCandidateDocuments(tenantId: UUID, candidateId: UUID): Int =
        db.sql("DELETE FROM hr_candidate_documents WHERE tenant_id = :t AND candidate_id = :c").bind("t", tenantId).bind("c", candidateId)
            .fetch().awaitRowsUpdated().toInt()

    // ---------------- Postulaciones ----------------

    override suspend fun findApplication(tenantId: UUID, id: UUID): JobApplication? =
        db.sql("SELECT * FROM hr_job_applications WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toApplication).awaitOneOrNull()

    override suspend fun applicationsByVacancy(tenantId: UUID, vacancyId: UUID): List<JobApplication> =
        db.sql("SELECT * FROM hr_job_applications WHERE tenant_id = :t AND vacancy_id = :v ORDER BY created_at").bind("t", tenantId).bind("v", vacancyId)
            .map(::toApplication).flow().toList()

    override suspend fun applicationsByCandidate(tenantId: UUID, candidateId: UUID): List<JobApplication> =
        db.sql("SELECT * FROM hr_job_applications WHERE tenant_id = :t AND candidate_id = :c ORDER BY created_at DESC").bind("t", tenantId).bind("c", candidateId)
            .map(::toApplication).flow().toList()

    override suspend fun insertApplication(a: JobApplication) {
        bindApplication(db.sql(
            """INSERT INTO hr_job_applications (id, tenant_id, vacancy_id, candidate_id, stage_id, status, source, close_reason, employee_id, version, created_at, updated_at)
               VALUES (:id, :t, :vac, :cand, :stage, :st, :src, :cr, :emp, :v, :c, :u)"""
        ), a).bind("vac", a.vacancyId).bind("cand", a.candidateId).bind("src", a.source).bind("v", a.version).bind("c", a.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateApplication(a: JobApplication, expectedVersion: Long): JobApplication? {
        val n = bindApplication(db.sql(
            """UPDATE hr_job_applications SET stage_id = :stage, status = :st, close_reason = :cr, employee_id = :emp, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), a).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else a.copy(version = expectedVersion + 1)
    }

    private fun bindApplication(spec: DatabaseClient.GenericExecuteSpec, a: JobApplication) =
        spec.bind("id", a.id).bind("t", a.tenantId).bind("stage", a.stageId).bind("st", a.status.name).bindOrNull("cr", a.closeReason, String::class.java)
            .bindOrNull("emp", a.employeeId, UUID::class.java).bind("u", a.updatedAt.toOffset())

    private fun toApplication(r: Readable) = JobApplication(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("vacancy_id"), r.uuid("candidate_id"), r.uuid("stage_id"), ApplicationStatus.valueOf(r.string("status")),
        r.string("source"), r.stringOrNull("close_reason"), r.uuidOrNull("employee_id"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun events(tenantId: UUID, applicationId: UUID): List<ApplicationEvent> =
        db.sql("SELECT * FROM hr_application_events WHERE tenant_id = :t AND application_id = :a ORDER BY at, id").bind("t", tenantId).bind("a", applicationId)
            .map { r ->
                ApplicationEvent(r.uuid("id"), r.uuid("tenant_id"), r.uuid("application_id"), r.uuidOrNull("from_stage_id"), r.uuid("to_stage_id"),
                    r.string("action"), r.stringOrNull("comment"), r.uuid("actor_id"), r.instant("at"))
            }.flow().toList()

    override suspend fun insertEvent(e: ApplicationEvent) {
        db.sql(
            """INSERT INTO hr_application_events (id, tenant_id, application_id, from_stage_id, to_stage_id, action, comment, actor_id, at)
               VALUES (:id, :t, :a, :f, :to, :ac, :cm, :by, :at)"""
        ).bind("id", e.id).bind("t", e.tenantId).bind("a", e.applicationId).bindOrNull("f", e.fromStageId, UUID::class.java).bind("to", e.toStageId)
            .bind("ac", e.action).bindOrNull("cm", e.comment, String::class.java).bind("by", e.actorId).bind("at", e.at.toOffset()).fetch().awaitRowsUpdated()
    }

    // ---------------- Evaluaciones ----------------

    override suspend fun evaluations(tenantId: UUID, applicationId: UUID): List<Evaluation> =
        db.sql("SELECT * FROM hr_application_evaluations WHERE tenant_id = :t AND application_id = :a ORDER BY created_at").bind("t", tenantId)
            .bind("a", applicationId).map { r ->
                @Suppress("UNCHECKED_CAST")
                val criteria = (json.readValue(r.get("criteria", Json::class.java)!!.asString(), Map::class.java) as Map<String, Any?>)
                    .mapValues { (it.value as Number).toInt() }
                Evaluation(r.uuid("id"), r.uuid("tenant_id"), r.uuid("application_id"), EvaluationKind.valueOf(r.string("kind")), r.decimalOrNull("score"),
                    criteria, r.stringOrNull("comments"), r.stringOrNull("justification"), r.uuid("evaluator_id"), r.instant("created_at"))
            }.flow().toList()

    override suspend fun insertEvaluation(e: Evaluation) {
        db.sql(
            """INSERT INTO hr_application_evaluations (id, tenant_id, application_id, kind, score, criteria, comments, justification, evaluator_id, created_at)
               VALUES (:id, :t, :a, :k, :s, :cr, :cm, :j, :by, :at)"""
        ).bind("id", e.id).bind("t", e.tenantId).bind("a", e.applicationId).bind("k", e.kind.name).bindOrNull("s", e.score, BigDecimal::class.java)
            .bind("cr", jsonOf(e.criteria)).bindOrNull("cm", e.comments, String::class.java).bindOrNull("j", e.justification, String::class.java)
            .bind("by", e.evaluatorId).bind("at", e.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    // ---------------- Ofertas ----------------

    override suspend fun findOffer(tenantId: UUID, id: UUID): JobOffer? =
        db.sql("SELECT * FROM hr_job_offers WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toOffer).awaitOneOrNull()

    override suspend fun offersByApplication(tenantId: UUID, applicationId: UUID): List<JobOffer> =
        db.sql("SELECT * FROM hr_job_offers WHERE tenant_id = :t AND application_id = :a ORDER BY created_at").bind("t", tenantId).bind("a", applicationId)
            .map(::toOffer).flow().toList()

    override suspend fun insertOffer(o: JobOffer) {
        bindOffer(db.sql(
            """INSERT INTO hr_job_offers (id, tenant_id, application_id, salary, start_date, manager_id, conditions, status, created_by, decided_by, decided_at,
                   comment, version, created_at, updated_at)
               VALUES (:id, :t, :a, :sal, :sd, :mgr, :cond, :st, :by, :dby, :dat, :cm, :v, :c, :u)"""
        ), o).bind("a", o.applicationId).bind("sal", o.salary).bind("sd", o.startDate).bindOrNull("mgr", o.managerId, UUID::class.java)
            .bindOrNull("cond", o.conditions, String::class.java).bind("by", o.createdBy).bind("v", o.version).bind("c", o.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateOffer(o: JobOffer, expectedVersion: Long): JobOffer? {
        val n = bindOffer(db.sql(
            """UPDATE hr_job_offers SET status = :st, decided_by = :dby, decided_at = :dat, comment = :cm, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), o).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else o.copy(version = expectedVersion + 1)
    }

    private fun bindOffer(spec: DatabaseClient.GenericExecuteSpec, o: JobOffer) =
        spec.bind("id", o.id).bind("t", o.tenantId).bind("st", o.status.name).bindOrNull("dby", o.decidedBy, UUID::class.java)
            .bindOrNull("dat", o.decidedAt?.toOffset(), OffsetDateTime::class.java).bindOrNull("cm", o.comment, String::class.java).bind("u", o.updatedAt.toOffset())

    private fun toOffer(r: Readable) = JobOffer(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("application_id"), r.decimalOrNull("salary")!!, r.get("start_date", LocalDate::class.java)!!,
        r.uuidOrNull("manager_id"), r.stringOrNull("conditions"), OfferStatus.valueOf(r.string("status")), r.uuid("created_by"), r.uuidOrNull("decided_by"),
        r.instantOrNull("decided_at"), r.stringOrNull("comment"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- JSON ----------------

    private fun jsonOf(value: Any): Json = Json.of(json.writeValueAsString(value))

    @Suppress("UNCHECKED_CAST")
    private fun listOf(r: Readable, column: String): List<Map<String, Any?>> =
        json.readValue(r.get(column, Json::class.java)!!.asString(), List::class.java) as List<Map<String, Any?>>

    private fun Readable.instantOrNull(name: String) = get(name, OffsetDateTime::class.java)?.toInstant()
}
