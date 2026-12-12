package org.stuvvion.stuverp.core.service.hr.employee

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.port.output.hr.EmployeeFileRepositoryPort
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.port.output.hr.HrEmployeeLookupPort
import org.stuvvion.stuverp.core.port.output.hr.HrUnitOfWork
import org.stuvvion.stuverp.core.port.output.hr.OrgStructureRepositoryPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class EmployeePersonalData(
    val idType: IdType,
    val idNumber: String,
    val firstName: String,
    val lastName: String,
    val email: String?,
    val personalEmail: String?,
    val phone: String?,
    val address: String?,
    val birthDate: LocalDate?,
    val nationality: String?,
)

data class HireCommand(
    val personal: EmployeePersonalData,
    val hireDate: LocalDate,
    val positionId: UUID,
    val managerId: UUID?,
    val baseSalary: BigDecimal,
    val notes: String?,
)

data class ReassignCommand(
    val positionId: UUID,
    val managerId: UUID?,
    /** null = conserva el salario vigente. */
    val baseSalary: BigDecimal?,
    val effectiveFrom: LocalDate,
    val reason: AssignmentReason,
    val notes: String?,
)

data class EmergencyContactCommand(val fullName: String, val relationship: String, val phone: String, val email: String?, val primary: Boolean)

/**
 * Expediente del colaborador (sección 4.3): alta con asignación inicial, datos personales, cambios de cargo/unidad/jefe/salario
 * con vigencias (historial de cargos y salarial), suspensión y contactos de emergencia. Remuneración con permiso propio.
 */
