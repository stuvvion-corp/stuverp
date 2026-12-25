package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class WarehouseRequest(@field:NotBlank @field:Size(max = 20) val code: String, @field:NotBlank @field:Size(max = 150) val name: String)
data class ItemRequest(
    @field:NotBlank @field:Size(max = 40) val sku: String, @field:NotBlank @field:Size(max = 200) val name: String, @field:NotBlank @field:Size(max = 10) val unit: String,
    @field:DecimalMin("0") @field:Digits(integer = 14, fraction = 3) val minStock: BigDecimal = BigDecimal.ZERO,
    val tracking: org.stuvvion.stuverp.core.model.inventory.Tracking = org.stuvvion.stuverp.core.model.inventory.Tracking.NONE,
)
data class LotRequest(@field:NotBlank @field:Size(max = 60) val code: String, @field:NotNull @field:Positive val quantity: BigDecimal, val expiry: LocalDate? = null) {
    fun toLot() = org.stuvvion.stuverp.core.model.inventory.LotQuantity(code, quantity, expiry)
}
data class TrackingRequest(val tracking: org.stuvvion.stuverp.core.model.inventory.Tracking)
data class ReceiptRequest(
    @field:NotNull val itemId: UUID, @field:NotNull val warehouseId: UUID, @field:NotNull @field:Positive @field:Digits(integer = 14, fraction = 3) val quantity: BigDecimal,
    @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 14, fraction = 4) val unitCost: BigDecimal, @field:NotNull val date: LocalDate,
    @field:Size(max = 100) val reference: String? = null, @field:Size(max = 100) val sourceRef: String? = null,
    @field:jakarta.validation.constraints.Pattern(regexp = "^[0-9.]{1,20}$") val offsetAccountCode: String? = null,
    @field:Size(max = 500) val lots: List<@Valid LotRequest> = emptyList(),
)
data class IssueRequest(
    @field:NotNull val itemId: UUID, @field:NotNull val warehouseId: UUID, @field:NotNull @field:Positive @field:Digits(integer = 14, fraction = 3) val quantity: BigDecimal,
    @field:NotNull val date: LocalDate, @field:Size(max = 100) val reference: String? = null, @field:Size(max = 100) val sourceRef: String? = null,
    @field:Size(max = 500) val lots: List<@Valid LotRequest> = emptyList(),
)
data class TransferRequest(
    @field:NotNull val itemId: UUID, @field:NotNull val fromWarehouseId: UUID, @field:NotNull val toWarehouseId: UUID,
    @field:NotNull @field:Positive @field:Digits(integer = 14, fraction = 3) val quantity: BigDecimal, @field:NotNull val date: LocalDate,
    @field:Size(max = 100) val reference: String? = null, @field:Size(max = 100) val sourceRef: String? = null,
)
data class AdjustRequest(
    @field:NotNull val itemId: UUID, @field:NotNull val warehouseId: UUID, @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 14, fraction = 3) val countedQuantity: BigDecimal,
    @field:NotNull val date: LocalDate, @field:NotBlank @field:Size(max = 100) val reason: String, @field:DecimalMin("0") @field:Digits(integer = 14, fraction = 4) val unitCost: BigDecimal? = null,
)

/** Inventario y bodegas (solo OWNER por ahora). */
@RestController
@RequestMapping("/api/v1/inventory")
class InventoryController(private val inv: InventoryService) {
    @GetMapping("/warehouses") suspend fun warehouses() = inv.warehouses()
    @PostMapping("/warehouses") @ResponseStatus(HttpStatus.CREATED) suspend fun createWarehouse(@Valid @RequestBody r: WarehouseRequest) = inv.createWarehouse(r.code, r.name)
    @GetMapping("/items") suspend fun items(@RequestParam(defaultValue = "false") includeInactive: Boolean) = inv.items(includeInactive)
    @PostMapping("/items") @ResponseStatus(HttpStatus.CREATED) suspend fun createItem(@Valid @RequestBody r: ItemRequest) = inv.createItem(r.sku, r.name, r.unit, r.minStock, r.tracking)
    @PutMapping("/items/{id}/tracking") suspend fun tracking(@PathVariable id: UUID, @Valid @RequestBody r: TrackingRequest) = inv.setTracking(id, r.tracking)
    @GetMapping("/items/{id}/lots") suspend fun lots(@PathVariable id: UUID, @RequestParam(required = false) warehouseId: UUID?) = inv.lotBalances(id, warehouseId)
    @GetMapping("/lots/expiring") suspend fun expiring(@RequestParam(defaultValue = "30") days: Int) = inv.expiringLots(days)
    @GetMapping("/lots/{id}/trace") suspend fun trace(@PathVariable id: UUID) = inv.lotTrace(id)

