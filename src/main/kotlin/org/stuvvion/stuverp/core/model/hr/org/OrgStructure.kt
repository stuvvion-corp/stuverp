package org.stuvvion.stuverp.core.model.hr.org

import java.math.BigDecimal
import java.time.Instant
import java.util.UUID

enum class OrgUnitType { COMPANY, BRANCH, ESTABLISHMENT, DEPARTMENT, AREA, UNIT }

/** Unidad organizacional (empresa, sucursal, establecimiento, departamento, área, unidad). Jerárquica vía [parentId]. */
data class OrgUnit(
    val id: UUID,
    val tenantId: UUID,
    val parentId: UUID?,
    val type: OrgUnitType,
    val code: String,
    val name: String,
    val description: String?,
    val costCenterId: UUID?,
    val managerEmployeeId: UUID?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "parentId" to parentId?.toString(), "type" to type.name, "code" to code, "name" to name,
        "description" to description, "costCenterId" to costCenterId?.toString(),
        "managerEmployeeId" to managerEmployeeId?.toString(), "active" to active, "version" to version,
    )
}

data class CostCenter(
    val id: UUID,
    val tenantId: UUID,
    val code: String,
    val name: String,
    val description: String?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "code" to code, "name" to name, "description" to description, "active" to active, "version" to version,
    )
}

/** Cargo/puesto con su perfil, línea de reporte (cargo superior) y banda salarial referencial. */
data class Position(
    val id: UUID,
    val tenantId: UUID,
    val orgUnitId: UUID,
    val code: String,
    val title: String,
    val description: String?,
    val responsibilities: String?,
    val requirements: String?,
    val reportsToPositionId: UUID?,
    val headcount: Int,
    val salaryMin: BigDecimal?,
    val salaryMax: BigDecimal?,
    val active: Boolean,
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    fun auditSnapshot(): Map<String, Any?> = mapOf(
        "orgUnitId" to orgUnitId.toString(), "code" to code, "title" to title, "description" to description,
        "responsibilities" to responsibilities, "requirements" to requirements,
        "reportsToPositionId" to reportsToPositionId?.toString(), "headcount" to headcount,
        "salaryMin" to salaryMin?.toPlainString(), "salaryMax" to salaryMax?.toPlainString(),
        "active" to active, "version" to version,
    )
}

/** Nodo del organigrama: unidad, sus cargos y sus unidades hijas. */
data class OrgChartNode(
    val unit: OrgUnit,
    val positions: List<Position>,
    val children: List<OrgChartNode>,
)
