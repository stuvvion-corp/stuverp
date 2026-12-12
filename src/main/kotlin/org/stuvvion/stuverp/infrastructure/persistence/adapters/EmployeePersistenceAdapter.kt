package org.stuvvion.stuverp.infrastructure.persistence.adapters

import io.r2dbc.spi.Readable
import kotlinx.coroutines.flow.toList
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.awaitOneOrNull
import org.springframework.r2dbc.core.flow
import org.springframework.stereotype.Component
import org.stuvvion.stuverp.core.model.hr.Employee
import org.stuvvion.stuverp.core.port.output.hr.EmployeeRepositoryPort
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * Vista de solo lectura del expediente para nómina/asistencia (modelo `Employee` heredado).
 * Corrige ERP-F-20: mapea las columnas reales (`tax_id`, `hired_at`, `org_unit_id`). La escritura es del expediente (EmployeeFileService).
 */
@Component
class EmployeePersistenceAdapter(@Qualifier("writeDatabaseClient") private val db: DatabaseClient) : EmployeeRepositoryPort {

    override suspend fun findById(id: UUID, tenantId: UUID): Employee? =
        db.sql("SELECT $COLS FROM employees WHERE id = :id AND tenant_id = :t")
            .bind("id", id).bind("t", tenantId).map(::toDomain).awaitOneOrNull()

    override suspend fun findAll(tenantId: UUID): List<Employee> =
        db.sql("SELECT $COLS FROM employees WHERE tenant_id = :t ORDER BY last_name, first_name")
            .bind("t", tenantId).map(::toDomain).flow().toList()

    private fun toDomain(r: Readable) = Employee(
        id = r.get("id", UUID::class.java)!!,
        tenantId = r.get("tenant_id", UUID::class.java)!!,
        firstName = r.get("first_name", String::class.java)!!,
        lastName = r.get("last_name", String::class.java)!!,
        rucOrCedula = r.get("tax_id", String::class.java).orEmpty(),
        email = r.get("email", String::class.java).orEmpty(),
        hireDate = r.get("hired_at", LocalDate::class.java)!!.atStartOfDay().toInstant(ZoneOffset.UTC),
        baseSalary = r.get("base_salary", BigDecimal::class.java)!!,
        departmentId = r.get("org_unit_id", UUID::class.java),
    )

    private companion object {
        const val COLS = "id, tenant_id, first_name, last_name, tax_id, email, hired_at, base_salary, org_unit_id"
    }
}
