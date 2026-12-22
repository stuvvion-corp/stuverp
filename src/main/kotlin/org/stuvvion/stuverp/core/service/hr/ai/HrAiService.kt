package org.stuvvion.stuverp.core.service.hr.ai

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.ai.*
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.development.DevelopmentService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.recruitment.RecruitmentService
import org.stuvvion.stuverp.core.service.hr.relations.InstitutionalService
import tools.jackson.databind.json.JsonMapper
import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.HexFormat
import java.util.UUID

data class AiPolicyCommand(
    val enabled: Boolean,
    val features: Set<AiFeature>,
    val model: String?,
    val monthlyTokenLimit: Long,
    val userDailyTokenLimit: Long,
    val inputCostPerMTok: BigDecimal,
    val outputCostPerMTok: BigDecimal,
)

data class PolicySource(val publicationId: UUID, val code: String, val versionNo: Int, val title: String)

data class PolicyAnswer(val answer: String, val sources: List<PolicySource>, val runId: UUID, val generatedByAi: Boolean = true)

data class UsageReport(val month: String, val tenant: AiUsage, val byFeature: Map<AiFeature, AiUsage>, val monthlyTokenLimit: Long)

/**
 * Motor de IA de RR. HH. (§5) con supervisión humana: proveedor intercambiable (`LlmPort`), prompts versionados, política por
 * tenant (habilitación por función, modelo, límites de tokens por mes y por usuario/día, precios), traza de cada ejecución con
 * tokens y costo, minimización de datos (se ocultan contactos e identificaciones antes de enviar), validación estricta de la
 * salida y propuestas que solo una persona acepta, edita o rechaza. Ninguna función decide sobre personas.
 */
