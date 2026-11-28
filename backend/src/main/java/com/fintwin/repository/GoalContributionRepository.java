package com.fintwin.repository;

import com.fintwin.model.GoalContribution;
import com.fintwin.model.User;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface GoalContributionRepository extends JpaRepository<GoalContribution, Long> {

    @EntityGraph(attributePaths = "goal")
    List<GoalContribution> findByUser(User user);

    Optional<GoalContribution> findByUserAndSourceKeyAndMonth(User user, String sourceKey, String month);
}
