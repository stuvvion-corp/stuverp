package org.stuvvion.stuverp.hr

import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.ReactiveSecurityContextHolder
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.web.server.WebFilter
import org.stuvvion.stuverp.application.rest.hr.HrAccessController
import org.stuvvion.stuverp.application.rest.hr.HrExceptionHandler
import org.stuvvion.stuverp.application.rest.hr.HrOrgController
import org.stuvvion.stuverp.application.rest.hr.EmployeeFileController
import org.stuvvion.stuverp.application.rest.hr.EmployeeDocumentController
import org.stuvvion.stuverp.core.service.hr.employee.EmployeeFileService
import org.stuvvion.stuverp.core.service.hr.access.HrAccessService
import org.stuvvion.stuverp.core.service.hr.access.HrAuditQueryService
import org.stuvvion.stuverp.core.service.hr.org.OrgStructureService
import org.stuvvion.stuverp.infrastructure.security.hr.JwtCurrentPrincipalAdapter
import java.time.Instant
import java.util.UUID

/** Capa HTTP: identidad desde el JWT, binding JSON y traducción de errores a 403/404/409/422/400. */
class HrOrgControllerWebTest {
    private val tenant = UUID.randomUUID()
    private val repo = InMemoryOrgRepo()
    private val grants = InMemoryGrants()
    private val audit = InMemoryAudit()
    private val access = HrAccessService(JwtCurrentPrincipalAdapter(), grants, audit, DirectUnitOfWork)
    private val file = InMemoryEmployeeFile()
    private val service = OrgStructureService(access, repo, file, audit, DirectUnitOfWork)
    private val employees = EmployeeFileService(access, file, repo, file, audit, DirectUnitOfWork)
    private val documents = org.stuvvion.stuverp.core.service.hr.employee.EmployeeDocumentService(access, file, InMemoryDocuments(), InMemoryStorage(), audit, DirectUnitOfWork)

    private fun client(role: String, org: UUID? = tenant, sub: String = UUID.randomUUID().toString()): WebTestClient {
        val claims = buildMap<String, Any> { put("sub", sub); put("role", role); org?.let { put("org_id", it.toString()) } }
        val jwt = Jwt("t", Instant.now(), Instant.now().plusSeconds(300), mapOf("alg" to "RS256"), claims)
        val auth = JwtAuthenticationToken(jwt, listOf(SimpleGrantedAuthority("ROLE_$role")), sub)
        return WebTestClient.bindToController(HrOrgController(service), HrAccessController(access, HrAuditQueryService(access, audit)),
            EmployeeFileController(employees), EmployeeDocumentController(documents))
            .controllerAdvice(HrExceptionHandler())
            .webFilter<WebTestClient.ControllerSpec>(WebFilter { ex, chain ->
                chain.filter(ex).contextWrite(ReactiveSecurityContextHolder.withAuthentication(auth))
            })
            .build()
    }

