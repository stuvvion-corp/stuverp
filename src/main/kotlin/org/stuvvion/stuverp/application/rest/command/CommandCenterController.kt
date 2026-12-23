package org.stuvvion.stuverp.application.rest.command

import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.command.CommandCenterService
import org.stuvvion.stuverp.core.service.importing.BulkImportService
import org.stuvvion.stuverp.core.service.importing.BulkType
import java.time.LocalDate

@RestController @RequestMapping("/api/v1/command-center")
class CommandCenterController(private val svc: CommandCenterService) {
    @GetMapping suspend fun today() = svc.today()
}

data class BulkCsvRequest(@field:NotBlank @field:Size(max = 2_000_000) val csv: String, val date: LocalDate? = null, @field:Pattern(regexp = "^[0-9.]{1,20}$") val offsetAccount: String? = null)

@RestController @RequestMapping("/api/v1/intake/bulk")
class BulkImportController(private val svc: BulkImportService) {
    @PostMapping("/{type}") suspend fun import(@PathVariable type: BulkType, @Valid @RequestBody r: BulkCsvRequest) = svc.import(type, r.csv, r.date, r.offsetAccount)
}
