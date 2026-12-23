package org.stuvvion.stuverp.core.model.approval

import org.stuvvion.stuverp.core.model.gl.GlValidationException
import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class ApprovalStatus { PENDING, APPROVED, REJECTED, CANCELLED }
enum class Decision { PENDING, APPROVED, REJECTED }

/** Regla configurable: los documentos de `documentType` con monto >= `minAmount` exigen el paso `step`, decidido por quien tenga `approverRole`. */
data class ApprovalRule(val id: UUID, val tenantId: UUID, val documentType: String, val step: Int, val minAmount: BigDecimal, val approverRole: String)

data class ApprovalStep(val step: Int, val approverRole: String, val decision: Decision, val decidedBy: UUID?, val comment: String?, val decidedAt: Instant?)

data class ApprovalRequest(val id: UUID, val tenantId: UUID, val documentType: String, val documentId: UUID, val amount: BigDecimal, val description: String,
                           val status: ApprovalStatus, val requestedBy: UUID, val createdAt: Instant, val steps: List<ApprovalStep>) {
    val currentStep: ApprovalStep? get() = if (status == ApprovalStatus.PENDING) steps.filter { it.decision == Decision.PENDING }.minByOrNull { it.step } else null
}

object ApprovalRules {
    private val TYPE = Regex("^[A-Z][A-Z0-9_]{1,39}$")
    fun type(t: String): String = t.trim().uppercase().also { if (!TYPE.matches(it)) throw GlValidationException("tipo de documento inválido (A-Z, 0-9, _)") }
    fun amount(a: BigDecimal): BigDecimal = a.also { if (it.signum() < 0 || it.scale() > 2 || it.precision() > 18) throw GlValidationException("monto inválido") }
    fun comment(c: String?): String? = c?.trim()?.takeIf { it.isNotEmpty() }?.also { if (it.length > 500) throw GlValidationException("comentario demasiado largo") }
}
