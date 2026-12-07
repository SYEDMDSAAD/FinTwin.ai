package com.fintwin.repository;

import com.fintwin.model.CreditCard;
import com.fintwin.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface CreditCardRepository extends JpaRepository<CreditCard, Long> {

    List<CreditCard> findByUserOrderByIdAsc(User user);

    @Modifying
    @Query("delete from CreditCard c where c.user = :user")
    void deleteByUser(User user);
}
