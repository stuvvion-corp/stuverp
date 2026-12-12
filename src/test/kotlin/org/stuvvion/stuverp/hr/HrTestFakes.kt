package org.stuvvion.stuverp.hr

import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.org.CostCenter
import org.stuvvion.stuverp.core.model.hr.org.OrgUnit
import org.stuvvion.stuverp.core.model.hr.org.Position
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.attendance.*
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.port.output.hr.*
import java.time.Instant
import java.util.UUID

class FakePrincipal(var principal: AuthenticatedPrincipal) : CurrentPrincipalPort {
    override suspend fun current() = principal
}

class InMemoryGrants : HrRoleGrantPort {
    val grants = mutableListOf<HrRoleGrant>()
    override suspend fun rolesOf(tenantId: UUID, userId: UUID) =
        grants.filter { it.tenantId == tenantId && it.userId == userId }.mapTo(mutableSetOf()) { it.role }
    override suspend fun list(tenantId: UUID) = grants.filter { it.tenantId == tenantId }
    override suspend fun grant(grant: HrRoleGrant): Boolean {
        if (grants.any { it.tenantId == grant.tenantId && it.userId == grant.userId && it.role == grant.role }) return false
        return grants.add(grant)
    }
    override suspend fun revoke(tenantId: UUID, userId: UUID, role: HrRole) =
        grants.removeIf { it.tenantId == tenantId && it.userId == userId && it.role == role }
}

class InMemoryAudit : HrAuditPort {
    val events = mutableListOf<HrAuditEvent>()
    override suspend fun record(event: HrAuditEvent) { events += event }
    override suspend fun find(tenantId: UUID, entityType: String?, entityId: UUID?, from: Instant?, to: Instant?, limit: Int) =
        events.filter { it.tenantId == tenantId && (entityType == null || it.entityType == entityType) && (entityId == null || it.entityId == entityId) }
            .take(limit)
}

object DirectUnitOfWork : HrUnitOfWork {
    override suspend fun <T> inTransaction(block: suspend () -> T): T = block()
}

class FakeEmployees(val ids: MutableSet<Pair<UUID, UUID>> = mutableSetOf()) : HrEmployeeLookupPort {
    override suspend fun exists(tenantId: UUID, employeeId: UUID) = (tenantId to employeeId) in ids
    override suspend fun countCurrentInUnit(tenantId: UUID, unitId: UUID) = 0
    override suspend fun countCurrentInPosition(tenantId: UUID, positionId: UUID) = 0
}

/** Expediente en memoria; también responde las consultas de ocupación usadas por estructura organizacional. */
class InMemoryEmployeeFile : EmployeeFileRepositoryPort, HrEmployeeLookupPort {
    val employees = linkedMapOf<UUID, EmployeeRecord>()
    val assignments = mutableListOf<EmployeeAssignment>()
    val contacts = mutableListOf<EmergencyContact>()
    val users = mutableMapOf<UUID, UUID>() // employeeId -> userId

    override suspend fun findIdByUser(tenantId: UUID, userId: UUID) =
        users.entries.firstOrNull { it.value == userId && employees[it.key]?.tenantId == tenantId }?.key
    override suspend fun userOf(tenantId: UUID, employeeId: UUID) = users[employeeId]?.takeIf { employees[employeeId]?.tenantId == tenantId }
    override suspend fun setUser(tenantId: UUID, employeeId: UUID, userId: UUID?) {
        if (userId == null) users.remove(employeeId) else users[employeeId] = userId
    }

    override suspend fun exists(tenantId: UUID, employeeId: UUID) = find(tenantId, employeeId) != null
    override suspend fun countCurrentInUnit(tenantId: UUID, unitId: UUID) =
        employees.values.count { it.tenantId == tenantId && it.orgUnitId == unitId && it.status != EmployeeStatus.TERMINATED }
    override suspend fun countCurrentInPosition(tenantId: UUID, positionId: UUID) =
        employees.values.count { it.tenantId == tenantId && it.positionId == positionId && it.status != EmployeeStatus.TERMINATED }

