package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.codec.multipart.FilePart
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.service.hr.contract.ContractService
import java.util.UUID

/** Plantillas, generación documental, contratos/adendas y firma electrónica verificada (RR. HH. §4.4). */
@RestController
@RequestMapping("/api/v1/hr")
class ContractController(private val service: ContractService) {

    // Plantillas
    @GetMapping("/document-templates")
    suspend fun templates(@RequestParam(defaultValue = "false") includeInactive: Boolean) = service.templates(includeInactive)

    @GetMapping("/document-templates/variables")
    fun variables() = service.variables().sorted()

    @PostMapping("/document-templates") @ResponseStatus(HttpStatus.CREATED)
    suspend fun saveTemplate(@RequestBody r: TemplateRequest) = service.saveTemplate(r.code, r.name, r.kind, r.body)

    @PostMapping("/document-templates/{code}/activate") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun activate(@PathVariable code: String) = service.setTemplateActive(code, true)

    @PostMapping("/document-templates/{code}/deactivate") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun deactivate(@PathVariable code: String) = service.setTemplateActive(code, false)

    // Generación y contratos
    @PostMapping("/employees/{employeeId}/generated-documents") @ResponseStatus(HttpStatus.CREATED)
    suspend fun generate(@PathVariable employeeId: UUID, @RequestBody r: GenerateDocumentRequest) =
        service.generate(employeeId, r.templateId, r.title, r.extra)

    @GetMapping("/employees/{employeeId}/contracts")
    suspend fun contracts(@PathVariable employeeId: UUID) = service.contracts(employeeId)

    @PostMapping("/employees/{employeeId}/contracts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createContract(@PathVariable employeeId: UUID, @RequestBody r: ContractRequest) =
        service.createContract(employeeId, r.templateId, r.contractType, r.startDate, r.endDate, r.parentId, r.relation, r.extra)

    @GetMapping("/contracts/expiring")
    suspend fun expiring(@RequestParam(defaultValue = "30") days: Int) = service.expiring(days)

    @PostMapping("/contracts/{contractId}/status")
    suspend fun changeStatus(@PathVariable contractId: UUID, @RequestBody r: ContractStatusRequest) =
        service.changeStatus(contractId, r.version, r.status, r.reason)

    // Firma
    @PostMapping("/employees/{employeeId}/signature-requests") @ResponseStatus(HttpStatus.CREATED)
    suspend fun requestSignatures(@PathVariable employeeId: UUID, @RequestBody r: SignatureRequestBody) =
        service.requestSignatures(employeeId, r.documentId, r.contractId, r.signers.map { it.toCommand() }, r.sequential, r.validDays)

    @GetMapping("/employees/{employeeId}/signature-requests")
    suspend fun signatureRequests(@PathVariable employeeId: UUID) = service.signatureRequests(employeeId)

    @GetMapping("/signature-requests/{requestId}")
    suspend fun signatureRequest(@PathVariable requestId: UUID) = service.signatureRequest(requestId)

    /** PDF firmado por el firmante (multipart `file`); se verifica antes de aceptarlo. */
    @PostMapping("/signature-requests/{requestId}/signers/{signerId}/signed", consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    suspend fun submitSigned(@PathVariable requestId: UUID, @PathVariable signerId: UUID, @RequestPart("file") file: FilePart) =
        service.submitSigned(requestId, signerId, readUpload(file))

    @PostMapping("/signature-requests/{requestId}/signers/{signerId}/reject")
    suspend fun reject(@PathVariable requestId: UUID, @PathVariable signerId: UUID, @RequestBody r: RejectSignatureRequest) =
        service.rejectSignature(requestId, signerId, r.reason)
}
