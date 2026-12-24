package org.stuvvion.stuverp.core.model.erp

import java.time.Instant
import java.util.UUID

enum class ErpPermission { GL_READ, GL_WRITE, GL_CLOSE, BANK_READ, BANK_WRITE, INV_READ, INV_WRITE, PUR_READ, PUR_WRITE, PUR_APPROVE, PUR_RECEIVE, PUR_PAY, AR_READ, AR_WRITE, AR_COLLECT, FA_READ, FA_WRITE, FA_DEPRECIATE, BUD_READ, BUD_WRITE, BUD_APPROVE, ORG_READ, ORG_WRITE, WF_READ, WF_SUBMIT, WF_ADMIN, MFG_READ, MFG_WRITE, PRJ_READ, PRJ_WRITE, MNT_READ, MNT_WRITE, QA_READ, QA_WRITE, LOG_READ, LOG_WRITE, ACCESS_ADMIN }

/** Roles con separación de funciones: quien registra no cierra períodos; quien maneja bodega no asienta; el auditor solo lee. */
enum class ErpRole(val permissions: Set<ErpPermission>) {
    ACCOUNTANT(setOf(ErpPermission.GL_READ, ErpPermission.GL_WRITE, ErpPermission.BANK_READ, ErpPermission.AR_READ, ErpPermission.AR_WRITE, ErpPermission.FA_READ, ErpPermission.FA_WRITE, ErpPermission.BUD_READ, ErpPermission.BUD_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    TREASURER(setOf(ErpPermission.BANK_READ, ErpPermission.BANK_WRITE, ErpPermission.GL_READ, ErpPermission.GL_WRITE, ErpPermission.PUR_READ, ErpPermission.PUR_PAY, ErpPermission.AR_READ, ErpPermission.AR_COLLECT, ErpPermission.BUD_READ, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    FINANCE_CONTROLLER(setOf(ErpPermission.GL_READ, ErpPermission.GL_WRITE, ErpPermission.GL_CLOSE, ErpPermission.BANK_READ, ErpPermission.BANK_WRITE, ErpPermission.INV_READ, ErpPermission.PUR_READ, ErpPermission.PUR_APPROVE, ErpPermission.AR_READ, ErpPermission.AR_WRITE, ErpPermission.AR_COLLECT, ErpPermission.FA_READ, ErpPermission.FA_WRITE, ErpPermission.FA_DEPRECIATE, ErpPermission.BUD_READ, ErpPermission.BUD_WRITE, ErpPermission.BUD_APPROVE, ErpPermission.ORG_READ, ErpPermission.ORG_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT, ErpPermission.WF_ADMIN, ErpPermission.PRJ_READ)),
    WAREHOUSE_MANAGER(setOf(ErpPermission.INV_READ, ErpPermission.INV_WRITE, ErpPermission.PUR_READ, ErpPermission.PUR_RECEIVE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Compra y registra facturas de proveedor; NO aprueba ni paga (separación de funciones). */
    PURCHASER(setOf(ErpPermission.PUR_READ, ErpPermission.PUR_WRITE, ErpPermission.INV_READ, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Vende y registra facturas de venta; NO cobra (separación de funciones). */
    SALES(setOf(ErpPermission.AR_READ, ErpPermission.AR_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Planifica y reporta producción (consume y da entrada a inventario). */
    PRODUCTION_MANAGER(setOf(ErpPermission.MFG_READ, ErpPermission.MFG_WRITE, ErpPermission.INV_READ, ErpPermission.INV_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Planifica proyectos y ve sus costos; las horas las registra cada persona con cualquier rol ERP. */
    PROJECT_MANAGER(setOf(ErpPermission.PRJ_READ, ErpPermission.PRJ_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Equipos, planes preventivos y órdenes de trabajo; consume repuestos de bodega. */
    MAINTENANCE_MANAGER(setOf(ErpPermission.MNT_READ, ErpPermission.MNT_WRITE, ErpPermission.INV_READ, ErpPermission.INV_WRITE, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Inspecciona, registra no conformidades y bloquea o libera lotes. */
    QUALITY_MANAGER(setOf(ErpPermission.QA_READ, ErpPermission.QA_WRITE, ErpPermission.INV_READ, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    /** Transportistas, envíos de entregas, seguimiento y flete. */
    LOGISTICS_MANAGER(setOf(ErpPermission.LOG_READ, ErpPermission.LOG_WRITE, ErpPermission.INV_READ, ErpPermission.WF_READ, ErpPermission.WF_SUBMIT)),
    ERP_AUDITOR(setOf(ErpPermission.LOG_READ, ErpPermission.MNT_READ, ErpPermission.QA_READ, ErpPermission.PRJ_READ, ErpPermission.MFG_READ, ErpPermission.GL_READ, ErpPermission.BANK_READ, ErpPermission.INV_READ, ErpPermission.PUR_READ, ErpPermission.AR_READ, ErpPermission.FA_READ, ErpPermission.BUD_READ, ErpPermission.ORG_READ, ErpPermission.WF_READ)),
}

data class ErpRoleGrant(val tenantId: UUID, val userId: UUID, val role: ErpRole, val grantedBy: UUID, val grantedAt: Instant)

data class ErpActor(val userId: UUID, val tenantId: UUID, val roles: Set<ErpRole>, val isOwner: Boolean) {
    fun can(p: ErpPermission) = isOwner || roles.any { p in it.permissions }
}
