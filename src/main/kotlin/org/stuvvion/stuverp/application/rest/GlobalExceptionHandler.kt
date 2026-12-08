package org.stuvvion.stuverp.application.rest

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.bind.support.WebExchangeBindException
import org.stuvvion.stuverp.application.dto.response.ApiErrorResponse
import org.stuvvion.stuverp.core.saas.EntitlementDeniedException
import org.stuvvion.stuverp.shared.exception.AiModelException
import org.stuvvion.stuverp.shared.exception.BusinessException
import org.stuvvion.stuverp.shared.exception.InvalidCurrencyException
import org.stuvvion.stuverp.shared.exception.InvoiceNotFoundException
import org.stuvvion.stuverp.shared.exception.ModelNotTrainedException
import org.stuvvion.stuverp.shared.exception.lowConfidenceException
import java.time.LocalDateTime

@RestControllerAdvice
class GlobalExceptionHandler {

    private val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java)

    @ExceptionHandler(InvoiceNotFoundException::class)
    fun handleInvoiceNotFound(ex: InvoiceNotFoundException): ResponseEntity<ApiErrorResponse> {
        return buildError(HttpStatus.NOT_FOUND, ex.message)
    }

    @ExceptionHandler(BusinessException::class)
    fun handleBusinessException(ex: BusinessException): ResponseEntity<ApiErrorResponse> {
        return buildError(HttpStatus.BAD_REQUEST, ex.message)
    }

    @ExceptionHandler(BadCredentialsException::class)
    fun handleBadCredentials(): ResponseEntity<ApiErrorResponse> {
        return buildError(HttpStatus.UNAUTHORIZED, "Invalid credentials.")
    }

    @ExceptionHandler(InvalidCurrencyException::class)
    fun handleInvalidCurrency(ex: InvalidCurrencyException): ResponseEntity<ApiErrorResponse> {
        return buildError(
            status = HttpStatus.BAD_REQUEST,
            message = ex.message ?: "Error processing currency code."
        )
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(ex: MethodArgumentNotValidException): ResponseEntity<ApiErrorResponse> {
        val details = ex.bindingResult.fieldErrors.map {
            "${it.field}: ${it.defaultMessage}"
        }

        return buildError(
            status = HttpStatus.BAD_REQUEST,
            message = "Validation failed.",
            details = details
        )
    }

    @ExceptionHandler(AiModelException::class)
    fun handleAiModelErrors(ex: AiModelException): ResponseEntity<ApiErrorResponse> {
        val status = when(ex) {
            is ModelNotTrainedException -> HttpStatus.SERVICE_UNAVAILABLE
            is lowConfidenceException -> HttpStatus.UNPROCESSABLE_ENTITY
        }
        return buildError(status, ex.message)
    }

    /** El plan/suscripción se administra en Management; aquí solo se informa la negativa. */
    @ExceptionHandler(EntitlementDeniedException::class)
    fun handleEntitlementDenied(ex: EntitlementDeniedException): ResponseEntity<ApiErrorResponse> {
        return buildError(HttpStatus.PAYMENT_REQUIRED, ex.message ?: "Su plan no incluye esta funcionalidad. Gestione su suscripción en Management.")
    }

    @ExceptionHandler(WebExchangeBindException::class)
    fun handleWebFluxValidation(ex: WebExchangeBindException): ResponseEntity<ApiErrorResponse> {
        val details = ex.bindingResult.fieldErrors.map { "${it.field}: ${it.defaultMessage}" }
        return buildError(HttpStatus.BAD_REQUEST, "Validation failed.", details)
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgument(ex: IllegalArgumentException): ResponseEntity<ApiErrorResponse> {
        return buildError(HttpStatus.BAD_REQUEST, ex.message)
    }

    @ExceptionHandler(Exception::class)
    fun handleUnexpected(ex: Exception): ResponseEntity<ApiErrorResponse> {
        logger.error("Unhandled exception", ex)
        return buildError(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "An unexpected error occurred."
        )
    }

    private fun buildError(
        status: HttpStatus,
        message: String?,
        details: List<String> = emptyList()
    ): ResponseEntity<ApiErrorResponse> {

        val error = ApiErrorResponse(
            timestamp = LocalDateTime.now(),
            status = status.value(),
            error = status.reasonPhrase,
            message = message ?: status.reasonPhrase,
            path = null,
            details = details
        )

        return ResponseEntity(error, status)
    }
}