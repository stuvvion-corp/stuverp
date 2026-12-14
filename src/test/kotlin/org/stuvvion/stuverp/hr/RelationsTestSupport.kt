package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.port.output.hr.HrRelationsRepositoryPort
import java.time.Instant
import java.util.UUID

class InMemoryRelations : HrRelationsRepositoryPort {
    val pubs = linkedMapOf<UUID, Publication>()
    val acks = mutableListOf<Pair<UUID, Acknowledgement>>()
    val committees = linkedMapOf<UUID, Committee>()
    val minutes = linkedMapOf<UUID, MeetingMinutes>()
    val types = linkedMapOf<UUID, RequestType>()
    val requests = linkedMapOf<UUID, InstitutionalRequest>()
    val cases = linkedMapOf<UUID, ConfidentialCase>()
    val entries = mutableListOf<CaseEntry>()
    val disc = linkedMapOf<UUID, DisciplinaryCase>()
    val surveys = linkedMapOf<UUID, ClimateSurvey>()
    val participation = mutableSetOf<Triple<UUID, UUID, UUID>>()
    val answers = mutableListOf<SurveyAnswerSet>()
    val recognitions = mutableListOf<Recognition>()
    val events = linkedMapOf<UUID, InstitutionalEvent>()
    val regs = mutableListOf<Triple<UUID, UUID, UUID>>()

    private fun <T> upd(map: MutableMap<UUID, T>, id: UUID, version: (T) -> Long, expected: Long, next: T): T? {
        if (map[id]?.let(version) != expected) return null
        map[id] = next; return next
    }

