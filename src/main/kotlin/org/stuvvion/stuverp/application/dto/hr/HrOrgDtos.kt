package org.stuvvion.stuverp.application.dto.hr

import org.stuvvion.stuverp.core.model.hr.access.HrPermission
import org.stuvvion.stuverp.core.model.hr.access.HrRole
import org.stuvvion.stuverp.core.model.hr.org.OrgUnitType
import org.stuvvion.stuverp.core.service.hr.org.CostCenterCommand
import org.stuvvion.stuverp.core.service.hr.org.OrgUnitCommand
import org.stuvvion.stuverp.core.service.hr.org.PositionCommand
import java.math.BigDecimal
import java.util.UUID

data class OrgUnitRequest(
    val parentId: UUID? = null,
    val type: OrgUnitType,
    val code: String,
    val name: String,
    val description: String? = null,
    val costCenterId: UUID? = null,
    val managerEmployeeId: UUID? = null,
    /** Obligatorio en actualizaciones (bloqueo optimista). */
    val version: Long? = null,
) {
    fun toCommand() = OrgUnitCommand(parentId, type, code, name, description, costCenterId, managerEmployeeId)
}

data class CostCenterRequest(val code: String, val name: String, val description: String? = null, val version: Long? = null) {
    fun toCommand() = CostCenterCommand(code, name, description)
}

data class PositionRequest(
    val orgUnitId: UUID,
    val code: String,
    val title: String,
    val description: String? = null,
    val responsibilities: String? = null,
    val requirements: String? = null,
    val reportsToPositionId: UUID? = null,
    val headcount: Int = 1,
    val salaryMin: BigDecimal? = null,
    val salaryMax: BigDecimal? = null,
    val version: Long? = null,
) {
    fun toCommand() = PositionCommand(orgUnitId, code, title, description, responsibilities, requirements,
        reportsToPositionId, headcount, salaryMin, salaryMax)
}

data class VersionRequest(val version: Long)

data class RoleGrantRequest(val userId: UUID, val role: HrRole)

data class HrAccessResponse(val userId: UUID, val tenantId: UUID, val owner: Boolean, val roles: Set<HrRole>, val permissions: Set<HrPermission>)
