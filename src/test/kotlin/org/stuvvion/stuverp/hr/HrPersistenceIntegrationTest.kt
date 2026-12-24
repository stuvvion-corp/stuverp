package org.stuvvion.stuverp.hr

import io.r2dbc.postgresql.PostgresqlConnectionConfiguration
import io.r2dbc.postgresql.PostgresqlConnectionFactory
import io.r2dbc.spi.ConnectionFactory
import kotlinx.coroutines.reactor.awaitSingleOrNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.junit.jupiter.api.assertThrows
import org.springframework.core.io.ClassPathResource
import org.springframework.r2dbc.connection.R2dbcTransactionManager
import org.springframework.r2dbc.connection.init.ResourceDatabasePopulator
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrAuditEvent
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.port.output.hr.HrAuditPort
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.org.CostCenterCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.infrastructure.persistence.hr.*
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.service.hr.employee.*
import java.time.LocalDate
import java.time.LocalTime
import org.stuvvion.stuverp.core.model.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.payroll.*
import org.stuvvion.stuverp.core.service.hr.payroll.*
import org.stuvvion.stuverp.core.model.hr.offboarding.*
import org.stuvvion.stuverp.core.service.hr.offboarding.*
import org.stuvvion.stuverp.core.service.hr.leave.*
import org.stuvvion.stuverp.core.model.hr.attendance.DayStatus
import org.stuvvion.stuverp.core.model.hr.attendance.PunchType
import org.stuvvion.stuverp.core.model.hr.attendance.ScheduleDay
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService
import org.stuvvion.stuverp.core.service.hr.attendance.DevicePunch
import org.stuvvion.stuverp.core.service.hr.attendance.ScheduleCommand
import org.stuvvion.stuverp.core.model.hr.employee.EducationLevel
import org.stuvvion.stuverp.core.model.hr.employee.CompetencyCategory
import org.stuvvion.stuverp.core.model.hr.employee.CompetencySource
import org.stuvvion.stuverp.core.model.hr.employee.DocumentCategory
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.containers.GenericContainer
import org.stuvvion.stuverp.infrastructure.storage.hr.S3DocumentStorageAdapter
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import java.math.BigDecimal
import org.stuvvion.stuverp.infrastructure.security.hr.AesGcmFieldCipher
import java.time.Instant
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Adaptadores R2DBC + transacciones reales contra PostgreSQL (Testcontainers). Se omite si no hay Docker. */
@Testcontainers(disabledWithoutDocker = true)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class HrPersistenceIntegrationTest {

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:16-alpine")

        @Container
        @JvmStatic
        val s3: GenericContainer<*> = GenericContainer("adobe/s3mock:4.11.0").withExposedPorts(9090)
            .waitingFor(org.testcontainers.containers.wait.strategy.Wait.forHttp("/").forStatusCode(200))

        private val s3Url get() = "http://${s3.host}:${s3.getMappedPort(9090)}"
    }

    private lateinit var cf: ConnectionFactory
    private lateinit var db: DatabaseClient
    private lateinit var uow: R2dbcHrUnitOfWork
    private lateinit var repo: R2dbcOrgStructureAdapter
    private lateinit var audit: R2dbcHrAuditAdapter
    private lateinit var grants: R2dbcHrRoleGrantAdapter

    @BeforeAll
    fun setUp() {
        cf = PostgresqlConnectionFactory(
            PostgresqlConnectionConfiguration.builder().host(postgres.host).port(postgres.firstMappedPort)
                .database(postgres.databaseName).username(postgres.username).password(postgres.password).build()
        )
        val populator = ResourceDatabasePopulator(ClassPathResource("db/migration/V1__core.sql"), ClassPathResource("db/migration/V2__hr.sql"))
        populator.populate(cf).block()
        populator.populate(cf).block() // idempotencia: el arranque aplica los scripts siempre
        db = DatabaseClient.create(cf)
        uow = R2dbcHrUnitOfWork(R2dbcTransactionManager(cf))
        repo = R2dbcOrgStructureAdapter(db)
        audit = R2dbcHrAuditAdapter(db)
        grants = R2dbcHrRoleGrantAdapter(db)
    }

    private fun services(tenant: UUID, user: UUID = UUID.randomUUID(), role: String = "OWNER", auditPort: HrAuditPort = audit): OrgStructureService {
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(user, tenant, role)), grants, auditPort, uow)
        return OrgStructureService(access, repo, R2dbcHrEmployeeLookupAdapter(db), auditPort, uow)
    }

    private fun employeeService(tenant: UUID) = EmployeeFileService(
        HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow),
        R2dbcEmployeeFileAdapter(db), repo, R2dbcHrEmployeeLookupAdapter(db), audit, uow)

    private fun personal(id: String) = EmployeePersonalData(IdType.CEDULA, id, "Ana", "Paz", "ana@acme.ec", null, "0991234567",
        "Quito", LocalDate.of(1990, 1, 1), "EC")

    @Test
    fun `expediente completo en PostgreSQL y lectura heredada para nomina`() = runTest {
        val tenant = UUID.randomUUID()
        val org = services(tenant)
        val c = org.createUnit(company("EMP"))
        val p1 = org.createPosition(PositionCommand(c.id, "AN", "Analista", null, null, null, null, 2, null, null))
        val p2 = org.createPosition(PositionCommand(c.id, "JF", "Jefe", null, null, null, null, 1, null, null))
        val svc = employeeService(tenant)
        val e = svc.hire(HireCommand(personal("1710034065"), LocalDate.of(2026, 1, 5), p1.id, null, BigDecimal("900"), "alta"))
        val loaded = svc.get(e.id)
        assertEquals(e.copy(updatedAt = loaded.updatedAt), loaded)
        val moved = svc.reassign(e.id, 0, ReassignCommand(p2.id, null, BigDecimal("1500.50"), LocalDate.of(2026, 7, 1), AssignmentReason.PROMOTION, null))
        assertEquals(1, moved.version)
        val history = svc.history(e.id)
        assertEquals(listOf(AssignmentReason.PROMOTION, AssignmentReason.HIRE), history.map { it.reason })
        assertEquals(LocalDate.of(2026, 6, 30), history[1].effectiveTo)
        assertThrows<HrConflictException> { svc.hire(HireCommand(personal("0912345675"), LocalDate.of(2026, 1, 5), p2.id, null, BigDecimal("900"), null)) }
        val contact = svc.addContact(e.id, EmergencyContactCommand("Luis", "Hermano", "0990000000", null, true))
        assertEquals(listOf(contact.id), svc.contacts(e.id).map { it.id })
        assertEquals(listOf(e.id), svc.list(EmployeeFilter(search = "pAz")).map { it.id })
        assertTrue(svc.list(EmployeeFilter(search = "%")).isEmpty())
        // Cargo y unidad ocupados no se desactivan.
        assertThrows<HrConflictException> { org.setPositionActive(p2.id, p2.version, false) }
        assertEquals(BigDecimal("1500.50"), R2dbcEmployeeFileAdapter(db).find(tenant, e.id)!!.baseSalary)
        assertNull(R2dbcEmployeeFileAdapter(db).find(UUID.randomUUID(), e.id))
        // Misma cédula en otro tenant es válida; una sola asignación abierta por colaborador (índice parcial).
        val other = UUID.randomUUID()
        val oc = services(other).createUnit(company("EMP"))
        val op = services(other).createPosition(PositionCommand(oc.id, "AN", "Analista", null, null, null, null, 1, null, null))
        employeeService(other).hire(HireCommand(personal("1710034065"), LocalDate.of(2026, 1, 5), op.id, null, BigDecimal("900"), null))
        assertThrows<Exception> {
            R2dbcEmployeeFileAdapter(db).insertAssignment(history[0].copy(id = UUID.randomUUID(), effectiveTo = null))
        }
    }

    private fun company(code: String) = OrgUnitCommand(null, OrgUnitType.COMPANY, code, "Empresa $code", "desc", null, null)

    @Test
    fun `persiste estructura completa y su auditoria jsonb`() = runTest {
        val tenant = UUID.randomUUID()
        val svc = services(tenant)
        val cc = svc.createCostCenter(CostCenterCommand("CC-ADM", "Administración", null))
        val c = svc.createUnit(company("ACME").copy(costCenterId = cc.id))
        val d = svc.createUnit(OrgUnitCommand(c.id, OrgUnitType.DEPARTMENT, "TH", "Talento Humano", null, cc.id, null))
        val p = svc.createPosition(PositionCommand(d.id, "ANALISTA-TH", "Analista de Talento Humano", "Perfil", "Funciones", "Requisitos",
            null, 2, BigDecimal("800.00"), BigDecimal("1200.50")))

        val loaded = repo.findPosition(tenant, p.id)!!
        assertEquals(BigDecimal("1200.50"), loaded.salaryMax)
        assertEquals(2, loaded.headcount)
        assertEquals(p.createdAt, loaded.createdAt)
        assertEquals(listOf("TH"), svc.orgChart()[0].children.map { it.unit.code })

        val events = audit.find(tenant, "POSITION", p.id, null, null, 10)
        assertEquals(1, events.size)
        assertEquals("1200.50", events[0].after!!["salaryMax"])
        assertEquals(4, audit.find(tenant, null, null, null, null, 100).size)
    }

    @Test
    fun `bloqueo optimista con version real en BD`() = runTest {
        val svc = services(UUID.randomUUID())
        val c = svc.createUnit(company("OPT"))
        val v1 = svc.updateUnit(c.id, 0, company("OPT").copy(name = "Nuevo nombre"))
        assertEquals(1, v1.version)
        assertThrows<HrConflictException> { svc.updateUnit(c.id, 0, company("OPT").copy(name = "Pisado")) }
        assertEquals("Nuevo nombre", repo.findUnit(c.tenantId, c.id)!!.name)
    }

    @Test
    fun `si la auditoria falla el cambio se revierte`() = runTest {
        val tenant = UUID.randomUUID()
        val failing = object : HrAuditPort by audit {
            override suspend fun record(event: HrAuditEvent) {
                audit.record(event)
                error("fallo simulado de auditoría")
            }
        }
        val svc = services(tenant, auditPort = failing)
        assertThrows<IllegalStateException> { svc.createUnit(company("ROLLBACK")) }
        assertTrue(repo.listUnits(tenant, true).isEmpty())
        assertTrue(audit.find(tenant, null, null, null, null, 10).isEmpty())
    }

    @Test
    fun `aislamiento por tenant en SQL`() = runTest {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        val unit = services(a).createUnit(company("SHARED-CODE"))
        // Mismo código en otro tenant es válido (unicidad por tenant).
        services(b).createUnit(company("SHARED-CODE"))
        assertNull(repo.findUnit(b, unit.id))
        assertEquals(1, repo.listUnits(b, true).size)
        assertTrue(audit.find(b, "ORG_UNIT", unit.id, null, null, 10).isEmpty())
    }

    @Test
    fun `roles de RR HH persistidos por tenant`() = runTest {
        val tenant = UUID.randomUUID(); val owner = UUID.randomUUID(); val user = UUID.randomUUID()
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER")), grants, audit, uow)
        access.grant(user, HrRole.HR_MANAGER)
        assertThrows<HrConflictException> { access.grant(user, HrRole.HR_MANAGER) }
        assertEquals(setOf(HrRole.HR_MANAGER), grants.rolesOf(tenant, user))
        assertTrue(grants.rolesOf(UUID.randomUUID(), user).isEmpty())
        assertEquals(1, access.listGrants().size)
        access.revoke(user, HrRole.HR_MANAGER)
        assertTrue(grants.rolesOf(tenant, user).isEmpty())
        val actions = audit.find(tenant, "USER_ACCESS", user, null, Instant.now().plusSeconds(5), 10).map { it.action }
        assertEquals(listOf("HR_ROLE_GRANTED", "HR_ROLE_REVOKED"), actions.sorted())
    }

    @Test
    fun `responsable valida contra employees del tenant`() = runTest {
        val tenant = UUID.randomUUID(); val emp = UUID.randomUUID()
        db.sql("INSERT INTO tenants (id, name, database_name) VALUES (:id, 't', 'shared')").bind("id", tenant).fetch().rowsUpdated().awaitSingleOrNull()
        db.sql("INSERT INTO employees (id, tenant_id, first_name, last_name, tax_id, base_salary, hired_at) VALUES (:id, :t, 'Ana', 'Paz', :tax, 500, CURRENT_DATE)")
            .bind("id", emp).bind("t", tenant).bind("tax", emp.toString().take(13)).fetch().rowsUpdated().awaitSingleOrNull()
        val c = services(tenant).createUnit(company("MGR").copy(managerEmployeeId = emp))
        assertNotNull(c.managerEmployeeId)
        assertThrows<org.stuvvion.stuverp.core.model.hr.HrValidationException> {
            services(UUID.randomUUID()).createUnit(company("MGR2").copy(managerEmployeeId = emp))
        }
    }

    @Test
    fun `formacion, certificaciones y cuenta bancaria cifrada en PostgreSQL`() = runTest {
        val tenant = UUID.randomUUID()
        val org = services(tenant)
        val c = org.createUnit(company("PRF"))
        val p = org.createPosition(PositionCommand(c.id, "AN", "Analista", null, null, null, null, 1, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("1710034065"), LocalDate.of(2026, 1, 5), p.id, null, BigDecimal("900"), null))
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow)
        val profile = R2dbcEmployeeProfileAdapter(db)
        val svc = EmployeeProfileService(access, R2dbcEmployeeFileAdapter(db), profile,
            AesGcmFieldCipher(TEST_HR_KEY), audit, uow)
        svc.addEducation(e.id, EducationCommand(EducationLevel.BACHELOR, "UCE", "Ingeniería", null, LocalDate.of(2008, 1, 1), LocalDate.of(2013, 1, 1), true, null))
        svc.addCertification(e.id, CertificationCommand("PMP", "PMI", null, LocalDate.now().minusYears(1), LocalDate.now().plusDays(3)))
        assertEquals(1, svc.education(e.id).size)
        svc.addCompetency(e.id, CompetencyCommand("SQL", CompetencyCategory.TECHNICAL, 2, CompetencySource.SELF, LocalDate.now().minusYears(1), null))
        svc.addCompetency(e.id, CompetencyCommand("sql", CompetencyCategory.TECHNICAL, 5, CompetencySource.HR, LocalDate.now(), null))
        assertEquals(listOf(5), svc.findByCompetency("Sql", 4).map { it.level })
        assertTrue(svc.findByCompetency("SQL", 4).all { it.employeeId == e.id })
        svc.addExperience(e.id, ExperienceCommand("Banco X", "Analista", LocalDate.of(2015, 1, 1), LocalDate.of(2020, 1, 1), "desc"))
        assertEquals("Banco X", svc.experience(e.id).single().company)
        assertEquals(listOf("PMP"), svc.expiringCertifications(7).map { it.name })

        svc.setBankAccount(e.id, BankAccountCommand("Banco Guayaquil", BankAccountType.SAVINGS, "0011223344", "Ana Paz"))
        svc.setBankAccount(e.id, BankAccountCommand("Produbanco", BankAccountType.CHECKING, "5566778899", "Ana Paz"))
        val raw = db.sql("SELECT account_number_enc FROM hr_employee_bank_accounts WHERE employee_id = :e").bind("e", e.id)
            .map { r -> r.get(0, String::class.java)!! }.all().collectList().block()!!
        assertEquals(2, raw.size)
        assertTrue(raw.none { it.contains("0011223344") || it.contains("5566778899") })
        assertEquals("5566778899", svc.revealBankAccount(e.id).accountNumber)
        assertEquals(1, svc.bankAccounts(e.id).count { it.active })
        // Índice parcial: una sola cuenta activa por colaborador.
        val active = profile.activeBankAccount(tenant, e.id)!!
        assertThrows<Exception> { profile.insertBankAccount(active.copy(id = UUID.randomUUID())) }
    }

    @Test
    fun `documentos en S3 (compatible, s3mock) con versiones e integridad`() = runTest {
        val bucket = "hr-docs"
        software.amazon.awssdk.services.s3.S3Client.builder().region(software.amazon.awssdk.regions.Region.US_EAST_1)
            .endpointOverride(java.net.URI.create(s3Url)).forcePathStyle(true)
            .credentialsProvider(software.amazon.awssdk.auth.credentials.StaticCredentialsProvider.create(
                software.amazon.awssdk.auth.credentials.AwsBasicCredentials.create("test", "test")))
            .build().use { it.createBucket { b -> b.bucket(bucket) } }
        val storage = S3DocumentStorageAdapter(bucket, "us-east-1", s3Url, "test", "test", false)
        val tenant = UUID.randomUUID()
        val org = services(tenant)
        val c = org.createUnit(company("DOC"))
        val p = org.createPosition(PositionCommand(c.id, "AN", "Analista", null, null, null, null, 1, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("1710034065"), LocalDate.of(2026, 1, 5), p.id, null, BigDecimal("900"), null))
        val access = HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow)
        val svc = EmployeeDocumentService(access, R2dbcEmployeeFileAdapter(db), R2dbcEmployeeDocumentAdapter(db), storage, audit, uow)
        val (doc, v1) = svc.upload(e.id, DocumentCategory.CONTRACT, "Contrato", UploadedFile("c.pdf", "application/pdf", PDF_BYTES), null)
        val v2bytes = PDF_BYTES + "% v2".toByteArray()
        svc.addVersion(e.id, doc.id, 1, UploadedFile("c2.pdf", "application/pdf", v2bytes), "adenda")
        kotlin.test.assertContentEquals(v2bytes, svc.download(e.id, doc.id, null).bytes)
        kotlin.test.assertContentEquals(PDF_BYTES, svc.download(e.id, doc.id, 1).bytes)
        assertEquals(listOf(2, 1), svc.versions(e.id, doc.id).map { it.version })
        // Manipulación directa del objeto ⇒ detectada.
        storage.put(v1.storageKey, "application/pdf", PDF_BYTES + byteArrayOf(9), "x")
        assertThrows<HrConflictException> { svc.download(e.id, doc.id, 1) }
        // Otro tenant no ve el documento.
        assertThrows<org.stuvvion.stuverp.core.model.hr.HrNotFoundException> {
            EmployeeDocumentService(HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), UUID.randomUUID(), "OWNER")), grants, audit, uow),
                R2dbcEmployeeFileAdapter(db), R2dbcEmployeeDocumentAdapter(db), storage, audit, uow).download(e.id, doc.id, null)
        }
    }

    @Test
    fun `asistencia en PostgreSQL - jornadas, vinculo, marcaciones idempotentes y resumen`() = runTest {
        val tenant = UUID.randomUUID()
        val org = services(tenant)
        val c = org.createUnit(company("ATT"))
        val p = org.createPosition(PositionCommand(c.id, "OP", "Operador", null, null, null, null, 2, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("0926687856"), LocalDate.of(2026, 1, 5), p.id, null, BigDecimal("700"), null))
        val ownerP = FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER"))
        val att = R2dbcHrAttendanceAdapter(db)
        val svc = AttendanceService(HrAccessService(ownerP, grants, audit, uow),
            R2dbcEmployeeFileAdapter(db), att, R2dbcHrLeaveAdapter(db), audit, uow)
        val days = (1..5).map { ScheduleDay(java.time.DayOfWeek.of(it),
            java.time.LocalTime.of(8, 0), java.time.LocalTime.of(17, 0), 60) }
        val cmd = ScheduleCommand("OFI", "Oficina", "America/Guayaquil", 5, days)
        val s = svc.createSchedule(cmd)
        assertEquals(5, att.findSchedule(tenant, s.id)!!.days.size)
        val s2 = svc.updateSchedule(s.id, 0, cmd.copy(days = days.take(4)))
        assertEquals(4, att.findSchedule(tenant, s.id)!!.days.size)
        assertThrows<HrConflictException> { svc.updateSchedule(s.id, 0, cmd) }
        assertEquals(1, s2.version)
        svc.assignSchedule(e.id, s.id, LocalDate.of(2026, 1, 5))

        val user = UUID.randomUUID()
        svc.linkUser(e.id, user)
        assertEquals(e.id, R2dbcEmployeeFileAdapter(db).findIdByUser(tenant, user))

        val monday = LocalDate.of(2026, 12, 7)
        val zone = java.time.ZoneId.of("America/Guayaquil")
        val t0 = monday.atTime(8, 12).atZone(zone).toInstant()
                val batch = listOf(
            DevicePunch(e.id, t0, PunchType.IN, "R1-0001"),
            DevicePunch(e.id, monday.atTime(17, 3).atZone(zone).toInstant(), PunchType.OUT, "R1-0002"),
        )
        assertEquals(2, svc.importDevicePunches(batch).created)
        assertEquals(2, svc.importDevicePunches(batch).duplicates)
        svc.addHoliday(monday.plusDays(1), "Feriado local")
        val report = svc.daily(e.id, monday, monday.plusDays(1))
        assertEquals(DayStatus.LATE, report[0].status)
        assertEquals(12, report[0].lateMinutes)
        assertEquals(minutesBetween(t0, monday.atTime(17, 3).atZone(zone).toInstant()), report[0].workedMinutes)
        assertEquals(DayStatus.HOLIDAY, report[1].status)

        val punch = att.punches(tenant, e.id, t0.minusSeconds(1), t0.plusSeconds(1)).single()
        svc.voidPunch(punch.id, "Lectura duplicada del reloj")
        assertTrue(att.findPunch(tenant, punch.id)!!.voided)
        assertEquals("R1-0002", att.lastPunch(tenant, e.id)!!.externalId)
        // Aislamiento: otro tenant no ve marcaciones ni jornadas.
        assertTrue(att.punches(UUID.randomUUID(), e.id, t0.minusSeconds(60), t0.plusSeconds(60_000)).isEmpty())
        assertNull(att.findSchedule(UUID.randomUUID(), s.id))
        assertTrue(audit.find(tenant, "EMPLOYEE", e.id, null, null, 50).map { it.action }.containsAll(listOf("SCHEDULE_ASSIGNED", "PUNCH_VOIDED", "EMPLOYEE_USER_LINKED")))
    }

    private fun minutesBetween(a: Instant, b: Instant) = java.time.Duration.between(a, b).toMinutes()

    @Test
    fun `permisos y vacaciones en PostgreSQL - saldo, aprobacion, solapes y aislamiento`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("LV"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "AS", "Asistente", null, null, null, null, 3, null, null))
        val today = LocalDate.now(java.time.ZoneId.of("America/Guayaquil"))
        val hr = employeeService(tenant)
        val boss = hr.hire(HireCommand(personal("1710034065"), today.minusYears(8), p.id, null, BigDecimal("1200"), null))
        val e = hr.hire(HireCommand(personal("0926687856"), today.minusYears(6).minusDays(1), p.id, boss.id, BigDecimal("700"), null))
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val bossUser = UUID.randomUUID(); val empUser = UUID.randomUUID()
        fileAdapter.setUser(tenant, boss.id, bossUser); fileAdapter.setUser(tenant, e.id, empUser)
        val principal = FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER"))
        val leaveRepo = R2dbcHrLeaveAdapter(db)
        val svc = LeaveService(HrAccessService(principal, grants, audit, uow), fileAdapter, leaveRepo, R2dbcHrAttendanceAdapter(db),
            R2dbcEmployeeDocumentAdapter(db), audit, uow)
        svc.addPolicy(VacationPolicyCommand(LocalDate.of(2000, 1, 1), 15, 5, 1, 15, "CT art. 69"))
        val vac = svc.createType(LeaveTypeCommand("VAC", "Vacaciones", LeaveUnit.DAYS, CountMode.CALENDAR, true, true, false))
        val perm = svc.createType(LeaveTypeCommand("PERM", "Permiso", LeaveUnit.HOURS, CountMode.CALENDAR, true, false, false))
        val updated = svc.updateType(perm.id, 0, LeaveTypeCommand("PERM", "Permiso personal", LeaveUnit.HOURS, CountMode.CALENDAR, false, false, false), true)
        assertEquals(1, updated.version)
        svc.addAdjustment(e.id, BigDecimal("-1.5"), "Saldo migrado")

        principal.principal = AuthenticatedPrincipal(empUser, tenant, "MEMBER")
        assertEquals(BigDecimal("89.50"), svc.myBalance().available) // 5×15 + 16 − 1,5
        val r = svc.request(LeaveRequestCommand(vac.id, today.plusDays(20), today.plusDays(34), null, null, "Viaje", null))
        val h = svc.request(LeaveRequestCommand(perm.id, today.plusDays(2), today.plusDays(2), LocalTime.of(9, 0), LocalTime.of(10, 15), null, null))
        assertEquals(BigDecimal("1.25"), leaveRepo.findRequest(tenant, h.id)!!.quantity)
        assertThrows<HrConflictException> { svc.request(LeaveRequestCommand(vac.id, today.plusDays(30), today.plusDays(31), null, null, null, null)) }
        assertEquals(BigDecimal("15.00"), svc.myBalance().pending)

        principal.principal = AuthenticatedPrincipal(bossUser, tenant, "MEMBER")
        assertEquals(setOf(r.id, h.id), svc.pendingApprovals().map { it.id }.toSet())
        svc.approve(r.id, 0, "OK")
        assertEquals(LeaveStatus.APPROVED, leaveRepo.findRequest(tenant, r.id)!!.status)
        principal.principal = AuthenticatedPrincipal(empUser, tenant, "MEMBER")
        assertEquals(BigDecimal("15.00"), svc.myBalance().taken)
        assertEquals(2, svc.myRequests(today, today.plusDays(60)).size)
        assertEquals(1, svc.myRequests(today.plusDays(25), today.plusDays(26)).size)
        // Otro tenant no ve nada.
        assertNull(leaveRepo.findRequest(UUID.randomUUID(), r.id))
        assertTrue(leaveRepo.pendingRequests(UUID.randomUUID(), null).isEmpty())
        assertTrue(audit.find(tenant, "EMPLOYEE", e.id, null, null, 50).map { it.action }.containsAll(listOf("LEAVE_REQUESTED", "LEAVE_APPROVED", "VACATION_ADJUSTED")))
    }

    @Test
    fun `nomina en PostgreSQL - parametros, novedades, calculo, aprobacion y rol de pagos`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("PAY"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "CJ", "Cajero", null, null, null, null, 2, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("0926687856"), LocalDate.of(2020, 1, 1), p.id, null, BigDecimal("1000"), null))
        val user = UUID.randomUUID()
        R2dbcEmployeeFileAdapter(db).setUser(tenant, e.id, user)
        val calculator = UUID.randomUUID()
        val principal = FakePrincipal(AuthenticatedPrincipal(calculator, tenant, "MEMBER"))
        grants.grant(org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant(tenant, calculator, HrRole.HR_MANAGER, UUID.randomUUID(), Instant.now()))
        val payRepo = R2dbcHrPayrollAdapter(db)
        val svc = PayrollService(HrAccessService(principal, grants, audit, uow), R2dbcEmployeeFileAdapter(db), payRepo, R2dbcHrLeaveAdapter(db), audit, uow)
        val period = java.time.YearMonth.now(java.time.ZoneId.of("America/Guayaquil")).minusMonths(1)
        mapOf(PayrollParam.SBU to "470", PayrollParam.MONTH_DAYS to "30", PayrollParam.MONTHLY_HOURS to "240",
            PayrollParam.IESS_PERSONAL_RATE to "0.0945", PayrollParam.IESS_EMPLOYER_RATE to "0.1115", PayrollParam.SUPPLEMENTARY_SURCHARGE to "0.5",
            PayrollParam.EXTRAORDINARY_SURCHARGE to "1", PayrollParam.THIRTEENTH_DIVISOR to "12", PayrollParam.FOURTEENTH_DIVISOR to "12",
            PayrollParam.RESERVE_FUND_RATE to "0.0833", PayrollParam.RESERVE_FUND_MIN_MONTHS to "12", PayrollParam.VACATION_PROVISION_DIVISOR to "24",
        ).forEach { (k, v) -> svc.addParameter(k, LocalDate.of(2000, 1, 1), BigDecimal(v), "test") }
        svc.setTaxTable(period.year, listOf(TaxBracketCommand(BigDecimal.ZERO, BigDecimal("12000"), BigDecimal.ZERO, BigDecimal.ZERO),
            TaxBracketCommand(BigDecimal("12000"), null, BigDecimal.ZERO, BigDecimal("0.05"))))
        assertEquals(2, svc.taxTable(period.year).size)
        val s = svc.updateSettings(e.id, null, PayrollSettingsCommand(false, false, true, BigDecimal("10")))
        assertEquals(BigDecimal("10.00"), payRepo.settings(tenant, e.id)!!.annualTaxRebate)
        svc.updateSettings(e.id, s.version, PayrollSettingsCommand(false, false, true, BigDecimal.ZERO))
        svc.addItem(e.id, period, PayrollItemCommand(PayrollConcept.OVERTIME_SUPPLEMENTARY, BigDecimal("10"), null, null))
        svc.addItem(e.id, period, PayrollItemCommand(PayrollConcept.COMMISSION, null, BigDecimal("100"), null))
        val adv = svc.addItem(e.id, period, PayrollItemCommand(PayrollConcept.ADVANCE, null, BigDecimal("50"), null))
        assertEquals(3, svc.items(period, e.id).size)

        val run = svc.calculate(period)
        val line = svc.lines(run.id).single()
        assertEquals(BigDecimal("1096.85"), line.net) // mismo caso que PayrollEngineTest
        assertEquals(BigDecimal("62.50"), line.entries.single { it.code == "OVERTIME_SUPPLEMENTARY" }.amount)
        assertEquals("0.0945", line.parameters["IESS_PERSONAL_RATE"])
        svc.removeItem(adv.id)
        val run2 = svc.calculate(period)
        assertEquals(BigDecimal("1146.85"), svc.lines(run2.id).single().net)

        principal.principal = AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")
        val approved = svc.approve(run2.id, run2.version)
        assertEquals(RunStatus.APPROVED, payRepo.findRun(tenant, run2.id)!!.status)
        assertEquals(approved.version, payRepo.findRun(tenant, run2.id)!!.version)
        principal.principal = AuthenticatedPrincipal(user, tenant, "MEMBER")
        val slip = svc.myPayslips().single()
        assertEquals(period.atDay(1), slip.period)
        assertEquals(BigDecimal("1146.85"), slip.line.net)
        assertTrue(payRepo.approvedLines(UUID.randomUUID(), e.id).isEmpty())
        assertTrue(payRepo.runs(UUID.randomUUID(), period.year).isEmpty())
    }

    @Test
    fun `desvinculacion en PostgreSQL - proceso, checklist, liquidacion y cierre`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("OFF"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "AU", "Auxiliar", null, null, null, null, 2, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("0926687856"), LocalDate.of(2021, 2, 1), p.id, null, BigDecimal("800"), null))
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        fileAdapter.setUser(tenant, e.id, UUID.randomUUID())
        val principal = FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER"))
        val acc = HrAccessService(principal, grants, audit, uow)
        val leaveRepo = R2dbcHrLeaveAdapter(db)
        val attRepo = R2dbcHrAttendanceAdapter(db)
        val payRepo = R2dbcHrPayrollAdapter(db)
        val leaveSvc = LeaveService(acc, fileAdapter, leaveRepo, attRepo, R2dbcEmployeeDocumentAdapter(db), audit, uow)
        leaveSvc.addPolicy(VacationPolicyCommand(LocalDate.of(2000, 1, 1), 15, 5, 1, 15, null))
        val paySvc = PayrollService(acc, fileAdapter, payRepo, leaveRepo, audit, uow)
        mapOf(PayrollParam.SBU to "470", PayrollParam.MONTH_DAYS to "30", PayrollParam.MONTHLY_HOURS to "240",
            PayrollParam.IESS_PERSONAL_RATE to "0.0945", PayrollParam.IESS_EMPLOYER_RATE to "0.1115", PayrollParam.SUPPLEMENTARY_SURCHARGE to "0.5",
            PayrollParam.EXTRAORDINARY_SURCHARGE to "1", PayrollParam.THIRTEENTH_DIVISOR to "12", PayrollParam.FOURTEENTH_DIVISOR to "12",
            PayrollParam.RESERVE_FUND_RATE to "0.0833", PayrollParam.RESERVE_FUND_MIN_MONTHS to "12", PayrollParam.VACATION_PROVISION_DIVISOR to "24",
            PayrollParam.THIRTEENTH_CYCLE_START_MONTH to "12", PayrollParam.FOURTEENTH_CYCLE_START_MONTH to "8",
        ).forEach { (k, v) -> paySvc.addParameter(k, LocalDate.of(2000, 1, 1), BigDecimal(v), null) }
        val today = LocalDate.now(java.time.ZoneId.of("America/Guayaquil"))
        paySvc.setTaxTable(today.year, listOf(TaxBracketCommand(BigDecimal.ZERO, null, BigDecimal.ZERO, BigDecimal.ZERO)))

        val offRepo = R2dbcHrOffboardingAdapter(db)
        val svc = OffboardingService(acc, fileAdapter, offRepo, payRepo, leaveRepo, leaveSvc, attRepo, audit, uow)
        val type = svc.createType(SeparationTypeCommand("DESAHUCIO", "Desahucio", false, true, BigDecimal("0.25"), false, null, null, null, null, false, "ref"))
        val t2 = svc.updateType(type.id, 0, SeparationTypeCommand("DESAHUCIO", "Desahucio (CT)", false, true, BigDecimal("0.25"), false, null, null, null, null, false, "ref"), true)
        assertEquals(1, t2.version)
        val s = svc.requestFor(e.id, type.id, today.minusDays(15), today, null)
        assertNotNull(offRepo.findOpen(tenant, e.id))
        val ap = svc.approve(s.id, 0, "OK") // OWNER exento de segregación
        assertEquals(4, svc.tasks(s.id).size)
        val adj = svc.addAdjustment(s.id, AdjustmentKind.EARNING, BigDecimal("50"), "Bono pactado")
        svc.addAdjustment(s.id, AdjustmentKind.DEDUCTION, BigDecimal("20"), "Uniforme")
        svc.removeAdjustment(s.id, adj.id)
        val st = svc.calculateSettlement(s.id)
        val loaded = offRepo.settlement(tenant, s.id)!!
        assertEquals(st.net, loaded.net)
        assertEquals(st.entries, loaded.entries)
        assertEquals("0.25", loaded.inputs["type.severanceRatePerYear"])
        assertTrue(loaded.entries.any { it.code == "SEVERANCE_BONUS" } && loaded.entries.any { it.code == "ADJUSTMENT" && it.kind == AdjustmentKind.DEDUCTION })
        val st2 = svc.calculateSettlement(s.id) // recálculo reemplaza
        assertEquals(1, st2.version)
        svc.approveSettlement(s.id, st2.version)
        assertEquals(SettlementStatus.APPROVED, offRepo.settlement(tenant, s.id)!!.status)
        svc.tasks(s.id).forEach { svc.completeTask(s.id, it.id, it.version, "ok") }
        assertTrue(offRepo.tasks(tenant, s.id).all { it.done && it.doneBy != null })
        val closed = svc.close(s.id, ap.version)
        assertEquals(SeparationStatus.CLOSED, offRepo.find(tenant, s.id)!!.status)
        assertEquals(closed.version, offRepo.find(tenant, s.id)!!.version)
        assertEquals(EmployeeStatus.TERMINATED, fileAdapter.find(tenant, e.id)!!.status)
        assertNull(fileAdapter.userOf(tenant, e.id))
        assertNull(fileAdapter.currentAssignment(tenant, e.id))
        assertEquals(1, offRepo.closedBetween(tenant, today.minusDays(1), today).size)
        assertEquals(1, svc.turnover(today.year).last().separations)
        assertNull(offRepo.find(UUID.randomUUID(), s.id))
        assertNull(offRepo.settlement(UUID.randomUUID(), s.id))
    }

    @Test
    fun `contratos en PostgreSQL - plantillas versionadas, firma verificada y evidencia jsonb`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("CTR"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "AN", "Analista", null, null, null, null, 1, null, null))
        val e = employeeService(tenant).hire(HireCommand(personal("1710034065"), LocalDate.of(2026, 1, 5), p.id, null, BigDecimal("900"), null))
        val acc = HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow)
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val docs = EmployeeDocumentService(acc, fileAdapter, R2dbcEmployeeDocumentAdapter(db), InMemoryStorage(), audit, uow)
        val pki = TestPki()
        val repo = R2dbcHrContractAdapter(db)
        val svc = org.stuvvion.stuverp.core.service.hr.contract.ContractService(acc, fileAdapter, R2dbcOrgStructureAdapter(db), repo, docs,
            org.stuvvion.stuverp.infrastructure.document.hr.OpenHtmlPdfRenderer(),
            org.stuvvion.stuverp.infrastructure.document.hr.PdfBoxSignatureVerifier(listOf(pki.ca)), audit, uow)
        val k = org.stuvvion.stuverp.core.model.hr.contract.TemplateKind.CONTRACT
        svc.saveTemplate("CTR", "Contrato", k, SAMPLE_CONTRACT)
        val t = svc.saveTemplate("CTR", "Contrato v2", k, SAMPLE_CONTRACT)
        assertEquals(listOf(2), svc.templates(false).map { it.version })
        val ctr = svc.createContract(e.id, t.id, "plazo-fijo", LocalDate.of(2026, 1, 5), LocalDate.now().plusDays(10), null,
            org.stuvvion.stuverp.core.model.hr.contract.ContractRelation.ORIGINAL, mapOf("clausula" to "Ninguna"))
        val req = svc.requestSignatures(e.id, ctr.documentId, ctr.id,
            listOf(org.stuvvion.stuverp.core.service.hr.contract.SignerCommand(org.stuvvion.stuverp.core.model.hr.contract.SignerRole.EMPLOYEE, "Ana Paz", "1710034065", null)),
            true, 7)
        assertEquals(org.stuvvion.stuverp.core.model.hr.contract.ContractStatus.IN_SIGNATURE, repo.findContract(tenant, ctr.id)!!.status)
        val signed = TestPki.sign(docs.download(e.id, ctr.documentId, 1).bytes, pki.issue("Ana Paz", "1710034065"))
        val done = svc.submitSigned(req.request.id, req.signers[0].id, UploadedFile("f.pdf", "application/pdf", signed))
        assertEquals(org.stuvvion.stuverp.core.model.hr.contract.SignatureStatus.COMPLETED, repo.findRequest(tenant, req.request.id)!!.status)
        val stored = repo.signers(tenant, req.request.id).single()
        assertEquals(2, stored.signedVersion)
        assertEquals(done.signers[0].evidence, stored.evidence)
        assertEquals(org.stuvvion.stuverp.core.model.hr.contract.ContractStatus.SIGNED, repo.findContract(tenant, ctr.id)!!.status)
        assertEquals(1, svc.expiring(30).size)
        assertNull(repo.openRequestForDocument(tenant, ctr.documentId))
        assertNull(repo.findContract(UUID.randomUUID(), ctr.id))
        assertTrue(repo.signers(UUID.randomUUID(), req.request.id).isEmpty())
    }

    @Test
    fun `reclutamiento en PostgreSQL - aprobaciones, pipeline, oferta y contratacion atomica`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("ATS"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 2, null, null))
        val acc = HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow)
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val empSvc = EmployeeFileService(acc, fileAdapter, repo, R2dbcHrEmployeeLookupAdapter(db), audit, uow)
        val rec = R2dbcHrRecruitmentAdapter(db)
        val svc = org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService(acc, repo, rec, InMemoryStorage(), empSvc, audit, uow)
        val R = org.stuvvion.stuverp.core.model.hr.recruitment.RequiredCompetency("Kotlin", 4)

        // Una transacción externa que falla revierte también el alta anidada del expediente.
        runCatching { uow.inTransaction { empSvc.hire(HireCommand(personal("0926687856"), LocalDate.of(2026, 1, 5), p.id, null, BigDecimal("900"), null)); error("x") } }
        assertTrue(fileAdapter.list(tenant, EmployeeFilter(null, null, null, "0926687856", 10, 0)).isEmpty())

        val r = svc.createRequisition(org.stuvvion.stuverp.core.service.hr.recruitment.RequisitionCommand(p.id, 1, "Reemplazo", "indefinido",
            BigDecimal("1000"), BigDecimal("1400"), listOf(R)))
        svc.submitRequisition(r.id, 0)
        svc.approveRequisition(r.id, 1, org.stuvvion.stuverp.core.model.hr.recruitment.ApprovalStep.AREA, null)
        val ok = svc.approveRequisition(r.id, 2, org.stuvvion.stuverp.core.model.hr.recruitment.ApprovalStep.BUDGET, null)
        assertEquals(org.stuvvion.stuverp.core.model.hr.recruitment.RequisitionStatus.APPROVED, rec.findRequisition(tenant, r.id)!!.status)
        assertEquals(listOf(R), rec.findRequisition(tenant, r.id)!!.competencies)
        assertNotNull(ok.budgetApprovedAt)
        val v = svc.createVacancy(r.id, org.stuvvion.stuverp.core.service.hr.recruitment.VacancyCommand("Dev", null, null, 1, null, true)).vacancy
        assertEquals(1, rec.openingsCommitted(tenant, r.id))
        val cand = svc.registerCandidate(org.stuvvion.stuverp.core.service.hr.recruitment.CandidateCommand("Eva", "Ruiz", IdType.CEDULA, "1710034065",
            "Eva@Mail.ec", null, "web", "Backend senior", listOf(org.stuvvion.stuverp.core.model.hr.recruitment.CandidateCompetency("Kotlin", 5))),
            org.stuvvion.stuverp.core.service.hr.recruitment.ConsentCommand(true, "v1", 180))
        assertEquals("eva@mail.ec", rec.findCandidate(tenant, cand.id)!!.email)
        assertEquals(1, svc.searchCandidates("kotlin", 10, 0).size)
        assertEquals(1, svc.searchCandidates("1710034065", 10, 0).size)
        assertTrue(svc.searchCandidates("100%", 10, 0).isEmpty())
        val app = svc.apply(v.id, cand.id, null)
        svc.evaluate(app.id, org.stuvvion.stuverp.core.service.hr.recruitment.EvaluationCommand(
            org.stuvvion.stuverp.core.model.hr.recruitment.EvaluationKind.TECHNICAL, BigDecimal("90.25"), mapOf("Diseño" to 5), "Sólida", null))
        val offerStage = svc.stages().first { it.kind == org.stuvvion.stuverp.core.model.hr.recruitment.StageKind.OFFER }
        val moved = svc.moveStage(app.id, 0, offerStage.id, null)
        val o = svc.createOffer(app.id, org.stuvvion.stuverp.core.service.hr.recruitment.OfferCommand(BigDecimal("1300"), LocalDate.now(), null, null))
        val ap = svc.decideOffer(o.id, 0, true, null)
        svc.respondOffer(o.id, ap.version, true, null)
        val hired = svc.hire(app.id, moved.version)
        val detail = svc.application(app.id)
        assertEquals(mapOf("Diseño" to 5), detail.evaluations.single().criteria)
        assertEquals(BigDecimal("90.25"), detail.evaluations.single().score)
        assertEquals(hired.employee.id, rec.findApplication(tenant, app.id)!!.employeeId)
        assertEquals(org.stuvvion.stuverp.core.model.hr.recruitment.VacancyStatus.FILLED, rec.findVacancy(tenant, v.id)!!.status)
        assertEquals(EmployeeStatus.ACTIVE, fileAdapter.find(tenant, hired.employee.id)!!.status)
        assertEquals(3, rec.events(tenant, app.id).size)
        assertNull(rec.findCandidate(UUID.randomUUID(), cand.id))
        assertTrue(rec.applicationsByVacancy(UUID.randomUUID(), v.id).isEmpty())
    }

    @Test
    fun `desempeno en PostgreSQL - ciclo, metas, evaluacion 360, calibracion y plan`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("PRF"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null))
        val user = UUID.randomUUID()
        val acc = HrAccessService(FakePrincipal(AuthenticatedPrincipal(user, tenant, "OWNER")), grants, audit, uow)
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val empSvc = EmployeeFileService(acc, fileAdapter, repo, R2dbcHrEmployeeLookupAdapter(db), audit, uow)
        val boss = empSvc.hire(HireCommand(personal("1710034065"), LocalDate.of(2024, 1, 5), p.id, null, BigDecimal("2000"), null))
        val ana = empSvc.hire(HireCommand(personal("0912345675"), LocalDate.of(2024, 1, 5), p.id, boss.id, BigDecimal("1000"), null))
        fileAdapter.setUser(tenant, boss.id, user)
        val perf = R2dbcHrPerformanceAdapter(db)
        val svc = org.stuvvion.stuverp.core.service.hr.performance.PerformanceService(acc, fileAdapter, repo, perf, audit, uow)
        val cycle = svc.openCycle(svc.createCycle(org.stuvvion.stuverp.core.service.hr.performance.CycleCommand("2026", org.stuvvion.stuverp.core.model.hr.performance.ReviewModel.REVIEW_180,
            LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31), 50, mapOf(org.stuvvion.stuverp.core.model.hr.performance.Relation.MANAGER to 100), 2, 60, 80, listOf("Calidad"))).id, 0)
        assertEquals(org.stuvvion.stuverp.core.model.hr.performance.Relation.MANAGER, perf.findCycle(tenant, cycle.id)!!.relationWeights.keys.single())
        val kpi = svc.defineKpi(org.stuvvion.stuverp.core.service.hr.performance.KpiCommand(p.id, "DEF", "Defectos", "%", BigDecimal("100")))
        val g = svc.createGoal(org.stuvvion.stuverp.core.service.hr.performance.GoalCommand(cycle.id, ana.id, null, null, kpi.id, "Calidad", null, "", BigDecimal("100"), 100))
        val g2 = svc.updateGoalProgress(g.id, 0, BigDecimal("60"), org.stuvvion.stuverp.core.model.hr.performance.GoalStatus.ACTIVE)
        assertEquals(1, g2.version)
        val review = svc.startReviews(cycle.id, listOf(org.stuvvion.stuverp.core.service.hr.performance.ReviewSetup(ana.id))).single()
        assertEquals(1, perf.responsesByReview(tenant, review.id).count { it.reviewerId == boss.id })
        svc.submit(svc.myPending().single().response.id, mapOf("Calidad" to 4), "Bien")
        val detail = svc.review(review.id)
        assertEquals(BigDecimal("70.00"), detail.result.suggested) // metas 60 %, competencias 80 % ⇒ 0.5×60 + 0.5×80
        val cal = svc.calibrate(review.id, 0, org.stuvvion.stuverp.core.service.hr.performance.CalibrationCommand(BigDecimal("70.00"), 2, null))
        assertEquals(BigDecimal("70.00"), perf.findReview(tenant, review.id)!!.finalScore)
        assertEquals(org.stuvvion.stuverp.core.service.hr.performance.PerformanceBand.MEDIUM, svc.talentMatrix(cycle.id).single().band)
        assertEquals(org.stuvvion.stuverp.core.model.hr.performance.CycleStatus.CLOSED, svc.closeCycle(cycle.id, 1).status)
        val plan = svc.createPlan(org.stuvvion.stuverp.core.service.hr.performance.PlanCommand(ana.id, review.id, "Brecha", LocalDate.of(2026, 3, 1), LocalDate.of(2026, 5, 1),
            listOf(org.stuvvion.stuverp.core.service.hr.performance.ActionCommand("Curso", LocalDate.of(2026, 4, 1)))))
        svc.completeAction(plan.plan.id, plan.actions.single().id, "ok")
        assertNotNull(perf.actions(tenant, plan.plan.id).single().doneAt)
        assertEquals(1, svc.plans(ana.id).size)
        assertEquals(cal.version, perf.findReview(tenant, review.id)!!.version)
        assertNull(perf.findReview(UUID.randomUUID(), review.id))
        assertTrue(perf.goalsByEmployee(UUID.randomUUID(), cycle.id, ana.id).isEmpty())
    }

    @Test
    fun `desarrollo en PostgreSQL - requisitos, capacitacion, brechas, carrera y sucesion`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("DVL"))
        val dev = orgSvc.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null))
        val lead = orgSvc.createPosition(PositionCommand(c.id, "LEAD", "Líder", null, null, null, null, 1, null, null))
        val acc = HrAccessService(FakePrincipal(AuthenticatedPrincipal(UUID.randomUUID(), tenant, "OWNER")), grants, audit, uow)
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val empSvc = EmployeeFileService(acc, fileAdapter, repo, R2dbcHrEmployeeLookupAdapter(db), audit, uow)
        val boss = empSvc.hire(HireCommand(personal("1710034065"), LocalDate.of(2024, 1, 5), lead.id, null, BigDecimal("2000"), null))
        val ana = empSvc.hire(HireCommand(personal("0912345675"), LocalDate.of(2024, 1, 5), dev.id, boss.id, BigDecimal("1000"), null))
        val devRepo = R2dbcHrDevelopmentAdapter(db)
        val profileAdapter = R2dbcEmployeeProfileAdapter(db)
        val svc = org.stuvvion.stuverp.core.service.hr.development.DevelopmentService(acc, fileAdapter, repo, profileAdapter, devRepo, audit, uow)
        val succ = org.stuvvion.stuverp.core.service.hr.development.SuccessionService(acc, fileAdapter, repo, devRepo, R2dbcHrPerformanceAdapter(db), svc, audit, uow)
        svc.setRequirements(lead.id, listOf(org.stuvvion.stuverp.core.model.hr.development.PositionRequirement("Kotlin", 4, true)))
        svc.setRequirements(lead.id, listOf(org.stuvvion.stuverp.core.model.hr.development.PositionRequirement("Kotlin", 4, true),
            org.stuvvion.stuverp.core.model.hr.development.PositionRequirement("SQL", 2, false)))
        assertEquals(2, devRepo.requirements(tenant, lead.id).size)
        val course = svc.createCourse(org.stuvvion.stuverp.core.service.hr.development.CourseCommand("KT", "Kotlin", null, null,
            org.stuvvion.stuverp.core.model.hr.development.TrainingModality.BLENDED, BigDecimal("12.50"), mapOf("Kotlin" to 4), "Academia", 12))
        assertEquals(mapOf("Kotlin" to 4), devRepo.findCourse(tenant, course.id)!!.competencies)
        assertEquals(1, svc.updateCourse(course.id, 0, org.stuvvion.stuverp.core.service.hr.development.CourseCommand("KT", "Kotlin II", null, null,
            org.stuvvion.stuverp.core.model.hr.development.TrainingModality.BLENDED, BigDecimal("12.50"), mapOf("Kotlin" to 4), "Academia", 12), true).version)
        val today = LocalDate.now()
        val s = svc.scheduleSession(org.stuvvion.stuverp.core.service.hr.development.SessionCommand(course.id, today, today, 3, null, null, null, 80, null))
        val e = svc.enroll(s.id, ana.id, null)
        val passed = svc.recordResult(e.id, 0, 100, null)
        assertEquals(org.stuvvion.stuverp.core.model.hr.development.EnrollmentStatus.PASSED, devRepo.findEnrollment(tenant, e.id)!!.status)
        assertEquals(passed.certificationId, profileAdapter.certifications(tenant, ana.id).single().id)
        assertEquals(CompetencySource.TRAINING, profileAdapter.competencies(tenant, ana.id).single().source)
        assertEquals(BigDecimal("12.50"), svc.trainingHours(today.year).single().hours)
        assertEquals(org.stuvvion.stuverp.core.model.hr.development.SessionStatus.COMPLETED, svc.completeSession(s.id, 0).status)
        assertEquals(1, svc.history(ana.id).size)
        val gap = svc.gapReport(ana.id, lead.id)
        assertEquals(BigDecimal("50.00"), gap.analysis.coveragePct)
        val path = svc.createPath(org.stuvvion.stuverp.core.service.hr.development.CareerPathCommand("Ing", null,
            listOf(org.stuvvion.stuverp.core.model.hr.development.CareerStep(dev.id, 0), org.stuvvion.stuverp.core.model.hr.development.CareerStep(lead.id, 24))))
        assertEquals(24, devRepo.findPath(tenant, path.id)!!.steps.last().minMonthsInPrevious)
        val plan = svc.createCareerPlan(org.stuvvion.stuverp.core.service.hr.development.CareerPlanCommand(ana.id, path.id, lead.id, boss.id, today.plusYears(2), null))
        assertEquals(1, svc.closeCareerPlan(plan.id, 0, org.stuvvion.stuverp.core.model.hr.development.CareerPlanStatus.ACHIEVED, "Promovida").version)
        val sp = succ.create(org.stuvvion.stuverp.core.service.hr.development.SuccessionPlanCommand(lead.id,
            org.stuvvion.stuverp.core.model.hr.development.Level3.HIGH, org.stuvvion.stuverp.core.model.hr.development.Level3.LOW, null))
        succ.nominate(sp.id, ana.id, org.stuvvion.stuverp.core.model.hr.development.Readiness.READY_1_2_YEARS, "Potencial")
        succ.nominate(sp.id, ana.id, org.stuvvion.stuverp.core.model.hr.development.Readiness.READY_NOW, "Listo")
        val d = succ.detail(sp.id)
        assertEquals(listOf(boss.id), d.incumbents)
        assertEquals(org.stuvvion.stuverp.core.model.hr.development.Readiness.READY_NOW, d.candidates.single().candidate.readiness)
        assertTrue(succ.benchStrength().single().coveredByReadyNow)
        assertNull(devRepo.findCourse(UUID.randomUUID(), course.id))
        assertTrue(devRepo.enrollmentsByEmployee(UUID.randomUUID(), ana.id).isEmpty())
    }

    @Test
    fun `relaciones laborales en PostgreSQL - publicaciones, actas, solicitudes, denuncias, disciplinario, clima y eventos`() = runTest {
        val tenant = UUID.randomUUID()
        val orgSvc = services(tenant)
        val c = orgSvc.createUnit(company("REL"))
        val p = orgSvc.createPosition(PositionCommand(c.id, "OP", "Operador", null, null, null, null, 9, null, null))
        val ownerUser = UUID.randomUUID()
        val principal = FakePrincipal(AuthenticatedPrincipal(ownerUser, tenant, "OWNER"))
        val acc = HrAccessService(principal, grants, audit, uow)
        val fileAdapter = R2dbcEmployeeFileAdapter(db)
        val empSvc = EmployeeFileService(acc, fileAdapter, repo, R2dbcHrEmployeeLookupAdapter(db), audit, uow)
        val boss = empSvc.hire(HireCommand(personal("1710034065"), LocalDate.of(2024, 1, 5), p.id, null, BigDecimal("2000"), null))
        val ana = empSvc.hire(HireCommand(personal("0912345675"), LocalDate.of(2024, 1, 5), p.id, boss.id, BigDecimal("1000"), null))
        val luis = empSvc.hire(HireCommand(personal("0926687856"), LocalDate.of(2024, 1, 5), p.id, boss.id, BigDecimal("1000"), null))
        val bossUser = UUID.randomUUID(); val anaUser = UUID.randomUUID(); val luisUser = UUID.randomUUID(); val resolver = UUID.randomUUID()
        fileAdapter.setUser(tenant, boss.id, bossUser); fileAdapter.setUser(tenant, ana.id, anaUser); fileAdapter.setUser(tenant, luis.id, luisUser)
        grants.grant(org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant(tenant, resolver, HrRole.HR_ADMIN, ownerUser, Instant.now()))
        fun asUser(u: UUID, role: String = "MEMBER") { principal.principal = AuthenticatedPrincipal(u, tenant, role) }
        val rel = R2dbcHrRelationsAdapter(db)
        val inst = org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService(acc, fileAdapter, repo, rel, audit, uow)
        val labor = org.stuvvion.stuverp.core.service.hr.relations.LaborRelationsService(acc, fileAdapter, rel, audit, uow)
        val eng = org.stuvvion.stuverp.core.service.hr.relations.EngagementService(acc, fileAdapter, repo, rel, audit, uow)
        val R = org.stuvvion.stuverp.core.model.hr.relations.PublicationType.REGULATION

        // Publicaciones: versión, audiencia por unidad, acuse y búsqueda con comodines escapados.
        val v1 = inst.publish(inst.createPublication(org.stuvvion.stuverp.core.service.hr.relations.PublicationCommand(R, "RIT", "Reglamento", "Jornada 100% presencial",
            org.stuvvion.stuverp.core.model.hr.relations.AudienceKind.ORG_UNITS, listOf(c.id), true, LocalDate.now())).id, 0)
        val v2 = inst.publish(inst.createPublication(org.stuvvion.stuverp.core.service.hr.relations.PublicationCommand(R, "RIT", "Reglamento", "Jornada híbrida",
            org.stuvvion.stuverp.core.model.hr.relations.AudienceKind.ORG_UNITS, listOf(c.id), true, LocalDate.now())).id, 0)
        assertEquals(org.stuvvion.stuverp.core.model.hr.relations.PublicationStatus.ARCHIVED, rel.findPublication(tenant, v1.id)!!.status)
        assertEquals(listOf(c.id), rel.findPublication(tenant, v2.id)!!.audienceIds)
        assertTrue(rel.searchPublished(tenant, listOf("100%"), 10).isEmpty())
        assertEquals(listOf(v2.id), rel.searchPublished(tenant, listOf("híbrida"), 10).map { it.id })
        asUser(anaUser)
        inst.acknowledge(v2.id)
        assertTrue(inst.inbox().single().acknowledged)
        assertTrue(!rel.acknowledge(tenant, org.stuvvion.stuverp.core.model.hr.relations.Acknowledgement(v2.id, ana.id, Instant.now())))

        // Comité y acta (jsonb de miembros y acuerdos).
        asUser(ownerUser, "OWNER")
        val com = inst.createCommittee(org.stuvvion.stuverp.core.service.hr.relations.CommitteeCommand("Paritario", null, listOf(
            org.stuvvion.stuverp.core.model.hr.relations.CommitteeMember(boss.id, org.stuvvion.stuverp.core.model.hr.relations.CommitteeRole.CHAIR),
            org.stuvvion.stuverp.core.model.hr.relations.CommitteeMember(ana.id, org.stuvvion.stuverp.core.model.hr.relations.CommitteeRole.SECRETARY))))
        asUser(anaUser)
        val m = inst.draftMinutes(org.stuvvion.stuverp.core.service.hr.relations.MinutesCommand(com.id, "Sesión", LocalDate.now(), listOf(boss.id, ana.id), "Agenda", null,
            listOf(org.stuvvion.stuverp.core.model.hr.relations.Agreement("Capacitar", ana.id, LocalDate.now().plusDays(10)))))
        asUser(bossUser)
        inst.approveMinutes(m.id, 0)
        assertEquals(ana.id, rel.findMinutes(tenant, m.id)!!.agreements.single().responsibleId)
        assertNull(rel.updateMinutes(rel.findMinutes(tenant, m.id)!!, 1)) // aprobada: inmutable también en SQL

        // Solicitud con decisiones en jsonb.
        asUser(ownerUser, "OWNER")
        val type = inst.createRequestType(org.stuvvion.stuverp.core.service.hr.relations.RequestTypeCommand("CERT", "Certificado", null,
            listOf(org.stuvvion.stuverp.core.model.hr.relations.ApproverKind.DIRECT_MANAGER)))
        asUser(anaUser)
        val req = inst.submitRequest(type.id, "Certificado", "Banco")
        asUser(bossUser)
        inst.decideRequest(req.id, 0, true, "ok")
        val stored = rel.findRequest(tenant, req.id)!!
        assertEquals(org.stuvvion.stuverp.core.model.hr.relations.RequestStatus.APPROVED, stored.status)
        assertEquals(bossUser, stored.decisions.single().decidedBy)

        // Denuncia anónima: sin denunciante en la fila (CHECK) y seguimiento por código.
        asUser(luisUser)
        val receipt = labor.report(org.stuvvion.stuverp.core.service.hr.relations.ReportCommand(org.stuvvion.stuverp.core.model.hr.relations.ReportCategory.ETHICS, "Hechos", true, listOf(ana.id)))
        val case = rel.findCaseByTracking(tenant, receipt.trackingCode)!!
        assertNull(case.reporterEmployeeId)
        asUser(ownerUser, "OWNER")
        labor.assignInvestigators(case.id, 0, listOf(resolver))
        asUser(resolver)
        labor.addEntry(case.id, org.stuvvion.stuverp.core.model.hr.relations.EntryKind.MESSAGE_TO_REPORTER, "Pregunta")
        asUser(luisUser)
        labor.reporterMessage(receipt.trackingCode, receipt.accessKey, "Respuesta")
        assertEquals(3, labor.followUp(receipt.trackingCode, receipt.accessKey).messages.size)
        assertNull(rel.entries(tenant, org.stuvvion.stuverp.core.model.hr.relations.CaseKind.CONFIDENTIAL, case.id).last().authorId)

        // Disciplinario completo (todas las columnas de la actualización).
        asUser(ownerUser, "OWNER")
        val d = labor.openDisciplinary(org.stuvvion.stuverp.core.service.hr.relations.DisciplinaryCommand(ana.id, "Hechos", org.stuvvion.stuverp.core.model.hr.relations.FaultSeverity.MINOR, v2.id, case.id))
        val n = labor.notify(d.id, 0, 3)
        asUser(anaUser)
        val def = labor.submitDefense(d.id, n.version, "Descargo")
        asUser(resolver)
        val res = labor.resolveDisciplinary(d.id, def.version, org.stuvvion.stuverp.core.model.hr.relations.Sanction.VERBAL_WARNING, "Motivo", 2)
        asUser(anaUser)
        labor.appeal(d.id, res.version, "Apelo")
        val resolver2 = UUID.randomUUID()
        grants.grant(org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant(tenant, resolver2, HrRole.HR_ADMIN, ownerUser, Instant.now()))
        asUser(resolver2)
        val closed = labor.decideAppeal(d.id, res.version + 1, true, "Se confirma")
        val dd = rel.findDisciplinary(tenant, d.id)!!
        assertEquals(org.stuvvion.stuverp.core.model.hr.relations.DisciplinaryStatus.CLOSED, dd.status)
        assertEquals(true, dd.appealUpheld)
        assertEquals(LocalDate.now().plusDays(2), dd.appealDeadline)
        assertEquals(closed.version, dd.version)
        assertEquals(5, rel.entries(tenant, org.stuvvion.stuverp.core.model.hr.relations.CaseKind.DISCIPLINARY, d.id).size)
        asUser(ownerUser, "OWNER")

        // Clima: participación y respuesta separadas.
        val s = eng.createSurvey(org.stuvvion.stuverp.core.service.hr.relations.SurveyCommand("Clima", null,
            listOf(org.stuvvion.stuverp.core.model.hr.relations.SurveyQuestion("q1", "Valorado", org.stuvvion.stuverp.core.model.hr.relations.QuestionType.LIKERT_5)), emptyList(), 3))
        eng.openSurvey(s.id, 0)
        for ((u, v) in listOf(anaUser to "5", luisUser to "4", bossUser to "3")) { asUser(u); eng.answer(s.id, mapOf("q1" to v)) }
        asUser(ownerUser, "OWNER")
        assertEquals(BigDecimal("4.00"), eng.results(s.id).questions.single().average)
        assertEquals(3, rel.participationCount(tenant, s.id))

        // Reconocimiento y evento.
        asUser(anaUser)
        eng.recognize(luis.id, "Equipo", "Gracias", true)
        asUser(ownerUser, "OWNER")
        val start = Instant.now().plusSeconds(86_400)
        val ev = eng.createEvent(org.stuvvion.stuverp.core.service.hr.relations.EventCommand(org.stuvvion.stuverp.core.model.hr.relations.EventKind.WELLBEING, "Pausa", null, start, start.plusSeconds(3600), null, 5))
        asUser(luisUser)
        eng.register(ev.id)
        assertEquals(1, eng.recognitionsOf(null).size)
        assertEquals(listOf(luis.id), rel.registrations(tenant, ev.id))
        assertEquals(1, rel.events(tenant, start.minusSeconds(10), start.plusSeconds(10)).size)
        assertNull(rel.findPublication(UUID.randomUUID(), v2.id))
        assertTrue(rel.cases(UUID.randomUUID(), null).isEmpty())
    }

    @Test
    fun `IA en PostgreSQL - politica versionada, trazas con costo, consumo y propuestas revisadas`() = runTest {
        val ai = R2dbcHrAiAdapter(db)
        val t = UUID.randomUUID(); val u = UUID.randomUUID(); val now = Instant.now()
        val p0 = org.stuvvion.stuverp.core.model.hr.ai.AiTenantPolicy(t, true, setOf(org.stuvvion.stuverp.core.model.hr.ai.AiFeature.POLICY_QA,
            org.stuvvion.stuverp.core.model.hr.ai.AiFeature.CV_EXTRACTION), "m-1", 100_000, 10_000, BigDecimal("4"), BigDecimal("20"), u, 0, now)
        assertEquals(0, ai.savePolicy(p0, null)!!.version)
        assertNull(ai.savePolicy(p0, null))
        assertNull(ai.savePolicy(p0, 5))
        assertEquals(1, ai.savePolicy(p0.copy(model = null), 0)!!.version)
        val loaded = ai.policy(t)!!
        assertEquals(p0.features, loaded.features); assertNull(loaded.model); assertEquals(0, BigDecimal("4").compareTo(loaded.inputCostPerMTok))
        fun run(status: org.stuvvion.stuverp.core.model.hr.ai.AiRunStatus, user: UUID) = org.stuvvion.stuverp.core.model.hr.ai.AiRun(UUID.randomUUID(), t, user,
            org.stuvvion.stuverp.core.model.hr.ai.AiFeature.CV_EXTRACTION, "cv@1", "fake", "m-1", 1000, 200, p0.cost(1000, 200), status, 12, "CANDIDATE",
            UUID.randomUUID(), "a".repeat(64), null, now)
        val r1 = run(org.stuvvion.stuverp.core.model.hr.ai.AiRunStatus.SUCCEEDED, u)
        ai.insertRun(r1); ai.insertRun(run(org.stuvvion.stuverp.core.model.hr.ai.AiRunStatus.FAILED, UUID.randomUUID()))
        val usage = ai.usageSince(t, null, now.minusSeconds(60))
        assertEquals(2000, usage.inputTokens); assertEquals(2, usage.runs); assertEquals(0, BigDecimal("0.016").compareTo(usage.costUsd))
        assertEquals(1, ai.usageSince(t, u, now.minusSeconds(60)).runs)
        assertEquals(0, ai.usageSince(t, u, now.plusSeconds(60)).runs)
        assertEquals(2, ai.usageByFeature(t, now.minusSeconds(60))[org.stuvvion.stuverp.core.model.hr.ai.AiFeature.CV_EXTRACTION]!!.runs)
        assertEquals(2, ai.runs(t, now.minusSeconds(60), 10).size)
        val s = org.stuvvion.stuverp.core.model.hr.ai.AiSuggestion(UUID.randomUUID(), t, r1.id, r1.feature, "CANDIDATE", r1.subjectId!!, "b".repeat(64), "{}",
            org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus.PENDING_REVIEW, u, null, null, null, null, 0, now)
        ai.insertSuggestion(s)
        assertEquals(s.id, ai.pendingSuggestion(t, r1.feature, r1.subjectId!!, "b".repeat(64))!!.id)
        val reviewed = s.copy(status = org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus.ACCEPTED, reviewedBy = u, reviewedAt = now, finalContent = "{}")
        assertEquals(1, ai.updateSuggestion(reviewed, 0)!!.version)
        assertNull(ai.updateSuggestion(reviewed, 0))
        assertNull(ai.pendingSuggestion(t, r1.feature, r1.subjectId!!, "b".repeat(64)))
        assertEquals(1, ai.suggestions(t, "CANDIDATE", null, org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus.ACCEPTED).size)
        assertNull(ai.findSuggestion(UUID.randomUUID(), s.id))
        // CHECK: una propuesta revisada exige revisor.
        assertFails { ai.updateSuggestion(s.copy(id = s.id, status = org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus.REJECTED, reviewedBy = null), 1) }
    }

    @Test
    fun `onboarding en PostgreSQL - plantillas jsonb, plan unico activo, tareas y vencidas`() = runTest {
        val ob = R2dbcHrOnboardingAdapter(db)
        val t = UUID.randomUUID(); val u = UUID.randomUUID(); val now = Instant.now()
        val emp = UUID.randomUUID()
        db.sql("INSERT INTO tenants (id, name, database_name) VALUES (:id, 't', 'shared')").bind("id", t).fetch().rowsUpdated().awaitSingleOrNull()
        db.sql("INSERT INTO employees (id, tenant_id, first_name, last_name, tax_id, base_salary, hired_at) VALUES (:id, :t, 'Ana', 'Paz', :tax, 500, CURRENT_DATE)")
            .bind("id", emp).bind("t", t).bind("tax", emp.toString().take(13)).fetch().rowsUpdated().awaitSingleOrNull()
        val tpl = org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingTemplate(UUID.randomUUID(), t, "GEN", "General", null,
            listOf(org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingItem("Accesos", org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingCategory.ACCESS,
                org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingAssignee.HR, 1, "TI")), true, 0, now, now)
        ob.insertTemplate(tpl)
        assertEquals(tpl.items, ob.findTemplate(t, tpl.id)!!.items)
        assertTrue(ob.templateCodeExists(t, "GEN", null)); assertFalse(ob.templateCodeExists(t, "GEN", tpl.id))
        assertEquals(1, ob.updateTemplate(tpl.copy(active = false), 0)!!.version); assertNull(ob.updateTemplate(tpl, 0))
        assertTrue(ob.templates(t, false).isEmpty()); assertEquals(1, ob.templates(t, true).size)
        val plan = org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingPlan(UUID.randomUUID(), t, emp, tpl.id, java.time.LocalDate.now().minusDays(5),
            org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingStatus.ACTIVE, u, null, null, 0, now, now)
        ob.insertPlan(plan)
        assertFails { ob.insertPlan(plan.copy(id = UUID.randomUUID())) } // un solo plan activo por colaborador
        val task = org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingTask(UUID.randomUUID(), t, plan.id, emp, "Accesos", null,
            org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingCategory.ACCESS, org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingAssignee.HR,
            java.time.LocalDate.now().minusDays(4), false, null, null, null, 0, now)
        ob.insertTasks(listOf(task))
        assertEquals(1, ob.overdueTasks(t, java.time.LocalDate.now()).size)
        assertEquals(1, ob.updateTask(task.copy(done = true, doneBy = u, doneAt = now), 0)!!.version)
        assertNull(ob.updateTask(task.copy(done = true, doneBy = u, doneAt = now), 0))
        assertTrue(ob.overdueTasks(t, java.time.LocalDate.now()).isEmpty())
        assertEquals(1, ob.updatePlan(plan.copy(status = org.stuvvion.stuverp.core.model.hr.onboarding.OnboardingStatus.COMPLETED, completedAt = now), 0)!!.version)
        assertNull(ob.activePlan(t, emp)); assertEquals(1, ob.plansByEmployee(t, emp).size)
        assertTrue(ob.plans(UUID.randomUUID(), null).isEmpty())
    }

    @Test
    fun `portal - tenant por subdominio solo si esta activo`() = runTest {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        db.sql("INSERT INTO tenants (id, name, subdomain, database_name, is_active) VALUES (:id, 'A', 'acme-portal', 'shared', TRUE)").bind("id", a).fetch().rowsUpdated().awaitSingleOrNull()
        db.sql("INSERT INTO tenants (id, name, subdomain, database_name, is_active) VALUES (:id, 'B', 'inactiva-portal', 'shared', FALSE)").bind("id", b).fetch().rowsUpdated().awaitSingleOrNull()
        val port = R2dbcHrPortalTenantAdapter(db)
        assertEquals(a, port.tenantIdBySubdomain("ACME-portal"))
        assertNull(port.tenantIdBySubdomain("inactiva-portal")); assertNull(port.tenantIdBySubdomain("no-existe"))
    }
}
