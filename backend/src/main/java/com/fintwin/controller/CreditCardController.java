package com.fintwin.controller;

import com.fintwin.service.CreditCardService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/** Credit cards: each card's bill, due date, what's paid and how much of the limit is used. */
@RestController
@RequestMapping("/api/v1/cards")
public class CreditCardController {

    private final CreditCardService cards;

    public CreditCardController(CreditCardService cards) {
        this.cards = cards;
    }

    @GetMapping
    public CreditCardService.Overview list() {
        return cards.overview();
    }

    /** { name, last4?, limit?, bill?, minimum?, dueDate? } */
    @PostMapping
    public CreditCardService.Overview add(@RequestBody Map<String, Object> body) {
        return cards.save(null, body);
    }

    @PutMapping("/{id}")
    public CreditCardService.Overview update(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        return cards.save(id, body);
    }

    /** { amount? } — without an amount, the rest of the bill. */
    @PostMapping("/{id}/paid")
    public CreditCardService.Overview paid(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
        Object a = body == null ? null : body.get("amount");
        return cards.markPaid(id, a instanceof Number n ? n.doubleValue() : null);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable Long id) {
        cards.delete(id);
        return ResponseEntity.noContent().build();
    }
}
