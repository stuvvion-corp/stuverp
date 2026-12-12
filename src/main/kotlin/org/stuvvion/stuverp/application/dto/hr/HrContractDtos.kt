package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.contract.ContractRelation
import org.stuvvion.stuverp.core.model.hr.contract.ContractStatus
import org.stuvvion.stuverp.core.model.hr.contract.SignerRole
import org.stuvvion.stuverp.core.model.hr.contract.TemplateKind
import org.stuvvion.stuverp.core.service.hr.contract.SignerCommand
import java.time.LocalDate
import java.util.UUID

data class TemplateRequest(val code: String, val name: String, val kind: TemplateKind, val body: String)

data class GenerateDocumentRequest(val templateId: UUID, val title: String, val extra: Map<String, String> = emptyMap())

data class ContractRequest(
    val templateId: UUID,
    val contractType: String,
    val startDate: LocalDate,
    val endDate: LocalDate? = null,
    val parentId: UUID? = null,
    val relation: ContractRelation = ContractRelation.ORIGINAL,
    val extra: Map<String, String> = emptyMap(),
)

data class ContractStatusRequest(val version: Long, val status: ContractStatus, val reason: String)

data class SignerRequest(val role: SignerRole, val fullName: String, val idNumber: String, val email: String? = null) {
    fun toCommand() = SignerCommand(role, fullName, idNumber, email)
}

data class SignatureRequestBody(
    val documentId: UUID,
    val contractId: UUID? = null,
    val signers: List<SignerRequest>,
    val sequential: Boolean = true,
    val validDays: Int = 15,
)

data class RejectSignatureRequest(val reason: String)
