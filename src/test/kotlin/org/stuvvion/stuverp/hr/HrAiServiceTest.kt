package org.stuvvion.stuverp.hr

import kotlinx.coroutines.test.runTest
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.AuthenticatedPrincipal
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.access.HrRoleGrant
import org.stuvvion.stuverp.core.model.hr.ai.*
import org.stuvvion.stuverp.core.model.hr.development.PositionRequirement
import org.stuvvion.stuverp.core.model.hr.development.TrainingModality
import org.stuvvion.stuverp.core.model.hr.employee.*
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.model.hr.recruitment.CandidateCompetency
import org.stuvvion.stuverp.core.model.hr.recruitment.CandidateDocumentKind
import org.stuvvion.stuverp.core.model.hr.relations.AudienceKind
import org.stuvvion.stuverp.core.model.hr.relations.PublicationType
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.ai.AiPolicyCommand
import org.stuvvion.stuverp.core.service.hr.ai.HrAiService
import org.stuvvion.stuverp.core.service.hr.development.CourseCommand
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import org.stuvvion.stuverp.core.service.hr.recruitment.*
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService
import org.stuvvion.stuverp.core.service.hr.relations.PublicationCommand
import org.stuvvion.stuverp.infrastructure.ai.hr.PdfBoxTextExtractor
import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.util.UUID
import kotlin.test.*

class FakeLlm : LlmPort {
    override val provider = "fake"
    val requests = mutableListOf<LlmRequest>()
    var reply: (LlmRequest) -> String = { "ok" }
    var fail = false
    override suspend fun complete(request: LlmRequest): LlmResult {
        requests += request
        if (fail) error("proveedor caído")
        return LlmResult(reply(request), request.model ?: "modelo-x", 1_000, 200)
    }
}

class InMemoryAi : HrAiRepositoryPort {
    var pol: AiTenantPolicy? = null
    val runs = mutableListOf<AiRun>()
    val suggestions = linkedMapOf<UUID, AiSuggestion>()
    override suspend fun policy(tenantId: UUID) = pol?.takeIf { it.tenantId == tenantId }
    override suspend fun savePolicy(p: AiTenantPolicy, expectedVersion: Long?): AiTenantPolicy? {
        if (pol?.version != expectedVersion) return null
        return p.copy(version = expectedVersion?.plus(1) ?: 0).also { pol = it }
    }
    override suspend fun insertRun(r: AiRun) { runs += r }
    private fun sum(rs: List<AiRun>) = AiUsage(rs.sumOf { it.inputTokens }, rs.sumOf { it.outputTokens }, rs.fold(BigDecimal.ZERO) { a, r -> a + r.costUsd }, rs.size.toLong())
    override suspend fun usageSince(tenantId: UUID, userId: UUID?, since: Instant) =
        sum(runs.filter { it.tenantId == tenantId && !it.createdAt.isBefore(since) && (userId == null || it.userId == userId) })
    override suspend fun usageByFeature(tenantId: UUID, since: Instant) =
        runs.filter { it.tenantId == tenantId && !it.createdAt.isBefore(since) }.groupBy { it.feature }.mapValues { sum(it.value) }
    override suspend fun runs(tenantId: UUID, since: Instant, limit: Int) = runs.filter { it.tenantId == tenantId }.reversed().take(limit)
    override suspend fun insertSuggestion(s: AiSuggestion) { suggestions[s.id] = s }
    override suspend fun findSuggestion(tenantId: UUID, id: UUID) = suggestions[id]?.takeIf { it.tenantId == tenantId }
    override suspend fun pendingSuggestion(tenantId: UUID, feature: AiFeature, subjectId: UUID, inputSha256: String) = suggestions.values.firstOrNull {
        it.tenantId == tenantId && it.feature == feature && it.subjectId == subjectId && it.inputSha256 == inputSha256 && it.status == SuggestionStatus.PENDING_REVIEW
    }
    override suspend fun suggestions(tenantId: UUID, subjectType: String?, subjectId: UUID?, status: SuggestionStatus?) = suggestions.values.filter {
        it.tenantId == tenantId && (subjectType == null || it.subjectType == subjectType) && (subjectId == null || it.subjectId == subjectId) && (status == null || it.status == status)
    }
    override suspend fun updateSuggestion(s: AiSuggestion, expectedVersion: Long): AiSuggestion? {
        val cur = suggestions[s.id] ?: return null
        if (cur.version != expectedVersion) return null
        return s.copy(version = expectedVersion + 1).also { suggestions[s.id] = it }
    }
}

