package org.stuvvion.stuverp.core.service.hr.relations

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

data class SurveyCommand(val title: String, val description: String?, val questions: List<SurveyQuestion>, val orgUnitIds: List<UUID>, val minGroupSize: Int)

data class QuestionResult(
    val questionId: String,
    val text: String,
    val type: QuestionType,
    val responses: Int,
    /** Promedio 1–5 (LIKERT_5). */
    val average: BigDecimal?,
    /** Valor → cantidad (LIKERT_5). */
    val distribution: Map<String, Int>,
    /** Respuestas abiertas (TEXT), sin orden de llegada. */
    val comments: List<String>,
)

data class SurveyResults(
    val survey: ClimateSurvey,
    val participants: Int,
    /** false si hay menos respuestas que el grupo mínimo: no se muestra nada. */
    val visible: Boolean,
    val questions: List<QuestionResult>,
    /** Cortes por unidad que alcanzan el grupo mínimo (unidad → resultados). */
    val byUnit: Map<UUID, List<QuestionResult>>,
)

data class EventCommand(val kind: EventKind, val title: String, val description: String?, val startsAt: Instant, val endsAt: Instant, val location: String?, val capacity: Int?)

/**
 * Clima y bienestar (§4.8): encuestas de clima anónimas (participación y respuesta sin vínculo; resultados solo con grupo
 * mínimo), reconocimientos entre colaboradores y eventos institucionales/bienestar con inscripción.
 */