    @PostMapping("/receipts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun receive(@Valid @RequestBody r: ReceiptRequest) = inv.receive(r.itemId, r.warehouseId, r.quantity, r.unitCost, r.date, r.reference, "MANUAL", r.sourceRef, r.offsetAccountCode, r.lots.map { it.toLot() })
    @PostMapping("/issues") @ResponseStatus(HttpStatus.CREATED)
    suspend fun issue(@Valid @RequestBody r: IssueRequest) = inv.issue(r.itemId, r.warehouseId, r.quantity, r.date, r.reference, "MANUAL", r.sourceRef, r.lots.map { it.toLot() })
    @PostMapping("/transfers") @ResponseStatus(HttpStatus.CREATED)
    suspend fun transfer(@Valid @RequestBody r: TransferRequest) = inv.transfer(r.itemId, r.fromWarehouseId, r.toWarehouseId, r.quantity, r.date, r.reference, r.sourceRef).let { mapOf("out" to it.first, "in" to it.second) }
    @PostMapping("/adjustments")
    suspend fun adjust(@Valid @RequestBody r: AdjustRequest) = mapOf("movement" to inv.adjustToCount(r.itemId, r.warehouseId, r.countedQuantity, r.date, r.reason, r.unitCost))

    @GetMapping("/stock") suspend fun stock(@RequestParam(required = false) itemId: UUID?, @RequestParam(required = false) warehouseId: UUID?) = inv.stock(itemId, warehouseId)
    @GetMapping("/stock/low") suspend fun low() = inv.lowStock()
    @GetMapping("/valuation") suspend fun valuation() = inv.valuation()
    @GetMapping("/items/{id}/kardex")
    suspend fun kardex(@PathVariable id: UUID, @RequestParam(required = false) warehouseId: UUID?, @RequestParam from: LocalDate, @RequestParam to: LocalDate) = inv.kardex(id, warehouseId, from, to)
}

data class ErpGrantRequest(@field:NotNull val userId: UUID, @field:NotNull val role: org.stuvvion.stuverp.core.model.erp.ErpRole)

/** Administración de roles de contabilidad, bancos e inventario (solo OWNER). */
@RestController
@RequestMapping("/api/v1/erp/access")
class ErpAccessController(private val access: org.stuvvion.stuverp.core.service.erp.ErpAccessService) {
    @GetMapping("/roles") fun roles() = org.stuvvion.stuverp.core.model.erp.ErpRole.entries.associate { it.name to it.permissions.map { p -> p.name }.sorted() }
    @GetMapping("/me") suspend fun me() = access.myAccess()
    @GetMapping("/grants") suspend fun grants() = access.list()
    @PostMapping("/grants") @ResponseStatus(HttpStatus.CREATED) suspend fun grant(@Valid @RequestBody r: ErpGrantRequest) = access.grant(r.userId, r.role)
    @DeleteMapping("/grants/{userId}/{role}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun revoke(@PathVariable userId: UUID, @PathVariable role: org.stuvvion.stuverp.core.model.erp.ErpRole) = access.revoke(userId, role)
}

@RestController @RequestMapping("/api/v1/analytics")
class AnalyticsController(private val analytics: org.stuvvion.stuverp.core.service.analytics.AnalyticsService) {
    @GetMapping("/financial") suspend fun financial(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) from: LocalDate,
                                                   @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) to: LocalDate) = analytics.financial(from, to)
    @GetMapping("/inventory") suspend fun inventory() = analytics.inventory()
}

