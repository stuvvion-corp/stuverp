package org.stuvvion.stuverp.core.service.importing

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.stuvvion.stuverp.core.model.bank.BankRules
import org.stuvvion.stuverp.core.model.gl.*
import org.stuvvion.stuverp.core.service.gl.GlService
import org.stuvvion.stuverp.core.service.inventory.InventoryService
import org.stuvvion.stuverp.core.service.purchasing.PurchasingService
import org.stuvvion.stuverp.core.service.receivables.ReceivablesService
import java.math.BigDecimal
import java.time.Clock
import java.time.LocalDate

enum class BulkType { CUSTOMERS, SUPPLIERS, ITEMS, OPENING_STOCK }
enum class BulkRowStatus { IMPORTED, ALREADY_EXISTS, FAILED }
data class BulkRowIssue(val row: Int, val status: BulkRowStatus, val message: String)
data class BulkResult(val type: BulkType, val rows: Int, val imported: Int, val alreadyExisting: Int, val failed: Int, val issues: List<BulkRowIssue>)

/**
 * Migración por CSV. Usa los mismos servicios que la captura manual: valida, exige permisos y audita igual. Cada fila es independiente y reintentar
 * el archivo completo es seguro: lo que ya existe se informa y no se duplica.
 */
@Service
class BulkImportService(
    private val customers: ReceivablesService,
    private val suppliers: PurchasingService,
    private val inventory: InventoryService,
    private val gl: GlService,
    @Qualifier("glClock") private val clock: Clock,
) {
    suspend fun import(type: BulkType, csv: String, date: LocalDate? = null, offsetAccount: String? = null): BulkResult {
        val required = when (type) {
            BulkType.CUSTOMERS -> listOf("tipo_id", "identificacion", "nombre")
            BulkType.SUPPLIERS -> listOf("ruc", "nombre")
            BulkType.ITEMS -> listOf("sku", "nombre", "unidad")
            BulkType.OPENING_STOCK -> listOf("sku", "bodega", "cantidad", "costo_unitario")
        }
        val rows = BankRules.table(csv, required, MAX_ROWS)
        val handler = handler(type, date ?: LocalDate.now(clock), offsetAccount)
        var ok = 0; val issues = mutableListOf<BulkRowIssue>()
        rows.forEachIndexed { i, r ->
            try {
                if (handler(r)) ok++ else issues += BulkRowIssue(i + 2, BulkRowStatus.ALREADY_EXISTS, "ya estaba registrado")
            } catch (e: GlConflictException) {
                // En saldos iniciales un conflicto es un período cerrado, no un duplicado.
                issues += if (type == BulkType.OPENING_STOCK) BulkRowIssue(i + 2, BulkRowStatus.FAILED, e.message ?: "conflicto") else BulkRowIssue(i + 2, BulkRowStatus.ALREADY_EXISTS, e.message ?: "ya existe")
            } catch (e: GlValidationException) { issues += BulkRowIssue(i + 2, BulkRowStatus.FAILED, e.message ?: "fila inválida") }
        }
        return BulkResult(type, rows.size, ok, issues.count { it.status == BulkRowStatus.ALREADY_EXISTS }, issues.count { it.status == BulkRowStatus.FAILED }, issues)
    }

    private suspend fun handler(type: BulkType, date: LocalDate, offset: String?): suspend (Map<String, String>) -> Boolean = when (type) {
        BulkType.CUSTOMERS -> { r -> customers.createCustomer(r.text("tipo_id"), r.text("identificacion"), r.text("nombre"), r["email"], r.int("dias_credito", 0), r.dec("cupo", BigDecimal.ZERO)); true }
        BulkType.SUPPLIERS -> { r -> suppliers.createSupplier(r.text("ruc"), r.text("nombre"), r["email"], r.int("dias_pago", 30)); true }
        BulkType.ITEMS -> { r -> inventory.createItem(r.text("sku"), r.text("nombre"), r.text("unidad"), r.dec("stock_minimo", BigDecimal.ZERO)); true }
        BulkType.OPENING_STOCK -> {
            // La contrapartida la decide el contador (normalmente patrimonio); por defecto iría a proveedores y crearía una deuda falsa.
            val account = offset ?: throw GlValidationException("indique la cuenta de contrapartida del saldo inicial")
            if (gl.hasAccount("1.1.4.01") && !gl.hasAccount(account)) throw GlValidationException("la cuenta $account no existe en el plan de cuentas")
            val items = inventory.items().associateBy { it.sku }; val warehouses = inventory.warehouses().associateBy { it.code }
            val row: suspend (Map<String, String>) -> Boolean = { r ->
                val item = items[r.text("sku").uppercase()] ?: throw GlValidationException("no existe el SKU ${r["sku"]}")
                val wh = warehouses[r.text("bodega").uppercase()] ?: throw GlValidationException("no existe la bodega ${r["bodega"]}")
                inventory.openingBalance(item.id, wh.id, r.dec("cantidad", null), r.dec("costo_unitario", null), date, account)
            }
            row
        }
    }

    private fun Map<String, String>.text(c: String) = this[c]?.takeIf { it.isNotEmpty() } ?: throw GlValidationException("$c vacío")
    private fun Map<String, String>.int(c: String, default: Int) = this[c]?.takeIf { it.isNotEmpty() }?.let { it.toIntOrNull() ?: throw GlValidationException("$c inválido") } ?: default
    private fun Map<String, String>.dec(c: String, default: BigDecimal?) = this[c]?.takeIf { it.isNotEmpty() }?.let { it.toBigDecimalOrNull() ?: throw GlValidationException("$c inválido") }
        ?: default ?: throw GlValidationException("$c vacío")

    private companion object { const val MAX_ROWS = 5000 }
}