class HrAiServiceTest {
    private val tenant = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    private val principal = FakePrincipal(AuthenticatedPrincipal(owner, tenant, "OWNER"))
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val file = InMemoryEmployeeFile()
    private val orgRepo = InMemoryOrgRepo()
    private val profile = InMemoryProfile()
    private val access = HrAccessService(principal, grants, audit, DirectUnitOfWork)
    private val org = OrgStructureService(access, orgRepo, file, audit, DirectUnitOfWork)
    private val development = DevelopmentService(access, file, orgRepo, profile, InMemoryDevelopment(), audit, DirectUnitOfWork)
    private val storage = InMemoryStorage()
    private val recruitment = RecruitmentService(access, orgRepo, InMemoryRecruitment(), storage, EmployeeFileService(access, file, orgRepo, file, audit, DirectUnitOfWork), audit, DirectUnitOfWork)
    private val institutional = InstitutionalService(access, file, orgRepo, InMemoryRelations(), audit, DirectUnitOfWork)
    private val llm = FakeLlm()
    private val repo = InMemoryAi()
    private var extracted = "Ana Paz. Correo ana@mail.ec, teléfono +593 99 123 4567. Desarrolladora Kotlin 5 años."
    private val extractor = object : DocumentTextExtractorPort {
        override fun extract(contentType: String, bytes: ByteArray, maxChars: Int) = extracted
    }
    private val service = HrAiService(access, llm, repo, recruitment, institutional, development, extractor, audit, DirectUnitOfWork, 5)

    private val boss = UUID.randomUUID(); private val ana = UUID.randomUUID()
    private val bossUser = UUID.randomUUID(); private val anaUser = UUID.randomUUID()
    private lateinit var dev: UUID

    private fun policy(features: Set<AiFeature> = AiFeature.entries.toSet(), monthly: Long = 1_000_000, daily: Long = 100_000, enabled: Boolean = true) =
        AiPolicyCommand(enabled, features, "modelo-tenant", monthly, daily, BigDecimal("4"), BigDecimal("20"))

    private fun actAs(userId: UUID, role: HrRole? = null) {
        role?.let { grants.grants += HrRoleGrant(tenant, userId, it, owner, Instant.now()) }
        principal.principal = AuthenticatedPrincipal(userId, tenant, "MEMBER")
    }
    private fun asOwner() { principal.principal = AuthenticatedPrincipal(owner, tenant, "OWNER") }

    private suspend fun setupOrg() {
        val c = org.createUnit(OrgUnitCommand(null, OrgUnitType.COMPANY, "ACME", "Acme", null, null, null))
        dev = org.createPosition(PositionCommand(c.id, "DEV", "Desarrollador", null, null, null, null, 5, null, null)).id
        val ts = Instant.now()
        fun emp(id: UUID, idn: String, name: String, manager: UUID?, user: UUID) {
            file.employees[id] = EmployeeRecord(id, tenant, IdType.CEDULA, idn, name, "X", null, null, null, null, null, null, LocalDate.of(2024, 1, 1),
                EmployeeStatus.ACTIVE, dev, c.id, manager, BigDecimal("900.00"), 0, ts, ts)
            file.users[id] = user
        }
        emp(boss, "1710034065", "Jefe", null, bossUser)
        emp(ana, "0912345675", "Ana", boss, anaUser)
    }