// ---------------- Compras y cuentas por pagar ----------------
data class SupplierRequest(@field:NotBlank @field:Size(min = 13, max = 13) val ruc: String, @field:NotBlank @field:Size(max = 200) val name: String, @field:Size(max = 200) val email: String? = null, @field:Min(0) @field:Max(365) val paymentDays: Int = 30)
data class PoLineRequest(@field:NotNull val itemId: UUID, @field:NotNull @field:Positive @field:Digits(integer = 14, fraction = 3) val quantity: BigDecimal, @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 14, fraction = 4) val unitCost: BigDecimal)
data class PoRequest(@field:NotNull val supplierId: UUID, @field:NotNull val date: LocalDate, @field:NotEmpty @field:Size(max = 200) val lines: List<@Valid PoLineRequest>)
data class ReceiptLineRequest(@field:NotNull val lineNo: Int, @field:NotNull @field:Positive @field:Digits(integer = 14, fraction = 3) val quantity: BigDecimal, @field:Size(max = 500) val lots: List<@Valid LotRequest> = emptyList())
data class PoReceiveRequest(@field:NotBlank @field:Size(max = 60) val ref: String, @field:NotNull val warehouseId: UUID, @field:NotNull val date: LocalDate, @field:NotEmpty val lines: List<@Valid ReceiptLineRequest>)
data class BillRequest(@field:NotNull val supplierId: UUID, val orderId: UUID? = null, @field:NotBlank @field:Size(max = 40) val number: String, @field:NotNull val billDate: LocalDate,
    @field:NotNull @field:Digits(integer = 12, fraction = 2) val subtotal: BigDecimal, @field:NotNull @field:Digits(integer = 12, fraction = 2) val tax: BigDecimal,
    @field:jakarta.validation.constraints.Pattern(regexp = "^[0-9.]{1,20}$") val expenseAccountCode: String? = null)
data class PayRequest(@field:NotNull @field:Digits(integer = 12, fraction = 2) val amount: BigDecimal, @field:NotNull val date: LocalDate,
    @field:jakarta.validation.constraints.Pattern(regexp = "^[0-9.]{1,20}$") val bankAccountCode: String? = null, @field:Size(max = 100) val reference: String? = null)

@RestController @RequestMapping("/api/v1/purchasing")
class PurchasingController(private val svc: org.stuvvion.stuverp.core.service.purchasing.PurchasingService) {
    @PostMapping("/suppliers") @ResponseStatus(HttpStatus.CREATED) suspend fun supplier(@Valid @RequestBody r: SupplierRequest) = svc.createSupplier(r.ruc, r.name, r.email, r.paymentDays)
    @GetMapping("/suppliers") suspend fun suppliers() = svc.suppliers()
    @PostMapping("/orders") @ResponseStatus(HttpStatus.CREATED)
    suspend fun order(@Valid @RequestBody r: PoRequest) = svc.createOrder(r.supplierId, r.date, r.lines.map { org.stuvvion.stuverp.core.service.purchasing.NewPoLine(it.itemId, it.quantity, it.unitCost) })
    @GetMapping("/orders") suspend fun orders(@RequestParam(required = false) status: org.stuvvion.stuverp.core.model.purchasing.PoStatus?) = svc.orders(status)
    @GetMapping("/orders/{id}") suspend fun order(@PathVariable id: UUID) = svc.order(id)
    @PostMapping("/orders/{id}/approve") suspend fun approve(@PathVariable id: UUID) = svc.approve(id)
    @PostMapping("/orders/{id}/cancel") suspend fun cancel(@PathVariable id: UUID) = svc.cancel(id)
    @PostMapping("/orders/{id}/receipts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun receive(@PathVariable id: UUID, @Valid @RequestBody r: PoReceiveRequest) = svc.receive(id, r.ref, r.warehouseId, r.date, r.lines.map { org.stuvvion.stuverp.core.service.purchasing.ReceiptLine(it.lineNo, it.quantity, it.lots.map { l -> l.toLot() }) })
    @PostMapping("/bills") @ResponseStatus(HttpStatus.CREATED)
    suspend fun bill(@Valid @RequestBody r: BillRequest) = svc.registerBill(r.supplierId, r.orderId, r.number, r.billDate, r.subtotal, r.tax, r.expenseAccountCode)
    @GetMapping("/bills") suspend fun bills(@RequestParam(defaultValue = "false") openOnly: Boolean) = svc.bills(openOnly)
    @PostMapping("/bills/{id}/payments") @ResponseStatus(HttpStatus.CREATED)
    suspend fun pay(@PathVariable id: UUID, @Valid @RequestBody r: PayRequest) = svc.pay(id, r.amount, r.date, r.bankAccountCode ?: "1.1.1.02", r.reference)
    @GetMapping("/aging") suspend fun aging(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) asOf: LocalDate) = svc.aging(asOf)
}

