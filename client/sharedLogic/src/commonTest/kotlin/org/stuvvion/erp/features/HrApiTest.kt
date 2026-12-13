package org.stuvvion.erp.features

import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.stuvvion.erp.core.http.ApiError
import org.stuvvion.erp.core.http.ApiResult
import org.stuvvion.erp.core.mockClient
import org.stuvvion.erp.features.hr.EmployeeFilter
import org.stuvvion.erp.features.hr.HrApi
import org.stuvvion.erp.features.hr.HrPermission
import org.stuvvion.erp.features.hr.LeaveRequestBody
import org.stuvvion.erp.features.hr.SelfPunchRequest

class HrApiTest {
    private val json = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun employeesSendsFiltersAndDecodesBigDecimalAsText() = runTest {
        var query = ""
        var path = ""
        val api = HrApi(mockClient { req ->
            path = req.url.encodedPath; query = req.url.encodedQuery
            respond(
                """[{"id":"e1","tenantId":"t1","idType":"CEDULA","idNumber":"0102030405","firstName":"Ana","lastName":"Paz",
                   "hireDate":"2024-01-02","status":"ACTIVE","baseSalary":1250.50,"version":3,"createdAt":"2024-01-02T00:00:00Z"}]""",
                HttpStatusCode.OK, json,
            )
        })
        val r = api.employees(EmployeeFilter(status = "ACTIVE", search = "ana", limit = 20))
        val e = assertIs<ApiResult.Success<List<org.stuvvion.erp.features.hr.Employee>>>(r).value.single()
        assertEquals("/api/v1/hr/employees", path)
        assertTrue(query.contains("status=ACTIVE") && query.contains("search=ana") && query.contains("limit=20"))
        assertFalse(query.contains("orgUnitId"))
        assertEquals("1250.50", e.baseSalary)
        assertEquals("Ana Paz", e.fullName)
    }

    @Test
    fun hiddenSalaryIsNull() = runTest {
        val api = HrApi(mockClient {
            respond("""{"id":"e1","idType":"CEDULA","idNumber":"1","firstName":"A","lastName":"B","hireDate":"2024-01-02","status":"ACTIVE","baseSalary":null,"version":1}""", HttpStatusCode.OK, json)
        })
        assertNull(api.employee("e1").getOrNull()?.baseSalary)
    }

    @Test
    fun accessHelperHonoursOwner() = runTest {
        val api = HrApi(mockClient { respond("""{"userId":"u","tenantId":"t","owner":true,"roles":[],"permissions":[]}""", HttpStatusCode.OK, json) })
        val access = api.myAccess().getOrNull()!!
        assertTrue(access.can(HrPermission.PAYROLL_APPROVE))
    }

    @Test
    fun leaveRequestPostsBody() = runTest {
        var body = ""
        var method = HttpMethod.Get
        val api = HrApi(mockClient { req ->
            method = req.method; body = req.body.toByteArray().decodeToString()
            respond(
                """{"id":"l1","employeeId":"e1","leaveTypeId":"t1","startDate":"2026-12-20","endDate":"2026-12-22","quantity":3,"unit":"DAYS","status":"PENDING","version":0}""",
                HttpStatusCode.Created, json,
            )
        })
        val r = api.requestLeave(LeaveRequestBody("t1", "2026-12-20", "2026-12-22", reason = "Viaje"))
        assertEquals(HttpMethod.Post, method)
        assertTrue(body.contains("\"leaveTypeId\":\"t1\"") && body.contains("\"reason\":\"Viaje\""))
        assertEquals("3", r.getOrNull()?.quantity)
    }

    @Test
    fun rejectSendsVersionAndComment() = runTest {
        var path = ""
        var body = ""
        val api = HrApi(mockClient { req ->
            path = req.url.encodedPath; body = req.body.toByteArray().decodeToString()
            respond("""{"id":"l1","employeeId":"e1","leaveTypeId":"t1","startDate":"x","endDate":"x","quantity":"1","unit":"DAYS","status":"REJECTED","version":1}""", HttpStatusCode.OK, json)
        })
        api.rejectLeave("l1", 0, "Sin cobertura")
        assertEquals("/api/v1/hr/leave/requests/l1/reject", path)
        assertEquals("""{"version":0,"comment":"Sin cobertura"}""", body)
    }

    @Test
    fun punchAndDailyUseSelfServiceRoutes() = runTest {
        val paths = mutableListOf<String>()
        val api = HrApi(mockClient { req ->
            paths += req.url.encodedPath + "?" + req.url.encodedQuery
            if (req.method == HttpMethod.Post) respond("""{"id":"p1","employeeId":"e1","at":"2026-12-13T13:00:00Z","type":"IN","source":"SELF"}""", HttpStatusCode.Created, json)
            else respond("""[{"date":"2026-12-12","status":"LATE","lateMinutes":12,"workedMinutes":470}]""", HttpStatusCode.OK, json)
        })
        api.punch(SelfPunchRequest("IN"))
        val days = api.myDailyAttendance("2026-12-01", "2026-12-13").getOrNull()!!
        assertEquals("/api/v1/hr/attendance/me/punch?", paths[0])
        assertEquals("/api/v1/hr/attendance/me/daily?from=2026-12-01&to=2026-12-13", paths[1])
        assertEquals(12, days.single().lateMinutes)
    }

    @Test
    fun payrollCalculateAndConflict() = runTest {
        val api = HrApi(mockClient { req ->
            if (req.url.encodedPath.endsWith("/calculate"))
                respond("""{"id":"r1","period":"2026-11-01","status":"CALCULATED","employees":4,"totalGross":"4000.00","totalNet":3622.0,"totalEmployer":"500","version":1}""", HttpStatusCode.OK, json)
            else respond("""{"title":"Conflict","status":409,"detail":"El rol fue modificado por otro usuario"}""", HttpStatusCode.Conflict, headersOf(HttpHeaders.ContentType, "application/problem+json"))
        })
        assertEquals("3622.0", api.calculatePayroll("2026-11").getOrNull()?.totalNet)
        val failure = assertIs<ApiResult.Failure>(api.approvePayroll("r1", 0))
        assertEquals("El rol fue modificado por otro usuario", assertIs<ApiError.Conflict>(failure.error).message)
    }
}
