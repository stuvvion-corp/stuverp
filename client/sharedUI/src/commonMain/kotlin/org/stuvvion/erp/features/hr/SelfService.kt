package org.stuvvion.erp.features.hr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import org.stuvvion.erp.core.auth.SessionUser
import org.stuvvion.erp.core.http.ApiResult
import org.stuvvion.erp.di.AppContainer
import org.stuvvion.erp.ui.ConfirmDialog
import org.stuvvion.erp.ui.FormDialog
import org.stuvvion.erp.ui.GlassCard
import org.stuvvion.erp.ui.InfoRow
import org.stuvvion.erp.ui.Picker
import org.stuvvion.erp.ui.Screen
import org.stuvvion.erp.ui.SectionTitle
import org.stuvvion.erp.ui.StateBox
import org.stuvvion.erp.ui.StatusChip
import org.stuvvion.erp.ui.dateTime
import org.stuvvion.erp.ui.day
import org.stuvvion.erp.ui.errorOrNull
import org.stuvvion.erp.ui.money
import org.stuvvion.erp.ui.rememberLoader

internal fun today(): String = Clock.System.todayIn(TimeZone.currentSystemDefault()).toString()
internal fun daysAgo(n: Int): String = Clock.System.todayIn(TimeZone.currentSystemDefault()).minus(n, DateTimeUnit.DAY).toString()
internal val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
internal fun hours(minutes: Long): String = "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min"

