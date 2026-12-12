package org.stuvvion.stuverp.core.model.hr.contract

import org.stuvvion.stuverp.core.model.hr.employee.DocumentCategory
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class TemplateKind(val category: DocumentCategory) {
    CONTRACT(DocumentCategory.CONTRACT),
    ADDENDUM(DocumentCategory.ANNEX),
    CONFIDENTIALITY(DocumentCategory.ANNEX),
    ACT(DocumentCategory.OTHER),
    AUTHORIZATION(DocumentCategory.OTHER),
    AGREEMENT(DocumentCategory.OTHER),
    INSTITUTIONAL(DocumentCategory.OTHER),
}

/** Plantilla XHTML con variables `{{nombre}}` de una lista cerrada. Inmutable: cada edición es una versión nueva. */
data class DocumentTemplate(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val version: Int,
    val name: String,
    val kind: TemplateKind,
    val body: String,
    val active: Boolean,
    val createdBy: UUID,
    val createdAt: Instant,
)

enum class ContractRelation { ORIGINAL, ADDENDUM, RENEWAL }

enum class ContractStatus { DRAFT, IN_SIGNATURE, SIGNED, TERMINATED, CANCELLED }

data class Contract(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val parentId: UUID?,
    val relation: ContractRelation,
    val contractType: String,
    val templateId: UUID,
    val documentId: UUID,
    val startDate: LocalDate,
    val endDate: LocalDate?,
    val status: ContractStatus,
    val statusReason: String?,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "contractId" to id.toString(), "relation" to relation.name, "contractType" to contractType, "documentId" to documentId.toString(),
        "startDate" to startDate.toString(), "endDate" to endDate?.toString(), "status" to status.name, "statusReason" to statusReason, "version" to version,
    )
}

/** Proveedor de firma. UPLOAD: el firmante firma con su certificado y se carga el PDF firmado, que se verifica criptográficamente. */
enum class SignatureProvider { UPLOAD }

enum class SignatureStatus { PENDING, COMPLETED, REJECTED, EXPIRED, CANCELLED }

data class SignatureRequest(
    val id: UUID,
    val tenantId: UUID,
    val employeeId: UUID,
    val documentId: UUID,
    /** Versión sin firmar sobre la que se firma. */
    val baseVersion: Int,
    /** Última versión aceptada (crece con cada firma verificada). */
    val currentVersion: Int,
    val contractId: UUID?,
    val provider: SignatureProvider,
    val sequential: Boolean,
    val status: SignatureStatus,
    val expiresAt: Instant,
    val statusReason: String?,
    val createdBy: UUID,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
)

enum class SignerRole { EMPLOYEE, EMPLOYER, WITNESS, OTHER }

enum class SignerStatus { PENDING, SIGNED, REJECTED }

data class Signer(
    val id: UUID,
    val tenantId: UUID,
    val requestId: UUID,
    val order: Int,
    val role: SignerRole,
    val fullName: String,
    val idNumber: String,
    val email: String?,
    val status: SignerStatus,
    val signedAt: Instant?,
    val signedVersion: Int?,
    /** Evidencia de la verificación: certificado, emisor, hora de firma, rangos y resumen del archivo. */
    val evidence: Map<String, String?>?,
    val reason: String?,
)

/** Resultado de verificar una firma PDF concreta. */
data class SignatureCheck(
    val subject: String,
    val issuer: String,
    val serialNumber: String,
    val notBefore: Instant,
    val notAfter: Instant,
    val signingTime: Instant?,
    val digestAlgorithm: String,
    val coversWholeDocument: Boolean,
    val integrityValid: Boolean,
    val certificateValidAtSigning: Boolean,
    val chainTrusted: Boolean,
    val identityValues: Set<String>,
    val problems: List<String>,
)

data class PdfVerification(val signatures: List<SignatureCheck>, val sha256: String)
