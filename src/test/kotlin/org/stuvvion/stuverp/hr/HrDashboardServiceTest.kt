package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.onboarding.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.analytics.HrDashboardService
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.contract.ContractService
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeProfileService
import org.stuvvion.stuverp.core.service.hr.leave.LeaveService
import org.stuvvion.stuverp.core.service.hr.offboarding.OffboardingService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingTemplateCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer
import org.stuvvion.stuverp.infrastructure.document.hr.PdfBoxSignatureVerifier
import org.stuvvion.stuverp.infrastructure.security.hr.AesGcmFieldCipher
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class HrDashboardServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val leave = InMemoryLeave(file)
    private val att = InMemoryAttendance()
    private val payRepo = InMemoryPayroll()
    private val docs = EmployeeDocumentService(access, file, InMemoryDocuments(), InMemoryStorage(), audit, DirectUnitOfWork)
    private val leaveSvc = LeaveService(access, file, leave, att, InMemoryDocuments(), audit, DirectUnitOfWork)
    private val onboarding = OnboardingService(access, file, orgRepo, InMemoryOnboarding(), audit, DirectUnitOfWork)
    private val service = HrDashboardService(
        access, file,
        OffboardingService(access, file, InMemoryOffboarding(), payRepo, leave, leaveSvc, att, audit, DirectUnitOfWork),
        PayrollService(access, file, payRepo, leave, audit, DirectUnitOfWork),
        DevelopmentService(access, file, orgRepo, InMemoryProfile(), InMemoryDevelopment(), audit, DirectUnitOfWork),
        RecruitmentService(access, orgRepo, InMemoryRecruitment(), InMemoryStorage(), EmployeeFileService(access, file, orgRepo, file, audit, DirectUnitOfWork), audit, DirectUnitOfWork),
        onboarding,
        ContractService(access, file, orgRepo, InMemoryContracts(), docs, OpenHtmlPdfRenderer(), PdfBoxSignatureVerifier(listOf(TestPki().ca)), audit, DirectUnitOfWork),
        EmployeeProfileService(access, file, InMemoryProfile(), AesGcmFieldCipher(TEST_HR_KEY), audit, DirectUnitOfWork),
    )

    private suspend fun setup() {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        val dev = org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null)).id
        val ts = Instant.now()
        fun emp(idn: String, name: String, hire: LocalDate, status: EmployeeStatus = EmployeeStatus.ACTIVE) = UUID.randomUUID().also {
            file.employees[it] = EmployeeRecord(it, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, hire, status, dev, c.id, null,
                BigDecimal("900.00"), 0, ts, ts)
        }
        emp("1710034065", "A", LocalDate.now().minusYears(2)); emp("0912345675", "B", LocalDate.now().minusMonths(2)); emp("0926687856", "C", LocalDate.now().minusYears(1), EmployeeStatus.SUSPENDED)
        onboarding.createTemplate(OnboardingTemplateCommand("GEN", "General", null, listOf(OnboardingItem("Accesos", OnboardingCategory.ACCESS, OnboardingAssignee.HR, 0))))
        onboarding.start(file.employees.keys.first(), null, LocalDate.now().minusDays(3))
    }

    @Test
    fun `OWNER ve todos los bloques con indicadores coherentes`() = runTest {
        setup()
        val d = service.dashboard(null)
        assertEquals(2, d.workforce!!.active); assertEquals(1, d.workforce!!.suspended); assertEquals(1, d.workforce!!.hiredLast12Months)
        assertEquals(BigDecimal("1.08"), d.workforce!!.averageTenureYears) // (2 años + 2 meses) / 2
        assertEquals(1, d.onboarding!!.activePlans); assertEquals(1, d.onboarding!!.overdueTasks)
        assertNotNull(d.turnover); assertNotNull(d.payroll); assertNotNull(d.training); assertNotNull(d.recruitment); assertNotNull(d.expiries)
        assertEquals(0, d.recruitment!!.openVacancies); assertEquals(0, d.payroll!!.months.size)
    }

    @Test
    fun `sin permiso el bloque no se entrega y parametros invalidos se rechazan`() = runTest {
        setup()
        val analyst = UUID.randomUUID()
        grants.grants += HrRoleGrant(tenant, analyst, HrRole.HR_AUDITOR, owner, Instant.now())
        principal.principal = AuthenticatedPrincipal(analyst, tenant, "MEMBER")
        val d = service.dashboard(2026)
        assertNull(d.payroll, "los montos de nómina exigen PAYROLL_READ")
        val plain = UUID.randomUUID()
        principal.principal = AuthenticatedPrincipal(plain, tenant, "MEMBER")
        val e = service.dashboard(2026)
        assertTrue(listOf(e.workforce, e.turnover, e.payroll, e.training, e.recruitment, e.onboarding, e.expiries).all { it == null })
        assertFailsWith<org.stuvvion.stuverp.core.model.hr.HrValidationException> { service.dashboard(1900) }
    }
}