    override suspend fun find(tenantId: UUID, id: UUID) = employees[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun list(tenantId: UUID, filter: EmployeeFilter) = employees.values.filter {
        it.tenantId == tenantId && (filter.status == null || it.status == filter.status) &&
            (filter.orgUnitId == null || it.orgUnitId == filter.orgUnitId) && (filter.positionId == null || it.positionId == filter.positionId) &&
            (filter.search == null || listOf(it.firstName, it.lastName, it.idNumber).any { f -> f.contains(filter.search, ignoreCase = true) })
    }.drop(filter.offset).take(filter.limit)
    override suspend fun idNumberExists(tenantId: UUID, idNumber: String, excludeId: UUID?) =
        employees.values.any { it.tenantId == tenantId && it.idNumber == idNumber && it.id != excludeId }
    override suspend fun insert(employee: EmployeeRecord) { employees[employee.id] = employee }
    override suspend fun update(employee: EmployeeRecord, expectedVersion: Long): EmployeeRecord? {
        val cur = find(employee.tenantId, employee.id) ?: return null
        if (cur.version != expectedVersion) return null
        return employee.copy(version = expectedVersion + 1).also { employees[it.id] = it }
    }
    override suspend fun currentAssignment(tenantId: UUID, employeeId: UUID) =
        assignments.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.effectiveTo == null }
    override suspend fun assignments(tenantId: UUID, employeeId: UUID) =
        assignments.filter { it.tenantId == tenantId && it.employeeId == employeeId }.sortedByDescending { it.effectiveFrom }
    override suspend fun insertAssignment(assignment: EmployeeAssignment) { assignments += assignment }
    override suspend fun closeAssignment(tenantId: UUID, assignmentId: UUID, effectiveTo: java.time.LocalDate) {
        val i = assignments.indexOfFirst { it.id == assignmentId && it.tenantId == tenantId && it.effectiveTo == null }
        check(i >= 0)
        assignments[i] = assignments[i].copy(effectiveTo = effectiveTo)
    }
    override suspend fun contacts(tenantId: UUID, employeeId: UUID) = contacts.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertContact(contact: EmergencyContact) { contacts += contact }
    override suspend fun deleteContact(tenantId: UUID, employeeId: UUID, contactId: UUID): EmergencyContact? {
        val c = contacts.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.id == contactId } ?: return null
        contacts.remove(c); return c
    }
}

class InMemoryOrgRepo : OrgStructureRepositoryPort {
    val units = linkedMapOf<UUID, OrgUnit>()
    val costCenters = linkedMapOf<UUID, CostCenter>()
    val positions = linkedMapOf<UUID, Position>()

    override suspend fun findUnit(tenantId: UUID, id: UUID) = units[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listUnits(tenantId: UUID, includeInactive: Boolean) =
        units.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }.sortedBy { it.code }
    override suspend fun unitCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        units.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActiveChildren(tenantId: UUID, unitId: UUID) =
        units.values.count { it.tenantId == tenantId && it.parentId == unitId && it.active }
    override suspend fun insertUnit(unit: OrgUnit) { units[unit.id] = unit }
    override suspend fun updateUnit(unit: OrgUnit, expectedVersion: Long): OrgUnit? {
        val cur = findUnit(unit.tenantId, unit.id) ?: return null
        if (cur.version != expectedVersion) return null
        return unit.copy(version = expectedVersion + 1).also { units[it.id] = it }
    }