    @Test
    fun `sin politica o deshabilitada no se invoca al proveedor y la politica la administra solo AI_ADMIN`() = runTest {
        setupOrg()
        assertThrows<HrForbiddenException> { service.askPolicies("¿Cuántos días de vacaciones tengo?") }
        assertThrows<HrValidationException> { service.savePolicy(policy(monthly = 10, daily = 20), null) }
        val p = service.savePolicy(policy(enabled = false), null)
        assertThrows<HrConflictException> { service.savePolicy(policy(), null) }
        assertThrows<HrForbiddenException> { service.askPolicies("vacaciones") }
        service.savePolicy(policy(features = setOf(AiFeature.CV_EXTRACTION)), p.version)
        assertThrows<HrForbiddenException> { service.askPolicies("vacaciones") }
        actAs(UUID.randomUUID(), HrRole.HR_MANAGER)
        assertThrows<HrForbiddenException> { service.policy() }
        assertTrue(llm.requests.isEmpty())
        assertTrue(audit.events.any { it.action == "AI_POLICY_SAVED" })
    }

    @Test
    fun `consulta de politicas usa solo fuentes visibles, cita fuentes y registra costo`() = runTest {
        setupOrg()
        service.savePolicy(policy(), null)
        val reg = institutional.publish(institutional.createPublication(PublicationCommand(PublicationType.REGULATION, "RIT", "Reglamento interno",
            "Las vacaciones anuales son de 15 días.", AudienceKind.ALL, emptyList(), false, LocalDate.now())).id, 0)
        institutional.publish(institutional.createPublication(PublicationCommand(PublicationType.MEMO, "M1", "Memo privado",
            "Vacaciones especiales para Jefe.", AudienceKind.EMPLOYEES, listOf(boss), false, LocalDate.now())).id, 0)
        actAs(anaUser)
        llm.reply = { "Son 15 días [RIT v1]." }
        val a = service.askPolicies("vacaciones")
        assertEquals(listOf(reg.id), a.sources.map { it.publicationId })
        assertFalse(llm.requests.single().user.contains("Jefe"), "no debe enviar publicaciones no visibles")
        assertEquals("modelo-tenant", llm.requests.single().model)
        val run = repo.runs.single()
        assertEquals(BigDecimal("0.008000"), run.costUsd) // 1000*4/1e6 + 200*20/1e6
        assertEquals(64, run.inputSha256.length)
        // Sin fuentes: no se invoca al modelo.
        val none = service.askPolicies("teletrabajo internacional")
        assertFalse(none.generatedByAi); assertEquals(1, llm.requests.size)
    }

    @Test
    fun `limites de tokens y fallo del proveedor quedan registrados`() = runTest {
        setupOrg()
        institutional.publish(institutional.createPublication(PublicationCommand(PublicationType.REGULATION, "RIT", "Reglamento", "Vacaciones: 15 días.",
            AudienceKind.ALL, emptyList(), false, LocalDate.now())).id, 0)
        val p = service.savePolicy(policy(daily = 2_500), null)
        llm.fail = true
        assertThrows<HrUnavailableException> { service.askPolicies("vacaciones") }
        assertEquals(AiRunStatus.FAILED, repo.runs.single().status)
        llm.fail = false
        service.askPolicies("vacaciones") // 1200 tokens consumidos hoy; la estimación de la siguiente (~1.9k) supera 2.5k
        assertThrows<HrConflictException> { service.askPolicies("vacaciones") } // supera el diario por usuario
        service.savePolicy(policy(monthly = 2_500, daily = 2_500), p.version)
        assertThrows<HrConflictException> { service.askPolicies("vacaciones") }
        assertEquals(2, llm.requests.size) // 1 fallida + 1 exitosa
    }

