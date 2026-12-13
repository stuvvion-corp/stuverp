package org.stuvvion.stuverp.application.rest.hr

import org.springframework.web.bind.annotation.*
import org.stuvvion.stuverp.application.dto.hr.*
import org.stuvvion.stuverp.core.model.hr.ai.SuggestionStatus
import org.stuvvion.stuverp.core.service.hr.ai.HrAiService
import java.util.UUID

/** IA de RR. HH. con supervisión humana (§5): política y consumo, agentes y revisión de propuestas. */
@RestController
@RequestMapping("/api/v1/hr/ai")
class HrAiController(private val ai: HrAiService) {

    @GetMapping("/policy") suspend fun policy() = ai.policy()
    @PutMapping("/policy") suspend fun savePolicy(@RequestBody r: AiPolicyRequest) = ai.savePolicy(r.toCommand(), r.version)
    @GetMapping("/usage") suspend fun usage() = ai.usage()
    @GetMapping("/runs") suspend fun runs(@RequestParam(defaultValue = "100") limit: Int) = ai.runs(limit)

    @PostMapping("/candidates/{candidateId}/documents/{documentId}/extract") suspend fun extractCv(@PathVariable candidateId: UUID, @PathVariable documentId: UUID) =
        ai.extractCv(candidateId, documentId)
    @PostMapping("/employees/{employeeId}/training-plan") suspend fun trainingPlan(@PathVariable employeeId: UUID, @RequestBody(required = false) r: TrainingPlanRequest?) =
        ai.trainingPlan(employeeId, r?.targetPositionId)
    @PostMapping("/policies/ask") suspend fun ask(@RequestBody r: PolicyQuestionRequest) = ai.askPolicies(r.question)

    @GetMapping("/suggestions") suspend fun suggestions(@RequestParam(required = false) subjectType: String?, @RequestParam(required = false) subjectId: UUID?,
                                                       @RequestParam(required = false) status: SuggestionStatus?) = ai.suggestions(subjectType, subjectId, status)
    @PostMapping("/suggestions/{id}/review") suspend fun review(@PathVariable id: UUID, @RequestBody r: SuggestionReviewRequest) =
        ai.review(id, r.version, r.decision, r.editedContent, r.note)
}
