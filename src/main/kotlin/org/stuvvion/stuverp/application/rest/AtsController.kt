package org.stuvvion.stuverp.application.rest

import com.fasterxml.jackson.dataformat.xml.XmlMapper
import kotlinx.coroutines.reactor.awaitSingleOrNull
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import org.stuvvion.stuverp.core.service.tax.AtsGeneratorService
import reactor.core.publisher.Mono

@RestController
@RequestMapping("/api/v1/tax")
class AtsController(
    private val atsService: AtsGeneratorService
) {
    private val xmlMapper = XmlMapper()

    @GetMapping("/ats/{year}/{month}", produces = [MediaType.APPLICATION_XML_VALUE])
    suspend fun generateAtsXml(
        @PathVariable year: Int,
        @PathVariable month: Int,
        @RequestParam(required = true) ruc: String,
        @RequestParam(required = true) name: String
    ): ResponseEntity<String> {
        val tenantId = Mono.deferContextual { ctx ->
            val id = TenantContextHolder.getTenantId(ctx)
            if (id != null) Mono.just(id) else Mono.error(IllegalStateException("Tenant not found"))
        }.awaitSingleOrNull() ?: throw IllegalStateException("Tenant ID resolved as null")

        val ats = atsService.generateAts(tenantId, ruc, name, year, month)
        val xml = xmlMapper.writeValueAsString(ats)

        return ResponseEntity.ok()
            .header("Content-Disposition", "attachment; filename=ATS-$year-$month.xml")
            .body(xml)
    }
}