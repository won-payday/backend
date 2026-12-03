package com.won.payday.global.domain;

/** 도메인 상태값은 EnumType.STRING으로 저장하고 외부 기관 코드는 별도로 관리한다. */
public final class FinanceEnums {
    private FinanceEnums() {}
    public enum VerificationStatus { VERIFIED, PARTIAL, UNKNOWN }
    public enum ProductCodeKind { FSS_PRODUCT, BANK_PRODUCT, FUND_CLASS, STANDARD_FUND, OTHER }
    public enum SavingsConditionType { AMOUNT, COUNT, SALARY, CARD, TRANSFER, NEW_CUSTOMER, OTHER }
    public enum PaymentMethod { BANK, CARD, UNKNOWN }
    public enum ExpenseSourceType { USER_INPUT, HISTORY_INFERRED, MOCK }
    public enum ExpenseConfirmationStatus { CONFIRMED, ESTIMATED, UNKNOWN }
    public enum AccumulationType { FIXED, FLEXIBLE, UNKNOWN }
    public enum AutoTransferRuleStatus { VERIFIED, MOCK, UNKNOWN }
    public enum LoanExemptionRuleStatus { VERIFIED, MOCK, UNKNOWN }
    public enum LoanScheduleStatus { SCHEDULED, PARTIALLY_PAID, PAID, OVERDUE, UNKNOWN }
    public enum LoanScheduleSourceType { MOCK, CUSTOMER_CONFIRMED, UNKNOWN }
    public enum TransactionMatchType { INTERNAL_TRANSFER, CARD_SETTLEMENT, DEBIT_CARD, LOAN_PAYMENT, SAVING_PAYMENT, SECURITIES_TRANSFER, SCHEDULE_PAYMENT }
    public enum LoanRepaymentType { DISBURSEMENT, REPAYMENT, CORRECTION, OTHER }
    public enum CardUsageStatus { APPROVED, CANCELLED, CORRECTED, UNKNOWN }
    public enum CardBillLineMatchStatus { MATCHED, UNMATCHED, AMBIGUOUS }
    public enum PlannedCashflowStatus { SCHEDULED, PARTIALLY_PAID, PAID, CANCELLED, FAILED, UNKNOWN }
    public enum LookupStatus { SUCCESS, PARTIAL, FAILED, NOT_CONNECTED }
    public enum ProductType { DEPOSIT, SAVINGS, LOAN, FUND, ETF, STOCK, BOND, OTHER }
    public enum SavingsBenefitProgressStatus { MET, NOT_MET, CONDITIONAL, UNKNOWN }
    public enum QuoteVerificationStatus { MOCK_CONFIRMED, PARTIAL, UNKNOWN }
    public enum AssetClass { STABLE, RISK, UNKNOWN }
    public enum CashflowSourceKind { EXPENSE, AUTO_TRANSFER, LOAN, CARD, SAVINGS, SAVINGS_MATURITY, OTHER }
    public enum PlanStatus { READY_FOR_CONFIRMATION, CONFIRMED, PARTIALLY_EXECUTED, COMPLETED, CANCELLED }
    public enum AnalysisMode { INITIAL, REANALYSIS, USER_EDIT, EXECUTION_RECHECK }
    public enum AllocationCategory { LIVING, DEBT, SAVING, INVESTMENT, CASH_HOLD, CASH_BUFFER }
    public enum AllocationPurpose { LIVING_RESERVE, REQUIRED_PAYMENT, EXTRA_REPAYMENT, SAVING_DEPOSIT, EXTRA_CASH_RESERVE, SECURITIES_DEPOSIT, CASH_HOLD }
    public enum ExecutionTiming { KEEP, WAIT, NOW }
    public enum ItemStatus { PENDING, PARTIALLY_EXECUTED, EXECUTED, DEFERRED, FAILED, CANCELLED }
    public enum ExecutionStatus { PENDING, EXECUTED, PARTIALLY_EXECUTED, DEFERRED, FAILED }
    public enum Certainty { CONFIRMED, ESTIMATED, UNKNOWN }
    public enum EffectStatus { CONFIRMED, ESTIMATED, CONDITIONAL, UNKNOWN }
    public enum FeasibilityStatus { FEASIBLE, CONDITIONAL, INFEASIBLE }
    public enum PaydayShiftRule { PREVIOUS_BUSINESS_DAY, NEXT_BUSINESS_DAY, CALENDAR_DAY, UNKNOWN }
    public enum DedupStatus { CONFIRMED, AMBIGUOUS, DUPLICATE }
    public enum TransactionDirection { IN, OUT, UNKNOWN }
    public enum TransactionCategory { SALARY, OTHER_INCOME, FIXED_LIVING, FIXED_SAVING, FIXED_DEBT, VARIABLE_INCLUDED, VARIABLE_EXCLUDED, TRANSFER_DUPLICATE, NEEDS_CONFIRMATION, UNKNOWN }
    public enum ClassificationStatus { CONFIRMED, CANDIDATE, NEEDS_CONFIRMATION, UNKNOWN }
    public enum ExpenseScheduleType { RECURRING, ONE_TIME }
    public enum ExpensePurpose { LIVING, SAVING_INVESTMENT, DEBT, CARD, OTHER }
    /** 정기지출 화면의 세부 항목. 각 항목은 하나의 목적(purpose)에만 속한다. */
    public enum ExpenseItemType {
        RENT(ExpensePurpose.LIVING), MAINTENANCE_FEE(ExpensePurpose.LIVING), GAS(ExpensePurpose.LIVING),
        ELECTRICITY(ExpensePurpose.LIVING), WATER(ExpensePurpose.LIVING), TELECOM(ExpensePurpose.LIVING),
        INSURANCE(ExpensePurpose.LIVING), LIVING_TRANSFER(ExpensePurpose.LIVING), LIVING_OTHER(ExpensePurpose.LIVING),
        CARD_BILL(ExpensePurpose.CARD),
        SAVINGS_AUTO_DEPOSIT(ExpensePurpose.SAVING_INVESTMENT), SECURITIES_TRANSFER(ExpensePurpose.SAVING_INVESTMENT),
        SAVING_INVESTMENT_OTHER(ExpensePurpose.SAVING_INVESTMENT),
        LOAN_INSTALLMENT(ExpensePurpose.DEBT), DEBT_OTHER(ExpensePurpose.DEBT),
        OTHER(ExpensePurpose.OTHER);

