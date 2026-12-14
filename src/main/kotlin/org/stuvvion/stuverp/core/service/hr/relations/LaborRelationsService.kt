package org.stuvvion.stuverp.core.service.hr.relations

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.relations.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.LocalDate
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

data class ReportCommand(val category: ReportCategory, val description: String, val anonymous: Boolean, val involvedEmployeeIds: List<UUID>)

/** Comprobante de la denuncia: la clave se muestra una sola vez y no se puede recuperar. */
data class ReportReceipt(val trackingCode: String, val accessKey: String)

data class CaseFollowUp(val trackingCode: String, val category: ReportCategory, val status: CaseStatus, val messages: List<CaseEntry>)

data class CaseDetail(val case: ConfidentialCase, val entries: List<CaseEntry>)

data class DisciplinaryCommand(val employeeId: UUID, val facts: String, val severity: FaultSeverity, val regulationId: UUID?, val sourceCaseId: UUID?)

data class DisciplinaryDetail(val case: DisciplinaryCase, val entries: List<CaseEntry>)

/**
 * Relaciones laborales (§4.8): denuncias y reportes confidenciales (anónimos o identificados) con investigación de acceso
 * restringido y registro de actuaciones; gestión de conflictos (mediación); procesos disciplinarios con garantías:
 * notificación, plazo de descargo, resolución motivada por una persona distinta de quien abrió el proceso y apelación
 * decidida por una tercera persona. Ninguna sanción se aplica automáticamente.
 */
@Service
class LaborRelationsService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val repo: HrRelationsRepositoryPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {
    private val random = SecureRandom()

    // ---------------- Denuncias confidenciales ----------------

    /** Presenta una denuncia. Si es anónima, no se registra la identidad en el caso, en las actuaciones ni en la auditoría. */
    suspend fun report(cmd: ReportCommand): ReportReceipt {
        val actor = access.currentActor()
        val desc = optionalText(cmd.description, "description", 20_000) ?: throw HrValidationException("description es obligatorio")
        if (cmd.involvedEmployeeIds.size > 20 || cmd.involvedEmployeeIds.toSet().size != cmd.involvedEmployeeIds.size) throw HrValidationException("involvedEmployeeIds inválido")
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return uow.inTransaction {
            cmd.involvedEmployeeIds.forEach { employees.find(actor.tenantId, it) ?: throw HrValidationException("Colaborador $it no existe") }
            val key = token(24)
            var code: String
            do { code = "DEN-" + token(6).uppercase().replace('-', 'X').replace('_', 'Y') } while (repo.findCaseByTracking(actor.tenantId, code) != null)
            val ts = now()
            val c = ConfidentialCase(UUID.randomUUID(), actor.tenantId, code, sha256(key), cmd.category, desc, cmd.anonymous, if (cmd.anonymous) null else me,
                cmd.involvedEmployeeIds, emptyList(), CaseStatus.RECEIVED, null, null, null, 0, ts, ts)
            repo.insertCase(c)
            val auditActor = if (cmd.anonymous) actor.copy(userId = ANONYMOUS) else actor
            audit.record(event(auditActor, "CASE_REPORTED", c.id, null, c.auditSnapshot(), ENTITY_CASE))
            ReportReceipt(code, key)
        }
    }

    /** Seguimiento por código y clave: estado y mensajes dirigidos al denunciante. */
    suspend fun followUp(trackingCode: String, accessKey: String): CaseFollowUp {
        val actor = access.currentActor()
        val c = byKey(actor, trackingCode, accessKey)
        return CaseFollowUp(c.trackingCode, c.category, c.status, repo.entries(actor.tenantId, CaseKind.CONFIDENTIAL, c.id).filter { it.visibleToEmployee })
    }

