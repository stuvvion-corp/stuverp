package org.stuvvion.stuverp.application.rest.hr

import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.stuvvion.stuverp.core.service.hr.analytics.HrDashboardService

/** Dashboard ejecutivo de RR. HH.: cada bloque aparece solo si el usuario tiene el permiso del módulo de origen. */
@RestController
@RequestMapping("/api/v1/hr/dashboard")
class HrDashboardController(private val service: HrDashboardService) {
    @GetMapping suspend fun dashboard(@RequestParam(required = false) year: Int?, @RequestParam(defaultValue = "30") expiryDays: Int) = service.dashboard(year, expiryDays)
}