    @Test
    fun `owner crea y consulta unidad, organigrama y auditoria`() {
        val owner = client("OWNER")
        val id = owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"COMPANY","code":"acme","name":"Acme S.A."}""")
            .exchange().expectStatus().isCreated
            .expectBody().jsonPath("$.code").isEqualTo("ACME").jsonPath("$.version").isEqualTo(0)
            .returnResult().responseBody!!.let { Regex("\"id\":\"([0-9a-f-]{36})\"").find(String(it))!!.groupValues[1] }
        owner.get().uri("/api/v1/hr/org/units/$id").exchange().expectStatus().isOk
        owner.get().uri("/api/v1/hr/org/chart").exchange().expectStatus().isOk.expectBody().jsonPath("$[0].unit.code").isEqualTo("ACME")
        owner.get().uri("/api/v1/hr/audit?entityType=org_unit").exchange().expectStatus().isOk
            .expectBody().jsonPath("$[0].action").isEqualTo("ORG_UNIT_CREATED")
        owner.get().uri("/api/v1/hr/me/access").exchange().expectStatus().isOk.expectBody().jsonPath("$.owner").isEqualTo(true)
    }

    @Test
    fun `codigos de error`() {
        val owner = client("OWNER")
        owner.get().uri("/api/v1/hr/org/units").exchange().expectStatus().isOk
        client("MEMBER").get().uri("/api/v1/hr/org/units").exchange().expectStatus().isForbidden
        client("OWNER", org = null).get().uri("/api/v1/hr/org/units").exchange().expectStatus().isForbidden
        owner.get().uri("/api/v1/hr/org/units/${UUID.randomUUID()}").exchange().expectStatus().isNotFound
        owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"DEPARTMENT","code":"TI","name":"TI"}""").exchange().expectStatus().isEqualTo(422)
        owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"NOPE","code":"TI","name":"TI"}""").exchange().expectStatus().isBadRequest
        owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"COMPANY","code":"DUP","name":"A"}""").exchange().expectStatus().isCreated
        owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"COMPANY","code":"dup","name":"B"}""").exchange().expectStatus().isEqualTo(409)
        owner.get().uri("/api/v1/hr/audit?limit=0").exchange().expectStatus().isEqualTo(422)
    }

    @Test
    fun `asignacion de rol habilita lectura`() {
        val user = UUID.randomUUID()
        client("OWNER").post().uri("/api/v1/hr/access/grants").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"userId":"$user","role":"HR_ANALYST"}""").exchange().expectStatus().isCreated
        val analyst = client("MEMBER", sub = user.toString())
        analyst.get().uri("/api/v1/hr/org/units").exchange().expectStatus().isOk
        analyst.post().uri("/api/v1/hr/org/cost-centers").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"code":"CC1","name":"X"}""").exchange().expectStatus().isForbidden
        client("OWNER").delete().uri("/api/v1/hr/access/grants/$user/HR_ANALYST").exchange().expectStatus().isNoContent
        analyst.get().uri("/api/v1/hr/org/units").exchange().expectStatus().isForbidden
    }

    @Test
    fun `alta de colaborador por HTTP y salario enmascarado para analista`() {
        val owner = client("OWNER")
        fun idOf(body: ByteArray?) = Regex("\"id\":\"([0-9a-f-]{36})\"").find(String(body!!))!!.groupValues[1]
        val unit = idOf(owner.post().uri("/api/v1/hr/org/units").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"type":"COMPANY","code":"ACME","name":"Acme"}""").exchange().expectBody().returnResult().responseBody)
        val pos = idOf(owner.post().uri("/api/v1/hr/org/positions").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"orgUnitId":"$unit","code":"AN","title":"Analista"}""").exchange().expectStatus().isCreated.expectBody().returnResult().responseBody)
        val hire = """{"personal":{"idType":"CEDULA","idNumber":"1710034065","firstName":"Ana","lastName":"Paz","birthDate":"1990-05-01"},
            "hireDate":"2026-01-05","positionId":"$pos","baseSalary":900.00}"""
        val emp = idOf(owner.post().uri("/api/v1/hr/employees").contentType(MediaType.APPLICATION_JSON).bodyValue(hire)
            .exchange().expectStatus().isCreated.expectBody().jsonPath("$.hireDate").isEqualTo("2026-01-05")
            .jsonPath("$.baseSalary").isEqualTo(900.0).returnResult().responseBody)
        owner.post().uri("/api/v1/hr/employees").contentType(MediaType.APPLICATION_JSON).bodyValue(hire).exchange().expectStatus().isEqualTo(409)
        val user = UUID.randomUUID()
        owner.post().uri("/api/v1/hr/access/grants").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("""{"userId":"$user","role":"HR_ANALYST"}""").exchange().expectStatus().isCreated
        client("MEMBER", sub = user.toString()).get().uri("/api/v1/hr/employees/$emp").exchange().expectStatus().isOk
            .expectBody().jsonPath("$.baseSalary").doesNotExist().jsonPath("$.idNumber").isEqualTo("1710034065")
        owner.get().uri("/api/v1/hr/employees/$emp/assignments").exchange().expectStatus().isOk
            .expectBody().jsonPath("$[0].reason").isEqualTo("HIRE")
    }

    @Test
    fun `subida multipart y descarga de documento`() {
        val owner = client("OWNER")
        val ts = Instant.now()
        val emp = UUID.randomUUID()
        file.employees[emp] = org.stuvvion.stuverp.core.model.hr.employee.EmployeeRecord(emp, tenant,
            org.stuvvion.stuverp.core.model.hr.employee.IdType.CEDULA, "1710034065", "Ana", "Paz", null, null, null, null, null, null,
            java.time.LocalDate.of(2026, 1, 5), org.stuvvion.stuverp.core.model.hr.employee.EmployeeStatus.ACTIVE, null, null, null,
            java.math.BigDecimal.TEN, 0, ts, ts)
        val parts = org.springframework.http.client.MultipartBodyBuilder().apply {
            part("file", object : org.springframework.core.io.ByteArrayResource(PDF_BYTES) { override fun getFilename() = "contrato.pdf" })
                .contentType(MediaType.APPLICATION_PDF)
        }.build()
        val body = owner.post().uri("/api/v1/hr/employees/$emp/documents?category=CONTRACT&title=Contrato")
            .contentType(MediaType.MULTIPART_FORM_DATA).body(org.springframework.web.reactive.function.BodyInserters.fromMultipartData(parts))
            .exchange().expectStatus().isCreated.expectBody()
            .jsonPath("$.version.version").isEqualTo(1).jsonPath("$.version.storageKey").doesNotExist()
            .returnResult().responseBody!!
        val docId = Regex("\"document\":\\{\"id\":\"([0-9a-f-]{36})\"").find(String(body))!!.groupValues[1]
        owner.get().uri("/api/v1/hr/employees/$emp/documents/$docId/content").exchange().expectStatus().isOk
            .expectHeader().contentType(MediaType.APPLICATION_PDF)
            .expectHeader().valueEquals("X-Content-Type-Options", "nosniff")
            .expectBody().consumeWith { kotlin.test.assertContentEquals(PDF_BYTES, it.responseBody) }
    }
}
