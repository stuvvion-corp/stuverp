package org.stuvvion.stuverp.core.model.hr

/** Errores del módulo RR. HH.; los traduce HrExceptionHandler a 403/404/409/422. */
sealed class HrException(message: String) : RuntimeException(message)

class HrForbiddenException(message: String) : HrException(message)
class HrNotFoundException(message: String) : HrException(message)
/** Conflicto de concurrencia (versión) o de unicidad/estado. */
class HrConflictException(message: String) : HrException(message)
/** Regla de negocio o validación de entrada incumplida. */
class HrValidationException(message: String) : HrException(message)
/** Dependencia externa (p. ej. almacenamiento de documentos) no configurada o no disponible. */
class HrUnavailableException(message: String, cause: Throwable? = null) : HrException(message) {
    init { cause?.let { initCause(it) } }
}
