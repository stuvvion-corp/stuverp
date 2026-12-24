package org.stuvvion.stuverp

import org.junit.jupiter.api.Assertions.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.stuvvion.stuverp.core.saas.TenantContextHolder
import reactor.core.publisher.Mono
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.stuvvion.stuverp.gl.SriXml
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Date
import java.util.UUID

/**
 * Levanta el contexto completo con PostgreSQL real. Los servicios externos (Redis, Management, IA, correo) usan valores
 * ficticios: basta con que la configuración resuelva y los beans encajen. Se omite si no hay Docker.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StuverpApplicationTests {
    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()

    /** Token como los de Management: RS256 y `iss` en texto plano, no una URL. */
    private fun token(role: String = "OWNER", issuer: String = "stuvvion-management-tenant", org: UUID = UUID.randomUUID(), user: UUID = UUID.randomUUID()): String =
        SignedJWT(
            JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.keyID).build(),
            JWTClaimsSet.Builder().issuer(issuer).audience("stuvvion-management").subject(user.toString())
                .claim("org_id", org.toString()).claim("role", role).expirationTime(Date(System.currentTimeMillis() + 300_000)).build(),
        ).apply { sign(RSASSASigner(key)) }.serialize()

    private fun get(path: String, token: String? = null): HttpResponse<String> =
        http.send(HttpRequest.newBuilder(URI("http://localhost:$port$path")).apply { token?.let { header("Authorization", "Bearer $it") } }.build(), HttpResponse.BodyHandlers.ofString())

    @Test
    fun `acepta los tokens de Management y rechaza los demas`() {
        assertEquals(200, get("/api/v1/erp/access/me", token()).statusCode())
        assertEquals(401, get("/api/v1/erp/access/me", token(issuer = "otro")).statusCode())
        assertEquals(401, get("/api/v1/erp/access/me").statusCode())
    }

    @Test
    fun `sin el ERP contratado no se entra aunque la cuenta sea valida`() {
        val org = UUID.randomUUID().also { unpaid += it }
        val response = get("/api/v1/hr/me/access", token(org = org))
        assertEquals(402, response.statusCode())
        assertTrue("module.erp" in response.body(), response.body())
    }

    private fun post(path: String, token: String, body: String = "{}", expect: Int = 200): String {
        val r = http.send(HttpRequest.newBuilder(URI("http://localhost:$port$path")).header("Authorization", "Bearer $token").header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(expect, r.statusCode(), "$path: ${r.body()}"); return r.body()
    }
    private fun id(json: String) = Regex("\"id\":\"([0-9a-f-]{36})\"").find(json)!!.groupValues[1]
    private fun put(path: String, token: String, body: String, expect: Int) {
        val r = http.send(HttpRequest.newBuilder(URI("http://localhost:$port$path")).header("Authorization", "Bearer $token")
            .header("Content-Type", "application/json").PUT(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(expect, r.statusCode(), "PUT $path: ${r.body()}")
    }

    private fun has(json: String, vararg parts: String) = parts.forEach { assertTrue(it in json, "falta $it en $json") }

    /** Flujo real por HTTP: compra, inventario, venta, documentos del SRI, reposición y mayor cuadrado. */
    @Test
    fun `ciclo de compra y venta de extremo a extremo`() {
        val org = UUID.randomUUID(); val t = token(org = org); val approver = token(org = org); val stranger = token()
        val today = java.time.LocalDate.now(); val mine = "1790012345001"; val other = "0990012345001"
        post("/api/v1/gl/accounts/seed", t)
        post("/api/v1/org/entities", t, """{"code":"MIA","legalName":"Mi Empresa","taxId":"$mine","countryCode":"EC","currency":"USD"}""", 201)
        val wh = id(post("/api/v1/inventory/warehouses", t, """{"code":"B1","name":"Bodega"}""", 201))
        val item = id(post("/api/v1/inventory/items", t, """{"sku":"A1","name":"Articulo","unit":"UN","minStock":5}""", 201))
        val supplier = id(post("/api/v1/purchasing/suppliers", t, """{"ruc":"$other","name":"Proveedor SA"}""", 201))
        val po = id(post("/api/v1/purchasing/orders", t, """{"supplierId":"$supplier","date":"$today","lines":[{"itemId":"$item","quantity":10,"unitCost":4}]}""", 201))
        post("/api/v1/purchasing/orders/$po/approve", t, expect = 403)
        post("/api/v1/purchasing/orders/$po/approve", approver)
        post("/api/v1/purchasing/orders/$po/receipts", t, """{"ref":"R1","warehouseId":"$wh","date":"$today","lines":[{"lineNo":1,"quantity":10}]}""", 201)

        val customer = id(post("/api/v1/receivables/customers", t, """{"idType":"04","identification":"$other","name":"Cliente SA"}""", 201))
        val quote = post("/api/v1/sales/orders", t, """{"customerId":"$customer","date":"$today","validUntil":"${today.plusDays(10)}","lines":[{"itemId":"$item","quantity":8,"unitPrice":12.5,"vatRate":15}]}""", 201)
        has(quote, "\"subtotal\":100.00", "\"tax\":15.00", "\"status\":\"QUOTE\"")
        val so = id(quote); val sales = "/api/v1/sales/orders/$so"
        post("$sales/confirm", t)
        assertEquals(404, get(sales, stranger).statusCode())
        assertEquals(404, get("/api/v1/approvals/${UUID.randomUUID()}", t).statusCode())
        post("/api/v1/org/entities", t, """{"code":"MIA","legalName":"Repetida","taxId":"$mine","countryCode":"EC","currency":"USD"}""", 409)
        has(get("$sales/availability", t).body(), "\"shortage\":0")
        val delivery = """{"ref":"E1","warehouseId":"$wh","date":"$today","lines":[{"lineNo":1,"quantity":8}]}"""
        has(post("$sales/deliveries", t, delivery), "\"status\":\"DELIVERED\"")
        post("$sales/deliveries", t, delivery)
        has(post("$sales/invoice", t, """{"number":"001-001-000000001","date":"$today"}"""), "\"invoiceId\":\"")

        val note = SriXml.authorized(SriXml.creditNote(mine, other, "001-001-000000001", "20.00", "3.00", "23.00"))
        val withheld = SriXml.authorized(SriXml.withholdingV2(other, mine, listOf(Triple("001001000000001", "1.00", "2.00"))))
        val batch = tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(mapOf("items" to listOf(mapOf("fileName" to "nc.xml", "xml" to note), mapOf("fileName" to "ret.xml", "xml" to withheld))))
        assertEquals(2, Regex("\"status\":\"IMPORTED\"").findAll(post("/api/v1/intake/inbox", t, batch)).count())
        assertEquals(2, Regex("DUPLICATE_FILE").findAll(post("/api/v1/intake/inbox", t, batch)).count())
        has(get("/api/v1/receivables/invoices", t).body(), "\"paid\":26.00")

        // Quedan 2 de un mínimo de 5: pide hasta 10 al último proveedor, en borrador, y no lo repite.
        has(get("/api/v1/purchasing/replenishment", t).body(), "\"quantity\":8.000", supplier)
        has(post("/api/v1/purchasing/replenishment?date=$today", t), "\"status\":\"DRAFT\"", supplier)
        assertEquals("[]", get("/api/v1/purchasing/replenishment", t).body())
        has(get("/api/v1/gl/reports/trial-balance?to=$today", t).body(), "\"balanced\":true")

        // CRM: sin actividad pide seguimiento; al cotizar pasa a propuesta y el embudo la pondera.
        val crm = "/api/v1/crm"
        val opp = id(post("$crm/opportunities", t, """{"title":"Contrato anual","amount":1000}""", 201))
        has(get("$crm/follow-ups", t).body(), "SIN_SEGUIMIENTO")
        val call = id(post("$crm/opportunities/$opp/activities", t, """{"type":"CALL","note":"Llamar","dueDate":"$today"}""", 201))
        has(get("$crm/follow-ups", t).body(), "\"reason\":\"HOY\"")
        post("$crm/activities/$call/done", t, expect = 204)
        val offer = """{"customerId":"$customer","validUntil":"${today.plusDays(10)}","lines":[{"itemId":"$item","quantity":1,"unitPrice":1000,"vatRate":15}]}"""
        post("$crm/opportunities/$opp/quote", t, offer, 201)
        post("$crm/opportunities/$opp/quote", t, offer, 409)
        has(get("$crm/pipeline", t).body(), "\"weighted\":600.00")
        post("$crm/opportunities/$opp/quote", stranger, offer, 404)
        assertEquals("[]", get("$crm/opportunities", stranger).body())

        // Proyecto: solo se registran horas con el proyecto activo, hasta 24 al día, y el costo sale de las horas.
        val projects = "/api/v1/projects"
        val prj = id(post(projects, t, """{"code":"OBRA","name":"Obra","startDate":"$today","budget":1000,"hourlyCost":20}""", 201))
        val task = id(post("$projects/$prj/tasks", t, """{"title":"Instalar","estimatedHours":10}""", 201))
        fun hours(h: Int, expect: Int) = post("$projects/tasks/$task/time", t, """{"date":"$today","hours":$h}""", expect)
        hours(8, 409)
        val active = http.send(HttpRequest.newBuilder(URI("http://localhost:$port$projects/$prj/status")).header("Authorization", "Bearer $t").header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString("""{"status":"ACTIVE"}""")).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, active.statusCode(), active.body())
        hours(8, 201); hours(20, 409)
        has(get("$projects/$prj", t).body(), "\"laborCost\":160.00", "\"remainingBudget\":840.00")
        assertEquals(404, get("$projects/$prj", stranger).statusCode())

        // Requisición: la aprueba otra persona, se comparan dos ofertas y la adjudicada crea una orden en borrador.
        val reqs = "/api/v1/purchasing/requisitions"
        val req = id(post(reqs, t, """{"reason":"Reposicion","lines":[{"itemId":"$item","quantity":3}]}""", 201))
        post("$reqs/$req/approve", t, expect = 403)
        post("$reqs/$req/approve", approver)
        val other2 = id(post("/api/v1/purchasing/suppliers", t, """{"ruc":"0992222222001","name":"Otro SA"}""", 201))
        fun offer(s: String, cost: Int) = id(post("$reqs/$req/quotes", t, """{"supplierId":"$s","reference":"C$cost","deliveryDays":2,"validUntil":"${today.plusDays(5)}","lines":[{"lineNo":1,"unitCost":$cost}]}""", 201))
        offer(supplier, 4); val dear = offer(other2, 6)
        has(get("$reqs/$req/quotes", t).body(), "\"total\":12.00", "\"cheapest\":true")
        assertEquals(404, get("$reqs/$req/quotes", stranger).statusCode())
        post("$reqs/$req/award", t, """{"quoteId":"$dear"}""", 422)
        has(post("$reqs/$req/award", t, """{"quoteId":"$dear","justification":"Entrega inmediata"}"""), "\"status\":\"AWARDED\"", "\"orderId\":\"")

        // Cierre del año anterior: el resultado pasa a patrimonio y el estado de resultados del año no cambia.
        val last = today.year - 1
        val codes = tools.jackson.databind.json.JsonMapper.builder().build().readTree(get("/api/v1/gl/accounts", t).body()).values().associate { it.get("code").asString() to it.get("id").asString() }
        post("/api/v1/gl/entries", t, """{"date":"$last-06-01","description":"Venta","lines":[{"accountId":"${codes["1.1.1.01"]}","debit":50,"credit":0},{"accountId":"${codes["4.1"]}","debit":0,"credit":50}]}""", 201)
        post("/api/v1/gl/years/$last/close", t, expect = 201)
        post("/api/v1/gl/years/$last/close", t, expect = 409)
        has(get("/api/v1/gl/reports/balance-sheet?date=$last-12-31", t).body(), "\"currentResult\":0", "\"balanced\":true")
        has(get("/api/v1/gl/reports/income-statement?from=$last-01-01&to=$last-12-31", t).body(), "\"netIncome\":50")

        // Produce 1 terminado con las 2 unidades que quedan; el costo es material (8.00) + conversión (2.00).
        has(post("/api/v1/intake/bulk/ITEMS", t, "{\"csv\":\"sku,nombre,unidad\\nF1,Terminado,UN\\nA1,Repetido,UN\"}"), "\"imported\":1", "\"alreadyExisting\":1")
        val made = Regex("\"id\":\"([^\"]+)\"[^}]*\"sku\":\"F1\"").find(get("/api/v1/inventory/items", t).body())!!.groupValues[1]
        val bom = id(post("/api/v1/manufacturing/boms", t, "{\"name\":\"Kit\",\"itemId\":\"$made\",\"lines\":[{\"itemId\":\"$item\",\"quantity\":2}]}", 201))
        val op = "/api/v1/manufacturing/orders/" + id(post("/api/v1/manufacturing/orders", t, "{\"bomId\":\"$bom\",\"quantity\":1,\"dueDate\":\"$today\"}", 201))
        post("$op/release", t)
        val report = "{\"ref\":\"T1\",\"warehouseId\":\"$wh\",\"quantity\":1,\"date\":\"$today\",\"conversionCost\":2,\"absorptionAccount\":\"5.2.1\"}"
        has(post("$op/reports", t, report, 201), "\"unitCost\":10.0000"); post("$op/reports", t, report, 201)
        has(get(op, t).body(), "\"status\":\"DONE\""); assertEquals(404, get(op, stranger).statusCode())
        has(get("/api/v1/gl/reports/trial-balance?to=$today", t).body(), "\"balanced\":true")

        has(get("/api/v1/command-center", t).body(), "\"inventoryValue\":10.00", "\"code\":\"PO_DRAFT\"")
        has(get("/api/v1/command-center", stranger).body(), "\"tasks\":[]")

        // Lotes: la salida toma primero lo que vence antes, sin usar lo vencido, y el traslado conserva el lote.
        val inv = "/api/v1/inventory"
        val med = id(post("$inv/items", t, """{"sku":"MED","name":"Medicamento","unit":"UN","tracking":"LOT"}""", 201))
        val wh2 = id(post("$inv/warehouses", t, """{"code":"B2","name":"Sucursal"}""", 201))
        fun lotIn(code: String, days: Long) = post("$inv/receipts", t, """{"itemId":"$med","warehouseId":"$wh","quantity":5,"unitCost":1,"date":"$today","lots":[{"code":"$code","quantity":5,"expiry":"${today.plusDays(days)}"}]}""", 201)
        lotIn("VENCIDO", -1); lotIn("PRONTO", 10); lotIn("LEJOS", 90)
        post("$inv/issues", t, """{"itemId":"$med","warehouseId":"$wh","quantity":7,"date":"$today"}""", 201)
        post("$inv/issues", t, """{"itemId":"$med","warehouseId":"$wh","quantity":4,"date":"$today"}""", 409)
        post("$inv/transfers", t, """{"itemId":"$med","fromWarehouseId":"$wh","toWarehouseId":"$wh2","quantity":8,"date":"$today"}""", 201)
        has(get("$inv/items/$med/lots?warehouseId=$wh2", t).body(), "VENCIDO", "LEJOS")
        assertEquals("[]", get("$inv/items/$med/lots?warehouseId=$wh", t).body())
        assertEquals("[]", get("$inv/items/$med/lots", stranger).body())
        val phone = id(post("$inv/items", t, """{"sku":"TEL","name":"Telefono","unit":"UN","tracking":"SERIAL"}""", 201))
        fun serialIn(expect: Int, body: String) = post("$inv/receipts", t, """{"itemId":"$phone","warehouseId":"$wh","quantity":1,"unitCost":100,"date":"$today"$body}""", expect)
        serialIn(422, ""); serialIn(201, ""","lots":[{"code":"SN1","quantity":1}]"""); serialIn(409, ""","lots":[{"code":"SN1","quantity":1}]""")

        // Mantenimiento: el plan vencido genera una sola orden y completarla consume el repuesto y reprograma.
        val mnt = "/api/v1/maintenance"
        val press = id(post("$mnt/equipment", t, """{"code":"PRENSA","name":"Prensa"}""", 201))
        post("$mnt/equipment/$press/plans", t, """{"title":"Lubricar","everyDays":30,"firstDue":"$today"}""", 201)
        val generated = post("$mnt/work-orders/generate?until=$today", t)
        has(generated, "\"type\":\"PREVENTIVE\"")
        assertEquals("[]", post("$mnt/work-orders/generate?until=$today", t))
        val spare = id(post("/api/v1/inventory/items", t, """{"sku":"REP","name":"Repuesto","unit":"UN"}""", 201))
        post("/api/v1/inventory/receipts", t, """{"itemId":"$spare","warehouseId":"$wh","quantity":2,"unitCost":7,"date":"$today"}""", 201)
        val work = Regex("\"id\":\"([0-9a-f-]{36})\"").find(generated)!!.groupValues[1]
        val doneBody = """{"date":"$today","warehouseId":"$wh","parts":[{"itemId":"$spare","quantity":1}],"laborCost":10}"""
        has(post("$mnt/work-orders/$work/complete", t, doneBody), "\"partsCost\":7.00", "\"status\":\"DONE\"")
        post("$mnt/work-orders/$work/complete", t, doneBody, 409)

        // Calidad: una inspección fallida bloquea el lote hasta que otra persona cierre la no conformidad.
        val qa = "/api/v1/quality"
        val serum = id(post("/api/v1/inventory/items", t, """{"sku":"SUE","name":"Suero","unit":"UN","tracking":"LOT"}""", 201))
        post("/api/v1/inventory/receipts", t, """{"itemId":"$serum","warehouseId":"$wh","quantity":3,"unitCost":1,"date":"$today","lots":[{"code":"L1","quantity":3}]}""", 201)
        post("$qa/inspections", t, """{"itemId":"$serum","lotCode":"L1","reference":"R-1","quantity":3,"checks":[{"name":"Sello","passed":false}]}""", 201)
        val sell = """{"itemId":"$serum","warehouseId":"$wh","quantity":1,"date":"$today"}"""
        post("/api/v1/inventory/issues", t, sell, 409)
        val nc = id(get("$qa/nonconformities", t).body())
        post("$qa/nonconformities/$nc/close", t, """{"correctiveAction":"Reemplazo","releaseLot":true}""", 403)
        post("$qa/nonconformities/$nc/close", approver, """{"correctiveAction":"Reemplazo","releaseLot":true}""")
        post("/api/v1/inventory/issues", t, sell, 201)
        assertEquals("[]", get("$qa/nonconformities", stranger).body())

        // Logística: la entrega va en un solo envío activo; si falla vuelve a pendientes.
        val lg = "/api/v1/logistics"
        val carrier = id(post("$lg/carriers", t, """{"identification":"1790012345001","name":"Transporte Andino"}""", 201))
        val pending = id(get("$lg/deliveries/pending", t).body())
        val ship = """{"carrierId":"$carrier","deliveryIds":["$pending"],"destination":"Quito","plannedDate":"$today","plate":"pba-1234","freightCost":12.5}"""
        val first = id(post("$lg/shipments", t, ship, 201))
        post("$lg/shipments", t, ship, 409)
        post("$lg/shipments/$first/deliver", t, """{"date":"$today","receivedBy":"Ana"}""", 409)
        post("$lg/shipments/$first/dispatch", t, """{"date":"$today"}""")
        post("$lg/shipments/$first/fail", t, """{"reason":"Cerrado"}""")
        val second = id(post("$lg/shipments", t, ship, 201))
        post("$lg/shipments/$second/dispatch", t, """{"date":"$today"}""")
        has(post("$lg/shipments/$second/deliver", t, """{"date":"$today","receivedBy":"Ana"}"""), "\"status\":\"DELIVERED\"", "\"plate\":\"PBA-1234\"")
        assertEquals("[]", get("$lg/shipments", stranger).body())

        // ATS: no se genera si faltan datos de una compra; con ellos, el XML pasa el esquema del SRI. Casilleros del 104.
        has(get("/api/v1/tax/vat-boxes/${today.year}/${today.monthValue}", t).body(), "\"box\":\"401\"", "\"concept\":\"2200\"")
        val ats = "/api/v1/tax/ats/${today.year}/${today.monthValue}"
        post("/api/v1/purchasing/bills", t, """{"supplierId":"$supplier","number":"001-001-000000777","billDate":"$today","subtotal":100,"tax":15,"expenseAccountCode":"5.2.6"}""", 201)
        post(ats, t, """{"ruc":"$mine","establishments":["001"]}""", 422)
        val bills = get("/api/v1/purchasing/bills", t).body()
        Regex("\\{[^{}]*\"id\":\"([0-9a-f-]{36})\"[^{}]*\\}").findAll(bills).forEach { m ->
            val row = m.value
            val subtotal = Regex("\"subtotal\":([0-9.]+)").find(row)!!.groupValues[1]
            val billDate = Regex("\"billDate\":\"([0-9-]+)\"").find(row)!!.groupValues[1]
            put("/api/v1/tax/ats/purchases/${m.groupValues[1]}?billDate=$billDate", t,
                """{"supportCode":"01","documentType":"01","authorization":"1234567890","baseTaxed":$subtotal,"paymentMethods":["20"]}""", 204)
        }
        has(post(ats, t, """{"ruc":"$mine","emission":"F","establishments":["001"]}"""), "<detalleVentas>", "<detalleCompras>", "<totalVentas>")
    }

    @Autowired @Qualifier("writeDatabaseClient") lateinit var db: DatabaseClient

    @Test
    fun `la base de datos aisla cada organizacion aunque la consulta no filtre`() {
        val a = UUID.randomUUID(); val b = UUID.randomUUID()
        fun <T : Any> Mono<T>.asTenant(t: UUID): T? = contextWrite { it.put(TenantContextHolder.TENANT_ID_KEY, t.toString()) }.block()
        fun insert(t: UUID, code: String) = db.sql("INSERT INTO inv_warehouses (id, tenant_id, code, name) VALUES (:i, :t, :c, :c)")
            .bind("i", UUID.randomUUID()).bind("t", t).bind("c", code).fetch().rowsUpdated()
        val visible = db.sql("SELECT string_agg(code, ',') AS c FROM inv_warehouses WHERE code LIKE 'RLS%'").map { r -> r.get("c", String::class.java) ?: "" }.one()
        insert(a, "RLSA").asTenant(a); insert(b, "RLSB").asTenant(b)
        // Varias vueltas: las conexiones se reutilizan y ninguna debe arrastrar la organización anterior.
        repeat(20) { assertEquals("RLSA", visible.asTenant(a)); assertEquals("RLSB", visible.asTenant(b)) }
        assertThrows(Exception::class.java) { insert(b, "RLSX").asTenant(a) }
        assertEquals(0L, db.sql("UPDATE inv_warehouses SET name = 'x' WHERE code = 'RLSB'").fetch().rowsUpdated().asTenant(a))
        assertEquals(setOf("RLSA", "RLSB"), visible.block()!!.split(",").toSet())
    }

    @Test
    fun `cada entidad legal solo ve sus documentos y con varias hay que elegirla`() {
        val t = UUID.randomUUID()
        fun <T : Any> Mono<T>.within(entity: UUID? = null): T? = contextWrite {
            val c = it.put(TenantContextHolder.TENANT_ID_KEY, t.toString())
            if (entity == null) c else c.put(TenantContextHolder.LEGAL_ENTITY_ID_KEY, entity.toString())
        }.block()
        fun entity(code: String) = UUID.randomUUID().also {
            db.sql("INSERT INTO org_legal_entities (id, tenant_id, code, legal_name, tax_id, country_code, currency) VALUES (:i, :t, :c, :c, :c, 'EC', 'USD')")
                .bind("i", it).bind("t", t).bind("c", code).fetch().rowsUpdated().within()
        }
        fun budget(n: Int, e: UUID? = null) = db.sql("INSERT INTO bud_budgets (id, tenant_id, name, fiscal_year, status, created_by) VALUES (:i, :t, :n, 2026, 'DRAFT', :i)")
            .bind("i", UUID.randomUUID()).bind("t", t).bind("n", "B$n").fetch().rowsUpdated().within(e)
        fun names(e: UUID? = null) = db.sql("SELECT COALESCE(string_agg(name, ',' ORDER BY name), '') AS n FROM bud_budgets").map { r -> r.get("n", String::class.java)!! }.one().within(e)

        budget(1)
        val first = entity("E1")
        assertEquals("B1", names(first)) // el historial pasa a la primera entidad
        budget(2) // con una sola entidad se asigna sola
        val second = entity("E2")
        assertThrows(Exception::class.java) { budget(3) }
        assertThrows(Exception::class.java) { budget(3, UUID.randomUUID()) }
        budget(4, second)
        assertEquals("B1,B2", names(first)); assertEquals("B4", names(second)); assertEquals("B1,B2,B4", names())
        val bad = http.send(HttpRequest.newBuilder(URI("http://localhost:$port/api/v1/gl/accounts")).header("Authorization", "Bearer ${token()}")
            .header("X-Legal-Entity", "no-es-uuid").build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(400, bad.statusCode())
    }

    @Test
    fun `la API heredada sin control de acceso esta retirada`() {
        val t = token()
        listOf("invoices", "companies", "providers", "customers", "auth/users/${UUID.randomUUID()}", "management/analytics/dashboard", "banking/accounts", "collection/aging").forEach {
            assertEquals(410, get("/api/v1/$it", t).statusCode(), it)
        }
    }

    companion object {
        @Container
        @JvmStatic
        val postgres: PostgreSQLContainer = PostgreSQLContainer("postgres:17-alpine")

        private val key = RSAKeyGenerator(2048).keyID("k1").generate()
        /** Organizaciones sin el ERP contratado. */
        private val unpaid: MutableSet<UUID> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        private fun com.sun.net.httpserver.HttpExchange.json(body: String) {
            val bytes = body.toByteArray()
            responseHeaders.add("Content-Type", "application/json")
            sendResponseHeaders(200, bytes.size.toLong())
            responseBody.use { it.write(bytes) }
        }

        /** Management simulado: claves públicas, token de servicio y plan (`module.erp`) de cada organización. */
        private val jwks = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/jwks") { ex ->
                val body = JWKSet(key.toPublicJWK()).toString().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/json")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            createContext("/token") { ex -> ex.requestBody.readBytes(); ex.json("""{"access_token":"servicio","expires_in":300}""") }
            createContext("/api/v1/organizations") { ex ->
                val org = UUID.fromString(ex.requestURI.path.split('/')[4])
                val grants = if (org in unpaid) "" else """{"key":"module.erp","boolValue":true}"""
                ex.json("""{"status":"ACTIVE","grants":[$grants]}""")
            }
            start()
        }

        @JvmStatic
        @AfterAll
        fun stop() = jwks.stop(0)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val r2dbcUrl = { "r2dbc:postgresql://${postgres.host}:${postgres.firstMappedPort}/${postgres.databaseName}" }
            registry.add("R2DBC_URL", r2dbcUrl)
            registry.add("R2DBC_READ_URL", r2dbcUrl)
            registry.add("POSTGRES_HOST") { postgres.host }
            registry.add("app.db.port") { postgres.firstMappedPort }
            registry.add("POSTGRES_DB") { postgres.databaseName }
            registry.add("POSTGRES_USER") { postgres.username }
            registry.add("POSTGRES_PASSWORD") { postgres.password }
            registry.add("MANAGEMENT_JWKS_URI") { "http://127.0.0.1:${jwks.address.port}/jwks" }
            registry.add("REDIS_TIMEOUT") { "2s" }
            registry.add("REDIS_URL") { "redis://localhost:6379" }
            // Base64 de 32 bytes nulos: clave ficticia, válida solo en longitud.
            registry.add("APP_ENCRYPTION_KEY") { "A".repeat(43) + "=" }
            EXTERNAL_URLS.forEach { name -> registry.add(name) { "http://localhost:1" } }
            EXTERNAL_VALUES.forEach { name -> registry.add(name) { "test" } }
            registry.add("app.management.base-url") { "http://127.0.0.1:${jwks.address.port}" }
            registry.add("app.management.token-url") { "http://127.0.0.1:${jwks.address.port}/token" }
        }

        private val EXTERNAL_URLS = listOf(
            "CORS_ALLOWED_ORIGINS", "OPENAI_BASE_URL", "DEEPSEEK_BASE_URL",
            "MANAGEMENT_BASE_URL", "MANAGEMENT_TOKEN_URL",
        )
        private val EXTERNAL_VALUES = listOf(
            "REDIS_USERNAME", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "DEEPSEEK_API_KEY",
            "GOOGLE_PROJECT_ID", "GOOGLE_APPLICATION_CREDENTIALS",
            "BREVO_API_KEY", "BREVO_TEMPLATE_EMAIL_VERIFICATION", "BREVO_TEMPLATE_PASSWORD_RESET", "BREVO_TEMPLATE_PASSWORD_RESET_SUCCESS",
            "RESEND_API_KEY", "RESEND_FROM_EMAIL", "RESEND_FROM_NAME", "RESEND_EMAIL_VERIFICATION_TEMPLATE_ID",
            "MANAGEMENT_CLIENT_ID", "MANAGEMENT_CLIENT_SECRET",
        )
    }
}
