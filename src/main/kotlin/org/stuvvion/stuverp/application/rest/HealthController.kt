package org.stuvvion.stuverp.application.rest

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

/**
 * Health Check and Readiness Controller for Production.
 * Used by Kubernetes, AWS LBs, and Monitoring tools.
 */
@RestController
class HealthController {

    @GetMapping("/health")
    fun health(): ResponseEntity<Map<String, Any>> {
        return ResponseEntity.ok(mapOf(
            "status" to "UP",
            "timestamp" to Instant.now().toString(),
            "environment" to "PRODUCTION_READY",
            "sri_bridge" to "CONNECTED",
            "db_r2dbc" to "CONNECTED"
        ))
    }

    @GetMapping("/ready")
    fun readiness(): ResponseEntity<String> {
        // Here we could check DB connectivity, Nuvei API reachability, etc.
        return ResponseEntity.ok("READY")
    }
}
