package org.stuvvion.stuverp.application.rest.hr

import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.server.ServerWebInputException
import org.stuvvion.stuverp.core.model.hr.HrConflictException
import org.stuvvion.stuverp.core.model.hr.HrException
import org.stuvvion.stuverp.core.model.hr.HrForbiddenException
import org.stuvvion.stuverp.core.model.hr.HrNotFoundException
import org.stuvvion.stuverp.core.model.hr.HrValidationException
import org.stuvvion.stuverp.core.model.hr.HrUnavailableException

/** Errores de RR. HH. con estados precisos; no expone trazas ni datos sensibles. */
@RestControllerAdvice(basePackageClasses = [HrExceptionHandler::class])
@Order(Ordered.HIGHEST_PRECEDENCE)
class HrExceptionHandler {

    @ExceptionHandler(HrException::class)
    fun handle(ex: HrException): ResponseEntity<Map<String, String>> {
        val status = when (ex) {
            is HrForbiddenException -> HttpStatus.FORBIDDEN
            is HrNotFoundException -> HttpStatus.NOT_FOUND
            is HrConflictException -> HttpStatus.CONFLICT
            is HrValidationException -> HttpStatus.UNPROCESSABLE_CONTENT
            is HrUnavailableException -> HttpStatus.SERVICE_UNAVAILABLE
        }
        return body(status, ex.message)
    }

    /** Carrera entre la verificación de unicidad y el INSERT/UPDATE: la restricción de BD decide. */
    @ExceptionHandler(DataIntegrityViolationException::class)
    fun handleIntegrity(@Suppress("UNUSED_PARAMETER") ex: DataIntegrityViolationException) =
        body(HttpStatus.CONFLICT, "Conflicto de integridad: el registro ya existe o viola una restricción")

    @ExceptionHandler(ServerWebInputException::class)
    fun handleInput(@Suppress("UNUSED_PARAMETER") ex: ServerWebInputException) =
        body(HttpStatus.BAD_REQUEST, "Solicitud inválida: revise el formato y los valores enviados")

    private fun body(status: HttpStatus, message: String?) =
        ResponseEntity.status(status).body(mapOf("error" to status.reasonPhrase, "message" to (message ?: status.reasonPhrase)))
}