@Service
class HrAiService(
    private val access: HrAccessService,
    private val llm: LlmPort,
    private val repo: HrAiRepositoryPort,
    private val recruitment: RecruitmentService,
    private val institutional: InstitutionalService,
    private val development: DevelopmentService,
    private val textExtractor: DocumentTextExtractorPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
    @Value("\${app.hr.ai.timeout-seconds:60}") private val timeoutSeconds: Long = 60,
) {
    private val json = JsonMapper.builder().build()

    // ---------------- Política y consumo ----------------

    suspend fun policy(): AiTenantPolicy? {
        val actor = access.require(HrPermission.AI_ADMIN)
        return repo.policy(actor.tenantId)
    }

    suspend fun savePolicy(cmd: AiPolicyCommand, expectedVersion: Long?): AiTenantPolicy {
        val actor = access.require(HrPermission.AI_ADMIN)
        if (cmd.monthlyTokenLimit !in 0..10_000_000_000 || cmd.userDailyTokenLimit !in 0..cmd.monthlyTokenLimit) throw HrValidationException("Límites inválidos (diario por usuario ≤ mensual)")
        if (cmd.inputCostPerMTok < BigDecimal.ZERO || cmd.outputCostPerMTok < BigDecimal.ZERO) throw HrValidationException("Precios no negativos")
        val model = optionalText(cmd.model, "model", 100)?.also { if (!Regex("[A-Za-z0-9._:/@-]+").matches(it)) throw HrValidationException("model inválido") }
        return uow.inTransaction {
            val cur = repo.policy(actor.tenantId)
            if ((cur == null) != (expectedVersion == null)) throw HrConflictException(if (cur == null) "No existe política: omita version" else "Indique version")
            val next = AiTenantPolicy(actor.tenantId, cmd.enabled, cmd.features, model, cmd.monthlyTokenLimit, cmd.userDailyTokenLimit, cmd.inputCostPerMTok,
                cmd.outputCostPerMTok, actor.userId, cur?.version ?: 0, now())
            val saved = repo.savePolicy(next, expectedVersion) ?: throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "AI_POLICY_SAVED", actor.tenantId, cur?.let(::policySnap), policySnap(saved), ENTITY_POLICY))
            saved
        }
    }

    suspend fun usage(): UsageReport {
        val actor = access.require(HrPermission.AI_ADMIN)
        val since = monthStart()
        return UsageReport(LocalDate.now(ZoneOffset.UTC).toString().take(7), repo.usageSince(actor.tenantId, null, since), repo.usageByFeature(actor.tenantId, since),
            repo.policy(actor.tenantId)?.monthlyTokenLimit ?: 0)
    }

    suspend fun runs(limit: Int): List<AiRun> {
        val actor = access.require(HrPermission.AI_ADMIN)
        return repo.runs(actor.tenantId, monthStart().minusSeconds(86_400L * 62), limit.coerceIn(1, 500))
    }

    // ---------------- Agentes ----------------

    /** Agente de reclutamiento: extrae datos profesionales de un CV (PDF) del candidato. Queda como propuesta para revisión. */
    suspend fun extractCv(candidateId: UUID, documentId: UUID): AiSuggestion {
        val actor = access.require(HrPermission.RECRUITMENT_WRITE)
        val file = recruitment.download(candidateId, documentId) // permisos, integridad y auditoría de acceso
        val text = redact(textExtractor.extract(file.contentType, file.bytes, MAX_CV_CHARS))
        if (text.isBlank()) throw HrConflictException("El documento no tiene texto extraíble (¿es una imagen escaneada?)")
        val user = "<fuente>\n$text\n</fuente>"
        return suggest(actor, AiFeature.CV_EXTRACTION, HrPrompts.CV_EXTRACTION, user, SUBJECT_CANDIDATE, candidateId, 2_000) { out -> sanitizeCv(out) }
    }

    /** Agente de capacitación: propuesta de plan de desarrollo con base en la brecha determinista y el catálogo. */
    suspend fun trainingPlan(employeeId: UUID, targetPositionId: UUID?): AiSuggestion {
        val actor = access.currentActor()
        val gap = development.gapReport(employeeId, targetPositionId) // aplica permisos: RR. HH., jefe directo o el propio colaborador
        if (!actor.can(HrPermission.DEVELOPMENT_WRITE) && !isManagerRequest(actor, employeeId)) throw HrForbiddenException("Solo el jefe directo o RR. HH. solicita la propuesta")
        val catalog = development.courses(false)
        val payload = mapOf(
            "brechas" to gap.analysis.gaps.map { mapOf("competencia" to it.competency, "requerido" to it.requiredLevel, "actual" to it.currentLevel, "brecha" to it.gap, "critica" to it.critical) },
            "cobertura" to gap.analysis.coveragePct.toPlainString(),
            "mesesEnCargo" to gap.monthsInCurrentRole,
            "catalogo" to catalog.map { mapOf("codigo" to it.code, "nombre" to it.name, "horas" to it.hours.toPlainString(), "competencias" to it.competencies) },
        )
        if (gap.analysis.gaps.none { it.gap > 0 }) throw HrConflictException("No hay brechas frente al cargo: no se requiere plan")
        val user = "<fuente>\n${json.writeValueAsString(payload)}\n</fuente>"
        return suggest(actor, AiFeature.TRAINING_PLAN, HrPrompts.TRAINING_PLAN, user, SUBJECT_EMPLOYEE, employeeId, 2_000) { it.trim().ifEmpty { null } }
    }

    /** Agente institucional: responde con publicaciones vigentes visibles para quien pregunta, citando fuentes. */
    suspend fun askPolicies(question: String): PolicyAnswer {
        val actor = access.currentActor()
        val q = optionalText(question, "question", 1000) ?: throw HrValidationException("question es obligatoria")
        val docs = institutional.search(q, 5) // respeta destinatarios y vigencia
        val sources = docs.map { PolicySource(it.id, it.code, it.versionNo, it.title) }
        val policy = requirePolicy(actor, AiFeature.POLICY_QA)
        if (docs.isEmpty()) return PolicyAnswer(NOT_FOUND, emptyList(), recordSkipped(actor, policy, AiFeature.POLICY_QA, HrPrompts.POLICY_QA, q), generatedByAi = false)
        val ctx = docs.joinToString("\n") { "<fuente codigo=\"${it.code} v${it.versionNo}\" titulo=\"${it.title.replace("\"", "'")}\">\n${it.body.take(MAX_DOC_CHARS)}\n</fuente>" }
        val (run, text) = invoke(actor, policy, AiFeature.POLICY_QA, HrPrompts.POLICY_QA, "$ctx\n\nPregunta: $q", 1_500, null, null) { it.trim().ifEmpty { null } }
        return PolicyAnswer(text, sources, run.id)
    }

    // ---------------- Revisión humana ----------------

    suspend fun suggestions(subjectType: String?, subjectId: UUID?, status: SuggestionStatus?): List<AiSuggestion> {
        val actor = access.currentActor()
        val all = repo.suggestions(actor.tenantId, subjectType, subjectId, status)
        return all.filter { canReview(actor, it) || it.requestedBy == actor.userId }
    }

    /** Acepta (tal cual o editada) o rechaza la propuesta. La decisión es humana y queda auditada; nada se aplica automáticamente. */
    suspend fun review(id: UUID, expectedVersion: Long, decision: SuggestionStatus, editedContent: String?, note: String?): AiSuggestion {
        val actor = access.currentActor()
        if (decision == SuggestionStatus.PENDING_REVIEW) throw HrValidationException("decision debe ser ACCEPTED, EDITED o REJECTED")
        val text = optionalText(note, "note", 2000)
        if (decision == SuggestionStatus.REJECTED && text == null) throw HrValidationException("El rechazo exige motivo (sirve para corregir el modelo)")
        val edited = optionalText(editedContent, "editedContent", 20_000)
        if ((decision == SuggestionStatus.EDITED) != (edited != null)) throw HrValidationException("editedContent solo y siempre con EDITED")
        return uow.inTransaction {
            val s = repo.findSuggestion(actor.tenantId, id) ?: throw HrNotFoundException("Propuesta $id no existe")
            if (!canReview(actor, s)) throw HrForbiddenException("Sin autorización para revisar esta propuesta")
            if (s.status != SuggestionStatus.PENDING_REVIEW) throw HrConflictException("La propuesta ya fue revisada")
            val finalContent = when (decision) {
                SuggestionStatus.ACCEPTED -> s.content
                SuggestionStatus.EDITED -> if (s.feature == AiFeature.CV_EXTRACTION) sanitizeCv(edited!!) ?: throw HrValidationException("editedContent no cumple el esquema") else edited
                else -> null
            }
            val saved = repo.updateSuggestion(s.copy(status = decision, reviewedBy = actor.userId, reviewedAt = now(), reviewNote = text, finalContent = finalContent), expectedVersion)
                ?: throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")
            audit.record(event(actor, "AI_SUGGESTION_${decision.name}", id, null, mapOf("feature" to s.feature.name, "subjectId" to s.subjectId.toString()), ENTITY_SUGGESTION))
            saved
        }
    }

    // ---------------- Núcleo ----------------

    internal suspend fun suggest(actor: HrActor, feature: AiFeature, prompt: HrPrompts.Prompt, user: String, subjectType: String, subjectId: UUID, maxOut: Int,
                                validate: (String) -> String?): AiSuggestion {
        val policy = requirePolicy(actor, feature)
        val hash = sha256(prompt.version + "\n" + user)
        // Idempotencia y costo: la misma solicitud con propuesta pendiente devuelve la existente sin volver a invocar.
        repo.pendingSuggestion(actor.tenantId, feature, subjectId, hash)?.let { return it }
        val (run, content) = invoke(actor, policy, feature, prompt, user, maxOut, subjectType, subjectId, validate)
        return uow.inTransaction {
            val s = AiSuggestion(UUID.randomUUID(), actor.tenantId, run.id, feature, subjectType, subjectId, hash, content, SuggestionStatus.PENDING_REVIEW,
                actor.userId, null, null, null, null, 0, now())
            repo.insertSuggestion(s)
            audit.record(event(actor, "AI_SUGGESTION_CREATED", s.id, null, mapOf("feature" to feature.name, "subjectId" to subjectId.toString(), "runId" to run.id.toString()), ENTITY_SUGGESTION))
            s
        }
    }

    /** Llama al proveedor fuera de toda transacción y registra la traza (éxito o fallo) en su propia transacción. */
    internal suspend fun invoke(actor: HrActor, policy: AiTenantPolicy, feature: AiFeature, prompt: HrPrompts.Prompt, user: String, maxOut: Int,
                               subjectType: String?, subjectId: UUID?, validate: (String) -> String?): Pair<AiRun, String> {
        val estimate = (prompt.system.length + user.length) / 3L + maxOut
        checkLimits(actor, policy, estimate)
        val hash = sha256(prompt.version + "\n" + user)
        val started = System.nanoTime()
        val result = try {
            withTimeout(timeoutSeconds * 1000) { llm.complete(LlmRequest(prompt.system, user, maxOut, policy.model)) }
        } catch (e: Exception) {
            val reason = if (e is TimeoutCancellationException) "timeout" else e.javaClass.simpleName
            record(actor, policy, feature, prompt, null, 0, 0, AiRunStatus.FAILED, started, subjectType, subjectId, hash, reason)
            throw HrUnavailableException("El servicio de IA no está disponible", e)
        }
        val content = runCatching { validate(result.text) }.getOrNull()
        val status = if (content == null) AiRunStatus.REJECTED_OUTPUT else AiRunStatus.SUCCEEDED
        val run = record(actor, policy, feature, prompt, result.model, result.inputTokens, result.outputTokens, status, started, subjectType, subjectId, hash,
            if (content == null) "salida no válida" else null)
        if (content == null) throw HrUnavailableException("La IA devolvió una respuesta que no cumple el formato esperado; reintente")
        return run to content
    }

    private suspend fun record(actor: HrActor, policy: AiTenantPolicy, feature: AiFeature, prompt: HrPrompts.Prompt, model: String?, inTok: Long, outTok: Long,
                               status: AiRunStatus, started: Long, subjectType: String?, subjectId: UUID?, hash: String, error: String?): AiRun {
        val run = AiRun(UUID.randomUUID(), actor.tenantId, actor.userId, feature, prompt.version, llm.provider, model ?: policy.model, inTok, outTok,
            policy.cost(inTok, outTok), status, (System.nanoTime() - started) / 1_000_000, subjectType, subjectId, hash, error, now())
        uow.inTransaction {
            repo.insertRun(run)
            audit.record(event(actor, "AI_RUN_${status.name}", run.id, null, mapOf("feature" to feature.name, "prompt" to prompt.version,
                "tokens" to inTok + outTok, "subjectId" to subjectId?.toString()), ENTITY_RUN))
        }
        return run
    }

    private suspend fun recordSkipped(actor: HrActor, policy: AiTenantPolicy, feature: AiFeature, prompt: HrPrompts.Prompt, input: String): UUID =
        record(actor, policy, feature, prompt, null, 0, 0, AiRunStatus.SUCCEEDED, System.nanoTime(), null, null, sha256(input), "sin fuentes: no se invocó al modelo").id

    internal suspend fun requirePolicy(actor: HrActor, feature: AiFeature): AiTenantPolicy {
        val p = repo.policy(actor.tenantId)
        if (p == null || !p.enabled) throw HrForbiddenException("La IA no está habilitada para la organización")
        if (feature !in p.features) throw HrForbiddenException("La función $feature no está habilitada")
        return p
    }

    private suspend fun checkLimits(actor: HrActor, policy: AiTenantPolicy, estimate: Long) {
        val month = repo.usageSince(actor.tenantId, null, monthStart())
        if (month.inputTokens + month.outputTokens + estimate > policy.monthlyTokenLimit) throw HrConflictException("Se alcanzó el límite mensual de IA de la organización")
        val day = repo.usageSince(actor.tenantId, actor.userId, LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC))
        if (day.inputTokens + day.outputTokens + estimate > policy.userDailyTokenLimit) throw HrConflictException("Se alcanzó su límite diario de IA")
    }

    private suspend fun canReview(actor: HrActor, s: AiSuggestion): Boolean = when (s.feature) {
        AiFeature.CV_EXTRACTION -> actor.can(HrPermission.RECRUITMENT_WRITE)
        AiFeature.TRAINING_PLAN -> actor.can(HrPermission.DEVELOPMENT_WRITE) || isManagerRequest(actor, s.subjectId)
        AiFeature.INTERVIEW_GUIDE, AiFeature.SELECTION_SUMMARY -> actor.can(HrPermission.RECRUITMENT_WRITE)
        AiFeature.PAYROLL_EXPLAIN -> actor.can(HrPermission.PAYROLL_READ) || s.requestedBy == actor.userId
        AiFeature.ATTENDANCE_PATTERNS -> actor.can(HrPermission.ATTENDANCE_READ) || s.requestedBy == actor.userId
        AiFeature.EXEC_REPORT, AiFeature.DOCUMENT_DRAFT -> s.requestedBy == actor.userId
        AiFeature.POLICY_QA, AiFeature.ASSISTANT -> false
    }

    private suspend fun isManagerRequest(actor: HrActor, employeeId: UUID): Boolean = runCatching {
        development.isDirectManager(actor, employeeId)
    }.getOrDefault(false)

    /** Valida y normaliza la extracción: solo las claves del esquema; cualquier otra (p. ej. edad, foto, contacto) se descarta. */
    @Suppress("UNCHECKED_CAST")
    internal fun sanitizeCv(raw: String): String? {
        val body = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val m = runCatching { json.readValue(body, Map::class.java) as Map<String, Any?> }.getOrNull() ?: return null
        fun strs(v: Any?) = (v as? List<*>)?.mapNotNull { (it as? String)?.trim()?.take(200)?.ifEmpty { null } }?.take(100) ?: emptyList()
        fun objs(v: Any?, keys: List<String>) = (v as? List<*>)?.mapNotNull { o -> (o as? Map<String, Any?>)?.let { mm -> keys.associateWith { k -> (mm[k] as? String)?.take(1000) } } }?.take(50) ?: emptyList()
        val clean = linkedMapOf(
            "summary" to ((m["summary"] as? String)?.take(2000) ?: ""),
            "skills" to strs(m["skills"]),
            "languages" to strs(m["languages"]),
            "education" to objs(m["education"], listOf("degree", "institution", "year")),
            "experience" to objs(m["experience"], listOf("role", "company", "from", "to", "description")),
            "certifications" to strs(m["certifications"]),
        )
        return json.writeValueAsString(clean)
    }

    private fun policySnap(p: AiTenantPolicy) = mapOf("enabled" to p.enabled, "features" to p.features.map { it.name }.sorted(), "model" to p.model,
        "monthlyTokenLimit" to p.monthlyTokenLimit, "userDailyTokenLimit" to p.userDailyTokenLimit, "version" to p.version)

    private fun monthStart() = LocalDate.now(ZoneOffset.UTC).withDayOfMonth(1).atStartOfDay().toInstant(ZoneOffset.UTC)

    private fun sha256(v: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(v.toByteArray()))

    companion object {
        const val ENTITY_POLICY = "AI_POLICY"
        const val ENTITY_RUN = "AI_RUN"
        const val ENTITY_SUGGESTION = "AI_SUGGESTION"
        const val SUBJECT_CANDIDATE = "CANDIDATE"
        const val SUBJECT_EMPLOYEE = "EMPLOYEE"
        const val SUBJECT_VACANCY = "VACANCY"
        const val SUBJECT_APPLICATION = "APPLICATION"
        const val SUBJECT_TENANT = "TENANT"
        const val NOT_FOUND = "No encontré esta información en las publicaciones vigentes."
        private const val MAX_CV_CHARS = 40_000
        private const val MAX_DOC_CHARS = 12_000
        private val EMAIL = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
        private val PHONE = Regex("(?<![\\d(])(\\+?\\(?\\d[\\d ()-]{7,}\\d)(?!\\d)")

        /** Minimización: oculta correos, teléfonos e identificaciones numéricas antes de enviar al proveedor. */
        fun redact(text: String): String = PHONE.replace(EMAIL.replace(text, "[correo]"), "[número]")
    }
}
