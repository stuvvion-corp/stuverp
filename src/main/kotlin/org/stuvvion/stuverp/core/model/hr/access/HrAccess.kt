package org.stuvvion.stuverp.core.model.hr.access

import java.time.Instant
import java.util.UUID

enum class HrPermission {
    ORG_READ, ORG_WRITE,
    EMPLOYEE_READ, EMPLOYEE_WRITE,
    /** Ver/editar remuneración: permiso por campo, separado del expediente. */
    COMPENSATION_READ, COMPENSATION_WRITE,
    AUDIT_READ,
    /** Datos bancarios: ver número completo / registrar cuenta. Solo HR_ADMIN y OWNER. */
    BANKING_READ, BANKING_WRITE,
    /** Asistencia: jornadas, feriados, marcaciones de terceros y reportes. */
    ATTENDANCE_READ, ATTENDANCE_WRITE,
    /** Ausencias: consultar solicitudes/saldos de terceros; configurar tipos, políticas y ajustes; aprobar cualquier solicitud. */
    LEAVE_READ, LEAVE_WRITE, LEAVE_APPROVE,
    /** Nómina: consultar roles; parámetros, novedades y cálculo; aprobar el rol del período. */
    PAYROLL_READ, PAYROLL_WRITE, PAYROLL_APPROVE,
    /** Desvinculación: consultar procesos; registrar y gestionar checklist/liquidación; aprobar la salida. */
    OFFBOARDING_READ, OFFBOARDING_WRITE, OFFBOARDING_APPROVE,
    /** Contratos y documentos generados: plantillas, generación, solicitudes de firma y carga de firmados. */
    CONTRACT_READ, CONTRACT_WRITE,
    /** Reclutamiento (ATS): consultar; gestionar vacantes, candidatos, pipeline, evaluaciones y ofertas; aprobar solicitudes y ofertas. */
    RECRUITMENT_READ, RECRUITMENT_WRITE, RECRUITMENT_APPROVE,
    /** Desempeño: ciclos, metas, evaluaciones de terceros, calibración, planes de mejora y matriz de talento. */
    PERFORMANCE_READ, PERFORMANCE_WRITE,
    /** Desarrollo: catálogo y convocatorias de capacitación, requisitos por cargo, brechas, rutas y planes de carrera. */
    DEVELOPMENT_READ, DEVELOPMENT_WRITE,
    /** Planes de sucesión (confidencial). */
    SUCCESSION_MANAGE,
    /** Gestión institucional: publicaciones, comités/actas, tipos de solicitud y su aprobación, eventos, encuestas de clima. */
    INSTITUTIONAL_READ, INSTITUTIONAL_WRITE,
    /** Denuncias e investigaciones confidenciales (bandeja y asignación de investigadores). */
    CASE_MANAGE,
    /** Procesos disciplinarios: abrir/notificar y resolver/decidir apelaciones (separados). */
    DISCIPLINARY_MANAGE, DISCIPLINARY_RESOLVE,
    /** IA: configurar política del tenant (habilitación, modelo, límites, precios) y consultar consumo y trazas. */
    AI_ADMIN,
    /** Documentos médicos y disciplinarios. Solo HR_ADMIN y OWNER. */
    CONFIDENTIAL_DOCS,
    /** Asignar/revocar roles de RR. HH. */
    ACCESS_ADMIN,
}

/** Roles de RR. HH. del ERP. Management solo emite OWNER/MEMBER; el detalle fino vive aquí (ERP-F-10). */
enum class HrRole(val permissions: Set<HrPermission>) {
    HR_ADMIN(HrPermission.entries.toSet()),
    HR_MANAGER(
        setOf(
            HrPermission.ORG_READ, HrPermission.ORG_WRITE, HrPermission.EMPLOYEE_READ, HrPermission.EMPLOYEE_WRITE,
            HrPermission.COMPENSATION_READ, HrPermission.COMPENSATION_WRITE, HrPermission.AUDIT_READ,
            HrPermission.ATTENDANCE_READ, HrPermission.ATTENDANCE_WRITE,
            HrPermission.LEAVE_READ, HrPermission.LEAVE_WRITE, HrPermission.LEAVE_APPROVE,
            HrPermission.PAYROLL_READ, HrPermission.PAYROLL_WRITE,
            HrPermission.OFFBOARDING_READ, HrPermission.OFFBOARDING_WRITE,
            HrPermission.CONTRACT_READ, HrPermission.CONTRACT_WRITE,
            HrPermission.RECRUITMENT_READ, HrPermission.RECRUITMENT_WRITE,
            HrPermission.PERFORMANCE_READ, HrPermission.PERFORMANCE_WRITE,
            HrPermission.DEVELOPMENT_READ, HrPermission.DEVELOPMENT_WRITE, HrPermission.SUCCESSION_MANAGE,
            HrPermission.INSTITUTIONAL_READ, HrPermission.INSTITUTIONAL_WRITE, HrPermission.DISCIPLINARY_MANAGE,
        )
    ),
    /** Oficial de ética / comité de denuncias: solo la bandeja confidencial. */
    ETHICS_OFFICER(setOf(HrPermission.ORG_READ, HrPermission.CASE_MANAGE)),
    HR_ANALYST(setOf(HrPermission.ORG_READ, HrPermission.EMPLOYEE_READ, HrPermission.ATTENDANCE_READ, HrPermission.LEAVE_READ, HrPermission.RECRUITMENT_READ, HrPermission.DEVELOPMENT_READ)),
    HR_AUDITOR(setOf(HrPermission.ORG_READ, HrPermission.EMPLOYEE_READ, HrPermission.AUDIT_READ, HrPermission.ATTENDANCE_READ, HrPermission.LEAVE_READ)),
}

/** Identidad autenticada (token de Management): `sub`, `org_id` y `role`. */
data class AuthenticatedPrincipal(val userId: UUID, val tenantId: UUID, val managementRole: String?)

data class HrActor(
    val userId: UUID,
    val tenantId: UUID,
    val roles: Set<HrRole>,
    val isOwner: Boolean,
) {
    val permissions: Set<HrPermission> =
        if (isOwner) HrPermission.entries.toSet() else roles.flatMapTo(mutableSetOf()) { it.permissions }

    fun can(permission: HrPermission) = permission in permissions
}

data class HrRoleGrant(
    val tenantId: UUID,
    val userId: UUID,
    val role: HrRole,
    val grantedBy: UUID,
    val grantedAt: Instant,
)

data class HrAuditEvent(
    val id: UUID,
    val tenantId: UUID,
    val actorId: UUID,
    val action: String,
    val entityType: String,
    val entityId: UUID,
    val before: Map<String, Any?>?,
    val after: Map<String, Any?>?,
    val occurredAt: Instant,
)