    override suspend fun findCostCenter(tenantId: UUID, id: UUID) = costCenters[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listCostCenters(tenantId: UUID, includeInactive: Boolean) =
        costCenters.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun costCenterCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        costCenters.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActiveUnitsUsingCostCenter(tenantId: UUID, costCenterId: UUID) =
        units.values.count { it.tenantId == tenantId && it.costCenterId == costCenterId && it.active }
    override suspend fun insertCostCenter(costCenter: CostCenter) { costCenters[costCenter.id] = costCenter }
    override suspend fun updateCostCenter(costCenter: CostCenter, expectedVersion: Long): CostCenter? {
        val cur = findCostCenter(costCenter.tenantId, costCenter.id) ?: return null
        if (cur.version != expectedVersion) return null
        return costCenter.copy(version = expectedVersion + 1).also { costCenters[it.id] = it }
    }

    override suspend fun findPosition(tenantId: UUID, id: UUID) = positions[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listPositions(tenantId: UUID, orgUnitId: UUID?, includeInactive: Boolean) =
        positions.values.filter { it.tenantId == tenantId && (orgUnitId == null || it.orgUnitId == orgUnitId) && (includeInactive || it.active) }
    override suspend fun positionCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        positions.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun countActivePositionsInUnit(tenantId: UUID, unitId: UUID) =
        positions.values.count { it.tenantId == tenantId && it.orgUnitId == unitId && it.active }
    override suspend fun countActiveSubordinatePositions(tenantId: UUID, positionId: UUID) =
        positions.values.count { it.tenantId == tenantId && it.reportsToPositionId == positionId && it.active }
    override suspend fun insertPosition(position: Position) { positions[position.id] = position }
    override suspend fun updatePosition(position: Position, expectedVersion: Long): Position? {
        val cur = findPosition(position.tenantId, position.id) ?: return null
        if (cur.version != expectedVersion) return null
        return position.copy(version = expectedVersion + 1).also { positions[it.id] = it }
    }
}

class InMemoryProfile : EmployeeProfileRepositoryPort {
    val education = mutableListOf<Education>()
    val certs = mutableListOf<Certification>()
    val banks = mutableListOf<BankAccount>()
    override suspend fun education(tenantId: UUID, employeeId: UUID) = education.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertEducation(e: Education) { education += e }
    override suspend fun deleteEducation(tenantId: UUID, employeeId: UUID, id: UUID) =
        education.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.id == id }?.also { education.remove(it) }
    override suspend fun certifications(tenantId: UUID, employeeId: UUID) = certs.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun certificationsExpiringBy(tenantId: UUID, until: java.time.LocalDate) =
        certs.filter { it.tenantId == tenantId && it.expiresOn != null && !it.expiresOn.isAfter(until) }.sortedBy { it.expiresOn }
    override suspend fun insertCertification(c: Certification) { certs += c }
    override suspend fun deleteCertification(tenantId: UUID, employeeId: UUID, id: UUID) =
        certs.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.id == id }?.also { certs.remove(it) }
    override suspend fun bankAccounts(tenantId: UUID, employeeId: UUID) = banks.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun activeBankAccount(tenantId: UUID, employeeId: UUID) = bankAccounts(tenantId, employeeId).firstOrNull { it.active }
    override suspend fun insertBankAccount(a: BankAccount) { banks += a }
    override suspend fun deactivateBankAccount(tenantId: UUID, id: UUID, at: Instant) {
        val i = banks.indexOfFirst { it.id == id && it.tenantId == tenantId && it.active }
        check(i >= 0); banks[i] = banks[i].copy(active = false, deactivatedAt = at)
    }
    val comps = mutableListOf<Competency>()
    val exp = mutableListOf<WorkExperience>()
    var employeesForSearch: InMemoryEmployeeFile? = null
    override suspend fun competencies(tenantId: UUID, employeeId: UUID) = comps.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertCompetency(c: Competency) { comps += c }
    override suspend fun deleteCompetency(tenantId: UUID, employeeId: UUID, id: UUID) =
        comps.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.id == id }?.also { comps.remove(it) }
    override suspend fun findByCompetency(tenantId: UUID, name: String, minLevel: Int) =
        comps.filter { it.tenantId == tenantId && it.name.equals(name, ignoreCase = true) }
            .groupBy { it.employeeId }.mapNotNull { (_, l) -> l.maxByOrNull { it.assessedOn } }
            .filter { it.level >= minLevel }
            .map { c -> employeesForSearch!!.employees[c.employeeId]!!.let { CompetencyMatch(c.employeeId, it.firstName, it.lastName, c.name, c.level, c.assessedOn) } }
    override suspend fun experience(tenantId: UUID, employeeId: UUID) = exp.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertExperience(e: WorkExperience) { exp += e }
    override suspend fun deleteExperience(tenantId: UUID, employeeId: UUID, id: UUID) =
        exp.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.id == id }?.also { exp.remove(it) }
}