    override suspend fun findPublication(tenantId: UUID, id: UUID) = pubs[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun publications(tenantId: UUID, type: PublicationType?, status: PublicationStatus?) =
        pubs.values.filter { it.tenantId == tenantId && (type == null || it.type == type) && (status == null || it.status == status) }
    override suspend fun publicationsByCode(tenantId: UUID, code: String) = pubs.values.filter { it.tenantId == tenantId && it.code == code }.sortedBy { it.versionNo }
    override suspend fun insertPublication(p: Publication) { pubs[p.id] = p }
    override suspend fun updatePublication(p: Publication, expectedVersion: Long) = upd(pubs, p.id, { it.version }, expectedVersion, p.copy(version = expectedVersion + 1))
    override suspend fun acknowledge(tenantId: UUID, a: Acknowledgement): Boolean {
        if (acks.any { it.first == tenantId && it.second.publicationId == a.publicationId && it.second.employeeId == a.employeeId }) return false
        acks += tenantId to a; return true
    }
    override suspend fun acknowledgements(tenantId: UUID, publicationId: UUID) = acks.filter { it.first == tenantId && it.second.publicationId == publicationId }.map { it.second }
    override suspend fun acknowledgedBy(tenantId: UUID, employeeId: UUID) = acks.filter { it.first == tenantId && it.second.employeeId == employeeId }.map { it.second.publicationId }.toSet()
    override suspend fun searchPublished(tenantId: UUID, terms: List<String>, limit: Int) = pubs.values.filter { p ->
        p.tenantId == tenantId && p.status == PublicationStatus.PUBLISHED && terms.all { t -> p.title.lowercase().contains(t) || p.body.lowercase().contains(t) }
    }.take(limit)

    override suspend fun findCommittee(tenantId: UUID, id: UUID) = committees[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun committees(tenantId: UUID, includeInactive: Boolean) = committees.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun insertCommittee(c: Committee) { committees[c.id] = c }
    override suspend fun updateCommittee(c: Committee, expectedVersion: Long) = upd(committees, c.id, { it.version }, expectedVersion, c.copy(version = expectedVersion + 1))
    override suspend fun findMinutes(tenantId: UUID, id: UUID) = minutes[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun minutes(tenantId: UUID, committeeId: UUID?) = minutes.values.filter { it.tenantId == tenantId && (committeeId == null || it.committeeId == committeeId) }
    override suspend fun insertMinutes(m: MeetingMinutes) { minutes[m.id] = m }
    override suspend fun updateMinutes(m: MeetingMinutes, expectedVersion: Long) =
        if (minutes[m.id]?.status != MinutesStatus.DRAFT) null else upd(minutes, m.id, { it.version }, expectedVersion, m.copy(version = expectedVersion + 1))

    override suspend fun findRequestType(tenantId: UUID, id: UUID) = types[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun requestTypes(tenantId: UUID, includeInactive: Boolean) = types.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun requestTypeCodeExists(tenantId: UUID, code: String, excludeId: UUID?) = types.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertRequestType(t: RequestType) { types[t.id] = t }
    override suspend fun updateRequestType(t: RequestType, expectedVersion: Long) = upd(types, t.id, { it.version }, expectedVersion, t.copy(version = expectedVersion + 1))
    override suspend fun findRequest(tenantId: UUID, id: UUID) = requests[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID) = requests.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun pendingRequests(tenantId: UUID) = requests.values.filter { it.tenantId == tenantId && it.status == RequestStatus.PENDING }
    override suspend fun insertRequest(r: InstitutionalRequest) { requests[r.id] = r }
    override suspend fun updateRequest(r: InstitutionalRequest, expectedVersion: Long) = upd(requests, r.id, { it.version }, expectedVersion, r.copy(version = expectedVersion + 1))

    override suspend fun findCase(tenantId: UUID, id: UUID) = cases[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun findCaseByTracking(tenantId: UUID, trackingCode: String) = cases.values.firstOrNull { it.tenantId == tenantId && it.trackingCode == trackingCode }
    override suspend fun cases(tenantId: UUID, status: CaseStatus?) = cases.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun casesByReporter(tenantId: UUID, employeeId: UUID) = cases.values.filter { it.tenantId == tenantId && it.reporterEmployeeId == employeeId }
    override suspend fun insertCase(c: ConfidentialCase) { cases[c.id] = c }
    override suspend fun updateCase(c: ConfidentialCase, expectedVersion: Long) = upd(cases, c.id, { it.version }, expectedVersion, c.copy(version = expectedVersion + 1))
    override suspend fun insertEntry(e: CaseEntry) { entries += e }
    override suspend fun entries(tenantId: UUID, kind: CaseKind, caseId: UUID) = entries.filter { it.tenantId == tenantId && it.caseKind == kind && it.caseId == caseId }

    override suspend fun findDisciplinary(tenantId: UUID, id: UUID) = disc[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun disciplinary(tenantId: UUID, employeeId: UUID?, status: DisciplinaryStatus?) =
        disc.values.filter { it.tenantId == tenantId && (employeeId == null || it.employeeId == employeeId) && (status == null || it.status == status) }
    override suspend fun insertDisciplinary(d: DisciplinaryCase) { disc[d.id] = d }
    override suspend fun updateDisciplinary(d: DisciplinaryCase, expectedVersion: Long) = upd(disc, d.id, { it.version }, expectedVersion, d.copy(version = expectedVersion + 1))

    override suspend fun findSurvey(tenantId: UUID, id: UUID) = surveys[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun surveys(tenantId: UUID, status: SurveyStatus?) = surveys.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun insertSurvey(s: ClimateSurvey) { surveys[s.id] = s }
    override suspend fun updateSurvey(s: ClimateSurvey, expectedVersion: Long) = upd(surveys, s.id, { it.version }, expectedVersion, s.copy(version = expectedVersion + 1))
    override suspend fun markParticipation(tenantId: UUID, surveyId: UUID, employeeId: UUID) = participation.add(Triple(tenantId, surveyId, employeeId))
    override suspend fun participated(tenantId: UUID, surveyId: UUID, employeeId: UUID) = Triple(tenantId, surveyId, employeeId) in participation
    override suspend fun participationCount(tenantId: UUID, surveyId: UUID) = participation.count { it.first == tenantId && it.second == surveyId }
    override suspend fun insertAnswers(a: SurveyAnswerSet) { answers += a }
    override suspend fun answers(tenantId: UUID, surveyId: UUID) = answers.filter { it.tenantId == tenantId && it.surveyId == surveyId }

    override suspend fun insertRecognition(r: Recognition) { recognitions += r }
    override suspend fun recognitions(tenantId: UUID, employeeId: UUID?, publicOnly: Boolean, limit: Int) =
        recognitions.filter { it.tenantId == tenantId && (employeeId == null || it.toEmployeeId == employeeId) && (it.isPublic || !publicOnly) }.take(limit)

    override suspend fun findEvent(tenantId: UUID, id: UUID) = events[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun events(tenantId: UUID, from: Instant, to: Instant) = events.values.filter { it.tenantId == tenantId && it.startsAt < to && it.endsAt > from }
    override suspend fun insertEvent(e: InstitutionalEvent) { events[e.id] = e }
    override suspend fun updateEvent(e: InstitutionalEvent, expectedVersion: Long) = upd(events, e.id, { it.version }, expectedVersion, e.copy(version = expectedVersion + 1))
    override suspend fun register(tenantId: UUID, eventId: UUID, employeeId: UUID, at: Instant): Boolean {
        val k = Triple(tenantId, eventId, employeeId); if (k in regs) return false; regs += k; return true
    }
    override suspend fun unregister(tenantId: UUID, eventId: UUID, employeeId: UUID) = regs.remove(Triple(tenantId, eventId, employeeId))
    override suspend fun registrations(tenantId: UUID, eventId: UUID) = regs.filter { it.first == tenantId && it.second == eventId }.map { it.third }
}