        private final ExpensePurpose purpose;

        ExpenseItemType(ExpensePurpose purpose) { this.purpose = purpose; }

        public ExpensePurpose purpose() { return purpose; }
    }
    public enum AutoTransferStatus { ACTIVE, INACTIVE, UNKNOWN }
    public enum ProductSaleStatus { ON_SALE, CLOSED, UNKNOWN }
    public enum SavingsProductType { DEPOSIT, SAVINGS }
    public enum MaturityHandling { AUTO_CLOSE, RENEW, MANUAL, UNKNOWN }
    public enum ContractStatus { ACTIVE, CLOSED, UNKNOWN }
    public enum SavingsBenefitProgressSourceType { MOCK, CUSTOMER_CONFIRMED, DERIVED, UNKNOWN }
    public enum SavingsTransactionType { DEPOSIT, WITHDRAWAL, REVERSAL, OTHER }
    public enum SavingsTransferMethod { AUTO_TRANSFER, MANUAL, UNKNOWN }
    public enum FinancialTransactionStatus { COMPLETED, CANCELLED, UNKNOWN }
    public enum LoanContractEventType { NEW, INCREASE, RENEWAL, EXTENSION, UNKNOWN }
    public enum LoanInterestRateType { FIXED, VARIABLE, UNKNOWN }
    public enum CardType { CREDIT, DEBIT, UNKNOWN }
    public enum CardBillStatus { ESTIMATED, CONFIRMED, PARTIALLY_PAID, PAID, UNKNOWN }
    public enum PlannedCashflowSourceType { USER_INPUT, MOCK, DERIVED }
    public enum TransactionMatchStatus { CONFIRMED, CANDIDATE, REJECTED, AMBIGUOUS }
    public enum ExecutionKind { MOCK_APPROVED, OBSERVED_SETTLEMENT }
    public enum PlannedCashflowDirection { IN, OUT }
    public enum FinanceConnectionStatus { CONNECTED, NOT_CONNECTED, REVOKED, UNKNOWN }
    public enum AnalysisSessionStatus { RUNNING, NEEDS_INPUT, READY, BLOCKED, FAILED }
    public enum NotificationStatus { PENDING, SENT, FAILED, SUPPRESSED }
    public enum ReservationStatus { ACTIVE, RELEASED, USED, UNKNOWN }
    public enum ReservationPurpose { LIVING, EXTRA_CASH, DEBT, SAVING, OTHER }
    public enum ReservationSource { CUSTOMER_CONFIRMED, MOCK_BANK, UNKNOWN }
    public enum PersonaRole { PUDDING, WIBEE, DOOJI }
}