const val TEST_HR_KEY = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=" // 32 bytes, solo tests

class InMemoryStorage : DocumentStoragePort {
    val objects = mutableMapOf<String, ByteArray>()
    var failPut = false
    override suspend fun put(key: String, contentType: String, bytes: ByteArray, sha256Hex: String) {
        if (failPut) error("S3 caído"); objects[key] = bytes
    }
    override suspend fun get(key: String) = objects[key] ?: error("no existe $key")
    override suspend fun delete(key: String) { objects.remove(key) }
}

class InMemoryDocuments : EmployeeDocumentRepositoryPort {
    val docs = linkedMapOf<UUID, EmployeeDocument>()
    val versions = mutableListOf<DocumentVersion>()
    override suspend fun find(tenantId: UUID, employeeId: UUID, documentId: UUID) =
        docs[documentId]?.takeIf { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun list(tenantId: UUID, employeeId: UUID, includeArchived: Boolean) =
        docs.values.filter { it.tenantId == tenantId && it.employeeId == employeeId && (includeArchived || !it.archived) }
    override suspend fun insert(document: EmployeeDocument) { docs[document.id] = document }
    override suspend fun advanceVersion(tenantId: UUID, documentId: UUID, expectedVersion: Int, at: Instant): Boolean {
        val d = docs[documentId]?.takeIf { it.tenantId == tenantId && it.currentVersion == expectedVersion && !it.archived } ?: return false
        docs[documentId] = d.copy(currentVersion = expectedVersion + 1, updatedAt = at); return true
    }
    override suspend fun setArchived(tenantId: UUID, documentId: UUID, archived: Boolean, at: Instant) {
        docs[documentId] = docs[documentId]!!.copy(archived = archived, updatedAt = at)
    }
    override suspend fun versions(tenantId: UUID, documentId: UUID) =
        versions.filter { it.tenantId == tenantId && it.documentId == documentId }.sortedByDescending { it.version }
    override suspend fun version(tenantId: UUID, documentId: UUID, version: Int) =
        versions.firstOrNull { it.tenantId == tenantId && it.documentId == documentId && it.version == version }
    override suspend fun insertVersion(version: DocumentVersion) { versions += version }
}

val PDF_BYTES = "%PDF-1.7\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".toByteArray()

class InMemoryAttendance : HrAttendanceRepositoryPort {
    val schedules = linkedMapOf<UUID, WorkSchedule>()
    val assignments = mutableListOf<EmployeeSchedule>()
    val holidays = mutableListOf<Holiday>()
    val punches = mutableListOf<Punch>()

