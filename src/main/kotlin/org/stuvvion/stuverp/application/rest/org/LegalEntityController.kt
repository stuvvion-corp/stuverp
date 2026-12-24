package org.stuvvion.stuverp.application.rest.org

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.org.LegalEntityService
import java.util.UUID

data class LegalEntityRequest(@field:NotBlank @field:Size(max = 20) val code: String, @field:NotBlank @field:Size(max = 200) val legalName: String,
    @field:NotBlank @field:Size(max = 20) val taxId: String, @field:NotBlank @field:Size(max = 2) val countryCode: String,
    @field:NotBlank @field:Size(max = 3) val currency: String, val parentId: UUID? = null)
data class BranchRequest(@field:NotBlank @field:Size(max = 20) val code: String, @field:NotBlank @field:Size(max = 200) val name: String)
data class ActiveRequest(val active: Boolean)

@RestController @RequestMapping("/api/v1/org/entities")
class LegalEntityController(private val svc: LegalEntityService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED) suspend fun create(@Valid @RequestBody r: LegalEntityRequest) =
        svc.createEntity(r.code, r.legalName, r.taxId, r.countryCode, r.currency, r.parentId)
    @GetMapping suspend fun list() = svc.entities()
    @GetMapping("/selectable") suspend fun selectable() = svc.selectable()
    @PutMapping("/{id}/active") suspend fun active(@PathVariable id: UUID, @RequestBody r: ActiveRequest) = svc.setActive(id, r.active)
    @PostMapping("/{id}/branches") @ResponseStatus(HttpStatus.CREATED) suspend fun branch(@PathVariable id: UUID, @Valid @RequestBody r: BranchRequest) = svc.createBranch(id, r.code, r.name)
    @GetMapping("/{id}/branches") suspend fun branches(@PathVariable id: UUID) = svc.branches(id)
}
