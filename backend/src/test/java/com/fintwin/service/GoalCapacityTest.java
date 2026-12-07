package com.fintwin.service;

import com.fintwin.model.FinancialGoal;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Health and chance come from the same numbers, so "On Track" never shows 0%. */
class GoalCapacityTest {

    @Test
    void aStaleChanceIsReplacedWhenSavingsAreRefreshed() {
        FinancialGoal g = new FinancialGoal();
        g.setMonthlyTarget(9584.0);
        g.setSuccessProbability(0.0);           // saved when the goal was made
        GoalPlannerService.applyCapacity(g, 11545.67);
        assertThat(g.getGoalHealth()).isEqualTo("On Track");
        assertThat(g.getSuccessProbability()).isEqualTo(100.0);
        assertThat(g.getAvailableSavings()).isEqualTo(11545.67);
    }

    @Test
    void partCoverageShowsPartChance() {
        FinancialGoal g = new FinancialGoal();
        g.setMonthlyTarget(10000.0);
        GoalPlannerService.applyCapacity(g, 7500);
        assertThat(g.getGoalHealth()).isEqualTo("At Risk");
        assertThat(g.getSuccessProbability()).isEqualTo(75.0);
    }
}
