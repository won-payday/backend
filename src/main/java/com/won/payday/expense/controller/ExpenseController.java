package com.won.payday.expense.controller;

import com.won.payday.global.validation.IdempotencyKey;
import com.won.payday.expense.dto.ExpenseDtos.Classification;
import com.won.payday.expense.dto.ExpenseDtos.Classify;
import com.won.payday.expense.dto.ExpenseDtos.Expenses;
import com.won.payday.expense.dto.ExpenseDtos.ExpensesInput;
import com.won.payday.expense.service.TransactionClassification;
import com.won.payday.expense.service.RecurringExpenses;
import com.won.payday.global.response.ApiResponse;
import com.won.payday.global.security.CustomerPrincipal;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@SecurityRequirement(name = "bearerAuth")
@RequiredArgsConstructor
public class ExpenseController {
    private final RecurringExpenses expenses;
    private final TransactionClassification classification;

    @GetMapping("/expenses")
    public ApiResponse<Expenses> read(@AuthenticationPrincipal CustomerPrincipal customer) {
        return ApiResponse.ok(expenses.read(customer.userId()));
    }

    @PatchMapping("/expenses")
    public ApiResponse<Expenses> patch(@AuthenticationPrincipal CustomerPrincipal customer,
        @RequestHeader(value = IdempotencyKey.HEADER, required = false) String key,
        @Valid @RequestBody ExpensesInput input) {
        return ApiResponse.ok(expenses.patch(customer.userId(), key, input));
    }

    @PutMapping("/transactions/{transactionId}/classification")
    public ApiResponse<Classification> classify(@AuthenticationPrincipal CustomerPrincipal customer,
        @PathVariable String transactionId, @Valid @RequestBody Classify input) {
        return ApiResponse.ok(classification.classify(customer.userId(), transactionId, input.category()));
    }
}
