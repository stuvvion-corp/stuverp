package org.stuvvion.stuverp.application.rest.gl

import jakarta.validation.Valid
import jakarta.validation.constraints.*
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.core.model.project.ProjectStatus
import org.stuvvion.stuverp.core.model.project.TaskStatus
import org.stuvvion.stuverp.core.service.project.NewProject
import org.stuvvion.stuverp.core.service.project.ProjectService
import java.math.BigDecimal
import java.time.LocalDate
import java.util.UUID

data class ProjectRequest(
    @field:NotBlank @field:Size(max = 20) val code: String, @field:NotBlank @field:Size(max = 200) val name: String,
    val customerId: UUID? = null, val costCenterId: UUID? = null, @field:NotNull val startDate: LocalDate, val endDate: LocalDate? = null,
    @field:NotNull @field:PositiveOrZero val budget: BigDecimal, @field:PositiveOrZero val hourlyCost: BigDecimal = BigDecimal.ZERO,
)
data class ProjectStatusRequest(@field:NotNull val status: ProjectStatus)
data class TaskRequest(@field:NotBlank @field:Size(max = 200) val title: String, val dueDate: LocalDate? = null, @field:PositiveOrZero val estimatedHours: BigDecimal = BigDecimal.ZERO)
data class TaskStatusRequest(@field:NotNull val status: TaskStatus)
data class TimeRequest(@field:NotNull val date: LocalDate, @field:NotNull @field:Positive val hours: BigDecimal, @field:Size(max = 300) val note: String? = null)

@RestController
@RequestMapping("/api/v1/projects")
class ProjectController(private val svc: ProjectService) {
    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    suspend fun create(@Valid @RequestBody r: ProjectRequest) =
        svc.create(NewProject(r.code, r.name, r.customerId, r.costCenterId, r.startDate, r.endDate, r.budget, r.hourlyCost))
    @GetMapping suspend fun list() = svc.list()
    @GetMapping("/{id}") suspend fun detail(@PathVariable id: UUID) = svc.detail(id)
    @PutMapping("/{id}/status") suspend fun status(@PathVariable id: UUID, @Valid @RequestBody r: ProjectStatusRequest) = svc.setStatus(id, r.status)
    @PostMapping("/{id}/tasks") @ResponseStatus(HttpStatus.CREATED)
    suspend fun task(@PathVariable id: UUID, @Valid @RequestBody r: TaskRequest) = svc.addTask(id, r.title, r.dueDate, r.estimatedHours)
    @PutMapping("/tasks/{taskId}/status") @ResponseStatus(HttpStatus.NO_CONTENT)
    suspend fun taskStatus(@PathVariable taskId: UUID, @Valid @RequestBody r: TaskStatusRequest) = svc.setTaskStatus(taskId, r.status)
    @PostMapping("/tasks/{taskId}/time") @ResponseStatus(HttpStatus.CREATED)
    suspend fun time(@PathVariable taskId: UUID, @Valid @RequestBody r: TimeRequest) = svc.logTime(taskId, r.date, r.hours, r.note)
    @GetMapping("/{id}/time") suspend fun times(@PathVariable id: UUID) = svc.time(id)
}
