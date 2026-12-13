package org.stuvvion.erp.features.hr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.stuvvion.erp.di.AppContainer
import org.stuvvion.erp.ui.ConfirmDialog
import org.stuvvion.erp.ui.FormDialog
import org.stuvvion.erp.ui.GlassCard
import org.stuvvion.erp.ui.GlassRow
import org.stuvvion.erp.ui.InfoRow
import org.stuvvion.erp.ui.Perms
import org.stuvvion.erp.ui.Picker
import org.stuvvion.erp.ui.Screen
import org.stuvvion.erp.ui.SectionTitle
import org.stuvvion.erp.ui.StateBox
import org.stuvvion.erp.ui.StatusChip
import org.stuvvion.erp.ui.day
import org.stuvvion.erp.ui.errorOrNull
import org.stuvvion.erp.ui.money
import org.stuvvion.erp.ui.rememberLoader
import org.stuvvion.erp.ui.statusLabel

private val EMPLOYEE_STATUSES = listOf("ACTIVE", "SUSPENDED", "TERMINATED")
private val MONEY = Regex("""\d+(\.\d{1,2})?""")

/** Expediente: búsqueda, ficha, cambio de estado e ingreso de colaboradores. */
@Composable
fun EmployeesScreen(container: AppContainer, perms: Perms) {
    val hr = container.hr
    var search by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>("ACTIVE") }
    var query by remember { mutableStateOf(EmployeeFilter(status = "ACTIVE")) }
    val list = rememberLoader(query) { hr.employees(query) }
    val positions = rememberLoader(Unit) { if (perms.org) hr.positions() else null }
    var selected by remember { mutableStateOf<Employee?>(null) }
    var hiring by remember { mutableStateOf(false) }
    val positionName = { id: String? -> positions.data?.firstOrNull { it.id == id }?.title ?: "—" }

    Screen("Colaboradores", actions = {
        OutlinedTextField(search, { search = it }, label = { Text("Buscar por nombre o cédula") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EMPLOYEE_STATUSES.forEach { s ->
                FilterChip(selected = status == s, onClick = { status = if (status == s) null else s }, label = { Text(statusLabel(s)) })
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { query = EmployeeFilter(status = status, search = search.trim().ifBlank { null }) }) { Text("Buscar") }
            if (perms.employeesWrite) OutlinedButton(onClick = { hiring = true }) { Text("Nuevo ingreso") }
        }
    }) {
        StateBox(list.loading, list.error, empty = list.data?.isEmpty() == true, onRetry = { list.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                list.data.orEmpty().forEach { e ->
                    GlassRow(e.fullName, "${e.idNumber} · ${positionName(e.positionId)}", trailing = { StatusChip(e.status) }, onClick = { selected = e })
                }
            }
            if (list.data?.size == query.limit) {
                TextButton(onClick = { query = query.copy(offset = query.offset + query.limit) }) { Text("Siguiente página") }
            }
            if (query.offset > 0) TextButton(onClick = { query = query.copy(offset = maxOf(0, query.offset - query.limit)) }) { Text("Página anterior") }
        }
    }

    selected?.let { e -> EmployeeDialog(container, perms, e, positionName(e.positionId), onDismiss = { selected = null }, onChanged = { list.reload() }) }
    if (hiring) HireDialog(container, positions.data.orEmpty(), onDismiss = { hiring = false }, onDone = { list.reload() })
}

@Composable
private fun EmployeeDialog(container: AppContainer, perms: Perms, e: Employee, position: String, onDismiss: () -> Unit, onChanged: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    // TERMINATED lo asigna el proceso de desvinculación, no la edición del expediente.
    val next = when (e.status) { "ACTIVE" -> "SUSPENDED"; "SUSPENDED" -> "ACTIVE"; else -> null }?.takeIf { perms.employeesWrite }
    if (confirm && next != null) {
        ConfirmDialog("Cambiar estado", "¿${if (next == "SUSPENDED") "Suspender" else "Reactivar"} a ${e.fullName}?", "Confirmar", onDismiss = onDismiss) {
            container.hr.changeStatus(e.id, e.version, next).errorOrNull().also { if (it == null) onChanged() }
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(e.fullName) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                InfoRow(if (e.idType == "CEDULA") "Cédula" else "Pasaporte", e.idNumber)
                InfoRow("Cargo", position)
                InfoRow("Ingreso", day(e.hireDate))
                e.email?.let { InfoRow("Correo", it) }
                e.phone?.let { InfoRow("Teléfono", it) }
                e.baseSalary?.let { InfoRow("Sueldo base", money(it)) }
                InfoRow("Estado", statusLabel(e.status))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            if (next != null) TextButton(onClick = { confirm = true }) { Text(if (next == "SUSPENDED") "Suspender" else "Reactivar") }
        },
    )
}

