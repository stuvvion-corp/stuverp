package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.employee.*
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class EmployeeFileServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val orgRepo = InMemoryOrgRepo()
    private val file = InMemoryEmployeeFile()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val service = EmployeeFileService(access, file, orgRepo, file, audit, DirectUnitOfWork)

    private fun actAs(role: HrRole?, t: UUID = tenant) {
        val user = UUID.randomUUID()
        role?.let { grants.grants += HrRoleGrant(t, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, t, "MEMBER")
    }

    private suspend fun setup(headcount: Int = 5): Pair<UUID, UUID> {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        val p1 = org.createPosition(PositionCommand(c.id, "ANALISTA", "Analista", null, null, null, null, headcount, null, null))
        val p2 = org.createPosition(PositionCommand(c.id, "JEFE", "Jefe", null, null, null, null, headcount, null, null))
        return p1.id to p2.id
    }

    private fun person(id: String = "1710034065", type: IdType = IdType.CEDULA) =
        EmployeePersonalData(type, id, "Ana", "Paz", "ana@acme.ec", null, "+593 99 123 4567", null, LocalDate.of(1990, 5, 1), "ec")

    private fun hire(position: UUID, id: String = "1710034065", salary: String = "900.00", manager: UUID? = null) =
        HireCommand(person(id), LocalDate.of(2026, 1, 5), position, manager, BigDecimal(salary), null)

    @Test
    fun `validacion de cedula ecuatoriana y pasaporte`() {
        assertTrue(EcuadorIdValidator.isValidCedula("1710034065"))
        assertFalse(EcuadorIdValidator.isValidCedula("1710034064")) // verificador
        assertFalse(EcuadorIdValidator.isValidCedula("2510034065")) // provincia 25
        assertFalse(EcuadorIdValidator.isValidCedula("1770034065")) // tercer dígito ≥ 6
        assertFalse(EcuadorIdValidator.isValidCedula("171003406"))
        assertEquals("AB12345", EcuadorIdValidator.normalize(IdType.PASSPORT, " ab12345 "))
        assertNull(EcuadorIdValidator.normalize(IdType.PASSPORT, "A-1"))
    }

    @Test
    fun `alta crea expediente, asignacion inicial y auditoria`() = runTest {
        val (analyst, _) = setup()
        val e = service.hire(hire(analyst))
        assertEquals(EmployeeStatus.ACTIVE, e.status)
        assertEquals("EC", e.nationality)
        assertEquals(BigDecimal("900.00"), e.baseSalary)
        assertNotNull(e.orgUnitId)
        val h = service.history(e.id)
        assertEquals(1, h.size); assertEquals(AssignmentReason.HIRE, h[0].reason); assertNull(h[0].effectiveTo)
        assertEquals("EMPLOYEE_HIRED", audit.events.last().action)
    }

    @Test
    fun `permisos y enmascaramiento de salario`() = runTest {
        val (analyst, _) = setup()
        val e = service.hire(hire(analyst))
        actAs(HrRole.HR_ANALYST)
        assertNull(service.get(e.id).baseSalary)
        assertNull(service.history(e.id)[0].baseSalary)
        assertThrows<HrForbiddenException> { service.hire(hire(analyst, validCedula())) }
        actAs(null)
        assertThrows<HrForbiddenException> { service.get(e.id) }
        actAs(HrRole.HR_MANAGER)
        assertEquals(BigDecimal("900.00"), service.get(e.id).baseSalary)
        actAs(HrRole.HR_ADMIN, UUID.randomUUID())
        assertThrows<HrNotFoundException> { service.get(e.id) }
    }

    @Test
    fun `identificacion unica por tenant, datos invalidos y vacantes`() = runTest {
        val (analyst, _) = setup(headcount = 1)
        service.hire(hire(analyst))
        assertThrows<HrConflictException> { service.hire(hire(analyst)) }
        assertThrows<HrConflictException> { service.hire(hire(analyst, validCedula())) } // sin vacantes
        assertThrows<HrValidationException> { service.hire(hire(analyst, "1710034064")) }
        assertThrows<HrValidationException> { service.hire(hire(analyst, validCedula(), salary = "0")) }
        assertThrows<HrValidationException> { service.hire(hire(analyst, validCedula(), salary = "10.123")) }
        assertThrows<HrValidationException> {
            service.hire(hire(analyst, validCedula()).copy(personal = person(validCedula()).copy(birthDate = LocalDate.of(2026, 2, 1))))
        }
        assertThrows<HrValidationException> { service.hire(hire(analyst, validCedula()).copy(personal = person(validCedula()).copy(email = "x@"))) }
    }

    @Test
    fun `promocion con vigencia cierra la asignacion anterior`() = runTest {
        val (analyst, jefe) = setup()
        val e = service.hire(hire(analyst))
        val promoted = service.reassign(e.id, e.version, ReassignCommand(jefe, null, BigDecimal("1500"), LocalDate.of(2026, 6, 1), AssignmentReason.PROMOTION, "Ascenso"))
        assertEquals(jefe, promoted.positionId)
        assertEquals(BigDecimal("1500.00"), promoted.baseSalary)
        val h = service.history(e.id)
        assertEquals(2, h.size)
        assertEquals(LocalDate.of(2026, 5, 31), h.first { it.reason == AssignmentReason.HIRE }.effectiveTo)
        assertNull(h.first { it.reason == AssignmentReason.PROMOTION }.effectiveTo)
        // Sin cambios, fecha no posterior y versión obsoleta.
        assertThrows<HrValidationException> { service.reassign(e.id, promoted.version, ReassignCommand(jefe, null, null, LocalDate.of(2026, 7, 1), AssignmentReason.OTHER, null)) }
        assertThrows<HrValidationException> { service.reassign(e.id, promoted.version, ReassignCommand(analyst, null, null, LocalDate.of(2026, 6, 1), AssignmentReason.TRANSFER, null)) }
        assertThrows<HrConflictException> { service.reassign(e.id, e.version, ReassignCommand(analyst, null, null, LocalDate.of(2026, 8, 1), AssignmentReason.TRANSFER, null)) }
        assertThrows<HrValidationException> { service.reassign(e.id, promoted.version, ReassignCommand(analyst, null, null, LocalDate.of(2026, 8, 1), AssignmentReason.HIRE, null)) }
    }

    @Test
    fun `linea de mando sin ciclos`() = runTest {
        val (analyst, jefe) = setup()
        val boss = service.hire(hire(jefe))
        val e = service.hire(hire(analyst, validCedula(), manager = boss.id))
        assertEquals(boss.id, e.managerId)
        assertThrows<HrValidationException> {
            service.reassign(boss.id, boss.version, ReassignCommand(jefe, e.id, null, LocalDate.of(2026, 3, 1), AssignmentReason.REORGANIZATION, null))
        }
        assertThrows<HrValidationException> {
            service.reassign(e.id, e.version, ReassignCommand(analyst, e.id, null, LocalDate.of(2026, 3, 1), AssignmentReason.REORGANIZATION, null))
        }
    }

    @Test
    fun `suspension y desvinculacion reservada a su proceso`() = runTest {
        val (analyst, _) = setup()
        val e = service.hire(hire(analyst))
        val s = service.changeStatus(e.id, e.version, EmployeeStatus.SUSPENDED)
        assertEquals(EmployeeStatus.SUSPENDED, s.status)
        assertThrows<HrValidationException> { service.changeStatus(e.id, s.version, EmployeeStatus.TERMINATED) }
        assertEquals(listOf(e.id), service.list(EmployeeFilter(status = EmployeeStatus.SUSPENDED)).map { it.id })
        assertThrows<HrValidationException> { service.list(EmployeeFilter(limit = 0)) }
    }

    @Test
    fun `contactos de emergencia`() = runTest {
        val (analyst, _) = setup()
        val e = service.hire(hire(analyst))
        val c = service.addContact(e.id, EmergencyContactCommand("Luis Paz", "Hermano", "0991234567", null, true))
        assertThrows<HrConflictException> { service.addContact(e.id, EmergencyContactCommand("Otro", "Padre", "0991234568", null, true)) }
        assertThrows<HrValidationException> { service.addContact(e.id, EmergencyContactCommand("Otro", "Padre", "abc", null, false)) }
        assertEquals(1, service.contacts(e.id).size)
        service.removeContact(e.id, c.id)
        assertThrows<HrNotFoundException> { service.removeContact(e.id, c.id) }
        assertEquals(listOf("EMERGENCY_CONTACT_ADDED", "EMERGENCY_CONTACT_REMOVED"), audit.events.takeLast(2).map { it.action })
    }

    @Test
    fun `no se desactiva cargo ni unidad con colaboradores`() = runTest {
        val (analyst, _) = setup()
        service.hire(hire(analyst))
        val p = orgRepo.positions[analyst]!!
        assertThrows<HrConflictException> { org.setPositionActive(analyst, p.version, false) }
    }

    /** Genera una cédula válida distinta en cada llamada (provincia 09). */
    private var seq = 1000000
    private fun validCedula(): String {
        val base = "09" + (seq++).toString().padStart(7, '0').let { "1" + it.drop(1) }
        val d = base.map { it - '0' }
        val sum = (0..8).sumOf { i -> (d[i] * if (i % 2 == 0) 2 else 1).let { if (it > 9) it - 9 else it } }
        return base + ((10 - sum % 10) % 10)
    }
}
