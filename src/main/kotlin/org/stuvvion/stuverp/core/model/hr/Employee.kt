package org.stuvvion.stuverp.core.model.hr

import org.stuvvion.stuverp.core.enums.VacationMode
import org.stuvvion.stuverp.core.enums.country.CountryCode
import java.math.BigDecimal
import java.time.Instant
import java.util.*

data class Employee(
    val id: UUID = UUID.randomUUID(),
    val tenantId: UUID,
    val country: CountryCode = CountryCode.EC,
    val firstName: String,
    val lastName: String,
    val rucOrCedula: String,
    val email: String,
    val hireDate: Instant,
    val baseSalary: BigDecimal,
    val vacationMode: VacationMode = VacationMode.ACCUMULATE,
    val departmentId: UUID? = null
)