    override suspend fun findSchedule(tenantId: UUID, id: UUID) = schedules[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listSchedules(tenantId: UUID, includeInactive: Boolean) =
        schedules.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun scheduleCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        schedules.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertSchedule(s: WorkSchedule) { schedules[s.id] = s }
    override suspend fun updateSchedule(s: WorkSchedule, expectedVersion: Long): WorkSchedule? {
        val cur = findSchedule(s.tenantId, s.id) ?: return null
        if (cur.version != expectedVersion) return null
        return s.copy(version = expectedVersion + 1).also { schedules[it.id] = it }
    }
    override suspend fun countOpenAssignments(tenantId: UUID, scheduleId: UUID) =
        assignments.count { it.tenantId == tenantId && it.scheduleId == scheduleId && it.effectiveTo == null }
    override suspend fun employeeSchedules(tenantId: UUID, employeeId: UUID) =
        assignments.filter { it.tenantId == tenantId && it.employeeId == employeeId }.sortedByDescending { it.effectiveFrom }
    override suspend fun insertEmployeeSchedule(a: EmployeeSchedule) { assignments += a }
    override suspend fun closeEmployeeSchedule(tenantId: UUID, id: UUID, effectiveTo: java.time.LocalDate) {
        val i = assignments.indexOfFirst { it.id == id && it.tenantId == tenantId }
        assignments[i] = assignments[i].copy(effectiveTo = effectiveTo)
    }
    override suspend fun holidays(tenantId: UUID, from: java.time.LocalDate, to: java.time.LocalDate) =
        holidays.filter { it.tenantId == tenantId && !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }
    override suspend fun insertHoliday(h: Holiday) { holidays += h }
    override suspend fun deleteHoliday(tenantId: UUID, id: UUID): Holiday? =
        holidays.firstOrNull { it.tenantId == tenantId && it.id == id }?.also { holidays.remove(it) }
    override suspend fun punches(tenantId: UUID, employeeId: UUID, from: Instant, to: Instant) =
        punches.filter { it.tenantId == tenantId && it.employeeId == employeeId && !it.at.isBefore(from) && it.at.isBefore(to) }.sortedBy { it.at }
    override suspend fun lastPunch(tenantId: UUID, employeeId: UUID) =
        punches.filter { it.tenantId == tenantId && it.employeeId == employeeId && !it.voided }.maxByOrNull { it.at }
    override suspend fun findPunch(tenantId: UUID, id: UUID) = punches.firstOrNull { it.tenantId == tenantId && it.id == id }
    override suspend fun insertPunch(p: Punch): Boolean {
        if (p.externalId != null && punches.any { it.tenantId == p.tenantId && it.source == p.source && it.externalId == p.externalId }) return false
        punches += p; return true
    }
    override suspend fun voidPunch(tenantId: UUID, id: UUID, reason: String): Boolean {
        val i = punches.indexOfFirst { it.tenantId == tenantId && it.id == id && !it.voided }
        if (i < 0) return false
        punches[i] = punches[i].copy(voided = true, voidReason = reason); return true
    }
}

class InMemoryLeave(private val file: InMemoryEmployeeFile) : HrLeaveRepositoryPort {
    val types = linkedMapOf<UUID, LeaveType>()
    val policies = mutableListOf<VacationPolicy>()
    val adjustments = mutableListOf<LeaveAdjustment>()
    val requests = linkedMapOf<UUID, LeaveRequest>()

    override suspend fun findType(tenantId: UUID, id: UUID) = types[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listTypes(tenantId: UUID, includeInactive: Boolean) = types.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?) =
        types.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertType(t: LeaveType) { types[t.id] = t }
    override suspend fun updateType(t: LeaveType, expectedVersion: Long): LeaveType? {
        val cur = findType(t.tenantId, t.id)?.takeIf { it.version == expectedVersion } ?: return null
        return t.copy(version = cur.version + 1).also { types[it.id] = it }
    }
    override suspend fun policies(tenantId: UUID) = policies.filter { it.tenantId == tenantId }.sortedBy { it.effectiveFrom }
    override suspend fun insertPolicy(p: VacationPolicy) { policies += p }
    override suspend fun adjustments(tenantId: UUID, employeeId: UUID) = adjustments.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun insertAdjustment(a: LeaveAdjustment) { adjustments += a }
    override suspend fun findRequest(tenantId: UUID, id: UUID) = requests[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun insertRequest(r: LeaveRequest) { requests[r.id] = r }
    override suspend fun updateRequest(r: LeaveRequest, expectedVersion: Long): LeaveRequest? {
        val cur = findRequest(r.tenantId, r.id)?.takeIf { it.version == expectedVersion } ?: return null
        return cur.copy(status = r.status, decidedBy = r.decidedBy, decidedAt = r.decidedAt, decisionComment = r.decisionComment,
            updatedAt = r.updatedAt, version = expectedVersion + 1).also { requests[it.id] = it }
    }
    override suspend fun requestsByEmployee(tenantId: UUID, employeeId: UUID, from: java.time.LocalDate?, to: java.time.LocalDate?) =
        requests.values.filter { it.tenantId == tenantId && it.employeeId == employeeId && (to == null || !it.startDate.isAfter(to)) &&
            (from == null || !it.endDate.isBefore(from)) }.sortedByDescending { it.startDate }
    override suspend fun activeOverlapping(tenantId: UUID, employeeId: UUID, from: java.time.LocalDate, to: java.time.LocalDate, excludeId: UUID?) =
        requests.values.filter { it.tenantId == tenantId && it.employeeId == employeeId && it.id != excludeId &&
            it.status in setOf(LeaveStatus.PENDING, LeaveStatus.APPROVED) && !it.startDate.isAfter(to) && !it.endDate.isBefore(from) }
    override suspend fun vacationDays(tenantId: UUID, employeeId: UUID, status: LeaveStatus) =
        requests.values.filter { it.tenantId == tenantId && it.employeeId == employeeId && it.deductsVacation && it.status == status }
            .fold(java.math.BigDecimal.ZERO) { s, r -> s + r.quantity }
    override suspend fun pendingRequests(tenantId: UUID, managerEmployeeId: UUID?) =
        requests.values.filter { it.tenantId == tenantId && it.status == LeaveStatus.PENDING &&
            (managerEmployeeId == null || file.employees[it.employeeId]?.managerId == managerEmployeeId) }
}

class InMemoryPayroll : HrPayrollRepositoryPort {
    val params = mutableListOf<PayrollParameter>()
    val brackets = mutableListOf<TaxBracket>()
    val settings = linkedMapOf<UUID, EmployeePayrollSettings>()
    val items = linkedMapOf<UUID, PayrollItem>()
    val runs = linkedMapOf<UUID, PayrollRun>()
    val lines = mutableListOf<PayrollLine>()

