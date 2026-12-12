package org.stuvvion.stuverp.core.service.hr.contract

import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.access.HrActor
import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.contract.*
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord
import org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.port.output.hr.*
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.event
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService.Companion.now
import org.stuvvion.stuverp.core.service.hr.attendance.AttendanceService.Companion.DEFAULT_ZONE
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService
import org.stuvvion.stuverp.core.service.hr.employee.UploadedFile
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.normalizeCode
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.optionalText
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService.Companion.requireName
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

data class SignerCommand(val role: SignerRole, val fullName: String, val idNumber: String, val email: String?)

data class GeneratedDocument(val documentId: UUID, val version: Int, val sha256: String)

/** Solicitud con sus firmantes. */
data class SignatureRequestView(val request: SignatureRequest, val signers: List<Signer>)

/**
 * Gestión contractual (sección 4.4): plantillas versionadas, generación de documentos PDF del expediente, contratos con adendas y
 * renovaciones, solicitudes de firma múltiples (secuenciales o paralelas) con vencimiento, y aceptación de cada firma solo tras
 * verificarla criptográficamente: integridad, cobertura total del archivo, conservación del documento previo (firma incremental),
 * vigencia y cadena del certificado, e identidad del firmante (su identificación en el certificado). Una respuesta de un proveedor
 * no basta para dar una firma por válida.
 */