@Composable
private fun HireDialog(container: AppContainer, positions: List<Position>, onDismiss: () -> Unit, onDone: () -> Unit) {
    var idType by remember { mutableStateOf("CEDULA") }
    var idNumber by remember { mutableStateOf("") }
    var firstName by remember { mutableStateOf("") }
    var lastName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var hireDate by remember { mutableStateOf(Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()) }
    var position by remember { mutableStateOf<Position?>(null) }
    var salary by remember { mutableStateOf("") }
    FormDialog(
        "Nuevo ingreso", "Registrar",
        canSubmit = idNumber.isNotBlank() && firstName.isNotBlank() && lastName.isNotBlank() && position != null &&
            ISO_DATE.matches(hireDate) && MONEY.matches(salary),
        onDismiss = onDismiss,
        submit = {
            container.hr.hire(
                HireRequest(
                    personal = PersonalData(idType, idNumber.trim(), firstName.trim(), lastName.trim(), email = email.trim().ifBlank { null }),
                    hireDate = hireDate, positionId = position!!.id, baseSalary = salary,
                ),
            ).errorOrNull().also { if (it == null) onDone() }
        },
    ) {
        Picker("Tipo de identificación", listOf("CEDULA", "PASSPORT"), idType, { if (it == "CEDULA") "Cédula" else "Pasaporte" }, { idType = it ?: "CEDULA" })
        OutlinedTextField(idNumber, { idNumber = it }, label = { Text("Número de identificación") }, singleLine = true)
        OutlinedTextField(firstName, { firstName = it }, label = { Text("Nombres") }, singleLine = true)
        OutlinedTextField(lastName, { lastName = it }, label = { Text("Apellidos") }, singleLine = true)
        OutlinedTextField(email, { email = it }, label = { Text("Correo corporativo (opcional)") }, singleLine = true)
        OutlinedTextField(hireDate, { hireDate = it.trim() }, label = { Text("Fecha de ingreso (AAAA-MM-DD)") }, singleLine = true)
        Picker("Cargo", positions.filter { it.active }, position, { "${it.code} · ${it.title}" }, { position = it })
        OutlinedTextField(salary, { salary = it.trim() }, label = { Text("Sueldo base (USD)") }, singleLine = true)
    }
}

/** Estructura organizacional: unidades, cargos y centros de costo. */
@Composable
fun OrgScreen(container: AppContainer, perms: Perms) {
    val hr = container.hr
    var tab by remember { mutableIntStateOf(0) }
    val units = rememberLoader(Unit) { hr.orgUnits() }
    val positions = rememberLoader(Unit) { hr.positions() }
    val centers = rememberLoader(Unit) { hr.costCenters() }
    var creating by remember { mutableStateOf(false) }
    val tabs = listOf("Unidades", "Cargos", "Centros de costo")

    Screen("Estructura", actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEachIndexed { i, t -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(t) }) }
        }
        if (perms.orgWrite) Button(onClick = { creating = true }) { Text("Agregar") }
    }) {
        when (tab) {
            0 -> StateBox(units.loading, units.error, empty = units.data?.isEmpty() == true, onRetry = { units.reload() }) {
                GlassCard(Modifier.fillMaxWidth()) {
                    units.data.orEmpty().forEach { u ->
                        GlassRow(u.name, "${u.code} · ${u.type}${u.parentId?.let { p -> " · en " + (units.data?.firstOrNull { it.id == p }?.name ?: "—") } ?: ""}")
                    }
                }
            }
            1 -> StateBox(positions.loading, positions.error, empty = positions.data?.isEmpty() == true, onRetry = { positions.reload() }) {
                GlassCard(Modifier.fillMaxWidth()) {
                    positions.data.orEmpty().forEach { p ->
                        GlassRow(p.title, "${p.code} · ${units.data?.firstOrNull { it.id == p.orgUnitId }?.name ?: "—"} · plazas ${p.headcount}")
                    }
                }
            }
            else -> StateBox(centers.loading, centers.error, empty = centers.data?.isEmpty() == true, onRetry = { centers.reload() }) {
                GlassCard(Modifier.fillMaxWidth()) { centers.data.orEmpty().forEach { c -> GlassRow(c.name, c.code) } }
            }
        }
    }

    if (creating) {
        var code by remember(tab) { mutableStateOf("") }
        var name by remember(tab) { mutableStateOf("") }
        var unit by remember(tab) { mutableStateOf<OrgUnit?>(null) }
        var unitType by remember(tab) { mutableStateOf("DEPARTMENT") }
        FormDialog(
            "Agregar ${tabs[tab].lowercase()}", "Guardar",
            canSubmit = code.isNotBlank() && name.isNotBlank() && (tab != 1 || unit != null),
            onDismiss = { creating = false },
            submit = {
                when (tab) {
                    0 -> hr.createOrgUnit(OrgUnitRequest(parentId = unit?.id, type = unitType, code = code.trim(), name = name.trim())).errorOrNull()
                        .also { if (it == null) units.reload() }
                    1 -> hr.createPosition(PositionRequest(orgUnitId = unit!!.id, code = code.trim(), title = name.trim())).errorOrNull()
                        .also { if (it == null) positions.reload() }
                    else -> hr.createCostCenter(CostCenterRequest(code.trim(), name.trim())).errorOrNull().also { if (it == null) centers.reload() }
                }
            },
        ) {
            OutlinedTextField(code, { code = it }, label = { Text("Código") }, singleLine = true)
            OutlinedTextField(name, { name = it }, label = { Text(if (tab == 1) "Título del cargo" else "Nombre") }, singleLine = true)
            if (tab == 0) {
                Picker("Tipo", listOf("COMPANY", "BRANCH", "ESTABLISHMENT", "DEPARTMENT", "AREA", "UNIT"), unitType, { it }, { unitType = it ?: "DEPARTMENT" })
                Picker("Unidad superior", units.data.orEmpty(), unit, { it.name }, { unit = it }, allowClear = "Sin unidad superior")
            }
            if (tab == 1) Picker("Unidad", units.data.orEmpty().filter { it.active }, unit, { it.name }, { unit = it })
        }
    }
}