// ---------------- Ventas y cuentas por cobrar ----------------
data class CustomerRequest(@field:NotBlank @field:Pattern(regexp = "^0[4567]$") val idType: String, @field:NotBlank @field:Size(max = 20) val identification: String,
    @field:NotBlank @field:Size(max = 200) val name: String, @field:Size(max = 200) val email: String? = null, @field:Min(0) @field:Max(365) val creditDays: Int = 0,
    @field:DecimalMin("0") @field:Digits(integer = 12, fraction = 2) val creditLimit: BigDecimal = BigDecimal.ZERO)
data class SalesInvoiceRequest(@field:NotNull val customerId: UUID, @field:NotBlank @field:Size(max = 40) val number: String, @field:NotNull val issueDate: LocalDate,
    @field:NotNull @field:Digits(integer = 12, fraction = 2) val subtotal: BigDecimal, @field:NotNull @field:Digits(integer = 12, fraction = 2) val tax: BigDecimal,
    @field:Size(max = 30) val source: String = "MANUAL", @field:Size(max = 100) val sourceRef: String? = null, @field:Pattern(regexp = "^[0-9.]{1,20}$") val revenueAccountCode: String? = null)
data class CollectRequest(@field:NotNull @field:Digits(integer = 12, fraction = 2) val amount: BigDecimal, @field:NotNull val date: LocalDate,
    @field:Pattern(regexp = "^[0-9.]{1,20}$") val bankAccountCode: String? = null, @field:Size(max = 100) val reference: String? = null)

@RestController @RequestMapping("/api/v1/receivables")
class ReceivablesController(private val svc: org.stuvvion.stuverp.core.service.receivables.ReceivablesService, private val einvoicing: org.stuvvion.stuverp.core.service.intake.EinvoicingSyncService) {
    @PostMapping("/customers") @ResponseStatus(HttpStatus.CREATED)
    suspend fun customer(@Valid @RequestBody r: CustomerRequest) = svc.createCustomer(r.idType, r.identification, r.name, r.email, r.creditDays, r.creditLimit)
    @GetMapping("/customers") suspend fun customers() = svc.customers()
    @PostMapping("/invoices") @ResponseStatus(HttpStatus.CREATED)
    suspend fun invoice(@Valid @RequestBody r: SalesInvoiceRequest) = svc.registerInvoice(r.customerId, r.number, r.issueDate, r.subtotal, r.tax, r.source, r.sourceRef, r.revenueAccountCode ?: "4.1")
    @GetMapping("/invoices") suspend fun invoices(@RequestParam(required = false) customerId: UUID?, @RequestParam(defaultValue = "false") openOnly: Boolean): Any {
        einvoicing.refreshIfStale()
        return svc.invoices(customerId, openOnly)
    }
    @PostMapping("/invoices/{id}/receipts") @ResponseStatus(HttpStatus.CREATED)
    suspend fun collect(@PathVariable id: UUID, @Valid @RequestBody r: CollectRequest) = svc.collect(id, r.amount, r.date, r.bankAccountCode ?: "1.1.1.02", r.reference)
    @GetMapping("/aging") suspend fun aging(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) asOf: LocalDate) = svc.aging(asOf)
}

// ---------------- Reportes tributarios ----------------
@RestController @RequestMapping("/api/v1/tax")
class TaxReportController(private val tax: org.stuvvion.stuverp.core.service.tax.TaxReportService, private val atsFiles: org.stuvvion.stuverp.core.service.tax.AtsService) {
    @GetMapping("/vat-boxes/{year}/{month}") suspend fun boxes(@PathVariable year: Int, @PathVariable month: Int) = tax.vatBoxes(year, month)
    @PutMapping("/ats/purchases/{billId}") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun purchaseData(@PathVariable billId: UUID, @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) billDate: LocalDate,
        @RequestBody data: org.stuvvion.stuverp.core.model.purchasing.PurchaseAtsData) = atsFiles.savePurchaseData(billId, billDate, data)
    @PostMapping("/ats/{year}/{month}")
    suspend fun atsFile(@PathVariable year: Int, @PathVariable month: Int, @RequestBody req: org.stuvvion.stuverp.core.service.tax.AtsRequest) = atsFiles.generate(year, month, req)
    @GetMapping("/vat/{year}/{month}") suspend fun vat(@PathVariable year: Int, @PathVariable month: Int) = tax.vatSummary(year, month)
    @GetMapping("/ats-draft/{year}/{month}") suspend fun ats(@PathVariable year: Int, @PathVariable month: Int) = tax.atsDraft(year, month)
}

