package org.stuvvion.erp.features.hr

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.encodeURLPathPart
import org.stuvvion.erp.core.http.ApiResult
import org.stuvvion.erp.core.http.callApi

/** RR. HH. del ERP (`/api/v1/hr`). Rutas relativas a la base URL del ERP. El backend aplica RBAC y aislamiento por tenant. */
class HrApi(private val http: HttpClient) {

    suspend fun myAccess(): ApiResult<HrAccess> = http.callApi { get("$BASE/me/access") }

    // ---- Expediente ---------------------------------------------------------------------------
    suspend fun employees(filter: EmployeeFilter = EmployeeFilter()): ApiResult<List<Employee>> = http.callApi {
        get("$BASE/employees") {
            parameter("status", filter.status)
            parameter("orgUnitId", filter.orgUnitId)
            parameter("positionId", filter.positionId)
            parameter("search", filter.search?.takeIf { it.isNotBlank() })
            parameter("limit", filter.limit)
            parameter("offset", filter.offset)
        }
    }

    suspend fun employee(id: String): ApiResult<Employee> = http.callApi { get("$BASE/employees/${id.seg()}") }

    suspend fun hire(request: HireRequest): ApiResult<Employee> = http.callApi { postJson("$BASE/employees", request) }

    suspend fun changeStatus(id: String, version: Long, status: String): ApiResult<Employee> =
        http.callApi { postJson("$BASE/employees/${id.seg()}/status", StatusRequest(version, status)) }

    // ---- Estructura organizacional -----------------------------------------------------------
    suspend fun orgUnits(includeInactive: Boolean = false): ApiResult<List<OrgUnit>> =
        http.callApi { get("$BASE/org/units") { parameter("includeInactive", includeInactive) } }

    suspend fun createOrgUnit(request: OrgUnitRequest): ApiResult<OrgUnit> = http.callApi { postJson("$BASE/org/units", request) }

    suspend fun costCenters(includeInactive: Boolean = false): ApiResult<List<CostCenter>> =
        http.callApi { get("$BASE/org/cost-centers") { parameter("includeInactive", includeInactive) } }

    suspend fun createCostCenter(request: CostCenterRequest): ApiResult<CostCenter> =
        http.callApi { postJson("$BASE/org/cost-centers", request) }

    suspend fun positions(orgUnitId: String? = null, includeInactive: Boolean = false): ApiResult<List<Position>> =
        http.callApi { get("$BASE/org/positions") { parameter("orgUnitId", orgUnitId); parameter("includeInactive", includeInactive) } }

    suspend fun createPosition(request: PositionRequest): ApiResult<Position> = http.callApi { postJson("$BASE/org/positions", request) }

    // ---- Ausencias ----------------------------------------------------------------------------
    suspend fun leaveTypes(): ApiResult<List<LeaveType>> = http.callApi { get("$BASE/leave/types") }

    suspend fun myVacationBalance(): ApiResult<VacationBalance> = http.callApi { get("$BASE/leave/me/balance") }

    suspend fun myLeaveRequests(from: String? = null, to: String? = null): ApiResult<List<LeaveRequest>> =
        http.callApi { get("$BASE/leave/me/requests") { parameter("from", from); parameter("to", to) } }

    suspend fun requestLeave(body: LeaveRequestBody): ApiResult<LeaveRequest> = http.callApi { postJson("$BASE/leave/me/requests", body) }

    suspend fun pendingApprovals(): ApiResult<List<LeaveRequest>> = http.callApi { get("$BASE/leave/approvals") }

    suspend fun approveLeave(id: String, version: Long, comment: String? = null): ApiResult<LeaveRequest> =
        http.callApi { postJson("$BASE/leave/requests/${id.seg()}/approve", LeaveDecision(version, comment)) }

    /** El backend exige comentario al rechazar. */
    suspend fun rejectLeave(id: String, version: Long, comment: String): ApiResult<LeaveRequest> =
        http.callApi { postJson("$BASE/leave/requests/${id.seg()}/reject", LeaveDecision(version, comment)) }

    suspend fun cancelLeave(id: String, version: Long, comment: String? = null): ApiResult<LeaveRequest> =
        http.callApi { postJson("$BASE/leave/requests/${id.seg()}/cancel", LeaveDecision(version, comment)) }

    // ---- Asistencia ---------------------------------------------------------------------------
    suspend fun punch(request: SelfPunchRequest): ApiResult<Punch> = http.callApi { postJson("$BASE/attendance/me/punch", request) }

    /** [from]/[to] en formato AAAA-MM-DD (obligatorios). */
    suspend fun myDailyAttendance(from: String, to: String): ApiResult<List<DailyAttendance>> =
        http.callApi { get("$BASE/attendance/me/daily") { parameter("from", from); parameter("to", to) } }

    // ---- Nómina -------------------------------------------------------------------------------
    suspend fun payrollRuns(year: Int): ApiResult<List<PayrollRun>> = http.callApi { get("$BASE/payroll/runs") { parameter("year", year) } }

    /** [period] AAAA-MM. Recalcula si el rol no está aprobado. */
    suspend fun calculatePayroll(period: String): ApiResult<PayrollRun> =
        http.callApi { post("$BASE/payroll/runs/${period.seg()}/calculate") }

    suspend fun approvePayroll(runId: String, version: Long): ApiResult<PayrollRun> =
        http.callApi { postJson("$BASE/payroll/runs/${runId.seg()}/approve", VersionRequest(version)) }

    suspend fun payrollLines(runId: String): ApiResult<List<PayrollLine>> = http.callApi { get("$BASE/payroll/runs/${runId.seg()}/lines") }

    suspend fun myPayslips(): ApiResult<List<Payslip>> = http.callApi { get("$BASE/payroll/me/payslips") }

    private suspend inline fun <reified B> HttpClient.postJson(path: String, body: B) = post(path) {
        contentType(ContentType.Application.Json)
        if (body != null) setBody(body)
    }

    private fun String.seg() = encodeURLPathPart()

    private companion object { const val BASE = "api/v1/hr" }
}
