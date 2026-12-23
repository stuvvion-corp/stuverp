package org.stuvvion.stuverp.core.model.bank

import java.math.BigDecimal
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import org.stuvvion.stuverp.core.model.gl.GlValidationException

data class BankAccount(
    val id: UUID, val tenantId: UUID, val name: String, val bankName: String, val numberLast4: String, val currency: String,
    val glAccountId: UUID, val openingBalance: BigDecimal, val openingDate: LocalDate, val active: Boolean,
)

enum class StatementStatus { UNMATCHED, MATCHED, IGNORED }

/** Importe con signo desde el punto de vista del banco: depósito (+), retiro (−). */
data class StatementLine(
    val id: UUID, val tenantId: UUID, val bankAccountId: UUID, val date: LocalDate, val description: String, val reference: String?,
    val amount: BigDecimal, val externalId: String, val status: StatementStatus, val matchedGlLineId: UUID?, val note: String? = null,
)

/** Línea del libro mayor sobre la cuenta contable del banco; importe = débito − crédito (entrada de dinero +). */
data class BookLine(val glLineId: UUID, val entryId: UUID, val number: Long, val date: LocalDate, val description: String, val amount: BigDecimal)

data class ParsedLine(val date: LocalDate, val description: String, val reference: String?, val amount: BigDecimal, val externalId: String)

data class Reconciliation(
    val asOf: LocalDate, val bankBalance: BigDecimal, val bookBalance: BigDecimal,
    val unmatchedBank: List<StatementLine>, val unmatchedBook: List<BookLine>,
) {
    /** Banco + partidas del libro sin conciliar = Libro + partidas del banco sin conciliar. */
    val difference: BigDecimal get() = (bankBalance + unmatchedBook.fold(BigDecimal.ZERO) { a, l -> a + l.amount }) -
        (bookBalance + unmatchedBank.fold(BigDecimal.ZERO) { a, l -> a + l.amount })
    /** Las diferencias entre banco y libro están totalmente explicadas por las partidas pendientes listadas. */
    val reconciled get() = difference.signum() == 0
    /** Además, no queda ninguna partida pendiente en ninguno de los dos lados. */
    val complete get() = reconciled && unmatchedBank.isEmpty() && unmatchedBook.isEmpty()
}

object BankRules {
    const val MAX_LINES = 5000
    const val MAX_CSV_CHARS = 1_000_000
    private val DATES = listOf(DateTimeFormatter.ISO_LOCAL_DATE, DateTimeFormatter.ofPattern("d/M/uuuu"), DateTimeFormatter.ofPattern("d-M-uuuu"))

    /** CSV con cabecera: fecha,descripcion,referencia y (monto | debito,credito). Débito = retiro, crédito = depósito. */
    fun parseCsv(csv: String): List<ParsedLine> {
        if (csv.length > MAX_CSV_CHARS) throw GlValidationException("el extracto excede el tamaño máximo")
        val rows = csv.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.map(::splitCsv).toList()
        if (rows.size < 2) throw GlValidationException("el extracto no tiene líneas")
        val header = rows[0].map { it.trim().lowercase().replace("ó", "o").replace("é", "e").replace("í", "i") }
        fun col(vararg n: String) = header.indexOfFirst { it in n }
        val cDate = col("fecha", "date"); val cDesc = col("descripcion", "description", "detalle"); val cRef = col("referencia", "reference")
        val cAmt = col("monto", "amount", "importe"); val cDeb = col("debito", "debit", "retiro"); val cCred = col("credito", "credit", "deposito")
        if (cDate < 0 || cDesc < 0 || (cAmt < 0 && (cDeb < 0 || cCred < 0))) throw GlValidationException("cabecera inválida: use fecha,descripcion,referencia y monto (o debito,credito)")
        if (rows.size - 1 > MAX_LINES) throw GlValidationException("máximo $MAX_LINES líneas por extracto")
        val seen = HashMap<String, Int>()
        return rows.drop(1).mapIndexed { i, r ->
            val n = i + 2
            fun cell(c: Int) = if (c in r.indices) r[c].trim() else ""
            val date = parseDate(cell(cDate)) ?: throw GlValidationException("línea $n: fecha inválida")
            val desc = cell(cDesc).take(300).ifEmpty { throw GlValidationException("línea $n: descripción vacía") }
            val ref = cell(cRef).take(100).ifEmpty { null }
            val amount = if (cAmt >= 0) money(cell(cAmt), n) else money(cell(cCred), n, allowEmpty = true) - money(cell(cDeb), n, allowEmpty = true).abs()
            if (amount.signum() == 0) throw GlValidationException("línea $n: importe cero")
            val base = "$date|$desc|${ref ?: ""}|${amount.toPlainString()}"
            val occ = seen.merge(base, 1, Int::plus)!! // idénticas dentro del mismo archivo son movimientos distintos
            ParsedLine(date, desc, ref, amount, sha256("$base|$occ"))
        }
    }