    suspend fun reporterMessage(trackingCode: String, accessKey: String, text: String): CaseEntry {
        val actor = access.currentActor()
        val body = optionalText(text, "text", 8000) ?: throw HrValidationException("text es obligatorio")
        return uow.inTransaction {
            val c = byKey(actor, trackingCode, accessKey)
            if (c.status == CaseStatus.RESOLVED || c.status == CaseStatus.DISMISSED) throw HrConflictException("El caso está cerrado")
            val e = CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.CONFIDENTIAL, c.id, EntryKind.MESSAGE_FROM_REPORTER, body,
                if (c.anonymous) null else actor.userId, true, now())
            repo.insertEntry(e)
            audit.record(event(if (c.anonymous) actor.copy(userId = ANONYMOUS) else actor, "CASE_REPORTER_MESSAGE", c.id, null, null, ENTITY_CASE))
            e
        }
    }

    /** Bandeja de casos: `CASE_MANAGE` (sin los casos en que quien consulta está involucrado). */
    suspend fun cases(status: CaseStatus?): List<ConfidentialCase> {
        val actor = access.require(HrPermission.CASE_MANAGE)
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        return repo.cases(actor.tenantId, status).filter { me == null || me !in it.involvedEmployeeIds }
    }

    suspend fun assignedToMe(): List<ConfidentialCase> {
        val actor = access.currentActor()
        return repo.cases(actor.tenantId, null).filter { actor.userId in it.investigatorUserIds }
    }

    suspend fun caseDetail(id: UUID): CaseDetail {
        val actor = access.currentActor()
        val c = loadCase(actor, id)
        ensureCaseAccess(actor, c)
        return CaseDetail(c, repo.entries(actor.tenantId, CaseKind.CONFIDENTIAL, id))
    }

    /** Asigna investigadores (usuarios). Ninguno puede ser un involucrado ni el denunciante identificado. */
    suspend fun assignInvestigators(id: UUID, expectedVersion: Long, userIds: List<UUID>): ConfidentialCase {
        val actor = access.require(HrPermission.CASE_MANAGE)
        if (userIds.isEmpty() || userIds.size > 10 || userIds.toSet().size != userIds.size) throw HrValidationException("Entre 1 y 10 investigadores, sin repetidos")
        return uow.inTransaction {
            val c = loadCase(actor, id)
            ensureCaseAccess(actor, c)
            if (c.status == CaseStatus.RESOLVED || c.status == CaseStatus.DISMISSED) throw HrConflictException("El caso está cerrado")
            userIds.forEach { u ->
                val emp = employees.findIdByUser(actor.tenantId, u)
                if (emp != null && (emp in c.involvedEmployeeIds || emp == c.reporterEmployeeId)) throw HrValidationException("Conflicto de interés: un investigador está involucrado en el caso")
            }
            val saved = repo.updateCase(c.copy(investigatorUserIds = userIds, status = CaseStatus.INVESTIGATING, updatedAt = now()), expectedVersion) ?: conflict()
            repo.insertEntry(CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.CONFIDENTIAL, id, EntryKind.STATUS_CHANGE, "En investigación", actor.userId, true, now()))
            audit.record(event(actor, "CASE_ASSIGNED", id, c.auditSnapshot(), saved.auditSnapshot(), ENTITY_CASE))
            saved
        }
    }

    /** Registra una actuación (entrevista, evidencia, mediación, nota o mensaje al denunciante). Append-only. */
    suspend fun addEntry(id: UUID, kind: EntryKind, text: String): CaseEntry {
        val actor = access.currentActor()
        if (kind !in setOf(EntryKind.NOTE, EntryKind.INTERVIEW, EntryKind.EVIDENCE, EntryKind.MEDIATION, EntryKind.MESSAGE_TO_REPORTER))
            throw HrValidationException("Tipo de actuación no permitido: $kind")
        val body = optionalText(text, "text", 20_000) ?: throw HrValidationException("text es obligatorio")
        return uow.inTransaction {
            val c = loadCase(actor, id)
            ensureCaseAccess(actor, c)
            if (c.status == CaseStatus.RESOLVED || c.status == CaseStatus.DISMISSED) throw HrConflictException("El caso está cerrado")
            val e = CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.CONFIDENTIAL, id, kind, body, actor.userId, kind == EntryKind.MESSAGE_TO_REPORTER, now())
            repo.insertEntry(e)
            audit.record(event(actor, "CASE_ENTRY_ADDED", id, null, mapOf("kind" to kind.name), ENTITY_CASE))
            e
        }
    }

    /** Cierra el caso con resolución documentada (`CASE_MANAGE`). Las medidas disciplinarias se tramitan aparte con sus garantías. */
    suspend fun resolveCase(id: UUID, expectedVersion: Long, status: CaseStatus, resolution: String, messageToReporter: String?): ConfidentialCase {
        val actor = access.require(HrPermission.CASE_MANAGE)
        if (status != CaseStatus.RESOLVED && status != CaseStatus.DISMISSED) throw HrValidationException("status debe ser RESOLVED o DISMISSED")
        val text = optionalText(resolution, "resolution", 20_000) ?: throw HrValidationException("resolution es obligatoria")
        val msg = optionalText(messageToReporter, "messageToReporter", 4000)
        return uow.inTransaction {
            val c = loadCase(actor, id)
            ensureCaseAccess(actor, c)
            if (c.status == CaseStatus.RESOLVED || c.status == CaseStatus.DISMISSED) throw HrConflictException("El caso ya está cerrado")
            val ts = now()
            val saved = repo.updateCase(c.copy(status = status, resolution = text, resolvedBy = actor.userId, resolvedAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            repo.insertEntry(CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.CONFIDENTIAL, id, EntryKind.RESOLUTION, text, actor.userId, false, ts))
            repo.insertEntry(CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.CONFIDENTIAL, id, EntryKind.STATUS_CHANGE,
                msg ?: if (status == CaseStatus.RESOLVED) "Caso resuelto" else "Caso archivado", actor.userId, true, ts))
            audit.record(event(actor, "CASE_${status.name}", id, c.auditSnapshot(), saved.auditSnapshot(), ENTITY_CASE))
            saved
        }
    }

    // ---------------- Procesos disciplinarios ----------------

    suspend fun openDisciplinary(cmd: DisciplinaryCommand): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_MANAGE)
        val facts = optionalText(cmd.facts, "facts", 20_000) ?: throw HrValidationException("facts es obligatorio")
        return uow.inTransaction {
            val emp = employees.find(actor.tenantId, cmd.employeeId) ?: throw HrNotFoundException("Colaborador ${cmd.employeeId} no existe")
            if (employees.findIdByUser(actor.tenantId, actor.userId) == emp.id) throw HrForbiddenException("No puede abrir un proceso sobre sí mismo")
            cmd.regulationId?.let { val p = repo.findPublication(actor.tenantId, it); if (p == null || !p.type.normative) throw HrValidationException("La norma $it no existe o no es normativa") }
            cmd.sourceCaseId?.let { repo.findCase(actor.tenantId, it) ?: throw HrValidationException("Caso $it no existe") }
            val ts = now()
            val d = DisciplinaryCase(UUID.randomUUID(), actor.tenantId, emp.id, facts, cmd.severity, cmd.regulationId, cmd.sourceCaseId, DisciplinaryStatus.OPENED,
                actor.userId, null, null, null, null, null, null, null, null, null, null, null, null, null, 0, ts, ts)
            repo.insertDisciplinary(d)
            audit.record(event(actor, "DISCIPLINARY_OPENED", d.id, null, d.auditSnapshot(), ENTITY_DISCIPLINARY))
            d
        }
    }

    /** Notifica al colaborador los hechos y abre el plazo de descargo (días calendario). */
    suspend fun notify(id: UUID, expectedVersion: Long, defenseDays: Int): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_MANAGE)
        if (defenseDays !in 1..30) throw HrValidationException("defenseDays va de 1 a 30")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (d.status != DisciplinaryStatus.OPENED) throw HrConflictException("El proceso ya fue notificado")
            val ts = now()
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.NOTIFIED, notifiedAt = ts, defenseDeadline = LocalDate.now().plusDays(defenseDays.toLong()), updatedAt = ts), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.NOTIFICATION, "Se notifican los hechos. Plazo de descargo hasta ${saved.defenseDeadline}.\n\n${d.facts}", true)
            audit.record(event(actor, "DISCIPLINARY_NOTIFIED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    /** Descargo del colaborador dentro del plazo (derecho a la defensa). */
    suspend fun submitDefense(id: UUID, expectedVersion: Long, text: String): DisciplinaryCase {
        val actor = access.currentActor()
        val body = optionalText(text, "defense", 20_000) ?: throw HrValidationException("defense es obligatorio")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (employees.findIdByUser(actor.tenantId, actor.userId) != d.employeeId) throw HrForbiddenException("Solo el colaborador procesado presenta descargo")
            if (d.status != DisciplinaryStatus.NOTIFIED) throw HrConflictException("El proceso no admite descargo")
            if (LocalDate.now().isAfter(d.defenseDeadline)) throw HrConflictException("El plazo de descargo venció el ${d.defenseDeadline}")
            val ts = now()
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.DEFENSE_SUBMITTED, defense = body, defenseAt = ts, updatedAt = ts), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.DEFENSE, body, true)
            audit.record(event(actor, "DISCIPLINARY_DEFENSE", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    /**
     * Resolución motivada por una persona con `DISCIPLINARY_RESOLVE`, distinta de quien abrió el proceso y del procesado.
     * Exige descargo presentado o plazo vencido. `TERMINATION_REQUEST` solo deja constancia: no desvincula.
     */
    suspend fun resolveDisciplinary(id: UUID, expectedVersion: Long, sanction: Sanction, reason: String, appealDays: Int): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_RESOLVE)
        val text = optionalText(reason, "reason", 20_000) ?: throw HrValidationException("reason es obligatorio")
        if (appealDays !in 1..30) throw HrValidationException("appealDays va de 1 a 30")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            val ready = d.status == DisciplinaryStatus.DEFENSE_SUBMITTED || (d.status == DisciplinaryStatus.NOTIFIED && LocalDate.now().isAfter(d.defenseDeadline))
            if (!ready) throw HrConflictException("Para resolver se requiere el descargo o el vencimiento del plazo")
            if (d.openedBy == actor.userId) throw HrForbiddenException("Quien abrió el proceso no lo resuelve")
            if (employees.findIdByUser(actor.tenantId, actor.userId) == d.employeeId) throw HrForbiddenException("No puede resolver su propio proceso")
            val ts = now()
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.RESOLVED, sanction = sanction, resolutionReason = text, resolvedBy = actor.userId,
                resolvedAt = ts, appealDeadline = LocalDate.now().plusDays(appealDays.toLong()), updatedAt = ts), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.RESOLUTION, "Medida: ${sanction.name}. Puede apelar hasta ${saved.appealDeadline}.\n\n$text", true)
            audit.record(event(actor, "DISCIPLINARY_RESOLVED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    suspend fun appeal(id: UUID, expectedVersion: Long, text: String): DisciplinaryCase {
        val actor = access.currentActor()
        val body = optionalText(text, "appeal", 20_000) ?: throw HrValidationException("appeal es obligatorio")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (employees.findIdByUser(actor.tenantId, actor.userId) != d.employeeId) throw HrForbiddenException("Solo el colaborador procesado apela")
            if (d.status != DisciplinaryStatus.RESOLVED || d.sanction == Sanction.NONE) throw HrConflictException("No hay medida apelable")
            if (LocalDate.now().isAfter(d.appealDeadline)) throw HrConflictException("El plazo de apelación venció el ${d.appealDeadline}")
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.APPEALED, appeal = body, updatedAt = now()), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.APPEAL, body, true)
            audit.record(event(actor, "DISCIPLINARY_APPEALED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    /** La apelación la decide una tercera persona (ni quien abrió ni quien resolvió). `upheld=false` deja sin efecto la medida. */
    suspend fun decideAppeal(id: UUID, expectedVersion: Long, upheld: Boolean, decision: String): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_RESOLVE)
        val text = optionalText(decision, "decision", 20_000) ?: throw HrValidationException("decision es obligatoria")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (d.status != DisciplinaryStatus.APPEALED) throw HrConflictException("No hay apelación pendiente")
            if (actor.userId == d.openedBy || actor.userId == d.resolvedBy) throw HrForbiddenException("La apelación la decide una persona distinta de quien abrió y resolvió")
            if (employees.findIdByUser(actor.tenantId, actor.userId) == d.employeeId) throw HrForbiddenException("No puede decidir su propia apelación")
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.CLOSED, appealDecision = text, appealUpheld = upheld, appealDecidedBy = actor.userId,
                updatedAt = now()), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.APPEAL_DECISION, (if (upheld) "Se confirma la medida.\n\n" else "Se deja sin efecto la medida.\n\n") + text, true)
            audit.record(event(actor, "DISCIPLINARY_APPEAL_DECIDED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    /** Cierra un proceso resuelto cuyo plazo de apelación venció sin apelación (o sin medida). */
    suspend fun closeDisciplinary(id: UUID, expectedVersion: Long): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_MANAGE)
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (d.status != DisciplinaryStatus.RESOLVED) throw HrConflictException("El proceso no está resuelto")
            if (d.sanction != Sanction.NONE && !LocalDate.now().isAfter(d.appealDeadline)) throw HrConflictException("El plazo de apelación vence el ${d.appealDeadline}")
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.CLOSED, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "DISCIPLINARY_CLOSED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    suspend fun cancelDisciplinary(id: UUID, expectedVersion: Long, reason: String): DisciplinaryCase {
        val actor = access.require(HrPermission.DISCIPLINARY_MANAGE)
        val text = optionalText(reason, "reason", 4000) ?: throw HrValidationException("reason es obligatorio")
        return uow.inTransaction {
            val d = loadDisciplinary(actor, id)
            if (d.status !in setOf(DisciplinaryStatus.OPENED, DisciplinaryStatus.NOTIFIED, DisciplinaryStatus.DEFENSE_SUBMITTED)) throw HrConflictException("El proceso ya fue resuelto")
            val saved = repo.updateDisciplinary(d.copy(status = DisciplinaryStatus.CANCELLED, updatedAt = now()), expectedVersion) ?: conflict()
            entry(actor, id, EntryKind.STATUS_CHANGE, "Proceso archivado: $text", d.notifiedAt != null)
            audit.record(event(actor, "DISCIPLINARY_CANCELLED", id, d.auditSnapshot(), saved.auditSnapshot(), ENTITY_DISCIPLINARY))
            saved
        }
    }

    suspend fun disciplinaryList(employeeId: UUID?, status: DisciplinaryStatus?): List<DisciplinaryCase> {
        val actor = access.currentActor()
        if (!actor.can(HrPermission.DISCIPLINARY_MANAGE) && !actor.can(HrPermission.DISCIPLINARY_RESOLVE)) throw HrForbiddenException("Permiso requerido: ${HrPermission.DISCIPLINARY_MANAGE}")
        return repo.disciplinary(actor.tenantId, employeeId, status)
    }

    /** El colaborador ve sus procesos solo desde la notificación, con las actuaciones que le conciernen. */
    suspend fun myDisciplinary(): List<DisciplinaryDetail> {
        val actor = access.currentActor()
        val me = employees.findIdByUser(actor.tenantId, actor.userId) ?: throw HrForbiddenException("Su usuario no está vinculado a un colaborador")
        return repo.disciplinary(actor.tenantId, me, null).filter { it.notifiedAt != null }
            .map { DisciplinaryDetail(it, repo.entries(actor.tenantId, CaseKind.DISCIPLINARY, it.id).filter { e -> e.visibleToEmployee }) }
    }

    suspend fun disciplinaryDetail(id: UUID): DisciplinaryDetail {
        val actor = access.currentActor()
        val d = loadDisciplinary(actor, id)
        val own = employees.findIdByUser(actor.tenantId, actor.userId) == d.employeeId
        if (own) {
            if (d.notifiedAt == null) throw HrNotFoundException("Proceso $id no existe")
            return DisciplinaryDetail(d, repo.entries(actor.tenantId, CaseKind.DISCIPLINARY, id).filter { it.visibleToEmployee })
        }
        if (!actor.can(HrPermission.DISCIPLINARY_MANAGE) && !actor.can(HrPermission.DISCIPLINARY_RESOLVE)) throw HrForbiddenException("Sin acceso a este proceso")
        return DisciplinaryDetail(d, repo.entries(actor.tenantId, CaseKind.DISCIPLINARY, id))
    }

    // ---------------- Reglas ----------------

    private suspend fun entry(actor: HrActor, caseId: UUID, kind: EntryKind, text: String, visible: Boolean) =
        repo.insertEntry(CaseEntry(UUID.randomUUID(), actor.tenantId, CaseKind.DISCIPLINARY, caseId, kind, text, actor.userId, visible, now()))

    /** Acceso al caso: `CASE_MANAGE` o investigador asignado; nunca un involucrado (conflicto de interés). */
    private suspend fun ensureCaseAccess(actor: HrActor, c: ConfidentialCase) {
        val me = employees.findIdByUser(actor.tenantId, actor.userId)
        if (me != null && me in c.involvedEmployeeIds) throw HrForbiddenException("Conflicto de interés: está involucrado en el caso")
        if (!actor.can(HrPermission.CASE_MANAGE) && actor.userId !in c.investigatorUserIds) throw HrForbiddenException("Sin acceso a este caso")
    }

    private suspend fun byKey(actor: HrActor, trackingCode: String, accessKey: String): ConfidentialCase {
        val c = repo.findCaseByTracking(actor.tenantId, trackingCode.trim().uppercase())
        val ok = c != null && MessageDigest.isEqual(c.accessKeyHash.toByteArray(), sha256(accessKey.trim()).toByteArray())
        if (!ok) throw HrNotFoundException("Código o clave incorrectos")
        return c!!
    }

    private fun token(bytes: Int): String = ByteArray(bytes).also(random::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }

    private fun sha256(v: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()))

    private suspend fun loadCase(actor: HrActor, id: UUID) = repo.findCase(actor.tenantId, id) ?: throw HrNotFoundException("Caso $id no existe")
    private suspend fun loadDisciplinary(actor: HrActor, id: UUID) = repo.findDisciplinary(actor.tenantId, id) ?: throw HrNotFoundException("Proceso $id no existe")

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    companion object {
        const val ENTITY_CASE = "CONFIDENTIAL_CASE"
        const val ENTITY_DISCIPLINARY = "DISCIPLINARY_CASE"
        /** Actor registrado en la auditoría para acciones del denunciante anónimo. */
        val ANONYMOUS: UUID = UUID(0, 0)
    }
}
