package org.stuvvion.stuverp.application.rest.operations

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.stuvvion.stuverp.shared.exception.ConcurrentModificationException

@RestControllerAdvice(assignableTypes = [OperationsController::class])
class OperationsExceptionHandler {

    @ExceptionHandler(ConcurrentModificationException::class)
    fun handleConflict(ex: ConcurrentModificationException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.CONFLICT)
            .body(mapOf("error" to (ex.message ?: "Conflict: resource was modified concurrently")))

    @ExceptionHandler(IllegalStateException::class, NoSuchElementException::class)
    fun handleBusinessErrors(ex: RuntimeException): ResponseEntity<Map<String, String>> =
        ResponseEntity.status(HttpStatus.UNPROCESSABLE_ENTITY)
            .body(mapOf("error" to (ex.message ?: "Unprocessable request")))
}