@Service
class EngagementService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrRelationsRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Encuestas de clima ----------------

    suspend fun createSurvey(cmd: SurveyCommand): ClimateSurvey {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validateSurvey(cmd)
        return uow.inTransaction {
            c.orgUnitIds.forEach { org.findUnit(actor.tenantId, it) ?: throw HrValidationException("Unidad $it no existe") }
            val ts = now()
            val s = ClimateSurvey(UUID.randomUUID(), actor.tenantId, c.title, c.description, c.questions, c.orgUnitIds, c.minGroupSize, SurveyStatus.DRAFT, actor.userId, 0, ts, ts)
            repo.insertSurvey(s)
            audit.record(event(actor, "SURVEY_CREATED", s.id, null, mapOf("title" to s.title, "questions" to s.questions.size, "minGroupSize" to s.minGroupSize), ENTITY_SURVEY))
            s
        }
    }

    suspend fun openSurvey(id: UUID, expectedVersion: Long) = changeSurvey(id, expectedVersion, SurveyStatus.DRAFT, SurveyStatus.OPEN)
    suspend fun closeSurvey(id: UUID, expectedVersion: Long) = changeSurvey(id, expectedVersion, SurveyStatus.OPEN, SurveyStatus.CLOSED)

    suspend fun surveys(status: SurveyStatus?): List<ClimateSurvey> {
        val actor = access.require(HrPermission.INSTITUTIONAL_READ)
        return repo.surveys(actor.tenantId, status)
    }

    /** Encuestas abiertas dirigidas al colaborador que aún no respondió. */
    suspend fun myOpenSurveys(): List<ClimateSurvey> {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        return repo.surveys(actor.tenantId, SurveyStatus.OPEN).filter { targeted(actor, it, me) && !repo.participated(actor.tenantId, it.id, me.id) }
    }

    /**
     * Responde de forma anónima. La participación (quién respondió) y las respuestas (qué respondió) se guardan por separado
     * y sin vínculo ni hora en la respuesta; no se audita el contenido.
     */
    suspend fun answer(surveyId: UUID, answers: Map<String, String>) {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        uow.inTransaction {
            val s = loadSurvey(actor, surveyId)
            if (s.status != SurveyStatus.OPEN) throw HrConflictException("La encuesta no está abierta")
            if (!targeted(actor, s, me)) throw HrForbiddenException("La encuesta no está dirigida a usted")
            val clean = answers.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
            val ids = s.questions.associateBy { it.id }
            clean.forEach { (q, v) ->
                val question = ids[q] ?: throw HrValidationException("Pregunta $q no existe")
                when (question.type) {
                    QuestionType.LIKERT_5 -> if (v.toIntOrNull() !in 1..5) throw HrValidationException("La pregunta $q se responde de 1 a 5")
                    QuestionType.TEXT -> if (v.length > 2000) throw HrValidationException("La respuesta $q excede 2000 caracteres")
                }
            }
            val missing = s.questions.filter { it.type == QuestionType.LIKERT_5 && it.id !in clean }
            if (missing.isNotEmpty()) throw HrValidationException("Responda las preguntas de escala: ${missing.joinToString { it.id }}")
            if (!repo.markParticipation(actor.tenantId, s.id, me.id)) throw HrConflictException("Ya respondió esta encuesta")
            repo.insertAnswers(SurveyAnswerSet(UUID.randomUUID(), actor.tenantId, s.id, me.orgUnitId, clean))
        }
    }

    suspend fun results(surveyId: UUID): SurveyResults {
        val actor = access.require(HrPermission.INSTITUTIONAL_READ)
        val s = loadSurvey(actor, surveyId)
        val all = repo.answers(actor.tenantId, surveyId)
        val participants = repo.participationCount(actor.tenantId, surveyId)
        if (all.size < s.minGroupSize) return SurveyResults(s, participants, false, emptyList(), emptyMap())
        val byUnit = all.filter { it.orgUnitId != null }.groupBy { it.orgUnitId!! }.filterValues { it.size >= s.minGroupSize }.mapValues { summarize(s, it.value, false) }
        return SurveyResults(s, participants, true, summarize(s, all, true), byUnit)
    }

    private fun summarize(s: ClimateSurvey, sets: List<SurveyAnswerSet>, withComments: Boolean) = s.questions.map { q ->
        val values = sets.mapNotNull { it.answers[q.id] }
        when (q.type) {
            QuestionType.LIKERT_5 -> {
                val nums = values.mapNotNull { it.toIntOrNull() }
                QuestionResult(q.id, q.text, q.type, nums.size,
                    if (nums.isEmpty()) null else BigDecimal(nums.sum()).divide(BigDecimal(nums.size), 2, RoundingMode.HALF_UP),
                    (1..5).associate { it.toString() to nums.count { n -> n == it } }, emptyList())
            }
            // Los comentarios se muestran ordenados alfabéticamente para no revelar el orden de llegada.
            QuestionType.TEXT -> QuestionResult(q.id, q.text, q.type, values.size, null, emptyMap(), if (withComments) values.sorted() else emptyList())
        }
    }

    // ---------------- Reconocimientos ----------------

    suspend fun recognize(toEmployeeId: UUID, category: String, message: String, isPublic: Boolean): Recognition {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        val cat = requireName(category, "category").take(60)
        val msg = optionalText(message, "message", 2000) ?: throw HrValidationException("message es obligatorio")
        return uow.inTransaction {
            if (toEmployeeId == me.id) throw HrValidationException("No puede reconocerse a sí mismo")
            val to = employees.find(actor.tenantId, toEmployeeId) ?: throw HrNotFoundException("Colaborador $toEmployeeId no existe")
            if (to.status != EmployeeStatus.ACTIVE) throw HrConflictException("El colaborador no está activo")
            val r = Recognition(UUID.randomUUID(), actor.tenantId, me.id, to.id, cat, msg, isPublic, now())
            repo.insertRecognition(r)
            audit.record(event(actor, "RECOGNITION_GIVEN", r.id, null, mapOf("to" to to.id.toString(), "category" to cat, "public" to isPublic), ENTITY_RECOGNITION))
            r
        }
    }

    /** Muro público de reconocimientos. */
    suspend fun recognitionWall(limit: Int): List<Recognition> {
        val actor = access.currentActor()
        return repo.recognitions(actor.tenantId, null, true, limit.coerceIn(1, 200))
    }

    /** Reconocimientos recibidos: el propio colaborador, su jefe o RR. HH. ven también los privados. */
    suspend fun recognitionsOf(employeeId: UUID?): List<Recognition> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        val id = employeeId ?: me ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        val emp = employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")
        val full = actor.can(HrPermission.INSTITUTIONAL_READ) || me == emp.id || (me != null && emp.managerId == me)
        return repo.recognitions(actor.tenantId, id, !full, 200)
    }

    // ---------------- Eventos ----------------

    suspend fun createEvent(cmd: EventCommand): InstitutionalEvent {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        if (!cmd.endsAt.isAfter(cmd.startsAt)) throw HrValidationException("endsAt debe ser posterior a startsAt")
        if (cmd.capacity != null && cmd.capacity !in 1..100_000) throw HrValidationException("capacity inválida")
        return uow.inTransaction {
            val ts = now()
            val e = InstitutionalEvent(UUID.randomUUID(), actor.tenantId, cmd.kind, requireName(cmd.title, "title"), optionalText(cmd.description, "description", 8000),
                cmd.startsAt, cmd.endsAt, optionalText(cmd.location, "location", 200), cmd.capacity, EventStatus.SCHEDULED, actor.userId, 0, ts, ts)
            repo.insertEvent(e)
            audit.record(event(actor, "EVENT_CREATED", e.id, null, mapOf("title" to e.title, "kind" to e.kind.name, "startsAt" to e.startsAt.toString()), ENTITY_EVENT))
            e
        }
    }

    suspend fun setEventStatus(id: UUID, expectedVersion: Long, status: EventStatus): InstitutionalEvent {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        if (status == EventStatus.SCHEDULED) throw HrValidationException("status debe ser CANCELLED o HELD")
        return uow.inTransaction {
            val e = repo.findEvent(actor.tenantId, id) ?: throw HrNotFoundException("Evento $id no existe")
            if (e.status != EventStatus.SCHEDULED) throw HrConflictException("El evento ya fue cerrado")
            val saved = repo.updateEvent(e.copy(status = status, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "EVENT_${status.name}", id, null, null, ENTITY_EVENT))
            saved
        }
    }

    suspend fun events(from: Instant, to: Instant): List<InstitutionalEvent> {
        val actor = access.currentActor()
        if (!to.isAfter(from) || java.time.Duration.between(from, to).toDays() > 366) throw HrValidationException("Rango inválido (máx. 366 días)")
        return repo.events(actor.tenantId, from, to)
    }

    suspend fun register(eventId: UUID) {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        uow.inTransaction {
            val e = repo.findEvent(actor.tenantId, eventId) ?: throw HrNotFoundException("Evento $eventId no existe")
            if (e.status != EventStatus.SCHEDULED || !e.startsAt.isAfter(Instant.now())) throw HrConflictException("El evento no admite inscripciones")
            if (e.capacity != null && repo.registrations(actor.tenantId, eventId).size >= e.capacity) throw HrConflictException("Cupo completo")
            if (!repo.register(actor.tenantId, eventId, me.id, now())) throw HrConflictException("Ya está inscrito")
        }
    }

    suspend fun unregister(eventId: UUID) {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        if (!repo.unregister(actor.tenantId, eventId, me.id)) throw HrNotFoundException("No estaba inscrito")
    }

    suspend fun registrations(eventId: UUID): List<UUID> {
        val actor = access.require(HrPermission.INSTITUTIONAL_READ)
        repo.findEvent(actor.tenantId, eventId) ?: throw HrNotFoundException("Evento $eventId no existe")
        return repo.registrations(actor.tenantId, eventId)
    }

    // ---------------- Reglas ----------------

    private suspend fun changeSurvey(id: UUID, expectedVersion: Long, from: SurveyStatus, to: SurveyStatus): ClimateSurvey {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        return uow.inTransaction {
            val s = loadSurvey(actor, id)
            if (s.status != from) throw HrConflictException("La encuesta no está en estado $from")
            val saved = repo.updateSurvey(s.copy(status = to, updatedAt = now()), expectedVersion)
                ?: throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "SURVEY_${to.name}", id, null, null, ENTITY_SURVEY))
            saved
        }
    }

    private suspend fun targeted(actor: HrActor, s: ClimateSurvey, emp: EmployeeRecord): Boolean {
        if (s.orgUnitIds.isEmpty()) return true
        var unit = emp.orgUnitId
        var hops = 0
        while (unit != null && hops++ < 50) {
            if (unit in s.orgUnitIds) return true
            unit = org.findUnit(actor.tenantId, unit)?.parentId
        }
        return false
    }

    private fun validateSurvey(c: SurveyCommand): SurveyCommand {
        if (c.questions.isEmpty() || c.questions.size > 60) throw HrValidationException("Entre 1 y 60 preguntas")
        val qs = c.questions.map {
            val id = it.id.trim()
            if (!Regex("[A-Za-z0-9_-]{1,20}").matches(id)) throw HrValidationException("id de pregunta inválido: $id")
            it.copy(id = id, text = optionalText(it.text, "question", 500) ?: throw HrValidationException("Pregunta sin texto"))
        }
        if (qs.map { it.id }.toSet().size != qs.size) throw HrValidationException("id de pregunta repetido")
        if (c.minGroupSize !in 3..50) throw HrValidationException("minGroupSize va de 3 a 50")
        return c.copy(title = requireName(c.title, "title"), description = optionalText(c.description, "description", 4000), questions = qs)
    }

    private suspend fun myEmployee(actor: HrActor): EmployeeRecord {
        val id = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")
    }

    private suspend fun loadSurvey(actor: HrActor, id: UUID) = repo.findSurvey(actor.tenantId, id) ?: throw HrNotFoundException("Encuesta $id no existe")

    companion object {
        const val ENTITY_SURVEY = "CLIMATE_SURVEY"
        const val ENTITY_RECOGNITION = "RECOGNITION"
        const val ENTITY_EVENT = "INSTITUTIONAL_EVENT"
    }
}