@Service
class ContractService(
    private val access: HrAccessService,
    private val employees: EmployeeFileRepositoryPort,
    private val org: OrgStructureRepositoryPort,
    private val repo: HrContractRepositoryPort,
    private val documents: EmployeeDocumentService,
    private val renderer: PdfRendererPort,
    private val verifier: PdfSignatureVerifierPort,
    private val audit: HrAuditPort,
    private val uow: HrUnitOfWork,
) {

    // ---------------- Plantillas ----------------

    /** Crea la versión 1, o la siguiente versión si el código ya existe. Se valida generando un PDF de prueba. */
    suspend fun saveTemplate(code: String, name: String, kind: TemplateKind, body: String): DocumentTemplate {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val c = normalizeCode(code)
        TemplateRenderer.validate(body)
        renderer.render(TemplateRenderer.render(body, sampleValues(body)))
        return uow.inTransaction {
            val prev = repo.latestTemplate(actor.tenantId, c)
            if (prev != null && prev.kind != kind) throw HrValidationException("El tipo de la plantilla $c no puede cambiar (${prev.kind})")
            val t = DocumentTemplate(UUID.randomUUID(), actor.tenantId, c, (prev?.version ?: 0) + 1, requireName(name, "name"), kind, body, true, actor.userId, now())
            repo.insertTemplate(t)
            audit.record(event(actor, "TEMPLATE_SAVED", t.id, null, mapOf("code" to c, "version" to t.version, "kind" to kind.name,
                "variables" to TemplateRenderer.placeholders(body).sorted().joinToString()), ENTITY_TEMPLATE))
            t
        }
    }

    suspend fun setTemplateActive(code: String, active: Boolean) {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        uow.inTransaction {
            if (repo.setTemplateActive(actor.tenantId, normalizeCode(code), active) == 0) throw HrNotFoundException("Plantilla $code no existe")
            audit.record(event(actor, if (active) "TEMPLATE_ACTIVATED" else "TEMPLATE_DEACTIVATED", actor.tenantId, null, mapOf("code" to code), ENTITY_TEMPLATE))
        }
    }

    suspend fun templates(includeInactive: Boolean): List<DocumentTemplate> {
        val actor = access.require(HrPermission.CONTRACT_READ)
        return repo.listTemplates(actor.tenantId, includeInactive)
    }

    fun variables(): Set<String> = TemplateRenderer.VARIABLES

    // ---------------- Generación ----------------

    /** Genera un documento del expediente (acta, autorización, confidencialidad…) desde la versión vigente de una plantilla. */
    suspend fun generate(employeeId: UUID, templateId: UUID, title: String, extra: Map<String, String>): GeneratedDocument {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val (emp, t) = loadForGeneration(actor, employeeId, templateId)
        return render(actor, emp, t, title, extra, null)
    }

    // ---------------- Contratos ----------------

    suspend fun createContract(employeeId: UUID, templateId: UUID, contractType: String, startDate: LocalDate, endDate: LocalDate?,
                               parentId: UUID?, relation: ContractRelation, extra: Map<String, String>): Contract {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val type = normalizeCode(contractType)
        if (endDate != null && endDate.isBefore(startDate)) throw HrValidationException("endDate debe ser igual o posterior a startDate")
        if ((relation == ContractRelation.ORIGINAL) != (parentId == null)) throw HrValidationException("Las adendas y renovaciones requieren parentId; el original no")
        val (emp, t) = loadForGeneration(actor, employeeId, templateId)
        if (relation == ContractRelation.ADDENDUM && t.kind != TemplateKind.ADDENDUM) throw HrValidationException("Una adenda requiere una plantilla ADDENDUM")
        if (relation != ContractRelation.ADDENDUM && t.kind != TemplateKind.CONTRACT) throw HrValidationException("Un contrato requiere una plantilla CONTRACT")
        if (startDate.isBefore(emp.hireDate)) throw HrValidationException("startDate es anterior al ingreso")
        parentId?.let {
            val parent = repo.findContract(actor.tenantId, it) ?: throw HrValidationException("Contrato $it no existe")
            if (parent.employeeId != employeeId) throw HrValidationException("El contrato base pertenece a otro colaborador")
            if (parent.status != ContractStatus.SIGNED) throw HrConflictException("El contrato base no está firmado")
        }
        val contractValues = mapOf("contract.type" to type, "contract.startDate" to startDate.toString(), "contract.endDate" to (endDate?.toString() ?: ""))
        val doc = render(actor, emp, t, "${t.name} ${startDate}", extra, contractValues)
        return uow.inTransaction {
            val ts = now()
            val c = Contract(UUID.randomUUID(), actor.tenantId, employeeId, parentId, relation, type, t.id, doc.documentId, startDate, endDate,
                ContractStatus.DRAFT, null, actor.userId, 0, ts, ts)
            repo.insertContract(c)
            audit.record(event(actor, "CONTRACT_CREATED", employeeId, null, c.auditSnapshot() + ("sha256" to doc.sha256), ENTITY_EMPLOYEE))
            c
        }
    }

    suspend fun contracts(employeeId: UUID): List<Contract> {
        val actor = access.require(HrPermission.CONTRACT_READ)
        employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        return repo.contractsByEmployee(actor.tenantId, employeeId)
    }

    /** Contratos firmados con fecha de fin dentro de los próximos [days] días (renovaciones/vencimientos). */
    suspend fun expiring(days: Int): List<Contract> {
        val actor = access.require(HrPermission.CONTRACT_READ)
        if (days !in 0..365) throw HrValidationException("days debe estar entre 0 y 365")
        val today = today()
        return repo.contractsEndingBetween(actor.tenantId, today, today.plusDays(days.toLong())).filter { it.status == ContractStatus.SIGNED }
    }

    /** Cancela un borrador (o en firma, cancelando su solicitud) o termina uno firmado; siempre con motivo. */
    suspend fun changeStatus(contractId: UUID, expectedVersion: Long, target: ContractStatus, reason: String): Contract {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val why = optionalText(reason, "reason", 1000) ?: throw HrValidationException("reason es obligatorio")
        return uow.inTransaction {
            val c = repo.findContract(actor.tenantId, contractId) ?: throw HrNotFoundException("Contrato $contractId no existe")
            val allowed = when (target) {
                ContractStatus.CANCELLED -> c.status == ContractStatus.DRAFT || c.status == ContractStatus.IN_SIGNATURE
                ContractStatus.TERMINATED -> c.status == ContractStatus.SIGNED
                else -> false
            }
            if (!allowed) throw HrConflictException("Transición no permitida: ${c.status} → $target")
            if (c.status == ContractStatus.IN_SIGNATURE) repo.openRequestForDocument(actor.tenantId, c.documentId)?.let {
                repo.updateRequest(it.copy(status = SignatureStatus.CANCELLED, statusReason = why, updatedAt = now()), it.version) ?: conflict()
            }
            val saved = repo.updateContract(c.copy(status = target, statusReason = why, updatedAt = now()), expectedVersion) ?: conflict()
            audit.record(event(actor, "CONTRACT_${target.name}", c.employeeId, c.auditSnapshot(), saved.auditSnapshot(), ENTITY_EMPLOYEE))
            saved
        }
    }

    // ---------------- Firma ----------------

    /** Solicitud de firma sobre la versión vigente del documento. Para contratos, el documento debe estar en borrador. */
    suspend fun requestSignatures(employeeId: UUID, documentId: UUID, contractId: UUID?, signers: List<SignerCommand>, sequential: Boolean,
                                  validDays: Int): SignatureRequestView {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        if (signers.isEmpty() || signers.size > 10) throw HrValidationException("Entre 1 y 10 firmantes")
        if (validDays !in 1..90) throw HrValidationException("validDays debe estar entre 1 y 90")
        val clean = signers.map {
            val id = it.idNumber.trim()
            if (!ID_NUMBER.matches(id)) throw HrValidationException("Identificación de firmante inválida")
            it.copy(fullName = requireName(it.fullName, "fullName"), idNumber = id, email = optionalText(it.email, "email", 200))
        }
        if (clean.map { it.idNumber }.toSet().size != clean.size) throw HrValidationException("Firmante repetido")
        val versions = documents.versions(employeeId, documentId)
        val current = versions.maxOf { it.version }
        return uow.inTransaction {
            employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
            if (repo.openRequestForDocument(actor.tenantId, documentId) != null) throw HrConflictException("El documento ya tiene una solicitud de firma pendiente")
            val contract = contractId?.let {
                val c = repo.findContract(actor.tenantId, it) ?: throw HrValidationException("Contrato $it no existe")
                if (c.documentId != documentId || c.employeeId != employeeId) throw HrValidationException("El contrato no corresponde al documento")
                if (c.status != ContractStatus.DRAFT) throw HrConflictException("El contrato no está en borrador (${c.status})")
                c
            }
            val ts = now()
            val r = SignatureRequest(UUID.randomUUID(), actor.tenantId, employeeId, documentId, current, current, contractId, SignatureProvider.UPLOAD,
                sequential, SignatureStatus.PENDING, ts.plus(Duration.ofDays(validDays.toLong())), null, actor.userId, 0, ts, ts)
            repo.insertRequest(r)
            val list = clean.mapIndexed { i, s ->
                Signer(UUID.randomUUID(), actor.tenantId, r.id, i + 1, s.role, s.fullName, s.idNumber, s.email, SignerStatus.PENDING, null, null, null, null)
                    .also { repo.insertSigner(it) }
            }
            contract?.let { repo.updateContract(it.copy(status = ContractStatus.IN_SIGNATURE, updatedAt = ts), it.version) ?: conflict() }
            audit.record(event(actor, "SIGNATURE_REQUESTED", employeeId, null, mapOf("requestId" to r.id.toString(), "documentId" to documentId.toString(),
                "version" to current, "signers" to list.size, "sequential" to sequential), ENTITY_EMPLOYEE))
            SignatureRequestView(r, list)
        }
    }

    suspend fun signatureRequest(requestId: UUID): SignatureRequestView {
        val actor = access.require(HrPermission.CONTRACT_READ)
        val r = expireIfDue(actor, findRequest(actor, requestId))
        return SignatureRequestView(r, repo.signers(actor.tenantId, r.id))
    }

    suspend fun signatureRequests(employeeId: UUID): List<SignatureRequest> {
        val actor = access.require(HrPermission.CONTRACT_READ)
        return repo.requestsByEmployee(actor.tenantId, employeeId).map { expireIfDue(actor, it) }
    }

    /**
     * Carga el PDF firmado por [signerId] y lo acepta solo si: conserva byte a byte la versión vigente (firma incremental), agrega
     * exactamente una firma, todas las firmas son íntegras, vigentes y de CA de confianza, la nueva cubre todo el archivo y su
     * certificado contiene la identificación del firmante. Se guarda como nueva versión del documento con la evidencia.
     */
    suspend fun submitSigned(requestId: UUID, signerId: UUID, file: UploadedFile): SignatureRequestView {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val r = expireIfDue(actor, findRequest(actor, requestId))
        if (r.status != SignatureStatus.PENDING) throw HrConflictException("La solicitud no está pendiente (${r.status})")
        val signers = repo.signers(actor.tenantId, r.id)
        val signer = signers.firstOrNull { it.id == signerId } ?: throw HrNotFoundException("Firmante $signerId no existe")
        if (signer.status != SignerStatus.PENDING) throw HrConflictException("El firmante ya registró su firma o la rechazó")
        if (r.sequential && signers.filter { it.status == SignerStatus.PENDING }.minOf { it.order } != signer.order)
            throw HrConflictException("Firma secuencial: aún no es el turno de ${signer.fullName}")
        val previous = documents.download(r.employeeId, r.documentId, r.currentVersion).bytes
        if (file.bytes.size <= previous.size || !file.bytes.copyOfRange(0, previous.size).contentEquals(previous))
            throw HrValidationException("El PDF no conserva el documento enviado a firma (firma no incremental o documento alterado)")
        val v = verifier.verify(file.bytes)
        val alreadySigned = signers.count { it.status == SignerStatus.SIGNED }
        if (v.signatures.size != alreadySigned + 1) throw HrValidationException("Se esperaba exactamente una firma nueva (hay ${v.signatures.size}, previas $alreadySigned)")
        v.signatures.forEachIndexed { i, s ->
            if (s.problems.isNotEmpty() || !s.integrityValid || !s.chainTrusted || !s.certificateValidAtSigning)
                throw HrValidationException("Firma ${i + 1} inválida: ${s.problems.joinToString()}")
        }
        val newest = v.signatures.last()
        if (!newest.coversWholeDocument) throw HrValidationException("La firma nueva no cubre todo el documento (hay contenido agregado después)")
        if (newest.identityValues.none { it.contains(signer.idNumber) }) throw HrValidationException("El certificado no corresponde a la identificación del firmante")
        val stored = documents.addVersion(r.employeeId, r.documentId, r.currentVersion, file, "Firma de ${signer.fullName} (${signer.role})")
        return uow.inTransaction {
            val ts = now()
            val evidence = mapOf("subject" to newest.subject, "issuer" to newest.issuer, "serialNumber" to newest.serialNumber,
                "notBefore" to newest.notBefore.toString(), "notAfter" to newest.notAfter.toString(), "signingTime" to newest.signingTime?.toString(),
                "digestAlgorithm" to newest.digestAlgorithm, "fileSha256" to v.sha256, "storedSha256" to stored.sha256,
                "documentVersion" to stored.version.toString(), "revocationChecked" to "false")
            repo.updateSigner(signer.copy(status = SignerStatus.SIGNED, signedAt = ts, signedVersion = stored.version, evidence = evidence))
            val done = signers.count { it.status == SignerStatus.SIGNED } + 1 == signers.size
            val saved = repo.updateRequest(r.copy(currentVersion = stored.version, status = if (done) SignatureStatus.COMPLETED else r.status, updatedAt = ts), r.version)
                ?: conflict()
            if (done) r.contractId?.let { cid ->
                val c = repo.findContract(actor.tenantId, cid) ?: throw HrNotFoundException("Contrato $cid no existe")
                repo.updateContract(c.copy(status = ContractStatus.SIGNED, updatedAt = ts), c.version) ?: conflict()
                audit.record(event(actor, "CONTRACT_SIGNED", r.employeeId, c.auditSnapshot(), c.copy(status = ContractStatus.SIGNED).auditSnapshot(), ENTITY_EMPLOYEE))
            }
            audit.record(event(actor, "SIGNATURE_ACCEPTED", r.employeeId, null, mapOf("requestId" to r.id.toString(), "signerOrder" to signer.order,
                "role" to signer.role.name, "certificateSerial" to newest.serialNumber, "issuer" to newest.issuer, "fileSha256" to v.sha256), ENTITY_EMPLOYEE))
            SignatureRequestView(saved, repo.signers(actor.tenantId, r.id))
        }
    }

    /** Registra el rechazo de un firmante: la solicitud termina y el contrato vuelve a borrador. */
    suspend fun rejectSignature(requestId: UUID, signerId: UUID, reason: String): SignatureRequestView {
        val actor = access.require(HrPermission.CONTRACT_WRITE)
        val why = optionalText(reason, "reason", 1000) ?: throw HrValidationException("reason es obligatorio")
        return uow.inTransaction {
            val r = expireIfDue(actor, findRequest(actor, requestId))
            if (r.status != SignatureStatus.PENDING) throw HrConflictException("La solicitud no está pendiente (${r.status})")
            val signer = repo.signers(actor.tenantId, r.id).firstOrNull { it.id == signerId } ?: throw HrNotFoundException("Firmante $signerId no existe")
            if (signer.status != SignerStatus.PENDING) throw HrConflictException("El firmante ya no está pendiente")
            val ts = now()
            repo.updateSigner(signer.copy(status = SignerStatus.REJECTED, reason = why))
            val saved = repo.updateRequest(r.copy(status = SignatureStatus.REJECTED, statusReason = why, updatedAt = ts), r.version) ?: conflict()
            backToDraft(actor, r)
            audit.record(event(actor, "SIGNATURE_REJECTED", r.employeeId, null, mapOf("requestId" to r.id.toString(), "signerOrder" to signer.order,
                "reason" to why), ENTITY_EMPLOYEE))
            SignatureRequestView(saved, repo.signers(actor.tenantId, r.id))
        }
    }

    // ---------------- Reglas ----------------

    private suspend fun expireIfDue(actor: HrActor, r: SignatureRequest): SignatureRequest {
        if (r.status != SignatureStatus.PENDING || now().isBefore(r.expiresAt)) return r
        return uow.inTransaction {
            val saved = repo.updateRequest(r.copy(status = SignatureStatus.EXPIRED, statusReason = "Vencida", updatedAt = now()), r.version) ?: return@inTransaction r
            backToDraft(actor, r)
            audit.record(event(actor, "SIGNATURE_EXPIRED", r.employeeId, null, mapOf("requestId" to r.id.toString()), ENTITY_EMPLOYEE))
            saved
        }
    }

    private suspend fun backToDraft(actor: HrActor, r: SignatureRequest) {
        r.contractId?.let { cid ->
            val c = repo.findContract(actor.tenantId, cid) ?: return
            if (c.status == ContractStatus.IN_SIGNATURE) repo.updateContract(c.copy(status = ContractStatus.DRAFT, updatedAt = now()), c.version) ?: conflict()
        }
    }

    private suspend fun findRequest(actor: HrActor, id: UUID) = repo.findRequest(actor.tenantId, id) ?: throw HrNotFoundException("Solicitud $id no existe")

    private suspend fun loadForGeneration(actor: HrActor, employeeId: UUID, templateId: UUID): Pair<EmployeeRecord, DocumentTemplate> {
        val emp = employees.find(actor.tenantId, employeeId) ?: throw HrNotFoundException("Colaborador $employeeId no existe")
        if (emp.status == EmployeeStatus.TERMINATED) throw HrConflictException("El colaborador está desvinculado")
        val t = repo.findTemplate(actor.tenantId, templateId) ?: throw HrValidationException("Plantilla $templateId no existe")
        if (!t.active) throw HrValidationException("La plantilla ${t.code} está inactiva")
        val latest = repo.latestTemplate(actor.tenantId, t.code)
        if (latest != null && latest.version != t.version) throw HrValidationException("Use la versión vigente de ${t.code} (v${latest.version})")
        return emp to t
    }

    private suspend fun render(actor: HrActor, emp: EmployeeRecord, t: DocumentTemplate, title: String, extra: Map<String, String>,
                               contract: Map<String, String>?): GeneratedDocument {
        TemplateRenderer.validateExtra(extra)
        val values = employeeValues(actor, emp) + extra.mapKeys { "extra.${it.key}" } + (contract ?: emptyMap())
        val pdf = renderer.render(TemplateRenderer.render(t.body, values))
        val (doc, version) = documents.upload(emp.id, t.kind.category, requireName(title, "title"),
            UploadedFile("${t.code.lowercase()}-v${t.version}.pdf", "application/pdf", pdf), "Generado desde plantilla ${t.code} v${t.version}")
        audit.record(event(actor, "DOCUMENT_GENERATED", emp.id, null, mapOf("documentId" to doc.id.toString(), "template" to t.code,
            "templateVersion" to t.version, "sha256" to version.sha256), ENTITY_EMPLOYEE))
        return GeneratedDocument(doc.id, version.version, version.sha256)
    }

    private suspend fun employeeValues(actor: HrActor, e: EmployeeRecord): Map<String, String?> {
        val position = e.positionId?.let { org.findPosition(actor.tenantId, it) }
        val unit = e.orgUnitId?.let { org.findUnit(actor.tenantId, it) }
        var company = unit
        var guard = 0
        while (company != null && company.type != OrgUnitType.COMPANY && company.parentId != null && guard++ < 20) company = org.findUnit(actor.tenantId, company.parentId)
        return mapOf(
            "employee.fullName" to "${e.firstName} ${e.lastName}", "employee.firstName" to e.firstName, "employee.lastName" to e.lastName,
            "employee.idType" to e.idType.name, "employee.idNumber" to e.idNumber, "employee.email" to (e.email ?: ""), "employee.phone" to (e.phone ?: ""),
            "employee.address" to (e.address ?: ""), "employee.nationality" to (e.nationality ?: ""), "employee.birthDate" to (e.birthDate?.toString() ?: ""),
            "employee.hireDate" to e.hireDate.toString(), "employee.baseSalary" to (e.baseSalary?.setScale(2)?.toPlainString() ?: ""),
            "position.code" to (position?.code ?: ""), "position.title" to (position?.title ?: ""), "orgUnit.name" to (unit?.name ?: ""),
            "company.name" to (company?.takeIf { it.type == OrgUnitType.COMPANY }?.name ?: ""), "document.date" to today().toString(),
            "contract.type" to "", "contract.startDate" to "", "contract.endDate" to "",
        )
    }

    private fun sampleValues(body: String) = TemplateRenderer.placeholders(body).associateWith { "x" }

    private fun conflict(): Nothing = throw HrConflictException("El registro fue modificado por otro usuario; recargue y reintente")

    private fun today() = LocalDate.now(DEFAULT_ZONE)

    companion object {
        const val ENTITY_TEMPLATE = "DOCUMENT_TEMPLATE"
        const val ENTITY_EMPLOYEE = "EMPLOYEE"
        private val ID_NUMBER = Regex("[A-Za-z0-9-]{5,20}")
    }
}
