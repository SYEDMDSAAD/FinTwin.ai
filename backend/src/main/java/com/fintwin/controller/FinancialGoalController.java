package com.fintwin.controller;

import com.fintwin.dto.GoalRequestDTO;
import com.fintwin.dto.FinancialGoalDTO;
import com.fintwin.service.GoalPlannerService;

import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/goals")
public class FinancialGoalController {

    @Autowired
    private GoalPlannerService goalService;

    @Autowired
    private com.fintwin.service.GoalContributionService contributions;

    // =====================================
    // RECURRING CONTRIBUTIONS
    // =====================================

    /** Each goal's monthly contribution (plan or linked SIP) and its last three months. */
    @GetMapping("/contributions")
    public List<com.fintwin.service.GoalContributionService.GoalView> contributions() {
        return contributions.overview();
    }

    /** { "amount": 5000, "day": 5, "payeeHint": "RD" } — creates or changes the plan. */
    @PutMapping("/{id}/contribution")
    public com.fintwin.service.GoalContributionService.GoalView setContribution(
            @PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (!(body.get("amount") instanceof Number a)) throw new com.fintwin.exception.BadRequestException("amount is required");
        if (!(body.get("day") instanceof Number d)) throw new com.fintwin.exception.BadRequestException("day is required");
        Object hint = body.get("payeeHint");
        return contributions.setPlan(id, a.doubleValue(), d.intValue(), hint == null ? null : hint.toString());
    }

    @DeleteMapping("/{id}/contribution")
    public ResponseEntity<Void> stopContribution(@PathVariable Long id) {
        contributions.stopPlan(id);
        return ResponseEntity.noContent().build();
    }

    /** { "answer": "paid" | "skip" | "undo" } for one month ("2026-11"). */
    @PostMapping("/{id}/contribution/{month}")
    public com.fintwin.service.GoalContributionService.GoalView answerContribution(
            @PathVariable Long id, @PathVariable String month, @RequestBody Map<String, Object> body) {
        Object a = body.get("answer");
        return contributions.answer(id, month, a == null ? null : a.toString());
    }

    // =====================================
    // CREATE GOAL
    // =====================================

    @PostMapping

    public FinancialGoalDTO createGoal(

        @Valid @RequestBody
        GoalRequestDTO dto

    ) {

        return FinancialGoalDTO.from(goalService.createGoal(dto));
    }

    // =====================================
    // GET ALL GOALS
    // =====================================

    @GetMapping

    public List<FinancialGoalDTO>
    getGoals() {

        return goalService.getGoals().stream()
                .map(FinancialGoalDTO::from)
                .toList();
    }

    // =====================================
    // DELETE GOAL
    // =====================================

    @DeleteMapping("/{id}")

    public ResponseEntity<?> deleteGoal(

        @PathVariable Long id

    ) {

        goalService.deleteGoal(id);

        return ResponseEntity.ok(

            Map.of(
                "success",
                true
            )
        );
    }

    // =====================================
    // REGENERATE AI PLAN
    // =====================================

    @PostMapping("/{id}/regenerate")

    public FinancialGoalDTO regenerateGoal(

        @PathVariable Long id

    ) {

        return FinancialGoalDTO.from(goalService.regenerateGoal(id));
    }
    // =====================================
    // MARK GOAL COMPLETE
    // =====================================

    /** "Add money": { "amount": 5000 } — negative takes some back. */
    @PostMapping("/{id}/top-up")
    public FinancialGoalDTO topUp(@PathVariable Long id, @RequestBody java.util.Map<String, Object> body) {
        Object a = body.get("amount");
        if (!(a instanceof Number n)) throw new com.fintwin.exception.BadRequestException("amount is required");
        return FinancialGoalDTO.from(goalService.topUp(id, n.doubleValue()));
    }

    @PostMapping("/{id}/complete")

    public FinancialGoalDTO completeGoal(

        @PathVariable Long id

    ) {

        return FinancialGoalDTO.from(goalService.completeGoal(id));
    }

    @PutMapping("/{id}")

    public FinancialGoalDTO updateGoal(

            @PathVariable Long id,

            @Valid @RequestBody GoalRequestDTO dto

    ) {

        return FinancialGoalDTO.from(goalService.updateGoal(id, dto));
    }
}