package org.stuvvion.stuverp.application.rest.org

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.stuverp.core.service.companysetup.CompanySetupService

@RestController @RequestMapping("/api/v1/org/company-setup")
class CompanySetupController(private val svc: CompanySetupService) {
    @GetMapping("/ruc/{ruc}") suspend fun preview(@PathVariable ruc: String) = svc.preview(ruc)
}
