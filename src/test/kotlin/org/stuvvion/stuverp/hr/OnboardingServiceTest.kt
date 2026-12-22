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
import org.stuvvion.stuverp.core.model.hr.onboarding.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.port.output.hr.HrOnboardingRepositoryPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingService
import org.stuvvion.stuverp.core.service.hr.onboarding.OnboardingTemplateCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class InMemoryOnboarding : HrOnboardingRepositoryPort {
    val tpl = linkedMapOf<UUID, OnboardingTemplate>()
    val plansById = linkedMapOf<UUID, OnboardingPlan>()
    val taskList = mutableListOf<OnboardingTask>()
    override suspend fun findTemplate(tenantId: UUID, id: UUID) = tpl[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun templates(tenantId: UUID, includeInactive: Boolean) = tpl.values.filter { it.tenantId == tenantId && (includeInactive || it.active) }.sortedBy { it.code }
    override suspend fun templateCodeExists(tenantId: UUID, code: String, excludeId: UUID?) = tpl.values.any { it.tenantId == tenantId && it.code == code && it.id != excludeId }
    override suspend fun insertTemplate(t: OnboardingTemplate) { tpl[t.id] = t }
    override suspend fun updateTemplate(t: OnboardingTemplate, expectedVersion: Long): OnboardingTemplate? {
        if (tpl[t.id]?.version != expectedVersion) return null
        return t.copy(version = expectedVersion + 1).also { tpl[t.id] = it }
    }
    override suspend fun findPlan(tenantId: UUID, id: UUID) = plansById[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun activePlan(tenantId: UUID, employeeId: UUID) = plansById.values.firstOrNull { it.tenantId == tenantId && it.employeeId == employeeId && it.status == OnboardingStatus.ACTIVE }
    override suspend fun plansByEmployee(tenantId: UUID, employeeId: UUID) = plansById.values.filter { it.tenantId == tenantId && it.employeeId == employeeId }.reversed()
    override suspend fun plans(tenantId: UUID, status: OnboardingStatus?) = plansById.values.filter { it.tenantId == tenantId && (status == null || it.status == status) }
    override suspend fun insertPlan(p: OnboardingPlan) { plansById[p.id] = p }
    override suspend fun updatePlan(p: OnboardingPlan, expectedVersion: Long): OnboardingPlan? {
        if (plansById[p.id]?.version != expectedVersion) return null
        return p.copy(version = expectedVersion + 1).also { plansById[p.id] = it }
    }
    override suspend fun tasks(tenantId: UUID, planId: UUID) = taskList.filter { it.tenantId == tenantId && it.planId == planId }.sortedBy { it.dueDate }
    override suspend fun insertTasks(tasks: List<OnboardingTask>) { taskList += tasks }
    override suspend fun updateTask(t: OnboardingTask, expectedVersion: Long): OnboardingTask? {
        val i = taskList.indexOfFirst { it.id == t.id }
        if (i < 0 || taskList[i].version != expectedVersion) return null
        return t.copy(version = expectedVersion + 1).also { taskList[i] = it }
    }
    override suspend fun overdueTasks(tenantId: UUID, before: LocalDate) = taskList.filter {
        it.tenantId == tenantId && !it.done && it.dueDate.isBefore(before) && plansById[it.planId]?.status == OnboardingStatus.ACTIVE
    }
}

class OnboardingServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val repo = InMemoryOnboarding()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val service = OnboardingService(access, file, orgRepo, repo, audit, DirectUnitOfWork)

    private val boss = UUID.randomUUID(); private val ana = UUID.randomUUID(); private val luis = UUID.randomUUID()
    private val bossUser = UUID.randomUUID(); private val anaUser = UUID.randomUUID(); private val luisUser = UUID.randomUUID()
    private lateinit var dev: UUID

    private suspend fun setup() {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        dev = org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null)).id
        val ts = Instant.now()
        fun emp(id: UUID, idn: String, name: String, manager: UUID?, user: UUID, hire: LocalDate) {
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, hire,
                EmployeeStatus.ACTIVE, dev, c.id, manager, BigDecimal("900.00"), 0, ts, ts)
            file.users[id] = user
        }
        emp(boss, "1710034065", "Jefe", null, bossUser, LocalDate.of(2020, 1, 1))
        emp(ana, "0912345675", "Ana", boss, anaUser, LocalDate.now())
        emp(luis, "0926687856", "Luis", boss, luisUser, LocalDate.now())
    }

    private fun items() = listOf(
        OnboardingItem("Entregar documentos de ingreso", OnboardingCategory.DOCUMENTS, OnboardingAssignee.EMPLOYEE, 3),
        OnboardingItem("Crear accesos", OnboardingCategory.ACCESS, OnboardingAssignee.HR, 1),
        OnboardingItem("Reunión de bienvenida", OnboardingCategory.INDUCTION, OnboardingAssignee.MANAGER, 0),
    )
    private fun cmd(code: String = "GEN", pos: UUID? = null, items: List<OnboardingItem> = items()) = OnboardingTemplateCommand(code, "Onboarding $code", pos, items)
    private fun actAs(userId: UUID, role: HrRole? = null) {
        role?.let { grants.grants += HrRoleGrant(tenant, userId, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(userId, tenant, "MEMBER")
    }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    @Test
    fun `plantillas validan datos y el plan toma la del cargo o la generica`() = runTest {
        setup()
        assertThrows<HrValidationException> { service.createTemplate(cmd(items = emptyList())) }
        assertThrows<HrValidationException> { service.createTemplate(cmd(items = items() + items().first())) }
        assertThrows<HrValidationException> { service.createTemplate(cmd(items = listOf(OnboardingItem("x", OnboardingCategory.OTHER, OnboardingAssignee.HR, 999)))) }
        assertThrows<HrValidationException> { service.createTemplate(cmd("P", UUID.randomUUID())) }
        assertThrows<HrConflictException> { service.start(ana, null, null) } // sin plantillas
        val gen = service.createTemplate(cmd())
        assertThrows<HrConflictException> { service.createTemplate(cmd()) }
        val propia = service.createTemplate(cmd("DEV", dev, items().take(2)))
        val v = service.start(ana, null, null)
        assertEquals(propia.id, v.plan.templateId); assertEquals(2, v.total)
        assertEquals(v.plan.startDate.plusDays(3), v.tasks.first { it.category == OnboardingCategory.DOCUMENTS }.dueDate)
        assertThrows<HrConflictException> { service.start(ana, null, null) } // un plan activo
        service.updateTemplate(propia.id, 0, cmd("DEV", dev), false)
        assertEquals(gen.id, service.start(luis, null, null).plan.templateId) // la del cargo quedó inactiva
        assertTrue(audit.events.any { it.action == "ONBOARDING_STARTED" })
    }

    @Test
    fun `cada responsable completa solo lo suyo, RRHH todo, y al terminar el plan se completa`() = runTest {
        setup(); service.createTemplate(cmd())
        val v = service.start(ana, null, null)
        fun t(c: OnboardingCategory) = v.tasks.first { it.category == c }
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.completeTask(v.plan.id, t(OnboardingCategory.ACCESS).id, 0, null) }
        assertThrows<HrForbiddenException> { service.completeTask(v.plan.id, t(OnboardingCategory.INDUCTION).id, 0, null) }
        service.completeTask(v.plan.id, t(OnboardingCategory.DOCUMENTS).id, 0, "listo")
        assertThrows<HrConflictException> { service.completeTask(v.plan.id, t(OnboardingCategory.DOCUMENTS).id, 1, null) }
        assertEquals(33, service.mine()!!.progressPct)
        actAs(luisUser) // otro colaborador sin vínculo
        assertThrows<HrForbiddenException> { service.forEmployee(ana) }
        assertThrows<HrForbiddenException> { service.completeTask(v.plan.id, t(OnboardingCategory.INDUCTION).id, 0, null) }
        actAs(bossUser)
        assertEquals(1, service.forEmployee(ana)!!.done)
        service.completeTask(v.plan.id, t(OnboardingCategory.INDUCTION).id, 0, null)
        assertThrows<HrForbiddenException> { service.completeTask(v.plan.id, t(OnboardingCategory.ACCESS).id, 0, null) }
        actAs(UUID.randomUUID(), HrRole.HR_MANAGER)
        val end = service.completeTask(v.plan.id, t(OnboardingCategory.ACCESS).id, 0, null)
        assertEquals(OnboardingStatus.COMPLETED, end.plan.status); assertEquals(100, end.progressPct)
        assertThrows<HrConflictException> { service.completeTask(v.plan.id, t(OnboardingCategory.ACCESS).id, 1, null) }
        assertFalse(audit.events.filter { it.action == "ONBOARDING_TASK_DONE" }.any { it.after.toString().contains("listo") }, "las notas no van a la auditoría")
    }

    @Test
    fun `vencidas, cancelacion y plan nuevo`() = runTest {
        setup(); service.createTemplate(cmd())
        val v = service.start(ana, null, LocalDate.now().minusDays(10))
        assertEquals(3, service.overdue().size)
        assertEquals(3, service.forEmployee(ana)!!.overdue(LocalDate.now()))
        assertThrows<HrValidationException> { service.cancel(v.plan.id, 0, " ") }
        service.cancel(v.plan.id, 0, "No ingresó")
        assertTrue(service.overdue().isEmpty())
        assertThrows<HrConflictException> { service.cancel(v.plan.id, 1, "otra") }
        assertEquals(OnboardingStatus.CANCELLED, service.forEmployee(ana)!!.plan.status)
        service.start(ana, null, null) // puede iniciarse otro
        assertThrows<HrNotFoundException> { service.start(UUID.randomUUID(), null, null) }
        actAs(anaUser); assertThrows<HrForbiddenException> { service.start(ana, null, null) }
    }
}
