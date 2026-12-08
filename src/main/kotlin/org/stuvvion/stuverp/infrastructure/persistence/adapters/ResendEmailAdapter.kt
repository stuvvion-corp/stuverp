package org.stuvvion.stuverp.infrastructure.persistence.adapters

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.awaitBody
import org.stuvvion.stuverp.application.dto.response.email.ResendEmailResponse
import org.stuvvion.stuverp.core.enums.PlanTier
import org.stuvvion.stuverp.core.port.output.email.EmailPort
import org.stuvvion.stuverp.core.service.email.EmailTemplates

@Component
class ResendEmailAdapter(
    @Value("\${resend.api-key}") private val apiKey: String,
    @Value("\${resend.from:noreply@yourdomain.com}") private val from: String,
    @Value("\${app.base-url:https://app.yourdomain.com}") private val appBaseUrl: String
) : EmailPort {

    private val logger = LoggerFactory.getLogger(ResendEmailAdapter::class.java)

    private val webClient = WebClient.builder()
        .baseUrl("https://api.resend.com")
        .defaultHeader("Authorization", "Bearer $apiKey")
        .defaultHeader("Content-Type", "application/json")
        .build()

    override suspend fun sendVerification(to: String, token: String) =
        send(to, "Verify your email address", EmailTemplates.emailVerification("", token, appBaseUrl))

    override suspend fun sendPasswordReset(to: String, token: String) =
        send(to, "Reset your password", EmailTemplates.forgotPassword("", token, appBaseUrl))

    override suspend fun sendWelcome(to: String, firstName: String) =
        send(to, "Welcome to ERP SaaS 🎉", EmailTemplates.welcome(firstName, appBaseUrl))

    override suspend fun sendPasswordChanged(to: String, firstName: String) =
        send(to, "Your password has been changed", EmailTemplates.passwordChanged(firstName))

    override suspend fun sendAccountDeactivated(to: String, firstName: String) =
        send(to, "Your account has been deactivated", EmailTemplates.accountDeactivated(firstName))

    override suspend fun sendLoginAlert(to: String, firstName: String, ipAddress: String?) =
        send(to, "New login detected", EmailTemplates.loginAlert(firstName, ipAddress))

    override suspend fun sendOtp(to: String, firstName: String, otp: String) =
        send(to, "Your verification code", EmailTemplates.otpVerification(firstName, otp))

    override suspend fun sendPaymentSuccess(
        to: String,
        firstName: String,
        transactionId: String,
        authorizationCode: String?,
        amount: String,
        plan: PlanTier
    ) = send(
        to,
        "Payment confirmed ✓",
        EmailTemplates.paymentSuccessRaw(firstName, transactionId, authorizationCode, amount, plan)
    )

    override suspend fun sendPaymentFailed(to: String, firstName: String, plan: PlanTier) =
        send(to, "Payment failed — action required", EmailTemplates.paymentFailedRaw(firstName, plan, appBaseUrl))

    override suspend fun sendSubscriptionUpgraded(to: String, firstName: String, plan: PlanTier) =
        send(to, "Your plan has been upgraded", EmailTemplates.subscriptionUpgradedRaw(firstName, plan))

    private suspend fun send(to: String, subject: String, html: String) {
        try {
            val response = webClient.post()
                .uri("/emails")
                .bodyValue(mapOf("from" to from, "to" to listOf(to), "subject" to subject, "html" to html))
                .retrieve()
                .awaitBody<ResendEmailResponse>()
            logger.info("[EMAIL] Sent '$subject' to $to — id=${response.id}")
        } catch (e: Exception) {
            logger.error("[EMAIL] Failed to send '$subject' to $to: ${e.message}")
        }
    }
}