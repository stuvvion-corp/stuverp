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
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.port.output.hr.HrRelationsRepositoryPort
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Component
class R2dbcHrRelationsAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : HrRelationsRepositoryPort {

    private val json = JsonMapper.builder().build()
    private fun jsonOf(v: Any) = Json.of(json.writeValueAsString(v))
    private fun Readable.json(col: String): Any = json.readValue(get(col, Json::class.java)!!.asString(), Any::class.java)
    @Suppress("UNCHECKED_CAST") private fun Readable.jsonList(col: String) = json(col) as List<Any?>
    @Suppress("UNCHECKED_CAST") private fun Readable.jsonMaps(col: String) = json(col) as List<Map<String, Any?>>
    private fun Readable.uuids(col: String) = jsonList(col).map { UUID.fromString(it.toString()) }
    private fun Readable.date(col: String): LocalDate = get(col, LocalDate::class.java)!!
    private fun Readable.dateOrNull(col: String): LocalDate? = get(col, LocalDate::class.java)
    private fun Readable.instantOrNull(col: String): Instant? = get(col, OffsetDateTime::class.java)?.toInstant()
    private fun Readable.boolOrNull(col: String): Boolean? = get(col, java.lang.Boolean::class.java)?.booleanValue()
    private fun Instant?.off() = this?.toOffset()
    private fun ids(list: List<UUID>) = jsonOf(list.map { it.toString() })
    private fun Map<String, Any?>.uuidOrNull(k: String) = this[k]?.toString()?.let(UUID::fromString)

    // ---------------- Publicaciones ----------------

