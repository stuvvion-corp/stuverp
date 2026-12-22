package org.stuvvion.stuverp.core.model.hr.ai

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.UUID

/**
 * Funciones de IA de RR. HH. Ninguna decide: extraen, resumen o proponen. Las que generan propuestas sobre personas
 * (`requiresReview`) quedan pendientes hasta que una persona las acepta, edita o rechaza.
 */
enum class AiFeature(val requiresReview: Boolean) {
    /** Agente de reclutamiento: extrae datos profesionales del CV (sin atributos sensibles ni puntuación). */
    CV_EXTRACTION(true),
    /** Agente de gestión institucional: responde con base en publicaciones vigentes autorizadas, citando fuentes. */
    POLICY_QA(false),
    /** Agente de capacitación: propone un plan de desarrollo a partir de la brecha calculada y el catálogo. */
    TRAINING_PLAN(true),
    /** Agente de entrevistas: guía estructurada y matriz de evaluación para una vacante. */
    INTERVIEW_GUIDE(true),
    /** Agente de selección: explica el cruce de requisitos y evidencia de una postulación; no recomienda ni descarta. */
    SELECTION_SUMMARY(true),
    /** Agente de nómina: explica en lenguaje claro un rol de pagos y señala descuadres aritméticos. */
    PAYROLL_EXPLAIN(true),
    /** Agente de asistencia: describe patrones y anomalías de un período; no sanciona. */
    ATTENDANCE_PATTERNS(true),
    /** Agente de analítica: narrativa ejecutiva a partir de los indicadores autorizados. */
    EXEC_REPORT(true),
    /** Agente documental: borrador de memorando, circular o comunicado. */
    DOCUMENT_DRAFT(true),
    /** Asistente empresarial de solo lectura: responde con indicadores y publicaciones autorizadas. */
    ASSISTANT(false),
}

/** Política de IA del tenant. Sin política, o deshabilitada, la IA no se usa (fail-closed). Precios como datos (USD por millón de tokens). */
data class AiTenantPolicy(
    val tenantId: UUID,
    val enabled: Boolean,
    val features: Set<AiFeature>,
    /** Modelo del proveedor; null = el predeterminado de la configuración del proveedor. */
    val model: String?,
    val monthlyTokenLimit: Long,
    val userDailyTokenLimit: Long,
    val inputCostPerMTok: BigDecimal,
    val outputCostPerMTok: BigDecimal,
    val updatedBy: UUID,
    val version: Long,
    val updatedAt: Instant,
) {
    fun cost(inputTokens: Long, outputTokens: Long): BigDecimal =
        (inputCostPerMTok.multiply(BigDecimal(inputTokens)) + outputCostPerMTok.multiply(BigDecimal(outputTokens)))
            .divide(BigDecimal(1_000_000), 6, RoundingMode.HALF_UP)
}

enum class AiRunStatus { SUCCEEDED, FAILED, REJECTED_OUTPUT }

/** Traza de cada invocación: quién, qué función, versión de prompt, modelo, tokens, costo y huella del insumo (no el insumo). */
data class AiRun(
    val id: UUID,
    val tenantId: UUID,
    val userId: UUID,
    val feature: AiFeature,
    val promptVersion: String,
    val provider: String,
    val model: String?,
    val inputTokens: Long,
    val outputTokens: Long,
    val costUsd: BigDecimal,
    val status: AiRunStatus,
    val latencyMs: Long,
    val subjectType: String?,
    val subjectId: UUID?,
    val inputSha256: String,
    val error: String?,
    val createdAt: Instant,
)

enum class SuggestionStatus { PENDING_REVIEW, ACCEPTED, EDITED, REJECTED }

/** Propuesta de la IA sujeta a revisión humana. Nunca se aplica sola: aceptarla deja constancia; aplicarla es una acción aparte. */
data class AiSuggestion(
    val id: UUID,
    val tenantId: UUID,
    val runId: UUID,
    val feature: AiFeature,
    val subjectType: String,
    val subjectId: UUID,
    val inputSha256: String,
    val content: String,
    val status: SuggestionStatus,
    val requestedBy: UUID,
    val reviewedBy: UUID?,
    val reviewedAt: Instant?,
    val reviewNote: String?,
    val finalContent: String?,
    val version: Long,
    val createdAt: Instant,
)

data class AiUsage(val inputTokens: Long, val outputTokens: Long, val costUsd: BigDecimal, val runs: Long)
