package com.won.payday.ai.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;

/**
 * 고객 금융정보의 한 시점 복사본. AI의 개수·역할에 의존하지 않는다.
 * 내부 DB 식별자와 조회 근거가 있으므로 HTTP/LLM에 직접 직렬화하지 않는다.
 */
public record FinancialSnapshot(
        long userId,
        OffsetDateTime dataAsOf,
        Map<String, LookupStatus> lookupStatuses,
        List<BankAccountRow> bankAccounts,
        List<PaydaySettingRow> paydaySettings,
        List<FinanceSyncRow> financeSyncs,
        List<BankTransactionRow> bankTransactions,
        List<ExpenseScheduleRow> expenseSchedules,
        List<AutoTransferRow> autoTransfers,
        List<SavingsContractRow> savingsContracts,
        List<SavingsBenefitProgressRow> savingsBenefitProgress,
        List<SavingsDepositRow> savingsDeposits,
        List<LoanRow> loans,
        List<LoanScheduleRow> loanSchedules,
        List<LoanRepaymentRow> loanRepayments,
        List<LoanRepaymentQuoteRow> loanRepaymentQuotes,
        List<CardRow> cards,
        List<CardBillRow> cardBills,
        List<CardUsageRow> cardUsages,
        List<CardBillLineRow> cardBillLines,
        List<SecuritiesAccountRow> securitiesAccounts,
        List<SecuritiesHoldingRow> securitiesHoldings,
        List<SecuritiesTransactionRow> securitiesTransactions,
        List<PlannedCashflowRow> plannedCashflows,
        List<TransactionMatchRow> transactionMatches,
        List<AllocationPlanRow> allocationPlans,
        List<AllocationItemRow> allocationItems,
        List<AllocationExecutionRow> allocationExecutions,
        List<ProductTermsRow> productTerms,
        List<SavingsBenefitRow> savingsBenefits,
        List<FinancialProductRow> financialProducts,
        List<FinanceConnectionRow> financeConnections,
        List<FundReservationRow> fundReservations,
        List<AllocationItemFundingRow> allocationItemFundings,
        List<ProductScoreEvidenceRow> productScoreEvidence
) {
    public FinancialSnapshot {
        Objects.requireNonNull(dataAsOf);
        lookupStatuses = Map.copyOf(lookupStatuses);
        bankAccounts = List.copyOf(bankAccounts);
        paydaySettings = List.copyOf(paydaySettings);
        financeSyncs = List.copyOf(financeSyncs);
        bankTransactions = List.copyOf(bankTransactions);
        expenseSchedules = List.copyOf(expenseSchedules);
        autoTransfers = List.copyOf(autoTransfers);
        savingsContracts = List.copyOf(savingsContracts);
        savingsBenefitProgress = List.copyOf(savingsBenefitProgress);
        savingsDeposits = List.copyOf(savingsDeposits);
        loans = List.copyOf(loans);
        loanSchedules = List.copyOf(loanSchedules);
        loanRepayments = List.copyOf(loanRepayments);
        loanRepaymentQuotes = List.copyOf(loanRepaymentQuotes);
        cards = List.copyOf(cards);
        cardBills = List.copyOf(cardBills);
        cardUsages = List.copyOf(cardUsages);
        cardBillLines = List.copyOf(cardBillLines);
        securitiesAccounts = List.copyOf(securitiesAccounts);
        securitiesHoldings = List.copyOf(securitiesHoldings);
        securitiesTransactions = List.copyOf(securitiesTransactions);
        plannedCashflows = List.copyOf(plannedCashflows);
        transactionMatches = List.copyOf(transactionMatches);
        allocationPlans = List.copyOf(allocationPlans);
        allocationItems = List.copyOf(allocationItems);
        allocationExecutions = List.copyOf(allocationExecutions);
        productTerms = List.copyOf(productTerms);
        savingsBenefits = List.copyOf(savingsBenefits);
        financialProducts = List.copyOf(financialProducts);
        financeConnections = List.copyOf(financeConnections);
        fundReservations = List.copyOf(fundReservations);
        allocationItemFundings = List.copyOf(allocationItemFundings);
        productScoreEvidence = List.copyOf(productScoreEvidence);
    }

    @Override
    public String toString() { return "FinancialSnapshot[redacted]"; }

    public LookupStatus lookupStatus(String scope) {
        return lookupStatuses.getOrDefault(scope, LookupStatus.FAILED);
    }

    public record BankAccountRow(
            Long id,
            String institutionCode,
            String accountType,
            String accountStatus,
            Boolean isMinus,
            Long balance,
            Long withdrawableAmount,
            String currencyCode,
            OffsetDateTime balanceAsOf,
            Long syncId
    ) {}

    public record PaydaySettingRow(
            Long id,
            Long salaryAccountId,
            Integer paydayDayOfMonth,
            String paydayShiftRule,
            Long livingAccountId,
            Boolean salaryNotificationEnabled,
            OffsetDateTime updatedAt
    ) {}

    public record FinanceSyncRow(
            Long id,
            String institutionCode,
            String scope,
            String scopeKey,
            String sourceSystem,
            String endpointCode,
            String lookupStatus,
            OffsetDateTime requestedAt,
            OffsetDateTime dataAsOf,
            LocalDate rangeStart,
            LocalDate rangeEnd,
            Integer resultCount,
            Boolean allPagesFetched
    ) {}

    public record BankTransactionRow(
            Long id,
            Long accountId,
            Long syncId,
            String dedupStatus,
            LocalDate transDate,
            OffsetDateTime transAt,
            String direction,
            Long amount,
            Long balanceAfter,
            String category,
            String classificationStatus,
            Boolean consumptionIncluded,
            Boolean cashflowIncluded,
            Long reversalOfId,
            Long expenseScheduleId,
            String counterpartyToken
    ) {}

    public record ExpenseScheduleRow(
            Long id,
            Long paymentAccountId,
            Long paymentCardId,
            Long amount,
            String scheduleType,
            Integer dayOfMonth,
            LocalDate expenseDate,
            LocalDate startDate,
            LocalDate endDate,
            String paymentMethod,
            String sourceType,
            String confirmationStatus,
            Boolean active,
            String purpose,
            Long originCashflowId,
            String name
    ) {
        public ExpenseScheduleRow(Long id, Long paymentAccountId, Long paymentCardId, Long amount, String scheduleType,
                Integer dayOfMonth, LocalDate expenseDate, LocalDate startDate, LocalDate endDate, String paymentMethod,
                String sourceType, String confirmationStatus, Boolean active, String purpose, Long originCashflowId) {
            this(id,paymentAccountId,paymentCardId,amount,scheduleType,dayOfMonth,expenseDate,startDate,endDate,
                    paymentMethod,sourceType,confirmationStatus,active,purpose,originCashflowId,null);
        }
        // 기존 독립 생활비 fixture는 목적을 추가하기 전의 생활비 원천이다.
        public ExpenseScheduleRow(Long id, Long paymentAccountId, Long paymentCardId, Long amount, String scheduleType,
                Integer dayOfMonth, LocalDate expenseDate, LocalDate startDate, LocalDate endDate, String paymentMethod,
                String sourceType, String confirmationStatus, Boolean active) {
            this(id,paymentAccountId,paymentCardId,amount,scheduleType,dayOfMonth,expenseDate,startDate,endDate,paymentMethod,
                sourceType,confirmationStatus,active,"LIVING",null);
        }
    }

    public record AutoTransferRow(
            Long id,
            Long sourceAccountId,
            Long syncId,
            Long destinationBankAccountId,
            Long amount,
            String cycleCode,
            String cycleDetailCode,
            LocalDate startDate,
            LocalDate endDate,
            String status,
            String ruleStatus,
            String scheduledOrgCode,
            String destinationAccountKey
    ) {
        // 이전 단위 검산 호출의 생성자 호환성. 신규 원천 식별자 없이는 자동납입을 인정하지 않는다.
        public AutoTransferRow(
                Long id,
                Long sourceAccountId,
                Long syncId,
                Long destinationBankAccountId,
                Long amount,
                String cycleCode,
                String cycleDetailCode,
                LocalDate startDate,
                LocalDate endDate,
                String status,
                String ruleStatus) {
            this(id, sourceAccountId, syncId, destinationBankAccountId, amount, cycleCode, cycleDetailCode, startDate, endDate, status, ruleStatus, null, null);
        }
    }

    public record SavingsContractRow(
            Long id,
            Long paymentAccountId,
            Long syncId,
            Long appliedTermsId,
            String productName,
            String productType,
            String accumulationType,
            LocalDate subscribedAt,
            LocalDate maturityDate,
            Long balance,
            Long withdrawableAmount,
            OffsetDateTime balanceAsOf,
            BigDecimal appliedBaseRate,
            BigDecimal reportedOfferedRate,
            Long reportedCommitAmount,
            Long reportedMonthlyAmount,
            Long requiredMonthlyAmount,
            Long plannedMonthlyAmount,
            Long monthlyDepositLimit,
            Boolean additionalDepositAllowed,
            Boolean catchUpAllowed,
            Integer lastPaidInCount,
            Integer missedCount,
            String taxType,
            BigDecimal taxRate,
            String maturityHandling,
            String status,
            Long productId,
            Long maturityPayoutAmount,
            LocalDate maturityPayoutDate,
            String maturityPayoutStatus,
            String institutionCode,
            String sourceAccountKey
    ) {
        // 이전 단위 검산 호출의 생성자 호환성. 신규 원천 식별자 없이는 자동납입을 인정하지 않는다.
        public SavingsContractRow(
                Long id,
                Long paymentAccountId,
                Long syncId,
                Long appliedTermsId,
                String productName,
                String productType,
                String accumulationType,
                LocalDate subscribedAt,
                LocalDate maturityDate,
                Long balance,
                Long withdrawableAmount,
                OffsetDateTime balanceAsOf,
                BigDecimal appliedBaseRate,
                BigDecimal reportedOfferedRate,
                Long reportedCommitAmount,
                Long reportedMonthlyAmount,
                Long requiredMonthlyAmount,
                Long plannedMonthlyAmount,
                Long monthlyDepositLimit,
                Boolean additionalDepositAllowed,
                Boolean catchUpAllowed,
                Integer lastPaidInCount,
                Integer missedCount,
                String taxType,
                BigDecimal taxRate,
                String maturityHandling,
                String status,
                Long productId,
                Long maturityPayoutAmount,
                LocalDate maturityPayoutDate,
                String maturityPayoutStatus) {
            this(id, paymentAccountId, syncId, appliedTermsId, productName, productType, accumulationType, subscribedAt, maturityDate, balance, withdrawableAmount, balanceAsOf, appliedBaseRate, reportedOfferedRate, reportedCommitAmount, reportedMonthlyAmount, requiredMonthlyAmount, plannedMonthlyAmount, monthlyDepositLimit, additionalDepositAllowed, catchUpAllowed, lastPaidInCount, missedCount, taxType, taxRate, maturityHandling, status, productId, maturityPayoutAmount, maturityPayoutDate, maturityPayoutStatus, null, null);
        }
    }

    public record SavingsBenefitProgressRow(
            Long id,
            Long contractId,
            Long benefitId,
            LocalDate recognitionStartDate,
            LocalDate recognitionEndDate,
            LocalDate deadline,
            LocalDate assessmentDate,
            Long recognizedAmount,
            Integer recognizedCount,
            String status,
            OffsetDateTime evaluatedAt,
            String sourceType,
            Long termsId
    ) {}

    public record SavingsDepositRow(
            Long id,
            Long contractId,
            Long syncId,
            Long bankTransactionId,
            LocalDate transactionDate,
            OffsetDateTime transactionAt,
            String transactionType,
            Long amount,
            Long balanceAfter,
            Integer paidInCount,
            String transferMethod,
            String status,
            Long reversalOfId
    ) {}

    public record LoanRow(
            Long id,
            Long repayAccountId,
            Long syncId,
            Long appliedTermsId,
            LocalDate originalLoanDate,
            Long originalLoanAmount,
            LocalDate renewedAt,
            String contractEventType,
            LocalDate feeRateReferenceDate,
            LocalDate maturityDate,
            Long remainingPrincipal,
            OffsetDateTime balanceAsOf,
            BigDecimal interestRate,
            String interestRateType,
            String repaymentMethod,
            Integer paymentDayOfMonth,
            LocalDate nextInterestRepayDate,
            Long overdueAmount,
            Boolean partialRepaymentAllowed,
            Long minimumPartialRepayment,
            Long maximumPartialRepayment,
            BigDecimal prepaymentFeeRate,
            LocalDate feeExemptDate,
            LocalDate exemptionPeriodStart,
            LocalDate exemptionPeriodEnd,
            Long exemptionLimitTotal,
            Long exemptionLimitUsed,
            Long exemptionRemainingAmount,
            LocalDate nextExemptionDate,
            String exemptionRuleStatus,
            String status,
            Long productId,
            LocalDate interestRateEffectiveFrom,
            LocalDate interestRateEffectiveTo,
            Long overduePrincipal,
            Long overdueInterest,
            Long overdueFee,
            Boolean overdueInScheduledAmount
    ) {}

    public record LoanScheduleRow(
            Long id,
            Long loanId,
            Integer installmentNo,
            LocalDate dueDate,
            Long principalDue,
            Long interestDue,
            Long otherDue,
            String status,
            String sourceType,
            OffsetDateTime asOf
    ) {}

    public record LoanRepaymentRow(
            Long id,
            Long loanId,
            Long scheduleId,
            Long syncId,
            Long bankTransactionId,
            LocalDate transDate,
            OffsetDateTime transAt,
            String transactionType,
            Long amount,
            Long principalAmount,
            Long interestAmount,
            Long refundedInterestAmount,
            Long prepaymentFeeAmount,
            Long exemptPrincipalAmount,
            Long balanceAfter,
            String status,
            Long reversalOfId
    ) {}

    public record LoanRepaymentQuoteRow(
            Long id,
            Long loanId,
            LocalDate executionDate,
            Long principalAmount,
            Long prepaymentFeeAmount,
            Long accruedInterestAmount,
            Long settlementInterestAmount,
            Long otherSettlementAmount,
            Long totalDebitAmount,
            LocalDate comparisonEndDate,
            Long comparisonInterestAmount,
            OffsetDateTime quoteAsOf,
            OffsetDateTime quoteValidUntil,
            String quoteSource,
            String verificationStatus
    ) {}

    public record CardRow(
            Long id,
            Long syncId,
            String cardType,
            Long settlementAccountId,
            Long checkAccountId,
            Integer paymentDayOfMonth,
            Integer billingCutoffDay,
            Boolean isDormant,
            Boolean isValid,
            Boolean thirdPartyPaymentAccount,
            Boolean overdueFlag,
            Boolean excludedCreditFeatures
    ) {}

    public record CardBillRow(
            Long id,
            Long syncId,
            Long settlementAccountId,
            String billMonth,
            LocalDate paymentDueDate,
            LocalDate periodStart,
            LocalDate periodEnd,
            Long confirmedAmount,
            Long estimatedAmount,
            Long principalAmount,
            Long feeAmount,
            Long paidAmount,
            Long unpaidAmount,
            String status,
            OffsetDateTime asOf,
            Boolean unpaidInConfirmedAmount
    ) {}

    public record CardUsageRow(
            Long id,
            Long cardId,
            Long syncId,
            String dedupStatus,
            LocalDate approvalDate,
            OffsetDateTime approvalAt,
            LocalDate canceledDate,
            OffsetDateTime canceledAt,
            Long amount,
            String status,
            Integer installmentCount,
            String category,
            String classificationStatus,
            Boolean consumptionIncluded,
            Long reversalOfId,
            String merchantToken,
            Long unbilledAmount,
            LocalDate expectedPaymentDate
    ) {}

    public record CardBillLineRow(
            Long id,
            Long billId,
            Long cardId,
            Long cardUsageId,
            LocalDate usedDate,
            OffsetDateTime usedAt,
            Long billedPrincipalAmount,
            Long billedTotalAmount,
            String productTypeCode,
            Integer installmentTotal,
            Integer installmentCurrent,
            Long remainingPrincipal,
            String matchStatus,
            Boolean excludedFromStrategy
    ) {}

    public record SecuritiesAccountRow(
            Long id,
            Long syncId,
            String accountType,
            Boolean isCma,
            Boolean isAccountLink,
            Long linkedBankAccountId,
            Long cashBalance,
            Long withdrawableAmount,
            Long creditLoanAmount,
            Long mortgageAmount,
            LocalDate baseDate,
            OffsetDateTime valuationAt,
            String currencyCode
    ) {}

    public record SecuritiesHoldingRow(
            Long id,
            Long accountId,
            Long syncId,
            Long appliedTermsId,
            String productCode,
            String productName,
            String productType,
            String productTypeDetail,
            BigDecimal holdingQuantity,
            Long acquisitionAmount,
            Long valuationAmount,
            LocalDate baseDate,
            OffsetDateTime valuationAt,
            Boolean isExecution,
            String assetClass,
            String classificationPolicyVersion,
            Integer riskGrade,
            Boolean principalGuaranteed,
            Long productId,
            Long scoreEvidenceId,
            BigDecimal historicalReturnRatio,
            String riskGradeSource
    ) {}

    public record SecuritiesTransactionRow(
            Long id,
            Long accountId,
            Long syncId,
            Long bankTransactionId,
            String productCode,
            LocalDate transDate,
            OffsetDateTime transAt,
            String transType,
            BigDecimal quantity,
            BigDecimal unitPrice,
            Long amount,
            Long settlementAmount,
            Long balanceAfter,
            String status
    ) {}

    public record PlannedCashflowRow(
            Long id,
            Long paymentAccountId,
            Long expenseScheduleId,
            Long autoTransferId,
            Long loanScheduleId,
            Long cardBillId,
            Long savingsContractId,
            String sourceKind,
            String occurrenceKey,
            LocalDate scheduledDate,
            LocalDate expectedProcessingDate,
            OffsetDateTime processedAt,
            OffsetDateTime changeDeadline,
            Long amount,
            String status,
            String certainty,
            String sourceType,
            Long matchedTransactionId,
            String retryStatus,
            String direction
    ) {}

    public record TransactionMatchRow(
            Long id,
            Long bankTransactionId,
            Long otherBankTransactionId,
            Long cardUsageId,
            Long cardBillId,
            Long loanRepaymentId,
            Long savingsDepositId,
            Long securitiesTransactionId,
            Long plannedCashflowId,
            String matchType,
            Long matchedAmount,
            String matchStatus,
            OffsetDateTime matchedAt
    ) {}

    public record AllocationPlanRow(
            Long id,
            Long depositTxnId,
            Long depositAmount,
            Long principalAmount,
            LocalDate thisPayday,
            LocalDate nextPayday,
            String status,
            OffsetDateTime confirmedAt,
            Long planVersion,
            String selectedRole,
            Long appliedDataVersion,
            OffsetDateTime selectedAt,
            OffsetDateTime appliedAt,
            String calculationPolicyVersion,
            String scorePolicyVersion
    ) {}

    public record AllocationItemRow(
            Long id,
            Long planId,
            Long paymentAccountId,
            Long plannedCashflowId,
            Long loanId,
            Long savingsContractId,
            Long securitiesAccountId,
            Long quoteId,
            String category,
            String purpose,
            Long plannedAmount,
            Long reservedAmount,
            Long releasedAmount,
            String executionTiming,
            LocalDate scheduledDate,
            String status,
            String effectStatus,
            Long executionTotalAmount,
            Long planVersion
    ) {}

    public record AllocationExecutionRow(
            Long id,
            Long itemId,
            Long quoteId,
            String executionKind,
            Long requestedAmount,
            Long executedAmount,
            String status,
            Long mockTransactionId,
            OffsetDateTime approvedAt,
            OffsetDateTime checkedAt,
            OffsetDateTime executedAt,
            Long planId,
            Long planVersion,
            Long approvalId,
            OffsetDateTime acceptedAt
    ) {}

    public record ProductTermsRow(
            Long id,
            Long productId,
            String termsVersion,
            LocalDate effectiveFrom,
            LocalDate effectiveTo,
            Boolean appliesToExisting,
            OffsetDateTime verifiedAt,
            String verificationStatus,
            String rulesJson
    ) {}

    public record SavingsBenefitRow(
            Long id,
            Long termsId,
            String conditionCode,
            String conditionName,
            String conditionType,
            Long thresholdAmount,
            Integer thresholdCount,
            Long minimumEligibleAmount,
            BigDecimal bonusRate,
            String bonusGroupCode,
            BigDecimal groupBonusCap,
            BigDecimal totalBonusCap,
            String performancePeriodRule,
            String assessmentDateRule,
            String bonusPrincipalScope,
            String bonusInterestPeriodRule,
            Boolean maturityRequired,
            String verificationStatus
    ) {}

    public record FinancialProductRow(
            Long id,
            String institutionCode,
            String productName,
            String productType,
            String saleStatus,
            String verificationStatus
    ) {}
    public record FinanceConnectionRow(
            Long id,
            String institutionCode,
            String status,
            OffsetDateTime consentedAt,
            OffsetDateTime revokedAt,
            OffsetDateTime updatedAt,
            String consentScopes,
            String termsVersion,
            OffsetDateTime consentExpiresAt
    ) {}

    public record FundReservationRow(
            Long id,
            Long accountId,
            Long plannedCashflowId,
            String reservationKey,
            String purpose,
            Long reservedAmount,
            Long remainingAmount,
            String status,
            String sourceType,
            String evidenceJson,
            OffsetDateTime asOf
    ) {}

    public record AllocationItemFundingRow(
            Long id,
            Long itemId,
            Long reservationId,
            Long sourceItemId,
            Long amount,
            Long consumedAmount,
            Long releasedAmount,
            OffsetDateTime createdAt
    ) {}

    public record ProductScoreEvidenceRow(
            Long id,
            Long productId,
            String policyVersion,
            String instrumentKind,
            Integer officialRiskGrade,
            String creditRating,
            String ratingAgency,
            String ratingStatus,
            Short internalScore,
            String scoreStatus,
            String basisType,
            String sourceUrl,
            LocalDate sourceAsOf,
            String evidenceKey
    ) {}

    /** 이전 버전 항목은 증빙 조회용이며 현재 배분액에 합산하지 않는다. */
    public List<AllocationItemRow> currentAllocationItems() {
        Map<Long, Long> versions = new java.util.HashMap<>();
        allocationPlans.forEach(plan -> versions.put(plan.id(), plan.planVersion()));
        return allocationItems.stream()
                .filter(item -> versions.containsKey(item.planId())
                        && Objects.equals(versions.get(item.planId()), item.planVersion())
                        && !"CANCELLED".equals(item.status())).toList();
    }
}