    override suspend fun parameters(tenantId: UUID) = params.filter { it.tenantId == tenantId }
    override suspend fun insertParameter(p: PayrollParameter) { params += p }
    override suspend fun taxBrackets(tenantId: UUID, year: Int) = brackets.filter { it.tenantId == tenantId && it.fiscalYear == year }.sortedBy { it.lowerBound }
    override suspend fun replaceTaxBrackets(tenantId: UUID, year: Int, brackets: List<TaxBracket>) {
        this.brackets.removeAll { it.tenantId == tenantId && it.fiscalYear == year }; this.brackets += brackets
    }
    override suspend fun settings(tenantId: UUID, employeeId: UUID) = settings[employeeId]?.takeIf { it.tenantId == tenantId }
    override suspend fun allSettings(tenantId: UUID) = settings.values.filter { it.tenantId == tenantId }
    override suspend fun saveSettings(s: EmployeePayrollSettings, expectedVersion: Long?): Boolean {
        val cur = settings[s.employeeId]
        if (expectedVersion == null && cur != null) return false
        if (expectedVersion != null && cur?.version != expectedVersion) return false
        settings[s.employeeId] = s; return true
    }
    override suspend fun items(tenantId: UUID, period: java.time.LocalDate, employeeId: UUID?) =
        items.values.filter { it.tenantId == tenantId && it.period == period && (employeeId == null || it.employeeId == employeeId) }
    override suspend fun insertItem(i: PayrollItem) { items[i.id] = i }
    override suspend fun deleteItem(tenantId: UUID, id: UUID) = findItem(tenantId, id)?.also { items.remove(id) }
    override suspend fun findItem(tenantId: UUID, id: UUID) = items[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun findRun(tenantId: UUID, id: UUID) = runs[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun findRunByPeriod(tenantId: UUID, period: java.time.LocalDate) = runs.values.firstOrNull { it.tenantId == tenantId && it.period == period }
    override suspend fun runs(tenantId: UUID, year: Int) = runs.values.filter { it.tenantId == tenantId && it.period.year == year }.sortedBy { it.period }
    override suspend fun insertRun(r: PayrollRun) { runs[r.id] = r }
    override suspend fun updateRun(r: PayrollRun, expectedVersion: Long): PayrollRun? {
        val cur = findRun(r.tenantId, r.id)?.takeIf { it.version == expectedVersion } ?: return null
        return r.copy(version = cur.version + 1).also { runs[it.id] = it }
    }
    override suspend fun replaceLines(tenantId: UUID, runId: UUID, lines: List<PayrollLine>) {
        this.lines.removeAll { it.tenantId == tenantId && it.runId == runId }; this.lines += lines
    }
    override suspend fun lines(tenantId: UUID, runId: UUID) = lines.filter { it.tenantId == tenantId && it.runId == runId }
    override suspend fun approvedLines(tenantId: UUID, employeeId: UUID) = lines.filter { it.tenantId == tenantId && it.employeeId == employeeId }
        .mapNotNull { l -> runs[l.runId]?.takeIf { it.status == RunStatus.APPROVED }?.let { it to l } }.sortedByDescending { it.first.period }
}

class InMemoryOffboarding : HrOffboardingRepositoryPort {
    val types = linkedMapOf<UUID, SeparationType>()
    val separations = linkedMapOf<UUID, Separation>()
    val tasks = linkedMapOf<UUID, SeparationTask>()
    val adjustments = linkedMapOf<UUID, SeparationAdjustment>()
    val settlements = linkedMapOf<UUID, Settlement>()

    override suspend fun findType(tenantId: UUID, id: UUID) = types[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun listTypes(tenantId: UUID, includeInactive: Boolean) = types.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }
    override suspend fun typeCodeExists(tenantId: UUID, code: String, excludeId: UUID?) = types.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertType(t: SeparationType) { types[t.id] = t }
    override suspend fun updateType(t: SeparationType, expectedVersion: Long): SeparationType? {
        findType(t.tenantId, t.id)?.takeIf { it.version == expectedVersion } ?: return null
        return t.copy(version = expectedVersion + 1).also { types[it.id] = it }
    }
    override suspend fun find(tenantId: UUID, id: UUID) = separations[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun findOpen(tenantId: UUID, employeeId: UUID) = separations.values.firstOrNull {
        it.tenantId == tenantId && it.employeeId == employeeId && it.status in setOf(SeparationStatus.REQUESTED, SeparationStatus.APPROVED) }
    override suspend fun insert(s: Separation) { separations[s.id] = s }
    override suspend fun update(s: Separation, expectedVersion: Long): Separation? {
        find(s.tenantId, s.id)?.takeIf { it.version == expectedVersion } ?: return null
        return s.copy(version = expectedVersion + 1).also { separations[it.id] = it }
    }
    override suspend fun list(tenantId: UUID, status: SeparationStatus?) = separations.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun byEmployee(tenantId: UUID, employeeId: UUID) = separations.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }
    override suspend fun closedBetween(tenantId: UUID, from: java.time.LocalDate, to: java.time.LocalDate) = separations.values.filter {
        it.tenantId == tenantId && it.status == SeparationStatus.CLOSED && !it.lastWorkingDay.isBefore(from) && !it.lastWorkingDay.isAfter(to) }
    override suspend fun tasks(tenantId: UUID, separationId: UUID) = tasks.values.filter { it.tenantId == tenantId && it.separationId == separationId }
    override suspend fun insertTask(t: SeparationTask) { tasks[t.id] = t }
    override suspend fun updateTask(t: SeparationTask, expectedVersion: Long): SeparationTask? {
        tasks[t.id]?.takeIf { it.tenantId == t.tenantId && it.version == expectedVersion } ?: return null
        return t.copy(version = expectedVersion + 1).also { tasks[it.id] = it }
    }
    override suspend fun adjustments(tenantId: UUID, separationId: UUID) = adjustments.values.filter { it.tenantId == tenantId && it.separationId == separationId }
    override suspend fun insertAdjustment(a: SeparationAdjustment) { adjustments[a.id] = a }
    override suspend fun deleteAdjustment(tenantId: UUID, separationId: UUID, id: UUID) =
        adjustments[id]?.takeIf { it.tenantId == tenantId && it.separationId == separationId }?.also { adjustments.remove(id) }
    override suspend fun settlement(tenantId: UUID, separationId: UUID) = settlements[separationId]?.takeIf { it.tenantId == tenantId }
    override suspend fun saveSettlement(s: Settlement, expectedVersion: Long?): Boolean {
        val cur = settlements[s.separationId]
        if (expectedVersion == null && cur != null) return false
        if (expectedVersion != null && cur?.version != expectedVersion) return false
        settlements[s.separationId] = s.copy(version = (expectedVersion ?: -1) + 1); return true
    }
}
