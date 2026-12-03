package com.won.payday.expense.service;

import com.won.payday.expense.dto.ExpenseDtos.Category;
import com.won.payday.expense.dto.ExpenseDtos.Classification;

public interface TransactionClassification {
    Classification classify(long owner, String transactionRef, Category answer);
}