    /** CSV genérico con cabecera (sin distinguir mayúsculas ni tildes): una fila por mapa columna → valor. Admite comillas; no saltos de línea dentro de un campo. */
    fun table(csv: String, required: List<String>, maxRows: Int): List<Map<String, String>> {
        val rows = csv.removePrefix("\uFEFF").lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() }.map(::splitCsv).toList()
        if (rows.size < 2) throw GlValidationException("el archivo no tiene filas")
        if (rows.size - 1 > maxRows) throw GlValidationException("máximo $maxRows filas por archivo")
        val header = rows[0].map { h -> java.text.Normalizer.normalize(h.trim().lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "") }
        val missing = required - header.toSet()
        if (missing.isNotEmpty()) throw GlValidationException("faltan columnas: ${missing.joinToString()}")
        return rows.drop(1).map { r -> header.indices.associate { header[it] to (r.getOrNull(it)?.trim() ?: "") } }
    }

    private fun parseDate(s: String): LocalDate? = DATES.firstNotNullOfOrNull { runCatching { LocalDate.parse(s, it) }.getOrNull() }
    private fun money(s: String, n: Int, allowEmpty: Boolean = false): BigDecimal {
        if (s.isEmpty()) { if (allowEmpty) return BigDecimal.ZERO; throw GlValidationException("línea $n: importe vacío") }
        val v = runCatching { BigDecimal(s.replace(",", "").replace("$", "").trim()) }.getOrNull() ?: throw GlValidationException("línea $n: importe inválido")
        if (v.scale() > 2) throw GlValidationException("línea $n: máximo 2 decimales")
        return v.setScale(2)
    }
    private fun splitCsv(line: String): List<String> {
        val out = ArrayList<String>(); val sb = StringBuilder(); var q = false; var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && q && i + 1 < line.length && line[i + 1] == '"' -> { sb.append('"'); i++ }
                ch == '"' -> q = !q
                ch == ',' && !q -> { out += sb.toString(); sb.clear() }
                else -> sb.append(ch)
            }
            i++
        }
        out += sb.toString(); return out
    }
    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * Conciliación automática 1 a 1: importe idéntico y fecha dentro de ±[toleranceDays]; se elige la partida más cercana.
     * Si hay empate de cercanía (ambigüedad) NO se concilia: lo decide una persona. Nunca reutiliza una partida del libro.
     */
    fun autoMatch(lines: List<StatementLine>, book: List<BookLine>, toleranceDays: Long): List<Pair<StatementLine, BookLine>> {
        val used = HashSet<UUID>(); val out = ArrayList<Pair<StatementLine, BookLine>>()
        for (s in lines.sortedBy { it.date }) {
            val cands = book.filter { it.glLineId !in used && it.amount.compareTo(s.amount) == 0 &&
                kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it.date, s.date)) <= toleranceDays }
            if (cands.isEmpty()) continue
            val dist = cands.map { kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(it.date, s.date)) }
            val best = dist.min()
            val top = cands.filterIndexed { i, _ -> dist[i] == best }
            if (top.size != 1) continue
            // Ambigüedad inversa: otra línea del extracto igual y a la misma distancia compite por la misma partida.
            val rivals = lines.count { it.id != s.id && it.amount.compareTo(s.amount) == 0 &&
                kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(top[0].date, it.date)) == best }
            if (rivals > 0) continue
            used += top[0].glLineId; out += s to top[0]
        }
        return out
    }
}