// ---------------- Activos fijos ----------------
data class AssetRequest(@field:NotBlank @field:Size(max = 30) val code: String, @field:NotBlank @field:Size(max = 200) val name: String,
    @field:NotBlank @field:Pattern(regexp = "^[0-9.]{1,20}$") val assetAccount: String, @field:NotNull val inServiceDate: LocalDate,
    @field:NotNull @field:Positive @field:Digits(integer = 12, fraction = 2) val cost: BigDecimal, @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 12, fraction = 2) val residualValue: BigDecimal,
    @field:NotNull @field:Min(1) @field:Max(1200) val lifeMonths: Int, @field:NotBlank @field:Pattern(regexp = "^[0-9.]{1,20}$") val offsetAccountCode: String)
data class DisposeRequest(@field:NotNull val date: LocalDate)

@RestController @RequestMapping("/api/v1/fixed-assets")
class FixedAssetsController(private val svc: org.stuvvion.stuverp.core.service.fixedassets.FixedAssetsService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun register(@Valid @RequestBody r: AssetRequest) = svc.register(r.code, r.name, r.assetAccount, r.inServiceDate, r.cost, r.residualValue, r.lifeMonths, r.offsetAccountCode)
    @GetMapping suspend fun list(@RequestParam(defaultValue = "false") activeOnly: Boolean) = svc.assets(activeOnly)
    @PostMapping("/depreciation/{year}/{month}") suspend fun depreciate(@PathVariable year: Int, @PathVariable month: Int) = svc.depreciate(year, month)
    @PostMapping("/{id}/dispose") suspend fun dispose(@PathVariable id: UUID, @Valid @RequestBody r: DisposeRequest) = svc.dispose(id, r.date)
}

// ---------------- Contabilización de nómina ----------------
@RestController @RequestMapping("/api/v1/payroll-accounting")
class PayrollAccountingController(private val svc: org.stuvvion.stuverp.core.service.payrollacct.PayrollAccountingService) {
    /** Asienta en el mayor un rol aprobado. Reintentar devuelve el mismo asiento. */
    @PostMapping("/runs/{runId}/post") suspend fun post(@PathVariable runId: UUID) = svc.post(runId)
}

// ---------------- Presupuestos y flujo de caja ----------------
data class BudgetLineRequest(@field:NotBlank @field:Pattern(regexp = "^[0-9.]{1,20}$") val accountCode: String, @field:Min(1) @field:Max(12) val month: Int,
    @field:NotNull @field:DecimalMin("0") @field:Digits(integer = 12, fraction = 2) val amount: BigDecimal)
data class BudgetRequest(@field:NotBlank @field:Size(max = 150) val name: String, @field:Min(2000) @field:Max(2100) val year: Int, @field:NotEmpty @field:Size(max = 5000) val lines: List<@Valid BudgetLineRequest>)
data class BudgetLinesRequest(@field:NotEmpty @field:Size(max = 5000) val lines: List<@Valid BudgetLineRequest>)

@RestController @RequestMapping("/api/v1/budgets")
class BudgetController(private val svc: org.stuvvion.stuverp.core.service.budget.BudgetService) {
    private fun lines(l: List<BudgetLineRequest>) = l.map { org.stuvvion.stuverp.core.model.budget.BudgetLine(it.accountCode, it.month, it.amount) }
    @PostMapping @ResponseStatus(HttpStatus.CREATED) suspend fun create(@Valid @RequestBody r: BudgetRequest) = svc.create(r.name, r.year, lines(r.lines))
    @GetMapping suspend fun list(@RequestParam(required = false) year: Int?) = svc.budgets(year)
    @GetMapping("/{id}/lines") suspend fun lines(@PathVariable id: UUID) = svc.lines(id)
    @PutMapping("/{id}/lines") suspend fun update(@PathVariable id: UUID, @Valid @RequestBody r: BudgetLinesRequest) = svc.updateLines(id, lines(r.lines))
    @PostMapping("/{id}/approve") suspend fun approve(@PathVariable id: UUID) = svc.approve(id)
    @GetMapping("/{id}/execution") suspend fun execution(@PathVariable id: UUID, @RequestParam month: Int) = svc.execution(id, month)
    @GetMapping("/cash-flow") suspend fun cashFlow(@RequestParam from: String, @RequestParam(defaultValue = "6") months: Int) =
        svc.cashFlow(runCatching { java.time.YearMonth.parse(from) }.getOrElse { throw org.stuvvion.stuverp.core.model.gl.GlValidationException("from debe ser AAAA-MM") }, months)
}

