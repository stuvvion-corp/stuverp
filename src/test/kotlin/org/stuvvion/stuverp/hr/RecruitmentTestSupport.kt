package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.recruitment.*
import org.stuvvion.stuverp.core.port.output.hr.HrRecruitmentRepositoryPort
import java.time.LocalDate
import java.util.UUID

class InMemoryRecruitment : HrRecruitmentRepositoryPort {
    val requisitions = linkedMapOf<UUID, JobRequisition>()
    val vacancies = linkedMapOf<UUID, Vacancy>()
    val stages = mutableListOf<PipelineStage>()
    val candidates = linkedMapOf<UUID, Candidate>()
    val docs = mutableListOf<CandidateDocument>()
    val applications = linkedMapOf<UUID, JobApplication>()
    val events = mutableListOf<ApplicationEvent>()
    val evaluations = mutableListOf<Evaluation>()
    val offers = linkedMapOf<UUID, JobOffer>()

    private fun <T> upd(map: MutableMap<UUID, T>, id: UUID, version: (T) -> Long, expected: Long, next: T): T? {
        if (map[id]?.let(version) != expected) return null
        map[id] = next; return next
    }

    override suspend fun findRequisition(tenantId: UUID, id: UUID) = requisitions[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listRequisitions(tenantId: UUID, status: RequisitionStatus?) =
        requisitions.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun insertRequisition(r: JobRequisition) { requisitions[r.id] = r }
    override suspend fun updateRequisition(r: JobRequisition, expectedVersion: Long) =
        upd(requisitions, r.id, { it.version }, expectedVersion, r.copy(version = expectedVersion + 1))
    override suspend fun openingsCommitted(tenantId: UUID, requisitionId: UUID) =
        vacancies.values.filter { it.tenantId == tenantId && it.requisitionId == requisitionId }.sumOf { if (it.status == VacancyStatus.CLOSED) it.filled else it.openings }

    override suspend fun findVacancy(tenantId: UUID, id: UUID) = vacancies[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listVacancies(tenantId: UUID, status: VacancyStatus?) = vacancies.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun insertVacancy(v: Vacancy) { vacancies[v.id] = v }
    override suspend fun updateVacancy(v: Vacancy, expectedVersion: Long) = upd(vacancies, v.id, { it.version }, expectedVersion, v.copy(version = expectedVersion + 1))

    override suspend fun stages(tenantId: UUID) = stages.filter { it.tenantId == tenantId }
    override suspend fun insertStage(s: PipelineStage) { stages += s }
    override suspend fun updateStage(s: PipelineStage) { stages.replaceAll { if (it.id == s.id) s else it } }

    override suspend fun findCandidate(tenantId: UUID, id: UUID) = candidates[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun searchCandidates(tenantId: UUID, text: String?, limit: Int, offset: Int) = candidates.values.filter {
        it.tenantId == tenantId && !it.anonymized && (text == null || "${it.firstName} ${it.lastName} ${it.summary} ${it.competencies}".contains(text, true))
    }.drop(offset).take(limit)
    override suspend fun candidateByIdNumber(tenantId: UUID, idNumber: String) = candidates.values.firstOrNull { it.tenantId == tenantId && it.idNumber == idNumber }
    override suspend fun candidatesExpiredBy(tenantId: UUID, date: LocalDate) =
        candidates.values.filter { it.tenantId == tenantId && !it.anonymized && it.retentionUntil.isBefore(date) }
    override suspend fun insertCandidate(c: Candidate) { candidates[c.id] = c }
    override suspend fun updateCandidate(c: Candidate, expectedVersion: Long) = upd(candidates, c.id, { it.version }, expectedVersion, c.copy(version = expectedVersion + 1))
    override suspend fun candidateDocuments(tenantId: UUID, candidateId: UUID) = docs.filter { it.tenantId == tenantId && it.candidateId == candidateId }
    override suspend fun insertCandidateDocument(d: CandidateDocument) { docs += d }
    override suspend fun deleteCandidateDocuments(tenantId: UUID, candidateId: UUID): Int {
        val n = docs.count { it.tenantId == tenantId && it.candidateId == candidateId }
        docs.removeAll { it.tenantId == tenantId && it.candidateId == candidateId }; return n
    }

    override suspend fun findApplication(tenantId: UUID, id: UUID) = applications[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun applicationsByVacancy(tenantId: UUID, vacancyId: UUID) = applications.values.filter { it.tenantId == tenantId && it.vacancyId == vacancyId }
    override suspend fun applicationsByCandidate(tenantId: UUID, candidateId: UUID) = applications.values.filter { it.tenantId == tenantId && it.candidateId == candidateId }
    override suspend fun insertApplication(a: JobApplication) { applications[a.id] = a }
    override suspend fun updateApplication(a: JobApplication, expectedVersion: Long) =
        upd(applications, a.id, { it.version }, expectedVersion, a.copy(version = expectedVersion + 1))
    override suspend fun events(tenantId: UUID, applicationId: UUID) = events.filter { it.tenantId == tenantId && it.applicationId == applicationId }
    override suspend fun insertEvent(e: ApplicationEvent) { events += e }

    override suspend fun evaluations(tenantId: UUID, applicationId: UUID) = evaluations.filter { it.tenantId == tenantId && it.applicationId == applicationId }
    override suspend fun insertEvaluation(e: Evaluation) { evaluations += e }

    override suspend fun findOffer(tenantId: UUID, id: UUID) = offers[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun offersByApplication(tenantId: UUID, applicationId: UUID) = offers.values.filter { it.tenantId == tenantId && it.applicationId == applicationId }
    override suspend fun insertOffer(o: JobOffer) { offers[o.id] = o }
    override suspend fun updateOffer(o: JobOffer, expectedVersion: Long) = upd(offers, o.id, { it.version }, expectedVersion, o.copy(version = expectedVersion + 1))
}
