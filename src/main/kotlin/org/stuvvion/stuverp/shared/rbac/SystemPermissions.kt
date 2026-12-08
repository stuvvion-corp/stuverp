package org.stuvvion.stuverp.shared.rbac

import org.stuvvion.stuverp.core.model.auth.Permission

object SystemPermissions {

    const val INVOICE_READ = "INVOICE_READ"
    const val INVOICE_CREATE = "INVOICE_CREATE"
    const val INVOICE_UPDATE = "INVOICE_UPDATE"
    const val INVOICE_DELETE = "INVOICE_DELETE"

    const val USER_READ = "USER_READ"
    const val USER_CREATE = "USER_CREATE"
    const val USER_ASSIGN_ROLE = "USER_ASSIGN_ROLE"

    const val ACCOUNTING_CLOSE_PERIOD = "ACCOUNTING_CLOSE_PERIOD"
}