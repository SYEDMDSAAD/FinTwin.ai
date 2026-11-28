package com.fintwin.repository;

import com.fintwin.model.FinancialGoal;
import com.fintwin.model.GoalContributionPlan;
import com.fintwin.model.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GoalContributionPlanRepository extends JpaRepository<GoalContributionPlan, Long> {

    @EntityGraph(attributePaths = "goal")
    List<GoalContributionPlan> findByUserAndActiveTrue(User user);

    Optional<GoalContributionPlan> findByGoalAndActiveTrue(FinancialGoal goal);
}
