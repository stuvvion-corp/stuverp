package org.stuvvion.stuverp.application.rest.hr

import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.service.hr.payroll.IessBatchCommand
import org.stuvvion.stuverp.core.service.hr.payroll.IessBatchService
import org.stuvvion.stuverp.core.service.hr.payroll.IessMovement
import org.stuvvion.stuverp.core.service.hr.payroll.PayrollService
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.util.UUID

/** Nómina: parámetros legales, tabla de IR, configuración por colaborador, novedades, cálculo/aprobación del rol y roles de pago. */
@RestController
@RequestMapping("/api/v1/hr/payroll")
class PayrollController(private val service: PayrollService, private val iess: IessBatchService) {

    @GetMapping("/parameters")
    suspend fun parameters() = service.parameters()

    @GetMapping("/parameters/effective")
    suspend fun effective(@RequestParam period: String) = service.effectiveParameters(period(period))

    @PostMapping("/parameters") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addParameter(@RequestBody req: PayrollParameterRequest) = service.addParameter(req.key, req.effectiveFrom, req.value, req.legalReference)

    @GetMapping("/tax-tables/{year}")
    suspend fun taxTable(@PathVariable year: Int) = service.taxTable(year)

    @PutMapping("/tax-tables/{year}")
    suspend fun setTaxTable(@PathVariable year: Int, @RequestBody rows: List<TaxBracketRequest>) = service.setTaxTable(year, rows.map { it.toCommand() })

    @GetMapping("/employees/{id}/settings")
    suspend fun settings(@PathVariable id: UUID) = service.settings(id)

    @PutMapping("/employees/{id}/settings")
    suspend fun updateSettings(@PathVariable id: UUID, @RequestBody req: PayrollSettingsRequest) = service.updateSettings(id, req.version, req.toCommand())

    @GetMapping("/items")
    suspend fun items(@RequestParam period: String, @RequestParam(required = false) employeeId: UUID?) = service.items(period(period), employeeId)

    @PostMapping("/employees/{id}/items") @ResponseStatus(HttpStatus.CREATED)
    suspend fun addItem(@PathVariable id: UUID, @RequestBody req: PayrollItemRequest) = service.addItem(id, period(req.period), req.toCommand())

    @DeleteMapping("/items/{itemId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun removeItem(@PathVariable itemId: UUID) = service.removeItem(itemId)

    @GetMapping("/runs")
    suspend fun runs(@RequestParam year: Int) = service.runs(year)

    @PostMapping("/runs/{period}/calculate")
    suspend fun calculate(@PathVariable period: String) = service.calculate(period(period))

    @PostMapping("/runs/{id}/approve")
    suspend fun approve(@PathVariable id: UUID, @RequestBody req: PayrollApproveRequest) = service.approve(id, req.version)

    @GetMapping("/runs/{id}/lines")
    suspend fun lines(@PathVariable id: UUID) = service.lines(id)

    @GetMapping("/employees/{id}/payslips")
    suspend fun payslips(@PathVariable id: UUID) = service.employeePayslips(id)

    @GetMapping("/me/payslips")
    suspend fun myPayslips() = service.myPayslips()

    /** Archivo plano de novedades para la carga batch del IESS. */
    @PostMapping("/iess/{movement}")
    suspend fun iessBatch(@PathVariable movement: IessMovement, @RequestParam period: String, @RequestBody cmd: IessBatchCommand) =
        iess.generate(movement, period(period), cmd)

    private fun period(raw: String): YearMonth = try { YearMonth.parse(raw) } catch (e: DateTimeParseException) {
        throw HrValidationException("period debe tener formato AAAA-MM")
    }
}
