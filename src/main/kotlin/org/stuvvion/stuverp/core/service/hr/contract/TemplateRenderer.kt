package org.stuvvion.stuverp.core.service.hr.contract

import org.stuvvion.stuverp.core.model.hr.HrValidationException

/**
 * Sustitución de variables `{{nombre}}` en plantillas XHTML. Solo se admiten variables de [VARIABLES] o `extra.<clave>`;
 * los valores se escapan como texto XML (no se puede inyectar marcado desde los datos).
 */
object TemplateRenderer {
    private val PLACEHOLDER = Regex("""\{\{\s*([A-Za-z][A-Za-z0-9_.]{0,60})\s*}}""")
    private val EXTRA_KEY = Regex("""[A-Za-z][A-Za-z0-9_]{0,39}""")
    private val FORBIDDEN = listOf("<!doctype", "<!entity", "<script", "<link", "<iframe", "<object", "<embed", "<?xml-stylesheet")
    const val MAX_BODY = 200_000
    const val MAX_EXTRA_VALUE = 2000

    val VARIABLES = setOf(
        "employee.fullName", "employee.firstName", "employee.lastName", "employee.idType", "employee.idNumber", "employee.email",
        "employee.phone", "employee.address", "employee.nationality", "employee.birthDate", "employee.hireDate", "employee.baseSalary",
        "position.code", "position.title", "orgUnit.name", "company.name",
        "contract.type", "contract.startDate", "contract.endDate", "document.date",
    )

    fun placeholders(body: String): Set<String> = PLACEHOLDER.findAll(body).map { it.groupValues[1] }.toSet()

    /** Valida estructura y variables; el XHTML bien formado lo comprueba el render de prueba. */
    fun validate(body: String) {
        if (body.isBlank() || body.length > MAX_BODY) throw HrValidationException("La plantilla debe tener entre 1 y $MAX_BODY caracteres")
        val lower = body.lowercase()
        FORBIDDEN.firstOrNull { it in lower }?.let { throw HrValidationException("La plantilla contiene un elemento no permitido: $it") }
        if (Regex.escape("{{").toRegex().findAll(body).count() != PLACEHOLDER.findAll(body).count())
            throw HrValidationException("La plantilla tiene marcadores {{...}} mal formados")
        val unknown = placeholders(body).filter { it !in VARIABLES && !(it.startsWith("extra.") && EXTRA_KEY.matches(it.removePrefix("extra."))) }
        if (unknown.isNotEmpty()) throw HrValidationException("Variables desconocidas: ${unknown.joinToString()}")
    }

    fun render(body: String, values: Map<String, String?>): String {
        val missing = placeholders(body).filter { values[it] == null }
        if (missing.isNotEmpty()) throw HrValidationException("Faltan valores para: ${missing.joinToString()}")
        return PLACEHOLDER.replace(body) { escape(values.getValue(it.groupValues[1])!!) }
    }

    fun validateExtra(extra: Map<String, String>) {
        if (extra.size > 50) throw HrValidationException("Máximo 50 campos adicionales")
        extra.forEach { (k, v) ->
            if (!EXTRA_KEY.matches(k)) throw HrValidationException("Clave adicional inválida: $k")
            if (v.length > MAX_EXTRA_VALUE) throw HrValidationException("El campo $k excede $MAX_EXTRA_VALUE caracteres")
        }
    }

    fun escape(v: String): String = buildString(v.length) {
        v.forEach { c ->
            when (c) {
                '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;"); '"' -> append("&quot;"); '\'' -> append("&#39;")
                else -> if (c < ' ' && c != '\n' && c != '\t' && c != '\r') Unit else append(c)
            }
        }
    }
}