    @Test
    fun `extraccion de CV oculta contactos, filtra claves fuera del esquema, es idempotente y requiere revision humana`() = runTest {
        setupOrg()
        service.savePolicy(policy(), null)
        val cand = recruitment.registerCandidate(CandidateCommand("Ana", "Paz", IdType.CEDULA, "1710034065", "ana@mail.ec", null, "web", null,
            listOf(CandidateCompetency("kotlin", 4))), ConsentCommand(true, "v1", 365))
        val doc = recruitment.uploadDocument(cand.id, CandidateDocumentKind.CV, UploadedFile("cv.pdf", "application/pdf", PDF_BYTES))
        llm.reply = { """```json
            {"summary":"Backend","skills":["Kotlin"],"age":34,"gender":"F","experience":[{"role":"Dev","company":"X","salary":"2000"}]}
            ```""".trimIndent() }
        val s = service.extractCv(cand.id, doc.id)
        val sent = llm.requests.single().user
        assertFalse(sent.contains("ana@mail.ec")); assertFalse(sent.contains("99 123 4567"))
        assertFalse(s.content.contains("\"age\"")); assertFalse(s.content.contains("gender")); assertFalse(s.content.contains("salary"))
        assertTrue(s.content.contains("\"skills\":[\"Kotlin\"]"))
        assertEquals(SuggestionStatus.PENDING_REVIEW, s.status)
        assertEquals(s.id, service.extractCv(cand.id, doc.id).id); assertEquals(1, llm.requests.size)
        // Salida que no cumple el formato: se registra y no crea propuesta.
        extracted = "Otro CV"; llm.reply = { "no es json" }
        assertThrows<HrUnavailableException> { service.extractCv(cand.id, doc.id) }
        assertEquals(AiRunStatus.REJECTED_OUTPUT, repo.runs.last().status)
        // Revisión.
        assertThrows<HrValidationException> { service.review(s.id, 0, SuggestionStatus.REJECTED, null, null) }
        assertThrows<HrValidationException> { service.review(s.id, 0, SuggestionStatus.EDITED, "{\"summary\":\"x\"", null) }
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.review(s.id, 0, SuggestionStatus.ACCEPTED, null, null) }
        asOwner()
        val ok = service.review(s.id, 0, SuggestionStatus.EDITED, """{"summary":"Backend senior","skills":["Kotlin","SQL"],"photo":"x"}""", "ajustado")
        assertFalse(ok.finalContent!!.contains("photo")); assertEquals(owner, ok.reviewedBy)
        assertThrows<HrConflictException> { service.review(s.id, 1, SuggestionStatus.ACCEPTED, null, null) }
        assertTrue(audit.events.any { it.action == "AI_SUGGESTION_EDITED" })
    }

    @Test
    fun `plan de capacitacion lo pide el jefe directo o RRHH, no el colaborador, y solo si hay brecha`() = runTest {
        setupOrg()
        service.savePolicy(policy(), null)
        development.setRequirements(dev, listOf(PositionRequirement("Kotlin", 4, true)))
        development.createCourse(CourseCommand("KT", "Kotlin avanzado", null, "Proveedor", TrainingModality.VIRTUAL, BigDecimal("40"), mapOf("Kotlin" to 4), null, null))
        llm.reply = { "1. Kotlin avanzado (KT), 40 h." }
        actAs(anaUser)
        assertThrows<HrForbiddenException> { service.trainingPlan(ana, null) }
        actAs(bossUser)
        val s = service.trainingPlan(ana, null)
        assertEquals(AiFeature.TRAINING_PLAN, s.feature)
        assertTrue(llm.requests.single().user.contains("Kotlin avanzado"))
        assertFalse(llm.requests.single().user.contains("0912345675"), "no se envía la identificación")
        assertEquals(1, service.suggestions(HrAiService.SUBJECT_EMPLOYEE, ana, null).size)
        val accepted = service.review(s.id, 0, SuggestionStatus.ACCEPTED, null, null)
        assertEquals(s.content, accepted.finalContent)
    }

    @Test
    fun `extractor PDF lee la capa de texto y rechaza otros formatos`() {
        val out = ByteArrayOutputStream()
        PDDocument().use { d ->
            val page = PDPage(); d.addPage(page)
            PDPageContentStream(d, page).use { cs ->
                cs.beginText(); cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f); cs.newLineAtOffset(50f, 700f)
                cs.showText("Experiencia: Kotlin y Spring"); cs.endText()
            }
            d.save(out)
        }
        val x = PdfBoxTextExtractor()
        assertEquals("Experiencia: Kotlin y Spring", x.extract("application/pdf", out.toByteArray(), 1000))
        assertEquals("Experiencia", x.extract("application/pdf", out.toByteArray(), 11))
        assertThrows<HrConflictException> { x.extract("image/png", byteArrayOf(1), 100) }
        assertThrows<HrConflictException> { x.extract("application/pdf", "no pdf".toByteArray(), 100) }
    }

    @Test
    fun `redaccion de contactos`() {
        assertEquals("Escribir a [correo] o al [número].", HrAiService.redact("Escribir a a.b@x.com o al (02) 255-1234."))
    }
}
