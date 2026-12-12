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
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.employee.*
import org.stuvvion.stuverp.infrastructure.security.hr.AesGcmFieldCipher
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import javax.crypto.AEADBadTagException
import kotlin.test.*

class EmployeeProfileServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val profile = InMemoryProfile()
    private val cipher = AesGcmFieldCipher(TEST_HR_KEY)
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = EmployeeProfileService(access, file, profile, cipher, audit, DirectUnitOfWork)
    private val employee = UUID.randomUUID()

    init {
        val ts = Instant.now()
        file.employees[employee] = EmployeeRecord(employee, tenant, IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null,
            null, null, LocalDate.of(2026, 1, 5), EmployeeStatus.ACTIVE, null, null, null, BigDecimal("900.00"), 0, ts, ts)
    }

    private fun actAs(role: HrRole?) {
        val user = UUID.randomUUID()
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
    }

    private val account = BankAccountCommand("Banco Pichincha", BankAccountType.SAVINGS, "2200-123 456", "Ana Paz")

    @Test
    fun `cifrado AES-GCM ligado al contexto`() {
        val c1 = cipher.encrypt("2200123456", "a|b|c")
        val c2 = cipher.encrypt("2200123456", "a|b|c")
        assertNotEquals(c1, c2) // IV aleatorio
        assertFalse(c1.contains("2200123456"))
        assertEquals("2200123456", cipher.decrypt(c1, "a|b|c"))
        assertThrows<AEADBadTagException> { cipher.decrypt(c1, "a|b|OTRO") }
        assertThrows<IllegalArgumentException> { AesGcmFieldCipher("corta") }
        assertThrows<IllegalStateException> { AesGcmFieldCipher("").encrypt("x", "y") }
    }

    @Test
    fun `cuenta bancaria cifrada, enmascarada y con historial`() = runTest {
        val v = service.setBankAccount(employee, account)
        assertEquals("****3456", v.maskedNumber)
        assertNull(v.accountNumber)
        val stored = profile.banks.single()
        assertFalse(stored.accountNumberEncrypted.contains("2200123456"))
        assertEquals("2200123456", service.revealBankAccount(employee).accountNumber)
        service.setBankAccount(employee, account.copy(accountNumber = "9876543210", accountType = BankAccountType.CHECKING))
        val list = service.bankAccounts(employee)
        assertEquals(listOf(true, false), list.sortedByDescending { it.active }.map { it.active })
        assertEquals("9876543210", service.revealBankAccount(employee).accountNumber)
        val actions = audit.events.map { it.action }
        assertEquals(listOf("BANK_ACCOUNT_CHANGED", "BANK_ACCOUNT_REVEALED", "BANK_ACCOUNT_CHANGED", "BANK_ACCOUNT_REVEALED"), actions)
        assertTrue(audit.events.none { e -> listOfNotNull(e.before, e.after).any { it.values.any { v -> v.toString().contains("2200123456") } } })
        assertThrows<HrValidationException> { service.setBankAccount(employee, account.copy(accountNumber = "12AB")) }
    }

    @Test
    fun `permisos bancarios restringidos`() = runTest {
        service.setBankAccount(employee, account)
        actAs(HrRole.HR_MANAGER)
        assertEquals(1, service.bankAccounts(employee).size) // enmascarado con permiso de remuneración
        assertThrows<HrForbiddenException> { service.revealBankAccount(employee) }
        assertThrows<HrForbiddenException> { service.setBankAccount(employee, account) }
        actAs(HrRole.HR_ANALYST)
        assertThrows<HrForbiddenException> { service.bankAccounts(employee) }
        actAs(HrRole.HR_ADMIN)
        assertNotNull(service.revealBankAccount(employee).accountNumber)
    }

    @Test
    fun `formacion y certificaciones con vencimientos`() = runTest {
        val e = service.addEducation(employee, EducationCommand(EducationLevel.BACHELOR, "Universidad Central", "Ingeniería", "Sistemas",
            LocalDate.of(2008, 10, 1), LocalDate.of(2013, 7, 1), true, "1005-13-123456"))
        assertThrows<HrValidationException> {
            service.addEducation(employee, EducationCommand(EducationLevel.OTHER, "X", "Y", null, LocalDate.of(2020, 1, 1), LocalDate.of(2019, 1, 1), false, null))
        }
        assertEquals(1, service.education(employee).size)
        service.removeEducation(employee, e.id)
        assertThrows<HrNotFoundException> { service.removeEducation(employee, e.id) }

        val today = LocalDate.now()
        service.addCertification(employee, CertificationCommand("ISO 27001 Lead Auditor", "PECB", "ABC-1", today.minusYears(2), today.plusDays(10)))
        service.addCertification(employee, CertificationCommand("Scrum Master", "Scrum.org", null, today.minusYears(1), null))
        assertThrows<HrValidationException> { service.addCertification(employee, CertificationCommand("X", "Y", null, today.plusDays(1), null)) }
        assertEquals(listOf("ISO 27001 Lead Auditor"), service.expiringCertifications(30).map { it.name })
        assertTrue(service.expiringCertifications(5).isEmpty())
        assertThrows<HrValidationException> { service.expiringCertifications(400) }
        assertThrows<HrNotFoundException> { service.certifications(UUID.randomUUID()) }
    }

    @Test
    fun `no se registra cuenta de colaborador desvinculado`() = runTest {
        file.employees[employee] = file.employees[employee]!!.copy(status = EmployeeStatus.TERMINATED)
        assertThrows<HrConflictException> { service.setBankAccount(employee, account) }
    }

    @Test
    fun `competencias con historial y busqueda de talento`() = runTest {
        profile.employeesForSearch = file
        val today = LocalDate.now()
        service.addCompetency(employee, CompetencyCommand("Kotlin", CompetencyCategory.TECHNICAL, 2, CompetencySource.SELF, today.minusYears(1), null))
        service.addCompetency(employee, CompetencyCommand("  kotlin ", CompetencyCategory.TECHNICAL, 4, CompetencySource.HR, today, "Evaluado por líder técnico"))
        assertEquals(2, service.competencies(employee).size)
        assertEquals(listOf(4), service.findByCompetency("KOTLIN", 3).map { it.level })
        assertTrue(service.findByCompetency("kotlin", 5).isEmpty())
        assertThrows<HrValidationException> { service.addCompetency(employee, CompetencyCommand("X", CompetencyCategory.OTHER, 6, CompetencySource.HR, today, null)) }
        assertThrows<HrValidationException> { service.addCompetency(employee, CompetencyCommand("X", CompetencyCategory.OTHER, 3, CompetencySource.HR, today.plusDays(1), null)) }
        val c = service.competencies(employee).first()
        service.removeCompetency(employee, c.id)
        assertThrows<HrNotFoundException> { service.removeCompetency(employee, c.id) }
        actAs(HrRole.HR_ANALYST)
        assertEquals(1, service.competencies(employee).size)
        assertThrows<HrForbiddenException> { service.addCompetency(employee, CompetencyCommand("Y", CompetencyCategory.OTHER, 3, CompetencySource.HR, today, null)) }
    }

    @Test
    fun `experiencia laboral previa`() = runTest {
        val e = service.addExperience(employee, ExperienceCommand("Banco X", "Analista", LocalDate.of(2015, 1, 1), LocalDate.of(2020, 12, 31), null))
        assertThrows<HrValidationException> { service.addExperience(employee, ExperienceCommand("A", "B", LocalDate.of(2020, 1, 1), LocalDate.of(2019, 1, 1), null)) }
        assertThrows<HrValidationException> { service.addExperience(employee, ExperienceCommand("A", "B", LocalDate.now().plusDays(3), null, null)) }
        assertEquals(1, service.experience(employee).size)
        service.removeExperience(employee, e.id)
        assertTrue(service.experience(employee).isEmpty())
        assertEquals(listOf("EXPERIENCE_ADDED", "EXPERIENCE_REMOVED"), audit.events.takeLast(2).map { it.action })
    }
}
