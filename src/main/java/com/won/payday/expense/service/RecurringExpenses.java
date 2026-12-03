package com.won.payday.expense.service;

import com.won.payday.expense.dto.ExpenseDtos.Expenses;
import com.won.payday.expense.dto.ExpenseDtos.ExpensesInput;

public interface RecurringExpenses {
    Expenses read(long owner);
    Expenses patch(long owner, String key, ExpensesInput input);
}
