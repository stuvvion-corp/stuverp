package org.stuvvion.stuverp.core.service.hr.relations

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeFilter
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.time.LocalDate
import java.util.UUID

data class PublicationCommand(
    val type: PublicationType,
    val code: String,
    val title: String,
    val body: String,
    val audienceKind: AudienceKind,
    val audienceIds: List<UUID>,
    val requiresAck: Boolean,
    val effectiveDate: LocalDate,
)

data class InboxItem(val publication: Publication, val acknowledged: Boolean)

data class AckReport(val publicationId: UUID, val targeted: Int, val acknowledged: Int, val pending: List<UUID>)

data class CommitteeCommand(val name: String, val purpose: String?, val members: List<CommitteeMember>)

data class MinutesCommand(
    val committeeId: UUID?,
    val title: String,
    val meetingDate: LocalDate,
    val attendees: List<UUID>,
    val agenda: String,
    val discussion: String?,
    val agreements: List<Agreement>,
)

data class RequestTypeCommand(val code: String, val name: String, val description: String?, val steps: List<ApproverKind>)

/**
 * Gestión institucional (§4.8): comunicaciones (circulares, memorandos, comunicados) y documentos normativos versionados
 * (reglamentos, políticas, manuales, procedimientos) con destinatarios y acuse de recibo; comités y actas (inmutables al aprobar);
 * solicitudes institucionales con flujo de aprobación configurable (jefe directo / RR. HH.).
 */
