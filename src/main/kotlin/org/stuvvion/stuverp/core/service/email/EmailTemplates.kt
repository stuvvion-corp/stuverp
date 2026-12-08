package org.stuvvion.stuverp.core.service.email


object EmailTemplates {

    private fun base(title: String, body: String) = """
        <!DOCTYPE html><html><head><meta charset="UTF-8">
        <style>
          body{font-family:Arial,sans-serif;background:#f4f4f4;margin:0;padding:0}
          .container{max-width:600px;margin:40px auto;background:#fff;border-radius:8px;overflow:hidden;box-shadow:0 2px 8px rgba(0,0,0,.1)}
          .header{background:#1a1a2e;padding:32px;text-align:center}
          .header h1{color:#fff;margin:0;font-size:24px}
          .body{padding:32px;color:#333;line-height:1.6}
          .btn{display:inline-block;margin:24px 0;padding:14px 28px;background:#4f46e5;color:#fff;text-decoration:none;border-radius:6px;font-weight:bold}
          .code{font-size:32px;font-weight:bold;letter-spacing:8px;color:#4f46e5;text-align:center;padding:16px;background:#f0f0ff;border-radius:6px;margin:16px 0}
          .footer{padding:16px 32px;background:#f4f4f4;text-align:center;color:#999;font-size:12px}
          .alert{background:#fff3cd;border-left:4px solid #ffc107;padding:12px 16px;border-radius:4px;margin:16px 0}
          .success{background:#d4edda;border-left:4px solid #28a745;padding:12px 16px;border-radius:4px;margin:16px 0}
          table{width:100%;border-collapse:collapse;margin:16px 0}
          td{padding:8px 12px;border-bottom:1px solid #eee}
          td:first-child{font-weight:bold;color:#555;width:40%}
        </style></head>
        <body><div class="container">
          <div class="header"><h1>$title</h1></div>
          <div class="body">$body</div>
          <div class="footer">© ${java.time.Year.now().value} ERP SaaS. All rights reserved.</div>
        </div></body></html>
    """.trimIndent()

    fun welcome(firstName: String, appBaseUrl: String) = base("Welcome to ERP SaaS!", """
        <p>Hi <strong>$firstName</strong>,</p>
        <p>Your account has been created. Please verify your email to activate all features.</p>
        <a class="btn" href="$appBaseUrl/dashboard">Go to Dashboard</a>
    """)

    fun emailVerification(firstName: String, token: String, appBaseUrl: String) = base("Verify your email", """
        <p>${if (firstName.isNotBlank()) "Hi <strong>$firstName</strong>," else "Hi,"}</p>
        <p>Click below to verify your email. This link expires in <strong>1 hour</strong>.</p>
        <a class="btn" href="$appBaseUrl/auth/verify-email?token=$token">Verify Email</a>
        <p>If you didn't create an account, ignore this email.</p>
    """)

    fun forgotPassword(firstName: String, token: String, appBaseUrl: String) = base("Reset your password", """
        <p>${if (firstName.isNotBlank()) "Hi <strong>$firstName</strong>," else "Hi,"}</p>
        <p>Click below to reset your password. This link expires in <strong>1 hour</strong>.</p>
        <a class="btn" href="$appBaseUrl/auth/reset-password?token=$token">Reset Password</a>
        <div class="alert">If you didn't request this, secure your account immediately.</div>
    """)

    fun passwordChanged(firstName: String) = base("Password changed", """
        <p>Hi <strong>$firstName</strong>,</p>
        <div class="success">Your password has been changed successfully.</div>
        <p>If you didn't do this, contact support immediately.</p>
    """)

    fun accountDeactivated(firstName: String) = base("Account deactivated", """
        <p>Hi <strong>$firstName</strong>,</p>
        <p>Your account has been deactivated. Contact support if you think this is a mistake.</p>
    """)

    fun loginAlert(firstName: String, ipAddress: String?) = base("New login detected", """
        <p>Hi <strong>$firstName</strong>,</p>
        <table>
          <tr><td>IP Address</td><td>${ipAddress ?: "Unknown"}</td></tr>
          <tr><td>Time</td><td>${java.time.Instant.now()}</td></tr>
        </table>
        <div class="alert">If this wasn't you, reset your password immediately.</div>
    """)

    fun otpVerification(firstName: String, otp: String) = base("Your verification code", """
        <p>Hi <strong>$firstName</strong>,</p>
        <p>Use this code to complete verification. Expires in <strong>10 minutes</strong>.</p>
        <div class="code">$otp</div>
        <p>Never share this code with anyone.</p>
    """)
}
