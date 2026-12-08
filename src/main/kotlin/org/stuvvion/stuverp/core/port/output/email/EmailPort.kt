package org.stuvvion.stuverp.core.port.output.email

interface EmailPort {
    suspend fun sendVerification(to: String, token: String)
    suspend fun sendPasswordReset(to: String, token: String)
    suspend fun sendWelcome(to: String, firstName: String)
    suspend fun sendPasswordChanged(to: String, firstName: String)
    suspend fun sendAccountDeactivated(to: String, firstName: String)
    suspend fun sendLoginAlert(to: String, firstName: String, ipAddress: String?)
    suspend fun sendOtp(to: String, firstName: String, otp: String)
}