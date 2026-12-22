package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.bank.StatementStatus
import org.stuvvion.stuverp.core.service.bank.BankService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class BankAccountRequest(
    @field:NotBlank @field:Size(max = 150) val name: String, @field:NotBlank @field:Size(max = 100) val bankName: String,
    @field:NotBlank @field:Size(min = 4, max = 30) val accountNumber: String, @field:Pattern(regexp = "^[A-Z]{3}$") val currency: String = "USD",
    @field:NotBlank @field:Size(max = 30) val glAccountCode: String, @field:Digits(integer = 16, fraction = 2) val openingBalance: BigDecimal = BigDecimal.ZERO,
    /** Fecha a la que el banco tenía [openingBalance]; el extracto empieza después. */
    @field:NotNull val openingDate: LocalDate,
)
data class CsvStatementRequest(@field:NotBlank @field:Size(max = 1_000_000) val csv: String)
data class MatchRequest(@field:NotNull val glLineId: UUID)
data class IgnoreRequest(@field:NotBlank @field:Size(max = 300) val note: String)
data class PostMatchRequest(@field:NotBlank @field:Size(max = 30) val counterAccountCode: String, @field:Size(max = 500) val description: String? = null)

/** Bancos y conciliación (solo OWNER). El número de cuenta completo nunca se almacena ni se devuelve. */
@RestController
@RequestMapping("/api/v1/bank")
class BankController(private val bank: BankService) {
    @GetMapping("/accounts") suspend fun accounts() = bank.accounts()
    @PostMapping("/accounts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@Valid @RequestBody r: BankAccountRequest) = bank.createAccount(r.name, r.bankName, r.accountNumber, r.currency, r.glAccountCode, r.openingBalance, r.openingDate)

    @PostMapping("/accounts/{id}/statement") suspend fun import(@PathVariable id: UUID, @Valid @RequestBody r: CsvStatementRequest) = bank.importCsv(id, r.csv)
    @GetMapping("/accounts/{id}/lines")
    suspend fun lines(@PathVariable id: UUID, @RequestParam(required = false) status: StatementStatus?, @RequestParam(defaultValue = "100") limit: Int, @RequestParam(defaultValue = "0") offset: Int) =
        bank.lines(id, status, limit, offset)
    @PostMapping("/accounts/{id}/auto-match")
    suspend fun autoMatch(@PathVariable id: UUID, @RequestParam(defaultValue = "5") toleranceDays: Long) = mapOf("matched" to bank.autoMatch(id, toleranceDays))
    @GetMapping("/accounts/{id}/reconciliation")
    suspend fun reconciliation(@PathVariable id: UUID, @RequestParam asOf: LocalDate) =
        bank.reconciliation(id, asOf).let { mapOf("asOf" to it.asOf, "bankBalance" to it.bankBalance, "bookBalance" to it.bookBalance, "difference" to it.difference,
            "reconciled" to it.reconciled, "complete" to it.complete, "unmatchedBank" to it.unmatchedBank, "unmatchedBook" to it.unmatchedBook) }

    @PutMapping("/lines/{id}/match") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun match(@PathVariable id: UUID, @Valid @RequestBody r: MatchRequest) = bank.match(id, r.glLineId)
    @DeleteMapping("/lines/{id}/match") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun unmatch(@PathVariable id: UUID) = bank.unmatch(id)
    @PutMapping("/lines/{id}/ignore") @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun ignore(@PathVariable id: UUID, @Valid @RequestBody r: IgnoreRequest) = bank.ignore(id, r.note)
    @PostMapping("/lines/{id}/post") @ResponseStatus(HttpStatus.CREATED)
    suspend fun post(@PathVariable id: UUID, @Valid @RequestBody r: PostMatchRequest) = mapOf("entryId" to bank.postAndMatch(id, r.counterAccountCode, r.description))
}