@Service
class EmployeeFileService(
    private val access: HrAccessService,
    private val repo: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val lookup: HrEmployeeLookupPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    suspend fun hire(cmd: HireCommand): EmployeeRecord {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        requireCompensationWrite(actor)
        val p = validatePersonal(cmd.personal)
        if (p.birthDate != null && !p.birthDate.isBefore(cmd.hireDate)) throw HrValidationException("birthDate debe ser anterior a hireDate")
        val salary = validateSalary(cmd.baseSalary)
        val notes = optionalText(cmd.notes, "notes")
        return uow.inTransaction {
            if (repo.idNumberExists(actor.tenantId, p.idNumber, null)) throw HrConflictException("Ya existe un colaborador con identificación ${p.idNumber}")
            val position = requireVacantPosition(actor, cmd.positionId)
            cmd.managerId?.let { validateManager(actor, null, it) }
            val ts = now()
            val e = EmployeeRecord(UUID.randomUUID(), actor.tenantId, p.idType, p.idNumber, p.firstName, p.lastName, p.email,
                p.personalEmail, p.phone, p.address, p.birthDate, p.nationality, cmd.hireDate, EmployeeStatus.ACTIVE,
                position.id, position.orgUnitId, cmd.managerId, salary, 0, ts, ts)
            repo.insert(e)
            val a = EmployeeAssignment(UUID.randomUUID(), actor.tenantId, e.id, position.id, position.orgUnitId, cmd.managerId,
                salary, cmd.hireDate, null, AssignmentReason.HIRE, notes, actor.userId, ts)
            repo.insertAssignment(a)
            audit.record(event(actor, "EMPLOYEE_HIRED", e.id, null, e.auditSnapshot() + ("assignment" to a.auditSnapshot()), ENTITY))
            e.visibleTo(actor)
        }
    }

    suspend fun updatePersonal(id: UUID, expectedVersion: Long, data: EmployeePersonalData): EmployeeRecord {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val p = validatePersonal(data)
        return uow.inTransaction {
            val current = load(actor, id)
            if (p.birthDate != null && !p.birthDate.isBefore(current.hireDate)) throw HrValidationException("birthDate debe ser anterior a hireDate")
            if (repo.idNumberExists(actor.tenantId, p.idNumber, id)) throw HrConflictException("Ya existe un colaborador con identificación ${p.idNumber}")
            val saved = repo.update(current.copy(idType = p.idType, idNumber = p.idNumber, firstName = p.firstName, lastName = p.lastName,
                email = p.email, personalEmail = p.personalEmail, phone = p.phone, address = p.address, birthDate = p.birthDate,
                nationality = p.nationality, updatedAt = now()), expectedVersion) ?: throw versionConflict(id)
            audit.record(event(actor, "EMPLOYEE_UPDATED", id, current.auditSnapshot(), saved.auditSnapshot(), ENTITY))
            saved.visibleTo(actor)
        }
    }

    /** Cambio de cargo/unidad/jefe/salario con vigencia: cierra la asignación vigente el día anterior y abre la nueva. */
    suspend fun reassign(id: UUID, expectedVersion: Long, cmd: ReassignCommand): EmployeeRecord {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        if (cmd.reason == AssignmentReason.HIRE) throw HrValidationException("reason HIRE solo aplica al alta")
        val notes = optionalText(cmd.notes, "notes")
        return uow.inTransaction {
            val current = load(actor, id)
            if (current.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
            val open = repo.currentAssignment(actor.tenantId, id) ?: throw HrConflictException("El colaborador no tiene asignación vigente")
            if (!cmd.effectiveFrom.isAfter(open.effectiveFrom)) {
                throw HrValidationException("effectiveFrom debe ser posterior al inicio de la asignación vigente (${open.effectiveFrom})")
            }
            val salary = cmd.baseSalary?.let { validateSalary(it) } ?: current.baseSalary!!
            if (salary.compareTo(current.baseSalary!!) != 0) requireCompensationWrite(actor)
            val position = if (cmd.positionId == current.positionId) requireActivePosition(actor, cmd.positionId)
                else requireVacantPosition(actor, cmd.positionId)
            cmd.managerId?.let { validateManager(actor, id, it) }
            val sameAsBefore = position.id == current.positionId && position.orgUnitId == current.orgUnitId &&
                cmd.managerId == current.managerId && salary.compareTo(current.baseSalary) == 0
            if (sameAsBefore) throw HrValidationException("La nueva asignación no cambia nada respecto de la vigente")
            repo.closeAssignment(actor.tenantId, open.id, cmd.effectiveFrom.minusDays(1))
            val ts = now()
            val a = EmployeeAssignment(UUID.randomUUID(), actor.tenantId, id, position.id, position.orgUnitId, cmd.managerId, salary,
                cmd.effectiveFrom, null, cmd.reason, notes, actor.userId, ts)
            repo.insertAssignment(a)
            val saved = repo.update(current.copy(positionId = position.id, orgUnitId = position.orgUnitId, managerId = cmd.managerId,
                baseSalary = salary, updatedAt = ts), expectedVersion) ?: throw versionConflict(id)
            audit.record(event(actor, "EMPLOYEE_REASSIGNED", id, open.auditSnapshot(), a.auditSnapshot(), ENTITY))
            saved.visibleTo(actor)
        }
    }

    /** Suspensión/reactivación. La desvinculación (TERMINATED) es un proceso propio con liquidación y aprobaciones. */
    suspend fun changeStatus(id: UUID, expectedVersion: Long, status: EmployeeStatus): EmployeeRecord {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        if (status == EmployeeStatus.TERMINATED) throw HrValidationException("La desvinculación se gestiona en su propio proceso")
        return uow.inTransaction {
            val current = load(actor, id)
            if (current.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
            if (current.status == status) return@inTransaction current.visibleTo(actor)
            val saved = repo.update(current.copy(status = status, updatedAt = now()), expectedVersion) ?: throw versionConflict(id)
            audit.record(event(actor, "EMPLOYEE_STATUS_CHANGED", id, mapOf("status" to current.status.name), mapOf("status" to status.name), ENTITY))
            saved.visibleTo(actor)
        }
    }

    suspend fun get(id: UUID): EmployeeRecord {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        return load(actor, id).visibleTo(actor)
    }

    suspend fun list(filter: EmployeeFilter): List<EmployeeRecord> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        if (filter.limit !in 1..MAX_PAGE) throw HrValidationException("limit debe estar entre 1 y $MAX_PAGE")
        if (filter.offset < 0) throw HrValidationException("offset no puede ser negativo")
        val search = filter.search?.trim()?.ifEmpty { null }?.also {
            if (it.length > 100) throw HrValidationException("search excede 100 caracteres")
        }
        return repo.list(actor.tenantId, filter.copy(search = search)).map { it.visibleTo(actor) }
    }

    suspend fun history(id: UUID): List<EmployeeAssignment> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, id)
        val canSee = actor.can(HrPermission.COMPENSATION_READ)
        return repo.assignments(actor.tenantId, id).map { if (canSee) it else it.copy(baseSalary = null) }
    }

    suspend fun contacts(id: UUID): List<EmergencyContact> {
        val actor = access.require(HrPermission.EMPLOYEE_READ)
        load(actor, id)
        return repo.contacts(actor.tenantId, id)
    }

    suspend fun addContact(id: UUID, cmd: EmergencyContactCommand): EmergencyContact {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        val name = requireText(cmd.fullName, "fullName", 150)
        val relationship = requireText(cmd.relationship, "relationship", 40)
        val phone = normalizePhone(cmd.phone) ?: throw HrValidationException("phone es obligatorio")
        val email = normalizeEmail(cmd.email, "email")
        return uow.inTransaction {
            load(actor, id)
            val existing = repo.contacts(actor.tenantId, id)
            if (existing.size >= MAX_CONTACTS) throw HrConflictException("Máximo $MAX_CONTACTS contactos de emergencia")
            if (cmd.primary && existing.any { it.primary }) throw HrConflictException("Ya existe un contacto principal")
            val c = EmergencyContact(UUID.randomUUID(), actor.tenantId, id, name, relationship, phone, email, cmd.primary, now())
            repo.insertContact(c)
            audit.record(event(actor, "EMERGENCY_CONTACT_ADDED", id, null, c.auditSnapshot(), ENTITY))
            c
        }
    }

    suspend fun removeContact(id: UUID, contactId: UUID) {
        val actor = access.require(HrPermission.EMPLOYEE_WRITE)
        uow.inTransaction {
            load(actor, id)
            val removed = repo.deleteContact(actor.tenantId, id, contactId) ?: throw HrNotFoundException("Contacto $contactId no existe")
            audit.record(event(actor, "EMERGENCY_CONTACT_REMOVED", id, removed.auditSnapshot(), null, ENTITY))
        }
    }

    // ---------------- Reglas ----------------

    private suspend fun load(actor: HrActor, id: UUID) =
        repo.find(actor.tenantId, id) ?: throw HrNotFoundException("Colaborador $id no existe")

    private suspend fun requireActivePosition(actor: HrActor, positionId: UUID): Position {
        val p = org.findPosition(actor.tenantId, positionId) ?: throw HrValidationException("Cargo $positionId no existe")
        if (!p.active) throw HrValidationException("El cargo ${p.code} está inactivo")
        return p
    }

    /** Control de vacantes: colaboradores vigentes en el cargo < headcount. */
    private suspend fun requireVacantPosition(actor: HrActor, positionId: UUID): Position {
        val p = requireActivePosition(actor, positionId)
        val occupied = lookup.countCurrentInPosition(actor.tenantId, positionId)
        if (occupied >= p.headcount) throw HrConflictException("El cargo ${p.code} no tiene vacantes (${occupied}/${p.headcount})")
        return p
    }

    private suspend fun validateManager(actor: HrActor, selfId: UUID?, managerId: UUID) {
        if (managerId == selfId) throw HrValidationException("Un colaborador no puede ser su propio jefe")
        val m = repo.find(actor.tenantId, managerId) ?: throw HrValidationException("Jefe inmediato $managerId no existe")
        if (m.status == EmployeeStatus.TERMINATED) throw HrValidationException("El jefe inmediato está desvinculado")
        if (selfId == null) return
        var cursor: UUID? = m.managerId
        var depth = 0
        while (cursor != null) {
            if (cursor == selfId) throw HrValidationException("La línea de mando forma un ciclo")
            if (++depth > MAX_DEPTH) throw HrValidationException("Línea de mando demasiado profunda")
            cursor = repo.find(actor.tenantId, cursor)?.managerId
        }
    }

    private fun requireCompensationWrite(actor: HrActor) {
        if (!actor.can(HrPermission.COMPENSATION_WRITE)) throw HrForbiddenException("Permiso requerido: ${HrPermission.COMPENSATION_WRITE}")
    }

    private fun EmployeeRecord.visibleTo(actor: HrActor) =
        if (actor.can(HrPermission.COMPENSATION_READ)) this else copy(baseSalary = null)

    companion object {
        const val ENTITY = "EMPLOYEE"
        const val MAX_PAGE = 200
        const val MAX_CONTACTS = 10
        const val MAX_DEPTH = 100
        private val EMAIL = Regex("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")
        private val PHONE = Regex("^\\+?[0-9][0-9 ()-]{5,28}$")
        private val COUNTRY = Regex("^[A-Z]{2}$")

        fun validatePersonal(d: EmployeePersonalData): EmployeePersonalData {
            val idNumber = EcuadorIdValidator.normalize(d.idType, d.idNumber)
                ?: throw HrValidationException(if (d.idType == IdType.CEDULA) "Cédula inválida" else "Pasaporte inválido (3-20 caracteres A-Z/0-9)")
            val nationality = d.nationality?.trim()?.uppercase()?.ifEmpty { null }?.also {
                if (!COUNTRY.matches(it)) throw HrValidationException("nationality debe ser código ISO 3166-1 alfa-2")
            }
            if (d.birthDate != null && d.birthDate.isAfter(LocalDate.now())) throw HrValidationException("birthDate no puede ser futura")
            return EmployeePersonalData(d.idType, idNumber, requireText(d.firstName, "firstName", 100), requireText(d.lastName, "lastName", 100),
                normalizeEmail(d.email, "email"), normalizeEmail(d.personalEmail, "personalEmail"), normalizePhone(d.phone),
                optionalText(d.address, "address", 500), d.birthDate, nationality)
        }

        fun validateSalary(v: BigDecimal): BigDecimal {
            if (v.signum() <= 0) throw HrValidationException("baseSalary debe ser mayor que 0")
            if (v.stripTrailingZeros().scale() > 2) throw HrValidationException("baseSalary admite máximo 2 decimales")
            return v.setScale(2)
        }

        private fun requireText(raw: String, field: String, max: Int): String {
            val v = raw.trim()
            if (v.isEmpty() || v.length > max) throw HrValidationException("$field es obligatorio (máx. $max caracteres)")
            return v
        }

        private fun normalizeEmail(raw: String?, field: String): String? = raw?.trim()?.lowercase()?.ifEmpty { null }?.also {
            if (it.length > 255 || !EMAIL.matches(it)) throw HrValidationException("$field inválido")
        }

        private fun normalizePhone(raw: String?): String? = raw?.trim()?.ifEmpty { null }?.also {
            if (!PHONE.matches(it)) throw HrValidationException("Teléfono inválido")
        }

        private fun versionConflict(id: UUID) = HrConflictException("Colaborador $id fue modificado por otro usuario; recargue y reintente")
    }
}
