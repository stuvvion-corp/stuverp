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
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.org.CostCenterCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OrgStructureServiceTest {
    private val tenantA = UUID.randomUUID()
    private val tenantB = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenantA, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val repo = InMemoryOrgRepo()
    private val employees = FakeEmployees()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val service = OrgStructureService(access, repo, employees, audit, DirectUnitOfWork)

    private fun company(code: String = "ACME") = OrgUnitCommand(null, OrgUnitType.COMPANY, code, "Acme S.A.", null, null, null)
    private fun dept(parent: UUID, code: String) = OrgUnitCommand(parent, OrgUnitType.DEPARTMENT, code, "Depto $code", null, null, null)
    private fun position(unit: UUID, code: String, boss: UUID? = null, min: String? = null, max: String? = null) =
        PositionCommand(unit, code, "Cargo $code", null, null, null, boss, 1, min?.let(::BigDecimal), max?.let(::BigDecimal))

    private fun actAs(role: HrRole?, tenant: UUID = tenantA): UUID {
        val user = UUID.randomUUID()
        role?.let { grants.grants += HrRoleGrant(tenant, user, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        return user
    }

    @Test
    fun `miembro sin rol de RR HH no puede leer ni escribir`() = runTest {
        actAs(null)
        assertThrows<HrForbiddenException> { service.listUnits(false) }
        assertThrows<HrForbiddenException> { service.createUnit(company()) }
    }

    @Test
    fun `analista lee pero no escribe`() = runTest {
        service.createUnit(company())
        actAs(HrRole.HR_ANALYST)
        assertEquals(1, service.listUnits(false).size)
        assertThrows<HrForbiddenException> { service.createUnit(company("OTRA")) }
    }

    @Test
    fun `crear unidades normaliza codigo y audita con actor y tenant`() = runTest {
        val c = service.createUnit(company(" acme-ec "))
        val d = service.createUnit(dept(c.id, "ti"))
        assertEquals("ACME-EC", c.code)
        assertEquals("TI", d.code)
        assertEquals(listOf("ORG_UNIT_CREATED", "ORG_UNIT_CREATED"), audit.events.map { it.action })
        assertTrue(audit.events.all { it.tenantId == tenantA && it.actorId == owner })
        assertEquals("TI", audit.events.last().after!!["code"])
    }

    @Test
    fun `reglas de jerarquia y codigo duplicado`() = runTest {
        val c = service.createUnit(company())
        assertThrows<HrValidationException> { service.createUnit(OrgUnitCommand(c.id, OrgUnitType.COMPANY, "X", "X", null, null, null)) }
        assertThrows<HrValidationException> { service.createUnit(OrgUnitCommand(null, OrgUnitType.DEPARTMENT, "Y", "Y", null, null, null)) }
        assertThrows<HrValidationException> { service.createUnit(company("bad code!")) }
        assertThrows<HrConflictException> { service.createUnit(company("acme")) }
        assertThrows<HrValidationException> { service.createUnit(dept(UUID.randomUUID(), "Z")) }
    }

    @Test
    fun `no permite ciclos en la jerarquia`() = runTest {
        val c = service.createUnit(company())
        val a = service.createUnit(dept(c.id, "A"))
        val b = service.createUnit(OrgUnitCommand(a.id, OrgUnitType.AREA, "B", "B", null, null, null))
        assertThrows<HrValidationException> {
            service.updateUnit(a.id, a.version, OrgUnitCommand(b.id, OrgUnitType.DEPARTMENT, "A", "A", null, null, null))
        }
    }

    @Test
    fun `bloqueo optimista rechaza version obsoleta`() = runTest {
        val c = service.createUnit(company())
        val d = service.createUnit(dept(c.id, "RRHH"))
        val updated = service.updateUnit(d.id, 0, dept(c.id, "RRHH").copy(name = "Talento Humano"))
        assertEquals(1, updated.version)
        assertThrows<HrConflictException> { service.updateUnit(d.id, 0, dept(c.id, "RRHH")) }
        assertEquals("ORG_UNIT_UPDATED", audit.events.last().action)
        assertEquals("Depto RRHH", audit.events.last().before!!["name"])
    }

    @Test
    fun `no desactiva unidad con subunidades o cargos activos`() = runTest {
        val c = service.createUnit(company())
        val d = service.createUnit(dept(c.id, "OPS"))
        assertThrows<HrConflictException> { service.setUnitActive(c.id, c.version, false) }
        val p = service.createPosition(position(d.id, "JEFE-OPS"))
        assertThrows<HrConflictException> { service.setUnitActive(d.id, d.version, false) }
        service.setPositionActive(p.id, p.version, false)
        assertEquals(false, service.setUnitActive(d.id, d.version, false).active)
    }

    @Test
    fun `aislamiento por tenant`() = runTest {
        val c = service.createUnit(company())
        actAs(HrRole.HR_ADMIN, tenantB)
        assertThrows<HrNotFoundException> { service.getUnit(c.id) }
        assertTrue(service.listUnits(true).isEmpty())
        assertThrows<HrValidationException> { service.createUnit(dept(c.id, "INTRUSO")) }
    }

    @Test
    fun `banda salarial solo visible con permiso de remuneracion`() = runTest {
        val c = service.createUnit(company())
        val p = service.createPosition(position(c.id, "GER", min = "1500.00", max = "3000.00"))
        assertEquals(BigDecimal("3000.00"), p.salaryMax)
        actAs(HrRole.HR_ANALYST)
        val seen = service.getPosition(p.id)
        assertNull(seen.salaryMin); assertNull(seen.salaryMax)
        actAs(HrRole.HR_MANAGER)
        assertEquals(BigDecimal("1500.00"), service.getPosition(p.id).salaryMin)
    }

    @Test
    fun `valida banda y linea de reporte sin ciclos`() = runTest {
        val c = service.createUnit(company())
        assertThrows<HrValidationException> { service.createPosition(position(c.id, "X", min = "10", max = "5")) }
        val ger = service.createPosition(position(c.id, "GER"))
        val jefe = service.createPosition(position(c.id, "JEFE", boss = ger.id))
        assertThrows<HrValidationException> { service.updatePosition(ger.id, ger.version, position(c.id, "GER", boss = jefe.id)) }
        assertThrows<HrConflictException> { service.setPositionActive(ger.id, ger.version, false) }
    }

    @Test
    fun `centro de costo asignado a unidad activa no se desactiva`() = runTest {
        val cc = service.createCostCenter(CostCenterCommand("cc-01", "Administración", null))
        val c = service.createUnit(company().copy(costCenterId = cc.id))
        assertEquals(cc.id, c.costCenterId)
        assertThrows<HrConflictException> { service.setCostCenterActive(cc.id, cc.version, false) }
    }

    @Test
    fun `responsable debe ser empleado del mismo tenant`() = runTest {
        val emp = UUID.randomUUID()
        assertThrows<HrValidationException> { service.createUnit(company().copy(managerEmployeeId = emp)) }
        employees.ids += tenantA to emp
        assertEquals(emp, service.createUnit(company().copy(managerEmployeeId = emp)).managerEmployeeId)
    }

    @Test
    fun `organigrama jerarquico con cargos`() = runTest {
        val c = service.createUnit(company())
        val ti = service.createUnit(dept(c.id, "TI"))
        service.createUnit(dept(c.id, "FIN"))
        service.createUnit(OrgUnitCommand(ti.id, OrgUnitType.AREA, "TI-DEV", "Desarrollo", null, null, null))
        service.createPosition(position(ti.id, "CTO"))
        val chart = service.orgChart()
        assertEquals(1, chart.size)
        assertEquals(listOf("FIN", "TI"), chart[0].children.map { it.unit.code })
        val tiNode = chart[0].children.first { it.unit.code == "TI" }
        assertEquals(listOf("CTO"), tiNode.positions.map { it.code })
        assertEquals(listOf("TI-DEV"), tiNode.children.map { it.unit.code })
    }
}