// ---------------- Carga automática de facturas de compra (XML del SRI) ----------------
data class IntakeXmlRequest(@field:NotBlank @field:Size(max = 2_000_000) val xml: String)
data class IntakeImportRequest(@field:NotBlank @field:Size(max = 2_000_000) val xml: String, @field:NotBlank @field:Pattern(regexp = "^[0-9.]{1,20}$") val expenseAccountCode: String)

@RestController @RequestMapping("/api/v1/intake/purchases")
class PurchaseIntakeController(private val svc: org.stuvvion.stuverp.core.service.intake.PurchaseIntakeService) {
    @PostMapping("/preview") suspend fun preview(@Valid @RequestBody r: IntakeXmlRequest) = svc.preview(r.xml)
    @PostMapping("/import") suspend fun import(@Valid @RequestBody r: IntakeImportRequest) = svc.importBill(r.xml, r.expenseAccountCode)
}

// ---------------- Carga automática de facturas emitidas (XML autorizado) a cartera ----------------
data class SalesIntakeImportRequest(@field:NotBlank @field:Size(max = 2_000_000) val xml: String, @field:Pattern(regexp = "^[0-9.]{1,20}$") val revenueAccountCode: String = "4.1")

@RestController @RequestMapping("/api/v1/intake/sales")
class SalesIntakeController(private val svc: org.stuvvion.stuverp.core.service.intake.SalesIntakeService) {
    @PostMapping("/preview") suspend fun preview(@Valid @RequestBody r: IntakeXmlRequest) = svc.preview(r.xml)
    @PostMapping("/import") suspend fun import(@Valid @RequestBody r: SalesIntakeImportRequest) = svc.importInvoice(r.xml, r.revenueAccountCode)
}

data class EinvoicingConnectRequest(@field:NotBlank @field:Size(max = 200) val apiKey: String,
    @field:org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) val from: LocalDate? = null)

/** Conexión con STUVVION Facturación para que las facturas pasen solas a cuentas por cobrar. */
@RestController @RequestMapping("/api/v1/intake/einvoicing")
class EinvoicingLinkController(private val svc: org.stuvvion.stuverp.core.service.intake.EinvoicingSyncService) {
    @GetMapping suspend fun status() = svc.status()
    @PutMapping suspend fun connect(@Valid @RequestBody r: EinvoicingConnectRequest) = svc.connect(r.apiKey, r.from)
    @DeleteMapping @ResponseStatus(HttpStatus.NO_CONTENT) suspend fun disconnect() = svc.disconnect()
    @PostMapping("/sync") suspend fun sync() = svc.sync()
}

// ---------------- Bandeja única de documentos ----------------
data class InboxItemRequest(@field:NotBlank @field:Size(max = 200) val fileName: String, @field:NotBlank @field:Size(max = 2_000_000) val xml: String)
data class InboxProcessRequest(@field:NotEmpty @field:Size(max = 50) val items: List<@Valid InboxItemRequest>,
    @field:Pattern(regexp = "^[0-9.]{1,20}$") val expenseAccountCode: String = "5.2.6", @field:Pattern(regexp = "^[0-9.]{1,20}$") val revenueAccountCode: String = "4.1")

@RestController @RequestMapping("/api/v1/intake/inbox")
class DocumentInboxController(private val svc: org.stuvvion.stuverp.core.service.intake.DocumentInboxService) {
    @PostMapping suspend fun process(@Valid @RequestBody r: InboxProcessRequest) =
        svc.process(r.items.map { org.stuvvion.stuverp.core.service.intake.InboxItem(it.fileName, it.xml) }, r.expenseAccountCode, r.revenueAccountCode)
    @GetMapping suspend fun recent(@RequestParam(required = false) status: org.stuvvion.stuverp.core.port.output.intake.InboxStatus?, @RequestParam(defaultValue = "100") limit: Int) = svc.recent(status, limit)
}

// ---------------- Notas de crédito y retenciones ----------------
@RestController @RequestMapping("/api/v1/tax/adjustments")
class TaxAdjustmentController(private val svc: org.stuvvion.stuverp.core.service.intake.TaxDocumentService) {
    @GetMapping suspend fun list(@RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) from: LocalDate,
        @RequestParam @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE) to: LocalDate) = svc.between(from, to)
}