@Service
class InstitutionalService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrRelationsRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Publicaciones ----------------

    /** Crea un borrador. Para documentos normativos, un código existente crea la siguiente versión. */
    suspend fun createPublication(cmd: PublicationCommand): Publication {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validatePublication(cmd)
        return uow.inTransaction {
            validateAudience(actor, c)
            val previous = repo.publicationsByCode(actor.tenantId, c.code)
            if (previous.any { it.type != c.type }) throw HrConflictException("El código ${c.code} pertenece a otro tipo de documento")
            if (previous.isNotEmpty() && !c.type.normative) throw HrConflictException("Ya existe una comunicación con código ${c.code}")
            if (previous.any { it.status == PublicationStatus.DRAFT }) throw HrConflictException("Ya hay un borrador de ${c.code}")
            val ts = now()
            val p = Publication(UUID.randomUUID(), actor.tenantId, c.type, c.code, (previous.maxOfOrNull { it.versionNo } ?: 0) + 1, c.title, c.body, c.audienceKind,
                c.audienceIds, c.requiresAck, c.effectiveDate, PublicationStatus.DRAFT, actor.userId, null, null, 0, ts, ts)
            repo.insertPublication(p)
            audit.record(event(actor, "PUBLICATION_DRAFTED", p.id, null, p.auditSnapshot(), ENTITY_PUBLICATION))
            p
        }
    }

    suspend fun updateDraft(id: UUID, expectedVersion: Long, cmd: PublicationCommand): Publication {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validatePublication(cmd)
        return uow.inTransaction {
            val cur = loadPublication(actor, id)
            if (cur.status != PublicationStatus.DRAFT) throw HrConflictException("Solo se edita un borrador; publique una nueva versión")
            if (c.code != cur.code || c.type != cur.type) throw HrValidationException("El tipo y el código no cambian")
            validateAudience(actor, c)
            val saved = repo.updatePublication(cur.copy(title = c.title, body = c.body, audienceKind = c.audienceKind, audienceIds = c.audienceIds,
                requiresAck = c.requiresAck, effectiveDate = c.effectiveDate, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "PUBLICATION_UPDATED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_PUBLICATION))
            saved
        }
    }

    /** Publica. Un documento normativo deja archivada su versión anterior publicada (una sola vigente por código). */
    suspend fun publish(id: UUID, expectedVersion: Long): Publication {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        return uow.inTransaction {
            val cur = loadPublication(actor, id)
            if (cur.status != PublicationStatus.DRAFT) throw HrConflictException("La publicación no es un borrador")
            repo.publicationsByCode(actor.tenantId, cur.code).filter { it.status == PublicationStatus.PUBLISHED }.forEach { old ->
                val archived = repo.updatePublication(old.copy(status = PublicationStatus.ARCHIVED, updatedAt = now()), old.version) ?: conflict()
                audit.record(event(actor, "PUBLICATION_SUPERSEDED", old.id, old.auditSnapshot(), archived.auditSnapshot(), ENTITY_PUBLICATION))
            }
            val ts = now()
            val saved = repo.updatePublication(cur.copy(status = PublicationStatus.PUBLISHED, publishedBy = actor.userId, publishedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "PUBLICATION_PUBLISHED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_PUBLICATION))
            saved
        }
    }

    suspend fun archive(id: UUID, expectedVersion: Long): Publication {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        return uow.inTransaction {
            val cur = loadPublication(actor, id)
            if (cur.status != PublicationStatus.PUBLISHED) throw HrConflictException("Solo se archiva una publicación vigente")
            val saved = repo.updatePublication(cur.copy(status = PublicationStatus.ARCHIVED, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "PUBLICATION_ARCHIVED", id, cur.auditSnapshot(), saved.auditSnapshot(), ENTITY_PUBLICATION))
            saved
        }
    }

    suspend fun publications(type: PublicationType?, status: PublicationStatus?): List<Publication> {
        val actor = access.require(HrPermission.INSTITUTIONAL_READ)
        return repo.publications(actor.tenantId, type, status)
    }

    /** Lectura individual: RR. HH. siempre; el colaborador solo si es destinatario de una publicación vigente. */
    suspend fun publication(id: UUID): Publication {
        val actor = access.currentActor()
        val p = loadPublication(actor, id)
        if (actor.can(HrPermission.INSTITUTIONAL_READ)) return p
        val me = myEmployee(actor)
        if (p.status != PublicationStatus.PUBLISHED || !isTargeted(actor, p, me)) throw HrForbiddenException("Sin acceso a esta publicación")
        return p
    }

    /** Bandeja del colaborador: publicaciones vigentes dirigidas a él, con su estado de acuse. */
    suspend fun inbox(): List<InboxItem> {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        val acked = repo.acknowledgedBy(actor.tenantId, me.id)
        return repo.publications(actor.tenantId, null, PublicationStatus.PUBLISHED).filter { isTargeted(actor, it, me) }
            .map { InboxItem(it, it.id in acked) }.sortedByDescending { it.publication.publishedAt }
    }

    suspend fun acknowledge(id: UUID): Acknowledgement {
        val actor = access.currentActor()
        val me = myEmployee(actor)
        return uow.inTransaction {
            val p = loadPublication(actor, id)
            if (p.status != PublicationStatus.PUBLISHED || !isTargeted(actor, p, me)) throw HrForbiddenException("No es destinatario de esta publicación")
            val a = Acknowledgement(p.id, me.id, now())
            if (!repo.acknowledge(actor.tenantId, a)) throw HrConflictException("Ya registró el acuse")
            audit.record(event(actor, "PUBLICATION_ACKNOWLEDGED", p.id, null, mapOf("employeeId" to me.id.toString(), "versionNo" to p.versionNo), ENTITY_PUBLICATION))
            a
        }
    }

    suspend fun ackReport(id: UUID): AckReport {
        val actor = access.require(HrPermission.INSTITUTIONAL_READ)
        val p = loadPublication(actor, id)
        val targets = activeStaff(actor).filter { isTargeted(actor, p, it) }.map { it.id }
        val acked = repo.acknowledgements(actor.tenantId, id).map { it.employeeId }.toSet()
        return AckReport(id, targets.size, targets.count { it in acked }, targets.filter { it !in acked })
    }

    /** Búsqueda en publicaciones vigentes a las que el usuario tiene acceso (base del agente de gestión institucional). */
    suspend fun search(query: String, limit: Int = 10): List<Publication> {
        val actor = access.currentActor()
        val terms = query.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }.distinct().take(8)
        if (terms.isEmpty()) throw HrValidationException("Indique al menos un término de 3 caracteres")
        val found = repo.searchPublished(actor.tenantId, terms, 50)
        val visible = if (actor.can(HrPermission.INSTITUTIONAL_READ)) found else {
            val me = employees.findIdByUser(actor.tenantId, actor.userId)?.let { employees.find(actor.tenantId, it) } ?: return emptyList()
            found.filter { isTargeted(actor, it, me) }
        }
        return visible.take(limit.coerceIn(1, 20))
    }

    // ---------------- Comités y actas ----------------

    suspend fun createCommittee(cmd: CommitteeCommand): Committee {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validateCommittee(cmd)
        return uow.inTransaction {
            c.members.forEach { loadEmployee(actor, it.employeeId) }
            val ts = now()
            val committee = Committee(UUID.randomUUID(), actor.tenantId, c.name, c.purpose, c.members, true, 0, ts, ts)
            repo.insertCommittee(committee)
            audit.record(event(actor, "COMMITTEE_CREATED", committee.id, null, mapOf("name" to c.name, "members" to c.members.size), ENTITY_COMMITTEE))
            committee
        }
    }

    suspend fun updateCommittee(id: UUID, expectedVersion: Long, cmd: CommitteeCommand, active: Boolean): Committee {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validateCommittee(cmd)
        return uow.inTransaction {
            val cur = repo.findCommittee(actor.tenantId, id) ?: throw HrNotFoundException("Comité $id no existe")
            c.members.forEach { loadEmployee(actor, it.employeeId) }
            val saved = repo.updateCommittee(cur.copy(name = c.name, purpose = c.purpose, members = c.members, active = active, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "COMMITTEE_UPDATED", id, mapOf("members" to cur.members.size, "active" to cur.active),
                mapOf("members" to saved.members.size, "active" to saved.active), ENTITY_COMMITTEE))
            saved
        }
    }

    suspend fun committees(includeInactive: Boolean): List<Committee> {
        val actor = access.currentActor()
        val all = repo.committees(actor.tenantId, includeInactive)
        if (actor.can(HrPermission.INSTITUTIONAL_READ)) return all
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: return emptyList()
        return all.filter { c -> c.members.any { it.employeeId == me } }
    }

    /** Redacta el acta: RR. HH. o el secretario/presidente del comité. */
    suspend fun draftMinutes(cmd: MinutesCommand): MeetingMinutes {
        val actor = access.currentActor()
        val c = validateMinutes(cmd)
        return uow.inTransaction {
            val committee = c.committeeId?.let { repo.findCommittee(actor.tenantId, it)?.takeIf { x -> x.active } ?: throw HrValidationException("Comité $it no existe o está inactivo") }
            ensureMinutesAuthor(actor, committee, setOf(CommitteeRole.CHAIR, CommitteeRole.SECRETARY))
            (c.attendees + c.agreements.mapNotNull { it.responsibleId }).toSet().forEach { loadEmployee(actor, it) }
            val ts = now()
            val m = MeetingMinutes(UUID.randomUUID(), actor.tenantId, c.committeeId, c.title, c.meetingDate, c.attendees, c.agenda, c.discussion, c.agreements,
                MinutesStatus.DRAFT, actor.userId, null, null, 0, ts, ts)
            repo.insertMinutes(m)
            audit.record(event(actor, "MINUTES_DRAFTED", m.id, null, mapOf("title" to m.title, "date" to m.meetingDate.toString()), ENTITY_MINUTES))
            m
        }
    }

    suspend fun updateMinutes(id: UUID, expectedVersion: Long, cmd: MinutesCommand): MeetingMinutes {
        val actor = access.currentActor()
        val c = validateMinutes(cmd)
        return uow.inTransaction {
            val cur = loadMinutes(actor, id)
            if (cur.status != MinutesStatus.DRAFT) throw HrConflictException("El acta aprobada no se modifica")
            if (cur.committeeId != c.committeeId) throw HrValidationException("El comité del acta no cambia")
            ensureMinutesAuthor(actor, cur.committeeId?.let { repo.findCommittee(actor.tenantId, it) }, setOf(CommitteeRole.CHAIR, CommitteeRole.SECRETARY))
            (c.attendees + c.agreements.mapNotNull { it.responsibleId }).toSet().forEach { loadEmployee(actor, it) }
            val saved = repo.updateMinutes(cur.copy(title = c.title, meetingDate = c.meetingDate, attendees = c.attendees, agenda = c.agenda, discussion = c.discussion,
                agreements = c.agreements, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "MINUTES_UPDATED", id, null, mapOf("agreements" to saved.agreements.size), ENTITY_MINUTES))
            saved
        }
    }

    /** Aprueba el acta (presidente del comité o RR. HH.), distinto de quien la redactó salvo OWNER. Desde ahí es inmutable. */
    suspend fun approveMinutes(id: UUID, expectedVersion: Long): MeetingMinutes {
        val actor = access.currentActor()
        return uow.inTransaction {
            val cur = loadMinutes(actor, id)
            if (cur.status != MinutesStatus.DRAFT) throw HrConflictException("El acta ya fue aprobada")
            ensureMinutesAuthor(actor, cur.committeeId?.let { repo.findCommittee(actor.tenantId, it) }, setOf(CommitteeRole.CHAIR))
            if (!actor.isOwner && cur.createdBy == actor.userId) throw HrForbiddenException("Quien redacta el acta no la aprueba")
            val ts = now()
            val saved = repo.updateMinutes(cur.copy(status = MinutesStatus.APPROVED, approvedBy = actor.userId, approvedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            audit.record(event(actor, "MINUTES_APPROVED", id, null, mapOf("title" to saved.title), ENTITY_MINUTES))
            saved
        }
    }

    suspend fun minutes(committeeId: UUID?): List<MeetingMinutes> {
        val actor = access.currentActor()
        val all = repo.minutes(actor.tenantId, committeeId)
        if (actor.can(HrPermission.INSTITUTIONAL_READ)) return all
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: return emptyList()
        val mine = repo.committees(actor.tenantId, true).filter { c -> c.members.any { it.employeeId == me } }.map { it.id }.toSet()
        return all.filter { (it.committeeId != null && it.committeeId in mine) || me in it.attendees }
    }

    // ---------------- Solicitudes institucionales ----------------

    suspend fun createRequestType(cmd: RequestTypeCommand): RequestType {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validateRequestType(cmd)
        return uow.inTransaction {
            if (repo.requestTypeCodeExists(actor.tenantId, c.code, null)) throw HrConflictException("Ya existe el tipo ${c.code}")
            val ts = now()
            val t = RequestType(UUID.randomUUID(), actor.tenantId, c.code, c.name, c.description, c.steps, true, 0, ts, ts)
            repo.insertRequestType(t)
            audit.record(event(actor, "REQUEST_TYPE_CREATED", t.id, null, mapOf("code" to t.code, "steps" to t.steps.map { it.name }), ENTITY_REQUEST))
            t
        }
    }

    suspend fun updateRequestType(id: UUID, expectedVersion: Long, cmd: RequestTypeCommand, active: Boolean): RequestType {
        val actor = access.require(HrPermission.INSTITUTIONAL_WRITE)
        val c = validateRequestType(cmd)
        return uow.inTransaction {
            val cur = repo.findRequestType(actor.tenantId, id) ?: throw HrNotFoundException("Tipo $id no existe")
            if (repo.requestTypeCodeExists(actor.tenantId, c.code, id)) throw HrConflictException("Ya existe el tipo ${c.code}")
            val saved = repo.updateRequestType(cur.copy(code = c.code, name = c.name, description = c.description, steps = c.steps, active = active, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "REQUEST_TYPE_UPDATED", id, mapOf("steps" to cur.steps.map { it.name }, "active" to cur.active),
                mapOf("steps" to saved.steps.map { it.name }, "active" to saved.active), ENTITY_REQUEST))
            saved
        }
    }

    suspend fun requestTypes(includeInactive: Boolean): List<RequestType> {
        val actor = access.currentActor()
        return repo.requestTypes(actor.tenantId, includeInactive && actor.can(HrPermission.INSTITUTIONAL_READ))
    }

    /** El colaborador presenta su solicitud; los pasos se copian del tipo. */
    suspend fun submitRequest(typeId: UUID, subject: String, detail: String): InstitutionalRequest {
        val actor = access.currentActor()
        val s = requireName(subject, "subject")
        val d = optionalText(detail, "detail", 8000) ?: throw HrValidationException("detail es obligatorio")
        return uow.inTransaction {
            val me = myEmployee(actor)
            val type = repo.findRequestType(actor.tenantId, typeId)?.takeIf { it.active } ?: throw HrValidationException("Tipo $typeId no existe o está inactivo")
            if (ApproverKind.DIRECT_MANAGER in type.steps && me.managerId == null) throw HrConflictException("El flujo requiere jefe directo y usted no tiene uno asignado")
            val ts = now()
            val r = InstitutionalRequest(UUID.randomUUID(), actor.tenantId, type.id, me.id, s, d, type.steps, 0, emptyList(), RequestStatus.PENDING, actor.userId, 0, ts, ts)
            repo.insertRequest(r)
            audit.record(event(actor, "REQUEST_SUBMITTED", r.id, null, mapOf("type" to type.code, "steps" to r.steps.size), ENTITY_REQUEST))
            r
        }
    }

    /** Decide el paso actual: jefe directo o RR. HH. según el paso; nunca el propio solicitante. Rechazo con motivo. */
    suspend fun decideRequest(id: UUID, expectedVersion: Long, approve: Boolean, comment: String?): InstitutionalRequest {
        val actor = access.currentActor()
        val text = optionalText(comment, "comment", 2000)
        if (!approve && text == null) throw HrValidationException("El rechazo exige comentario")
        return uow.inTransaction {
            val r = loadRequest(actor, id)
            if (r.status != RequestStatus.PENDING) throw HrConflictException("La solicitud ya fue resuelta")
            if (!canDecide(actor, r)) throw HrForbiddenException("No le corresponde decidir este paso")
            val step = r.steps[r.currentStep]
            val decisions = r.decisions + RequestDecision(r.currentStep, step, actor.userId, approve, text, now())
            val last = r.currentStep == r.steps.lastIndex
            val next = r.copy(decisions = decisions, currentStep = if (approve && !last) r.currentStep + 1 else r.currentStep,
                status = when { !approve -> RequestStatus.REJECTED; last -> RequestStatus.APPROVED; else -> RequestStatus.PENDING }, updatedAt = now())
            val saved = repo.updateRequest(next, expectedVersion) ?: conflict()
            audit.record(event(actor, if (approve) "REQUEST_STEP_APPROVED" else "REQUEST_REJECTED", id, null, mapOf("step" to r.currentStep, "status" to saved.status.name), ENTITY_REQUEST))
            saved
        }
    }

    suspend fun cancelRequest(id: UUID, expectedVersion: Long): InstitutionalRequest {
        val actor = access.currentActor()
        return uow.inTransaction {
            val r = loadRequest(actor, id)
            if (r.status != RequestStatus.PENDING) throw HrConflictException("La solicitud ya fue resuelta")
            if (employees.findIdByUser(actor.tenantId, actor.userId) != r.employeeId) throw HrForbiddenException("Solo el solicitante la cancela")
            val saved = repo.updateRequest(r.copy(status = RequestStatus.CANCELLED, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "REQUEST_CANCELLED", id, null, null, ENTITY_REQUEST))
            saved
        }
    }

    suspend fun myRequests(): List<InstitutionalRequest> {
        val actor = access.currentActor()
        return repo.requestsByEmployee(actor.tenantId, myEmployee(actor).id)
    }

    suspend fun pendingForMe(): List<InstitutionalRequest> {
        val actor = access.currentActor()
        return repo.pendingRequests(actor.tenantId).filter { canDecide(actor, it) }
    }

    // ---------------- Reglas ----------------

    private suspend fun canDecide(actor: HrActor, r: InstitutionalRequest): Boolean {
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me == r.employeeId || r.createdBy == actor.userId) return false
        return when (r.steps[r.currentStep]) {
            ApproverKind.HR -> actor.can(HrPermission.INSTITUTIONAL_WRITE)
            ApproverKind.DIRECT_MANAGER -> me != null && employees.find(actor.tenantId, r.employeeId)?.managerId == me
        }
    }

    internal suspend fun isTargeted(actor: HrActor, p: Publication, emp: EmployeeRecord): Boolean = when (p.audienceKind) {
        AudienceKind.ALL -> true
        AudienceKind.EMPLOYEES -> emp.id in p.audienceIds
        AudienceKind.ORG_UNITS -> {
            var unit = emp.orgUnitId
            var hops = 0
            var hit = false
            while (unit != null && hops++ < 50 && !hit) {
                if (unit in p.audienceIds) hit = true else unit = org.findUnit(actor.tenantId, unit)?.parentId
            }
            hit
        }
    }

    private suspend fun ensureMinutesAuthor(actor: HrActor, committee: Committee?, roles: Set<CommitteeRole>) {
        if (actor.can(HrPermission.INSTITUTIONAL_WRITE)) return
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (committee == null || me == null || committee.members.none { it.employeeId == me && it.role in roles })
            throw HrForbiddenException("Solo RR. HH. o el ${roles.joinToString("/") { it.name }} del comité")
    }

    private suspend fun validateAudience(actor: HrActor, c: PublicationCommand) {
        when (c.audienceKind) {
            AudienceKind.ALL -> if (c.audienceIds.isNotEmpty()) throw HrValidationException("audienceIds debe ir vacío para ALL")
            AudienceKind.ORG_UNITS -> { if (c.audienceIds.isEmpty()) throw HrValidationException("Indique unidades"); c.audienceIds.forEach { org.findUnit(actor.tenantId, it) ?: throw HrValidationException("Unidad $it no existe") } }
            AudienceKind.EMPLOYEES -> { if (c.audienceIds.isEmpty()) throw HrValidationException("Indique colaboradores"); c.audienceIds.forEach { loadEmployee(actor, it) } }
        }
    }

    private fun validatePublication(c: PublicationCommand): PublicationCommand {
        val body = optionalText(c.body, "body", 200_000) ?: throw HrValidationException("body es obligatorio")
        if (c.audienceIds.size > 2000 || c.audienceIds.toSet().size != c.audienceIds.size) throw HrValidationException("audienceIds inválido (sin repetidos, máx. 2000)")
        return c.copy(code = normalizeCode(c.code), title = requireName(c.title, "title"), body = body)
    }

    private fun validateCommittee(c: CommitteeCommand): CommitteeCommand {
        if (c.members.isEmpty() || c.members.size > 50) throw HrValidationException("Entre 1 y 50 miembros")
        if (c.members.map { it.employeeId }.toSet().size != c.members.size) throw HrValidationException("Miembro repetido")
        if (c.members.count { it.role == CommitteeRole.CHAIR } != 1) throw HrValidationException("El comité tiene exactamente un presidente")
        return c.copy(name = requireName(c.name, "name"), purpose = optionalText(c.purpose, "purpose", 4000))
    }

    private fun validateMinutes(c: MinutesCommand): MinutesCommand {
        if (c.attendees.isEmpty() || c.attendees.size > 200 || c.attendees.toSet().size != c.attendees.size) throw HrValidationException("Asistentes inválidos (1–200, sin repetidos)")
        if (c.agreements.size > 100) throw HrValidationException("Máximo 100 acuerdos")
        val agreements = c.agreements.map { it.copy(description = optionalText(it.description, "agreement", 2000) ?: throw HrValidationException("Acuerdo sin descripción")) }
        if (c.meetingDate.isAfter(LocalDate.now())) throw HrValidationException("La reunión no puede ser futura")
        return c.copy(title = requireName(c.title, "title"), agenda = optionalText(c.agenda, "agenda", 8000) ?: throw HrValidationException("agenda es obligatoria"),
            discussion = optionalText(c.discussion, "discussion", 50_000), agreements = agreements)
    }

    private fun validateRequestType(c: RequestTypeCommand): RequestTypeCommand {
        if (c.steps.isEmpty() || c.steps.size > 5) throw HrValidationException("Entre 1 y 5 pasos de aprobación")
        return c.copy(code = normalizeCode(c.code), name = requireName(c.name, "name"), description = optionalText(c.description, "description", 2000))
    }

    private suspend fun activeStaff(actor: HrActor) = employees.list(actor.tenantId, EmployeeFilter(status = EmployeeStatus.ACTIVE, limit = 10_000))

    private suspend fun myEmployee(actor: HrActor): EmployeeRecord {
        val id = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return loadEmployee(actor, id)
    }

    private suspend fun loadPublication(actor: HrActor, id: UUID) = repo.findPublication(actor.tenantId, id) ?: throw HrNotFoundException("Publicación $id no existe")
    private suspend fun loadMinutes(actor: HrActor, id: UUID) = repo.findMinutes(actor.tenantId, id) ?: throw HrNotFoundException("Acta $id no existe")
    private suspend fun loadRequest(actor: HrActor, id: UUID) = repo.findRequest(actor.tenantId, id) ?: throw HrNotFoundException("Solicitud $id no existe")
    private suspend fun loadEmployee(actor: HrActor, id: UUID) = employees.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    companion object {
        const val ENTITY_PUBLICATION = "PUBLICATION"
        const val ENTITY_COMMITTEE = "COMMITTEE"
        const val ENTITY_MINUTES = "MEETING_MINUTES"
        const val ENTITY_REQUEST = "INSTITUTIONAL_REQUEST"
    }
}