/** Autoservicio: marcación, saldo de vacaciones, asistencia reciente y último rol de pagos. */
@Composable
fun HomeScreen(container: AppContainer, user: SessionUser) {
    val hr = container.hr
    val scope = rememberCoroutineScope()
    val balance = rememberLoader(Unit) { hr.myVacationBalance() }
    val daily = rememberLoader(Unit) { hr.myDailyAttendance(daysAgo(6), today()) }
    val payslips = rememberLoader(Unit) { hr.myPayslips() }
    var punchMessage by remember { mutableStateOf<String?>(null) }
    var punching by remember { mutableStateOf(false) }

    fun punch(type: String) {
        punching = true; punchMessage = null
        scope.launch {
            punchMessage = when (val r = hr.punch(SelfPunchRequest(type))) {
                is ApiResult.Success -> "Marcación de ${if (type == "IN") "entrada" else "salida"} registrada: ${dateTime(r.value.at)}"
                is ApiResult.Failure -> r.errorOrNull()
            }
            punching = false
            daily.reload()
        }
    }

    Screen("Hola", user.username) {
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("Marcación")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(enabled = !punching, onClick = { punch("IN") }) { Text("Entrada") }
                    OutlinedButton(enabled = !punching, onClick = { punch("OUT") }) { Text("Salida") }
                }
                punchMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("Vacaciones")
                StateBox(balance.loading, balance.error, onRetry = { balance.reload() }) {
                    balance.data?.let { b ->
                        InfoRow("Disponibles", "${b.available} días")
                        InfoRow("Pendientes de aprobación", "${b.pending} días")
                        InfoRow("Tomados", "${b.taken} días")
                        InfoRow("Próxima acreditación", "${day(b.nextAccrualOn)}${b.nextAccrualDays?.let { " (+$it)" } ?: ""}")
                    }
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("Asistencia (7 días)")
                StateBox(daily.loading, daily.error, empty = daily.data?.isEmpty() == true, onRetry = { daily.reload() }) {
                    daily.data.orEmpty().sortedByDescending { it.date }.forEach { d ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column {
                                Text(day(d.date), style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    buildString {
                                        append(hours(d.workedMinutes))
                                        if (d.lateMinutes > 0) append(" · atraso ${d.lateMinutes} min")
                                        d.holiday?.let { append(" · $it") }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            StatusChip(d.status)
                        }
                    }
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionTitle("Roles de pago")
                StateBox(payslips.loading, payslips.error, empty = payslips.data?.isEmpty() == true, emptyText = "Aún no tienes roles aprobados", onRetry = { payslips.reload() }) {
                    payslips.data.orEmpty().sortedByDescending { it.period }.take(6).forEach { p ->
                        InfoRow(p.period.take(7), "Neto ${money(p.line.net)}")
                    }
                }
            }
        }
    }
}

/** Mis solicitudes de ausencia: saldo, historial, nueva solicitud y cancelación de pendientes. */
@Composable
fun MyLeaveScreen(container: AppContainer) {
    val hr = container.hr
    val types = rememberLoader(Unit) { hr.leaveTypes() }
    val requests = rememberLoader(Unit) { hr.myLeaveRequests() }
    var creating by remember { mutableStateOf(false) }
    var cancelling by remember { mutableStateOf<LeaveRequest?>(null) }
    val typeName = { id: String -> types.data?.firstOrNull { it.id == id }?.name ?: "Ausencia" }

    Screen("Ausencias", "Permisos, licencias y vacaciones", actions = {
        Button(onClick = { creating = true }, enabled = types.data?.isNotEmpty() == true) { Text("Nueva solicitud") }
    }) {
        StateBox(requests.loading, requests.error, empty = requests.data?.isEmpty() == true, emptyText = "No tienes solicitudes", onRetry = { requests.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    requests.data.orEmpty().sortedByDescending { it.startDate }.forEach { r ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text(typeName(r.leaveTypeId), style = MaterialTheme.typography.bodyMedium)
                                Text("${day(r.startDate)} → ${day(r.endDate)} · ${r.quantity} ${if (r.unit == "HOURS") "h" else "días"}", style = MaterialTheme.typography.bodySmall)
                                r.decisionComment?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                            Column {
                                StatusChip(r.status)
                                if (r.status == "PENDING") TextButton(onClick = { cancelling = r }) { Text("Cancelar") }
                            }
                        }
                    }
                }
            }
        }
    }

    if (creating) {
        var type by remember { mutableStateOf<LeaveType?>(null) }
        var from by remember { mutableStateOf(today()) }
        var to by remember { mutableStateOf(today()) }
        var reason by remember { mutableStateOf("") }
        FormDialog(
            "Nueva solicitud", "Enviar",
            canSubmit = type != null && ISO_DATE.matches(from) && ISO_DATE.matches(to) && from <= to,
            onDismiss = { creating = false },
            submit = {
                hr.requestLeave(LeaveRequestBody(type!!.id, from, to, reason = reason.ifBlank { null })).errorOrNull()
                    .also { if (it == null) requests.reload() }
            },
        ) {
            Picker("Tipo de ausencia", types.data.orEmpty().filter { it.active }, type, { it.name }, { type = it })
            OutlinedTextField(from, { from = it.trim() }, label = { Text("Desde (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(to, { to = it.trim() }, label = { Text("Hasta (AAAA-MM-DD)") }, singleLine = true)
            OutlinedTextField(reason, { reason = it }, label = { Text("Motivo (opcional)") })
            type?.takeIf { it.requiresDocument }?.let { Text("Este tipo requiere documento de respaldo; súbelo con RR. HH.", style = MaterialTheme.typography.bodySmall) }
        }
    }
    cancelling?.let { r ->
        ConfirmDialog("Cancelar solicitud", "¿Cancelar la solicitud del ${day(r.startDate)}?", "Cancelar solicitud", onDismiss = { cancelling = null }) {
            hr.cancelLeave(r.id, r.version).errorOrNull().also { if (it == null) requests.reload() }
        }
    }
}

/** Bandeja de aprobación de ausencias (LEAVE_APPROVE o jefe directo, según el backend). */
@Composable
fun ApprovalsScreen(container: AppContainer) {
    val hr = container.hr
    val pending = rememberLoader(Unit) { hr.pendingApprovals() }
    val types = rememberLoader(Unit) { hr.leaveTypes() }
    var deciding by remember { mutableStateOf<Pair<LeaveRequest, Boolean>?>(null) }

    Screen("Aprobaciones", "Solicitudes de ausencia pendientes") {
        StateBox(pending.loading, pending.error, empty = pending.data?.isEmpty() == true, emptyText = "No hay solicitudes pendientes", onRetry = { pending.reload() }) {
            GlassCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    pending.data.orEmpty().forEach { r ->
                        Column {
                            Text(types.data?.firstOrNull { it.id == r.leaveTypeId }?.name ?: "Ausencia", style = MaterialTheme.typography.bodyMedium)
                            Text("${day(r.startDate)} → ${day(r.endDate)} · ${r.quantity} ${if (r.unit == "HOURS") "h" else "días"}", style = MaterialTheme.typography.bodySmall)
                            r.reason?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { deciding = r to true }) { Text("Aprobar") }
                                OutlinedButton(onClick = { deciding = r to false }) { Text("Rechazar") }
                            }
                        }
                    }
                }
            }
        }
    }
    deciding?.let { (r, approve) ->
        var comment by remember(r.id) { mutableStateOf("") }
        FormDialog(
            if (approve) "Aprobar solicitud" else "Rechazar solicitud", if (approve) "Aprobar" else "Rechazar",
            canSubmit = approve || comment.isNotBlank(),
            onDismiss = { deciding = null },
            submit = {
                val result = if (approve) hr.approveLeave(r.id, r.version, comment.ifBlank { null }) else hr.rejectLeave(r.id, r.version, comment.trim())
                result.errorOrNull().also { if (it == null) pending.reload() }
            },
        ) {
            OutlinedTextField(comment, { comment = it }, label = { Text(if (approve) "Comentario (opcional)" else "Motivo del rechazo") })
        }
    }
}