/** Nómina: roles por año, cálculo (PAYROLL_WRITE), aprobación (PAYROLL_APPROVE) y detalle por colaborador. */
@Composable
fun PayrollScreen(container: AppContainer, perms: Perms) {
    val hr = container.hr
    val now = Clock.System.todayIn(TimeZone.currentSystemDefault())
    var year by remember { mutableIntStateOf(now.year) }
    val runs = rememberLoader(year) { hr.payrollRuns(year) }
    var opened by remember { mutableStateOf<PayrollRun?>(null) }
    var calculating by remember { mutableStateOf(false) }
    var approving by remember { mutableStateOf<PayrollRun?>(null) }

    Screen("Nómina", "Roles de pago $year", actions = {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { year-- }) { Text("‹ ${year - 1}") }
            OutlinedButton(onClick = { year++ }, enabled = year < now.year) { Text("${year + 1} ›") }
            if (perms.payrollWrite) Button(onClick = { calculating = true }) { Text("Calcular") }
        }
    }) {
        StateBox(runs.loading, runs.error, empty = runs.data?.isEmpty() == true, emptyText = "Sin roles en $year", onRetry = { runs.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                runs.data.orEmpty().sortedByDescending { it.period }.forEach { r ->
                    GlassRow(r.period.take(7), "${r.employees} colaboradores · neto ${money(r.totalNet)}", trailing = { StatusChip(r.status) }, onClick = { opened = r })
                }
            }
        }
        opened?.let { r ->
            val lines = rememberLoader(r.id) { hr.payrollLines(r.id) }
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionTitle("Rol ${r.period.take(7)}")
                    InfoRow("Ingresos", money(r.totalGross)); InfoRow("Neto a pagar", money(r.totalNet)); InfoRow("Costo empleador", money(r.totalEmployer))
                    if (perms.payrollApprove && r.status == "CALCULATED") Button(onClick = { approving = r }) { Text("Aprobar rol") }
                    StateBox(lines.loading, lines.error, onRetry = { lines.reload() }) {
                        lines.data.orEmpty().forEach { l ->
                            InfoRow(l.employeeId.take(8), "${money(l.gross)} → ${money(l.net)}${if (l.warnings.isNotEmpty()) " ⚠" else ""}")
                        }
                    }
                }
            }
        }
    }

    if (calculating) {
        var period by remember { mutableStateOf(now.toString().take(7)) }
        FormDialog("Calcular rol", "Calcular", canSubmit = Regex("""\d{4}-\d{2}""").matches(period), onDismiss = { calculating = false }, submit = {
            hr.calculatePayroll(period).errorOrNull().also { if (it == null) runs.reload() }
        }) {
            OutlinedTextField(period, { period = it.trim() }, label = { Text("Período (AAAA-MM)") }, singleLine = true)
            Text("Si el rol ya existe y no está aprobado, se recalcula.", style = MaterialTheme.typography.bodySmall)
        }
    }
    approving?.let { r ->
        ConfirmDialog("Aprobar rol ${r.period.take(7)}", "Un rol aprobado no se puede recalcular. Neto: ${money(r.totalNet)}.", "Aprobar", onDismiss = { approving = null }) {
            hr.approvePayroll(r.id, r.version).errorOrNull().also { if (it == null) { opened = null; runs.reload() } }
        }
    }
}
