package org.stuvvion.stuverp.application.rest.gl

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.stuverp.core.model.observability.ObservabilityPeriod
import org.stuvvion.stuverp.core.service.observability.ObservabilityService

/** `period`: `24h`, `7d` (por defecto) o `30d`. `minStatus`: 400 = solo errores, 500 = solo errores del servidor. Solo OWNER. */
@RestController
@RequestMapping("/api/v1/observability")
class ObservabilityController(private val service: ObservabilityService) {
    @GetMapping("/overview")
    suspend fun overview(@RequestParam(required = false) period: String?) = service.overview(ObservabilityPeriod.of(period))

    @GetMapping("/requests")
    suspend fun requests(
        @RequestParam(required = false) period: String?, @RequestParam(defaultValue = "0") minStatus: Int,
        @RequestParam(required = false) before: Long?, @RequestParam(defaultValue = "50") limit: Int,
    ) = service.requests(ObservabilityPeriod.of(period), minStatus, before, limit)
}
