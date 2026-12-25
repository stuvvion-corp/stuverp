package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.*
import org.springframework.web.server.ServerWebInputException
import org.stuvvion.stuverp.core.enums.type.AccountType
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.gl.PostEntryCommand
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class GlAccountRequest(
    @field:NotBlank @field:Size(max = 30) val code: String, @field:NotBlank @field:Size(max = 200) val name: String,
    @field:NotNull val type: AccountType, val postable: Boolean = true,
)
data class GlLineRequest(
    @field:NotNull val accountId: UUID, @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 16, fraction = 2) val debit: BigDecimal,
    @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 16, fraction = 2) val credit: BigDecimal,
    @field:Size(max = 300) val description: String? = null, val costCenterId: UUID? = null,
)
data class GlEntryRequest(
    @field:NotNull val date: LocalDate, @field:NotBlank @field:Size(max = 500) val description: String,
    @field:Size(min = 2, max = 500) @field:Valid val lines: List<GlLineRequest>,
    @field:Pattern(regexp = "^[A-Za-z0-9_]{1,30}$") val source: String = "MANUAL", @field:Size(max = 100) val sourceRef: String? = null,
)
data class GlReverseRequest(@field:NotNull val date: LocalDate, @field:NotBlank @field:Size(max = 300) val reason: String)
data class GlSeedResult(val created: Int)

@RestController
@RequestMapping("/api/v1/gl")
class GlController(private val gl: GlService) {
    @PostMapping("/accounts/seed") suspend fun seed() = GlSeedResult(gl.seedChart())
    @GetMapping("/accounts") suspend fun accounts(@RequestParam(defaultValue = "false") includeInactive: Boolean) = gl.accounts(includeInactive)
    @PostMapping("/accounts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun createAccount(@Valid @RequestBody r: GlAccountRequest) = gl.createAccount(r.code, r.name, r.type, r.postable)
    @GetMapping("/accounts/{code}/ledger")
    suspend fun ledger(@PathVariable code: String, @RequestParam from: LocalDate, @RequestParam to: LocalDate) =
        gl.ledger(code, from, to).let { (a, lines) -> mapOf("account" to a, "lines" to lines) }

    @PostMapping("/entries") @ResponseStatus(HttpStatus.CREATED)
    suspend fun post(@Valid @RequestBody r: GlEntryRequest) =
        gl.post(PostEntryCommand(r.date, r.description, r.lines.map { JournalLine(it.accountId, it.debit, it.credit, it.description, it.costCenterId) }, r.source, r.sourceRef))
    @GetMapping("/entries")
    suspend fun entries(@RequestParam from: LocalDate, @RequestParam to: LocalDate, @RequestParam(defaultValue = "50") limit: Int, @RequestParam(defaultValue = "0") offset: Int) =
        gl.entries(from, to, limit, offset)
    @GetMapping("/entries/{id}") suspend fun entry(@PathVariable id: UUID) = gl.entry(id)
    @PostMapping("/entries/{id}/reverse") @ResponseStatus(HttpStatus.CREATED)
    suspend fun reverse(@PathVariable id: UUID, @Valid @RequestBody r: GlReverseRequest) = gl.reverse(id, r.date, r.reason)

    @PutMapping("/periods/{year}/{month}/close") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun close(@PathVariable year: Int, @PathVariable month: Int) = gl.closePeriod(year, month)
    @PutMapping("/periods/{year}/{month}/reopen") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun reopen(@PathVariable year: Int, @PathVariable month: Int) = gl.reopenPeriod(year, month)

    @PostMapping("/years/{year}/close") @ResponseStatus(HttpStatus.CREATED)
    suspend fun closeYear(@PathVariable year: Int) = gl.closeYear(year)

    @GetMapping("/reports/trial-balance")
    suspend fun trialBalance(@RequestParam(required = false) from: LocalDate?, @RequestParam to: LocalDate) =
        gl.trialBalance(from, to).let { mapOf("from" to it.from, "to" to it.to, "rows" to it.rows, "totalDebit" to it.totalDebit, "totalCredit" to it.totalCredit, "balanced" to it.balanced) }
    @GetMapping("/reports/balance-sheet")
    suspend fun balanceSheet(@RequestParam date: LocalDate) =
        gl.balanceSheet(date).let { mapOf("date" to it.date, "assets" to it.assets, "liabilities" to it.liabilities, "equity" to it.equity, "currentResult" to it.currentResult, "balanced" to it.balanced) }
    @GetMapping("/reports/income-statement")
    suspend fun incomeStatement(@RequestParam from: LocalDate, @RequestParam to: LocalDate) =
        gl.incomeStatement(from, to).let { mapOf("from" to it.from, "to" to it.to, "revenue" to it.revenue, "expenses" to it.expenses, "netIncome" to it.netIncome) }
}

/** Errores de contabilidad con estados precisos; sin trazas ni datos sensibles. */
@RestControllerAdvice(basePackageClasses = [GlController::class, org.stuvvion.stuverp.application.rest.org.LegalEntityController::class, org.stuvvion.stuverp.application.rest.sales.SalesOrderController::class,
    org.stuvvion.stuverp.application.rest.manufacturing.ManufacturingController::class, org.stuvvion.stuverp.application.rest.command.CommandCenterController::class])
@Order(Ordered.HIGHEST_PRECEDENCE)
class GlExceptionHandler {
    @ExceptionHandler(GlException::class)
    fun handle(ex: GlException): ResponseEntity<Map<String, String>> = when (ex) {
        is GlForbiddenException -> body(HttpStatus.FORBIDDEN, ex.message)
        is GlNotFoundException -> body(HttpStatus.NOT_FOUND, ex.message)
        is GlConflictException -> body(HttpStatus.CONFLICT, ex.message)
        is GlValidationException -> body(HttpStatus.UNPROCESSABLE_CONTENT, ex.message)
    }
    @ExceptionHandler(DataIntegrityViolationException::class)
    fun integrity(ex: DataIntegrityViolationException): ResponseEntity<Map<String, String>> {
        // Las reglas de entidad legal (db/security) se reportan como validación, con su propio mensaje.
        val entity = ex.mostSpecificCause.message?.takeIf { "entidad legal" in it }
        return if (entity != null) body(HttpStatus.UNPROCESSABLE_CONTENT, entity)
        else body(HttpStatus.CONFLICT, "Conflicto de integridad: el registro ya existe o viola una restricción")
    }
    @ExceptionHandler(ServerWebInputException::class)
    fun input(ex: ServerWebInputException) = body(HttpStatus.BAD_REQUEST, "Solicitud inválida: revise el formato y los valores enviados")
    private fun body(s: HttpStatus, m: String?) = ResponseEntity.status(s).body(mapOf("error" to s.reasonPhrase, "message" to (m ?: s.reasonPhrase)))
}
