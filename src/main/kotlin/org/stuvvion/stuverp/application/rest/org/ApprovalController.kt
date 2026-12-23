package org.stuvvion.stuverp.application.rest.org

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.approval.ApprovalStatus
import org.stuvvion.stuverp.core.service.approval.ApprovalService
import java.math.BigDecimal
import java.util.UUID

data class ApprovalRuleRequest(@field:NotBlank @field:Size(max = 40) val documentType: String, @field:Min(1) @field:Max(5) val step: Int,
    @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 16, fraction = 2) val minAmount: BigDecimal, @field:NotBlank @field:Size(max = 30) val approverRole: String)
data class SubmitApprovalRequest(@field:NotBlank @field:Size(max = 40) val documentType: String, @field:NotNull val documentId: UUID,
    @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 16, fraction = 2) val amount: BigDecimal, @field:NotBlank @field:Size(max = 300) val description: String)
data class DecisionRequest(@field:Size(max = 500) val comment: String? = null)

@RestController @RequestMapping("/api/v1/approvals")
class ApprovalController(private val svc: ApprovalService) {
    @PutMapping("/rules") suspend fun setRule(@Valid @RequestBody r: ApprovalRuleRequest) = svc.setRule(r.documentType, r.step, r.minAmount, r.approverRole)
    @GetMapping("/rules") suspend fun rules(@RequestParam(required = false) documentType: String?) = svc.rules(documentType)
    @DeleteMapping("/rules/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun deleteRule(@PathVariable id: UUID) = svc.deleteRule(id)
    @PostMapping @ResponseStatus(HttpStatus.CREATED) suspend fun submit(@Valid @RequestBody r: SubmitApprovalRequest) = svc.submit(r.documentType, r.documentId, r.amount, r.description)
    @GetMapping suspend fun list(@RequestParam(required = false) status: ApprovalStatus?, @RequestParam(required = false) documentType: String?) = svc.list(status, documentType)
    @GetMapping("/inbox") suspend fun inbox() = svc.myInbox()
    @GetMapping("/{id}") suspend fun get(@PathVariable id: UUID) = svc.get(id)
    @GetMapping("/document/{documentType}/{documentId}") suspend fun statusOf(@PathVariable documentType: String, @PathVariable documentId: UUID) = svc.statusOf(documentType, documentId)
    @PostMapping("/{id}/approve") suspend fun approve(@PathVariable id: UUID, @Valid @RequestBody(required = false) r: DecisionRequest?) = svc.approve(id, r?.comment)
    @PostMapping("/{id}/reject") suspend fun reject(@PathVariable id: UUID, @Valid @RequestBody r: DecisionRequest) = svc.reject(id, r.comment)
    @PostMapping("/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
}