    override suspend fun findPublication(tenantId: UUID, id: UUID): Publication? =
        db.sql("SELECT * FROM hr_publications WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toPublication).awaitOneOrNull()

    override suspend fun publications(tenantId: UUID, type: PublicationType?, status: PublicationStatus?): List<Publication> =
        db.sql("""SELECT * FROM hr_publications WHERE tenant_id = :t AND (CAST(:ty AS VARCHAR) IS NULL OR type = :ty)
                  AND (CAST(:st AS VARCHAR) IS NULL OR status = :st) ORDER BY updated_at DESC""")
            .bind("t", tenantId).bindOrNull("ty", type?.name, String::class.java).bindOrNull("st", status?.name, String::class.java).map(::toPublication).flow().toList()

    override suspend fun publicationsByCode(tenantId: UUID, code: String): List<Publication> =
        db.sql("SELECT * FROM hr_publications WHERE tenant_id = :t AND code = :c ORDER BY version_no").bind("t", tenantId).bind("c", code).map(::toPublication).flow().toList()

    override suspend fun insertPublication(p: Publication) {
        bindPublication(db.sql(
            """INSERT INTO hr_publications (id, tenant_id, type, code, version_no, title, body, audience_kind, audience_ids, requires_ack, effective_date, status,
                   created_by, published_by, published_at, version, created_at, updated_at)
               VALUES (:id, :t, :type, :code, :vn, :title, :body, :ak, :ai, :ack, :ed, :st, :by, :pb, :pa, :v, :c, :u)"""
        ), p).bind("type", p.type.name).bind("code", p.code).bind("vn", p.versionNo).bind("by", p.createdBy).bind("v", p.version)
            .bind("c", p.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updatePublication(p: Publication, expectedVersion: Long): Publication? {
        val n = bindPublication(db.sql(
            """UPDATE hr_publications SET title = :title, body = :body, audience_kind = :ak, audience_ids = :ai, requires_ack = :ack, effective_date = :ed,
                   status = :st, published_by = :pb, published_at = :pa, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), p).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else p.copy(version = expectedVersion + 1)
    }

    private fun bindPublication(s: DatabaseClient.GenericExecuteSpec, p: Publication) =
        s.bind("id", p.id).bind("t", p.tenantId).bind("title", p.title).bind("body", p.body).bind("ak", p.audienceKind.name).bind("ai", ids(p.audienceIds))
            .bind("ack", p.requiresAck).bind("ed", p.effectiveDate).bind("st", p.status.name).bindOrNull("pb", p.publishedBy, UUID::class.java)
            .bindOrNull("pa", p.publishedAt.off(), OffsetDateTime::class.java).bind("u", p.updatedAt.toOffset())

    private fun toPublication(r: Readable) = Publication(
        r.uuid("id"), r.uuid("tenant_id"), PublicationType.valueOf(r.string("type")), r.string("code"), r.int("version_no"), r.string("title"), r.string("body"),
        AudienceKind.valueOf(r.string("audience_kind")), r.uuids("audience_ids"), r.bool("requires_ack"), r.date("effective_date"),
        PublicationStatus.valueOf(r.string("status")), r.uuid("created_by"), r.uuidOrNull("published_by"), r.instantOrNull("published_at"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun acknowledge(tenantId: UUID, a: Acknowledgement): Boolean =
        db.sql("INSERT INTO hr_publication_acks (tenant_id, publication_id, employee_id, acknowledged_at) VALUES (:t, :p, :e, :at) ON CONFLICT DO NOTHING")
            .bind("t", tenantId).bind("p", a.publicationId).bind("e", a.employeeId).bind("at", a.acknowledgedAt.toOffset()).fetch().awaitRowsUpdated() > 0

    override suspend fun acknowledgements(tenantId: UUID, publicationId: UUID): List<Acknowledgement> =
        db.sql("SELECT * FROM hr_publication_acks WHERE tenant_id = :t AND publication_id = :p").bind("t", tenantId).bind("p", publicationId)
            .map { r -> Acknowledgement(r.uuid("publication_id"), r.uuid("employee_id"), r.instant("acknowledged_at")) }.flow().toList()

    override suspend fun acknowledgedBy(tenantId: UUID, employeeId: UUID): Set<UUID> =
        db.sql("SELECT publication_id FROM hr_publication_acks WHERE tenant_id = :t AND employee_id = :e").bind("t", tenantId).bind("e", employeeId)
            .map { r -> r.uuid("publication_id") }.flow().toList().toSet()

    /** Coincidencia de todos los términos (ILIKE, con comodines escapados) en título o cuerpo de publicaciones vigentes. */
    override suspend fun searchPublished(tenantId: UUID, terms: List<String>, limit: Int): List<Publication> {
        if (terms.isEmpty()) return emptyList()
        val where = terms.indices.joinToString(" AND ") { "(title ILIKE :q$it ESCAPE '\\' OR body ILIKE :q$it ESCAPE '\\')" }
        var spec = db.sql("SELECT * FROM hr_publications WHERE tenant_id = :t AND status = 'PUBLISHED' AND $where ORDER BY published_at DESC LIMIT :lim")
            .bind("t", tenantId).bind("lim", limit)
        terms.forEachIndexed { i, term -> spec = spec.bind("q$i", "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%") }
        return spec.map(::toPublication).flow().toList()
    }

    // ---------------- Comités y actas ----------------

    override suspend fun findCommittee(tenantId: UUID, id: UUID): Committee? =
        db.sql("SELECT * FROM hr_committees WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCommittee).awaitOneOrNull()

    override suspend fun committees(tenantId: UUID, includeInactive: Boolean): List<Committee> =
        db.sql("SELECT * FROM hr_committees WHERE tenant_id = :t AND (active OR :all) ORDER BY name").bind("t", tenantId).bind("all", includeInactive)
            .map(::toCommittee).flow().toList()

    override suspend fun insertCommittee(c: Committee) {
        db.sql("INSERT INTO hr_committees (id, tenant_id, name, purpose, members, active, version, created_at, updated_at) VALUES (:id, :t, :n, :p, :m, :a, :v, :c, :u)")
            .bind("id", c.id).bind("t", c.tenantId).bind("n", c.name).bindOrNull("p", c.purpose, String::class.java).bind("m", membersJson(c.members))
            .bind("a", c.active).bind("v", c.version).bind("c", c.createdAt.toOffset()).bind("u", c.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateCommittee(c: Committee, expectedVersion: Long): Committee? {
        val n = db.sql("UPDATE hr_committees SET name = :n, purpose = :p, members = :m, active = :a, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("n", c.name).bindOrNull("p", c.purpose, String::class.java).bind("m", membersJson(c.members)).bind("a", c.active).bind("u", c.updatedAt.toOffset())
            .bind("t", c.tenantId).bind("id", c.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun membersJson(m: List<CommitteeMember>) = jsonOf(m.map { mapOf("employeeId" to it.employeeId.toString(), "role" to it.role.name) })

    private fun toCommittee(r: Readable) = Committee(
        r.uuid("id"), r.uuid("tenant_id"), r.string("name"), r.stringOrNull("purpose"),
        r.jsonMaps("members").map { CommitteeMember(UUID.fromString(it["employeeId"].toString()), CommitteeRole.valueOf(it["role"].toString())) },
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun findMinutes(tenantId: UUID, id: UUID): MeetingMinutes? =
        db.sql("SELECT * FROM hr_meeting_minutes WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toMinutes).awaitOneOrNull()

    override suspend fun minutes(tenantId: UUID, committeeId: UUID?): List<MeetingMinutes> =
        db.sql("SELECT * FROM hr_meeting_minutes WHERE tenant_id = :t AND (CAST(:c AS UUID) IS NULL OR committee_id = :c) ORDER BY meeting_date DESC")
            .bind("t", tenantId).bindOrNull("c", committeeId, UUID::class.java).map(::toMinutes).flow().toList()

    override suspend fun insertMinutes(m: MeetingMinutes) {
        bindMinutes(db.sql(
            """INSERT INTO hr_meeting_minutes (id, tenant_id, committee_id, title, meeting_date, attendees, agenda, discussion, agreements, status, created_by,
                   approved_by, approved_at, version, created_at, updated_at)
               VALUES (:id, :t, :cm, :title, :md, :att, :ag, :dis, :agr, :st, :by, :ab, :aa, :v, :c, :u)"""
        ), m).bindOrNull("cm", m.committeeId, UUID::class.java).bind("by", m.createdBy).bind("v", m.version).bind("c", m.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateMinutes(m: MeetingMinutes, expectedVersion: Long): MeetingMinutes? {
        val n = bindMinutes(db.sql(
            """UPDATE hr_meeting_minutes SET title = :title, meeting_date = :md, attendees = :att, agenda = :ag, discussion = :dis, agreements = :agr, status = :st,
                   approved_by = :ab, approved_at = :aa, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev AND status = 'DRAFT'"""
        ), m).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else m.copy(version = expectedVersion + 1)
    }

    private fun bindMinutes(s: DatabaseClient.GenericExecuteSpec, m: MeetingMinutes) =
        s.bind("id", m.id).bind("t", m.tenantId).bind("title", m.title).bind("md", m.meetingDate).bind("att", ids(m.attendees)).bind("ag", m.agenda)
            .bindOrNull("dis", m.discussion, String::class.java)
            .bind("agr", jsonOf(m.agreements.map { mapOf("description" to it.description, "responsibleId" to it.responsibleId?.toString(), "dueDate" to it.dueDate?.toString()) }))
            .bind("st", m.status.name).bindOrNull("ab", m.approvedBy, UUID::class.java).bindOrNull("aa", m.approvedAt.off(), OffsetDateTime::class.java)
            .bind("u", m.updatedAt.toOffset())

    private fun toMinutes(r: Readable) = MeetingMinutes(
        r.uuid("id"), r.uuid("tenant_id"), r.uuidOrNull("committee_id"), r.string("title"), r.date("meeting_date"), r.uuids("attendees"), r.string("agenda"),
        r.stringOrNull("discussion"),
        r.jsonMaps("agreements").map { Agreement(it["description"].toString(), it.uuidOrNull("responsibleId"), it["dueDate"]?.toString()?.let(LocalDate::parse)) },
        MinutesStatus.valueOf(r.string("status")), r.uuid("created_by"), r.uuidOrNull("approved_by"), r.instantOrNull("approved_at"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Solicitudes ----------------

    override suspend fun findRequestType(tenantId: UUID, id: UUID): RequestType? =
        db.sql("SELECT * FROM hr_request_types WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRequestType).awaitOneOrNull()

    override suspend fun requestTypes(tenantId: UUID, includeInactive: Boolean): List<RequestType> =
        db.sql("SELECT * FROM hr_request_types WHERE tenant_id = :t AND (active OR :all) ORDER BY code").bind("t", tenantId).bind("all", includeInactive)
            .map(::toRequestType).flow().toList()

    override suspend fun requestTypeCodeExists(tenantId: UUID, code: String, excludeId: UUID?): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_request_types WHERE tenant_id = :t AND code = :c AND (CAST(:x AS UUID) IS NULL OR id <> :x)")
            .bind("t", tenantId).bind("c", code).bindOrNull("x", excludeId, UUID::class.java).map { r -> r.long("n") }.awaitOneOrNull()!! > 0

    override suspend fun insertRequestType(t: RequestType) {
        db.sql("INSERT INTO hr_request_types (id, tenant_id, code, name, description, steps, active, version, created_at, updated_at) VALUES (:id, :t, :c, :n, :d, :s, :a, :v, :ca, :u)")
            .bind("id", t.id).bind("t", t.tenantId).bind("c", t.code).bind("n", t.name).bindOrNull("d", t.description, String::class.java)
            .bind("s", jsonOf(t.steps.map { it.name })).bind("a", t.active).bind("v", t.version).bind("ca", t.createdAt.toOffset()).bind("u", t.updatedAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateRequestType(t: RequestType, expectedVersion: Long): RequestType? {
        val n = db.sql("UPDATE hr_request_types SET code = :c, name = :n, description = :d, steps = :s, active = :a, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("c", t.code).bind("n", t.name).bindOrNull("d", t.description, String::class.java).bind("s", jsonOf(t.steps.map { it.name })).bind("a", t.active)
            .bind("u", t.updatedAt.toOffset()).bind("t", t.tenantId).bind("id", t.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else t.copy(version = expectedVersion + 1)
    }

    private fun toRequestType(r: Readable) = RequestType(
        r.uuid("id"), r.uuid("tenant_id"), r.string("code"), r.string("name"), r.stringOrNull("description"), r.jsonList("steps").map { ApproverKind.valueOf(it.toString()) },
        r.bool("active"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun findRequest(tenantId: UUID, id: UUID): InstitutionalRequest? =
        db.sql("SELECT * FROM hr_institutional_requests WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toRequest).awaitOneOrNull()

    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID): List<InstitutionalRequest> =
        db.sql("SELECT * FROM hr_institutional_requests WHERE tenant_id = :t AND employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toRequest).flow().toList()

    override suspend fun pendingRequests(tenantId: UUID): List<InstitutionalRequest> =
        db.sql("SELECT * FROM hr_institutional_requests WHERE tenant_id = :t AND status = 'PENDING' ORDER BY created_at").bind("t", tenantId).map(::toRequest).flow().toList()

    override suspend fun insertRequest(r: InstitutionalRequest) {
        bindRequest(db.sql(
            """INSERT INTO hr_institutional_requests (id, tenant_id, type_id, employee_id, subject, detail, steps, current_step, decisions, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :ty, :e, :s, :d, :steps, :cs, :dec, :st, :by, :v, :c, :u)"""
        ), r).bind("ty", r.typeId).bind("e", r.employeeId).bind("s", r.subject).bind("d", r.detail).bind("steps", jsonOf(r.steps.map { it.name }))
            .bind("by", r.createdBy).bind("v", r.version).bind("c", r.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateRequest(r: InstitutionalRequest, expectedVersion: Long): InstitutionalRequest? {
        val n = bindRequest(db.sql(
            "UPDATE hr_institutional_requests SET current_step = :cs, decisions = :dec, status = :st, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev"
        ), r).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else r.copy(version = expectedVersion + 1)
    }

    private fun bindRequest(s: DatabaseClient.GenericExecuteSpec, r: InstitutionalRequest) =
        s.bind("id", r.id).bind("t", r.tenantId).bind("cs", r.currentStep).bind("st", r.status.name).bind("u", r.updatedAt.toOffset())
            .bind("dec", jsonOf(r.decisions.map { mapOf("step" to it.step, "approver" to it.approver.name, "decidedBy" to it.decidedBy.toString(), "approved" to it.approved,
                "comment" to it.comment, "decidedAt" to it.decidedAt.toString()) }))

    private fun toRequest(r: Readable) = InstitutionalRequest(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("type_id"), r.uuid("employee_id"), r.string("subject"), r.string("detail"),
        r.jsonList("steps").map { ApproverKind.valueOf(it.toString()) }, r.int("current_step"),
        r.jsonMaps("decisions").map {
            RequestDecision((it["step"] as Number).toInt(), ApproverKind.valueOf(it["approver"].toString()), UUID.fromString(it["decidedBy"].toString()),
                it["approved"] as Boolean, it["comment"]?.toString(), Instant.parse(it["decidedAt"].toString()))
        },
        RequestStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Denuncias ----------------

    override suspend fun findCase(tenantId: UUID, id: UUID): ConfidentialCase? =
        db.sql("SELECT * FROM hr_confidential_cases WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toCase).awaitOneOrNull()

    override suspend fun findCaseByTracking(tenantId: UUID, trackingCode: String): ConfidentialCase? =
        db.sql("SELECT * FROM hr_confidential_cases WHERE tenant_id = :t AND tracking_code = :c").bind("t", tenantId).bind("c", trackingCode).map(::toCase).awaitOneOrNull()

    override suspend fun cases(tenantId: UUID, status: CaseStatus?): List<ConfidentialCase> =
        db.sql("SELECT * FROM hr_confidential_cases WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toCase).flow().toList()

    override suspend fun casesByReporter(tenantId: UUID, employeeId: UUID): List<ConfidentialCase> =
        db.sql("SELECT * FROM hr_confidential_cases WHERE tenant_id = :t AND reporter_employee_id = :e ORDER BY created_at DESC").bind("t", tenantId).bind("e", employeeId)
            .map(::toCase).flow().toList()

    override suspend fun insertCase(c: ConfidentialCase) {
        bindCase(db.sql(
            """INSERT INTO hr_confidential_cases (id, tenant_id, tracking_code, access_key_hash, category, description, anonymous, reporter_employee_id,
                   involved_employee_ids, investigator_user_ids, status, resolution, resolved_by, resolved_at, version, created_at, updated_at)
               VALUES (:id, :t, :tc, :kh, :cat, :d, :an, :rep, :inv, :ivs, :st, :res, :rb, :ra, :v, :c, :u)"""
        ), c).bind("tc", c.trackingCode).bind("kh", c.accessKeyHash).bind("cat", c.category.name).bind("d", c.description).bind("an", c.anonymous)
            .bindOrNull("rep", c.reporterEmployeeId, UUID::class.java).bind("inv", ids(c.involvedEmployeeIds)).bind("v", c.version).bind("c", c.createdAt.toOffset())
            .fetch().awaitRowsUpdated()
    }

    override suspend fun updateCase(c: ConfidentialCase, expectedVersion: Long): ConfidentialCase? {
        val n = bindCase(db.sql(
            """UPDATE hr_confidential_cases SET investigator_user_ids = :ivs, status = :st, resolution = :res, resolved_by = :rb, resolved_at = :ra,
                   version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), c).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else c.copy(version = expectedVersion + 1)
    }

    private fun bindCase(s: DatabaseClient.GenericExecuteSpec, c: ConfidentialCase) =
        s.bind("id", c.id).bind("t", c.tenantId).bind("ivs", ids(c.investigatorUserIds)).bind("st", c.status.name).bindOrNull("res", c.resolution, String::class.java)
            .bindOrNull("rb", c.resolvedBy, UUID::class.java).bindOrNull("ra", c.resolvedAt.off(), OffsetDateTime::class.java).bind("u", c.updatedAt.toOffset())

    private fun toCase(r: Readable) = ConfidentialCase(
        r.uuid("id"), r.uuid("tenant_id"), r.string("tracking_code"), r.string("access_key_hash"), ReportCategory.valueOf(r.string("category")), r.string("description"),
        r.bool("anonymous"), r.uuidOrNull("reporter_employee_id"), r.uuids("involved_employee_ids"), r.uuids("investigator_user_ids"),
        CaseStatus.valueOf(r.string("status")), r.stringOrNull("resolution"), r.uuidOrNull("resolved_by"), r.instantOrNull("resolved_at"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun insertEntry(e: CaseEntry) {
        db.sql("INSERT INTO hr_case_entries (id, tenant_id, case_kind, case_id, kind, text, author_id, visible_to_employee, created_at) VALUES (:id, :t, :ck, :c, :k, :tx, :a, :vis, :at)")
            .bind("id", e.id).bind("t", e.tenantId).bind("ck", e.caseKind.name).bind("c", e.caseId).bind("k", e.kind.name).bind("tx", e.text)
            .bindOrNull("a", e.authorId, UUID::class.java).bind("vis", e.visibleToEmployee).bind("at", e.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun entries(tenantId: UUID, kind: CaseKind, caseId: UUID): List<CaseEntry> =
        db.sql("SELECT * FROM hr_case_entries WHERE tenant_id = :t AND case_kind = :k AND case_id = :c ORDER BY created_at, id").bind("t", tenantId).bind("k", kind.name)
            .bind("c", caseId).map { r ->
                CaseEntry(r.uuid("id"), r.uuid("tenant_id"), CaseKind.valueOf(r.string("case_kind")), r.uuid("case_id"), EntryKind.valueOf(r.string("kind")), r.string("text"),
                    r.uuidOrNull("author_id"), r.bool("visible_to_employee"), r.instant("created_at"))
            }.flow().toList()

    // ---------------- Disciplinario ----------------

    override suspend fun findDisciplinary(tenantId: UUID, id: UUID): DisciplinaryCase? =
        db.sql("SELECT * FROM hr_disciplinary_cases WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toDisciplinary).awaitOneOrNull()

    override suspend fun disciplinary(tenantId: UUID, employeeId: UUID?, status: DisciplinaryStatus?): List<DisciplinaryCase> =
        db.sql("""SELECT * FROM hr_disciplinary_cases WHERE tenant_id = :t AND (CAST(:e AS UUID) IS NULL OR employee_id = :e)
                  AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC""")
            .bind("t", tenantId).bindOrNull("e", employeeId, UUID::class.java).bindOrNull("s", status?.name, String::class.java).map(::toDisciplinary).flow().toList()

    override suspend fun insertDisciplinary(d: DisciplinaryCase) {
        bindDisciplinary(db.sql(
            """INSERT INTO hr_disciplinary_cases (id, tenant_id, employee_id, facts, severity, regulation_id, source_case_id, status, opened_by, notified_at,
                   defense_deadline, defense, defense_at, sanction, resolution_reason, resolved_by, resolved_at, appeal_deadline, appeal, appeal_decision,
                   appeal_upheld, appeal_decided_by, version, created_at, updated_at)
               VALUES (:id, :t, :e, :f, :sev, :reg, :src, :st, :ob, :na, :dd, :def, :da, :san, :rr, :rb, :ra, :ad, :ap, :apd, :apu, :apb, :v, :c, :u)"""
        ), d).bind("e", d.employeeId).bind("f", d.facts).bind("sev", d.severity.name).bindOrNull("reg", d.regulationId, UUID::class.java)
            .bindOrNull("src", d.sourceCaseId, UUID::class.java).bind("ob", d.openedBy).bind("v", d.version).bind("c", d.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateDisciplinary(d: DisciplinaryCase, expectedVersion: Long): DisciplinaryCase? {
        val n = bindDisciplinary(db.sql(
            """UPDATE hr_disciplinary_cases SET status = :st, notified_at = :na, defense_deadline = :dd, defense = :def, defense_at = :da, sanction = :san,
                   resolution_reason = :rr, resolved_by = :rb, resolved_at = :ra, appeal_deadline = :ad, appeal = :ap, appeal_decision = :apd,
                   appeal_upheld = :apu, appeal_decided_by = :apb, version = version + 1, updated_at = :u
               WHERE tenant_id = :t AND id = :id AND version = :ev"""
        ), d).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else d.copy(version = expectedVersion + 1)
    }

    private fun bindDisciplinary(s: DatabaseClient.GenericExecuteSpec, d: DisciplinaryCase) =
        s.bind("id", d.id).bind("t", d.tenantId).bind("st", d.status.name).bindOrNull("na", d.notifiedAt.off(), OffsetDateTime::class.java)
            .bindOrNull("dd", d.defenseDeadline, LocalDate::class.java).bindOrNull("def", d.defense, String::class.java)
            .bindOrNull("da", d.defenseAt.off(), OffsetDateTime::class.java).bindOrNull("san", d.sanction?.name, String::class.java)
            .bindOrNull("rr", d.resolutionReason, String::class.java).bindOrNull("rb", d.resolvedBy, UUID::class.java)
            .bindOrNull("ra", d.resolvedAt.off(), OffsetDateTime::class.java).bindOrNull("ad", d.appealDeadline, LocalDate::class.java)
            .bindOrNull("ap", d.appeal, String::class.java).bindOrNull("apd", d.appealDecision, String::class.java)
            .bindOrNull("apu", d.appealUpheld, java.lang.Boolean::class.java).bindOrNull("apb", d.appealDecidedBy, UUID::class.java).bind("u", d.updatedAt.toOffset())

    private fun toDisciplinary(r: Readable) = DisciplinaryCase(
        r.uuid("id"), r.uuid("tenant_id"), r.uuid("employee_id"), r.string("facts"), FaultSeverity.valueOf(r.string("severity")), r.uuidOrNull("regulation_id"),
        r.uuidOrNull("source_case_id"), DisciplinaryStatus.valueOf(r.string("status")), r.uuid("opened_by"), r.instantOrNull("notified_at"),
        r.dateOrNull("defense_deadline"), r.stringOrNull("defense"), r.instantOrNull("defense_at"), r.stringOrNull("sanction")?.let(Sanction::valueOf),
        r.stringOrNull("resolution_reason"), r.uuidOrNull("resolved_by"), r.instantOrNull("resolved_at"), r.dateOrNull("appeal_deadline"), r.stringOrNull("appeal"),
        r.stringOrNull("appeal_decision"), r.boolOrNull("appeal_upheld"), r.uuidOrNull("appeal_decided_by"), r.long("version"), r.instant("created_at"), r.instant("updated_at"),
    )

    // ---------------- Clima ----------------

    override suspend fun findSurvey(tenantId: UUID, id: UUID): ClimateSurvey? =
        db.sql("SELECT * FROM hr_climate_surveys WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toSurvey).awaitOneOrNull()

    override suspend fun surveys(tenantId: UUID, status: SurveyStatus?): List<ClimateSurvey> =
        db.sql("SELECT * FROM hr_climate_surveys WHERE tenant_id = :t AND (CAST(:s AS VARCHAR) IS NULL OR status = :s) ORDER BY created_at DESC")
            .bind("t", tenantId).bindOrNull("s", status?.name, String::class.java).map(::toSurvey).flow().toList()

    override suspend fun insertSurvey(s: ClimateSurvey) {
        db.sql(
            """INSERT INTO hr_climate_surveys (id, tenant_id, title, description, questions, org_unit_ids, min_group_size, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :ti, :d, :q, :ou, :mg, :st, :by, :v, :c, :u)"""
        ).bind("id", s.id).bind("t", s.tenantId).bind("ti", s.title).bindOrNull("d", s.description, String::class.java)
            .bind("q", jsonOf(s.questions.map { mapOf("id" to it.id, "text" to it.text, "type" to it.type.name) })).bind("ou", ids(s.orgUnitIds))
            .bind("mg", s.minGroupSize).bind("st", s.status.name).bind("by", s.createdBy).bind("v", s.version).bind("c", s.createdAt.toOffset())
            .bind("u", s.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateSurvey(s: ClimateSurvey, expectedVersion: Long): ClimateSurvey? {
        val n = db.sql("UPDATE hr_climate_surveys SET status = :st, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("st", s.status.name).bind("u", s.updatedAt.toOffset()).bind("t", s.tenantId).bind("id", s.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else s.copy(version = expectedVersion + 1)
    }

    private fun toSurvey(r: Readable) = ClimateSurvey(
        r.uuid("id"), r.uuid("tenant_id"), r.string("title"), r.stringOrNull("description"),
        r.jsonMaps("questions").map { SurveyQuestion(it["id"].toString(), it["text"].toString(), QuestionType.valueOf(it["type"].toString())) },
        r.uuids("org_unit_ids"), r.int("min_group_size"), SurveyStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    override suspend fun markParticipation(tenantId: UUID, surveyId: UUID, employeeId: UUID): Boolean =
        db.sql("INSERT INTO hr_survey_participation (tenant_id, survey_id, employee_id) VALUES (:t, :s, :e) ON CONFLICT DO NOTHING")
            .bind("t", tenantId).bind("s", surveyId).bind("e", employeeId).fetch().awaitRowsUpdated() > 0

    override suspend fun participated(tenantId: UUID, surveyId: UUID, employeeId: UUID): Boolean =
        db.sql("SELECT COUNT(*) AS n FROM hr_survey_participation WHERE tenant_id = :t AND survey_id = :s AND employee_id = :e")
            .bind("t", tenantId).bind("s", surveyId).bind("e", employeeId).map { r -> r.long("n") }.awaitOneOrNull()!! > 0

    override suspend fun participationCount(tenantId: UUID, surveyId: UUID): Int =
        db.sql("SELECT COUNT(*) AS n FROM hr_survey_participation WHERE tenant_id = :t AND survey_id = :s").bind("t", tenantId).bind("s", surveyId)
            .map { r -> r.long("n") }.awaitOneOrNull()!!.toInt()

    override suspend fun insertAnswers(a: SurveyAnswerSet) {
        db.sql("INSERT INTO hr_survey_answers (id, tenant_id, survey_id, org_unit_id, answers) VALUES (:id, :t, :s, :ou, :a)")
            .bind("id", a.id).bind("t", a.tenantId).bind("s", a.surveyId).bindOrNull("ou", a.orgUnitId, UUID::class.java).bind("a", jsonOf(a.answers))
            .fetch().awaitRowsUpdated()
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun answers(tenantId: UUID, surveyId: UUID): List<SurveyAnswerSet> =
        db.sql("SELECT * FROM hr_survey_answers WHERE tenant_id = :t AND survey_id = :s").bind("t", tenantId).bind("s", surveyId).map { r ->
            SurveyAnswerSet(r.uuid("id"), r.uuid("tenant_id"), r.uuid("survey_id"), r.uuidOrNull("org_unit_id"),
                (r.json("answers") as Map<String, Any?>).mapValues { it.value.toString() })
        }.flow().toList()

    // ---------------- Reconocimientos ----------------

    override suspend fun insertRecognition(r: Recognition) {
        db.sql("INSERT INTO hr_recognitions (id, tenant_id, from_employee_id, to_employee_id, category, message, is_public, created_at) VALUES (:id, :t, :f, :to, :c, :m, :p, :at)")
            .bind("id", r.id).bind("t", r.tenantId).bind("f", r.fromEmployeeId).bind("to", r.toEmployeeId).bind("c", r.category).bind("m", r.message)
            .bind("p", r.isPublic).bind("at", r.createdAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun recognitions(tenantId: UUID, employeeId: UUID?, publicOnly: Boolean, limit: Int): List<Recognition> =
        db.sql("""SELECT * FROM hr_recognitions WHERE tenant_id = :t AND (CAST(:e AS UUID) IS NULL OR to_employee_id = :e) AND (is_public OR NOT :po)
                  ORDER BY created_at DESC LIMIT :lim""")
            .bind("t", tenantId).bindOrNull("e", employeeId, UUID::class.java).bind("po", publicOnly).bind("lim", limit).map { r ->
                Recognition(r.uuid("id"), r.uuid("tenant_id"), r.uuid("from_employee_id"), r.uuid("to_employee_id"), r.string("category"), r.string("message"),
                    r.bool("is_public"), r.instant("created_at"))
            }.flow().toList()

    // ---------------- Eventos ----------------

    override suspend fun findEvent(tenantId: UUID, id: UUID): InstitutionalEvent? =
        db.sql("SELECT * FROM hr_events WHERE tenant_id = :t AND id = :id").bind("t", tenantId).bind("id", id).map(::toEvent).awaitOneOrNull()

    override suspend fun events(tenantId: UUID, from: Instant, to: Instant): List<InstitutionalEvent> =
        db.sql("SELECT * FROM hr_events WHERE tenant_id = :t AND starts_at < :to AND ends_at > :f ORDER BY starts_at").bind("t", tenantId)
            .bind("f", from.toOffset()).bind("to", to.toOffset()).map(::toEvent).flow().toList()

    override suspend fun insertEvent(e: InstitutionalEvent) {
        db.sql(
            """INSERT INTO hr_events (id, tenant_id, kind, title, description, starts_at, ends_at, location, capacity, status, created_by, version, created_at, updated_at)
               VALUES (:id, :t, :k, :ti, :d, :sa, :ea, :l, :cap, :st, :by, :v, :c, :u)"""
        ).bind("id", e.id).bind("t", e.tenantId).bind("k", e.kind.name).bind("ti", e.title).bindOrNull("d", e.description, String::class.java)
            .bind("sa", e.startsAt.toOffset()).bind("ea", e.endsAt.toOffset()).bindOrNull("l", e.location, String::class.java)
            .bindOrNull("cap", e.capacity, Integer::class.java).bind("st", e.status.name).bind("by", e.createdBy).bind("v", e.version)
            .bind("c", e.createdAt.toOffset()).bind("u", e.updatedAt.toOffset()).fetch().awaitRowsUpdated()
    }

    override suspend fun updateEvent(e: InstitutionalEvent, expectedVersion: Long): InstitutionalEvent? {
        val n = db.sql("UPDATE hr_events SET status = :st, version = version + 1, updated_at = :u WHERE tenant_id = :t AND id = :id AND version = :ev")
            .bind("st", e.status.name).bind("u", e.updatedAt.toOffset()).bind("t", e.tenantId).bind("id", e.id).bind("ev", expectedVersion).fetch().awaitRowsUpdated()
        return if (n == 0L) null else e.copy(version = expectedVersion + 1)
    }

    private fun toEvent(r: Readable) = InstitutionalEvent(
        r.uuid("id"), r.uuid("tenant_id"), EventKind.valueOf(r.string("kind")), r.string("title"), r.stringOrNull("description"), r.instant("starts_at"),
        r.instant("ends_at"), r.stringOrNull("location"), get(r, "capacity"), EventStatus.valueOf(r.string("status")), r.uuid("created_by"), r.long("version"),
        r.instant("created_at"), r.instant("updated_at"),
    )

    private fun get(r: Readable, col: String): Int? = r.get(col, Integer::class.java)?.toInt()

    override suspend fun register(tenantId: UUID, eventId: UUID, employeeId: UUID, at: Instant): Boolean =
        db.sql("INSERT INTO hr_event_registrations (tenant_id, event_id, employee_id, registered_at) VALUES (:t, :e, :emp, :at) ON CONFLICT DO NOTHING")
            .bind("t", tenantId).bind("e", eventId).bind("emp", employeeId).bind("at", at.toOffset()).fetch().awaitRowsUpdated() > 0

    override suspend fun unregister(tenantId: UUID, eventId: UUID, employeeId: UUID): Boolean =
        db.sql("DELETE FROM hr_event_registrations WHERE tenant_id = :t AND event_id = :e AND employee_id = :emp").bind("t", tenantId).bind("e", eventId)
            .bind("emp", employeeId).fetch().awaitRowsUpdated() > 0

    override suspend fun registrations(tenantId: UUID, eventId: UUID): List<UUID> =
        db.sql("SELECT employee_id FROM hr_event_registrations WHERE tenant_id = :t AND event_id = :e ORDER BY registered_at").bind("t", tenantId).bind("e", eventId)
            .map { r -> r.uuid("employee_id") }.flow().toList()
}
