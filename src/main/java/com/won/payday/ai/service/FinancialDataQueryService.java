package com.won.payday.ai.service;

import com.won.payday.ai.dto.FinancialSnapshot;
import com.won.payday.ai.dto.FinancialSnapshot.*;
import com.won.payday.global.domain.FinanceEnums.LookupStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.repository.PaydayUserRepository;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.payday.repository.PaydaySettingRepository;
import com.won.payday.mydata.repository.FinanceSyncRepository;
import com.won.payday.transaction.repository.BankTransactionRepository;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.transaction.repository.AutoTransferRepository;
import com.won.payday.account.repository.SavingsContractRepository;
import com.won.payday.account.repository.SavingsBenefitProgressRepository;
import com.won.payday.account.repository.SavingsDepositRepository;
import com.won.payday.account.repository.LoanRepository;
import com.won.payday.account.repository.LoanScheduleRepository;
import com.won.payday.account.repository.LoanRepaymentRepository;
import com.won.payday.account.repository.LoanRepaymentQuoteRepository;
import com.won.payday.account.repository.CardRepository;
import com.won.payday.account.repository.CardBillRepository;
import com.won.payday.account.repository.CardUsageRepository;
import com.won.payday.account.repository.CardBillLineRepository;
import com.won.payday.account.repository.SecuritiesAccountRepository;
import com.won.payday.account.repository.SecuritiesHoldingRepository;
import com.won.payday.account.repository.SecuritiesTransactionRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.transaction.repository.TransactionMatchRepository;
import com.won.payday.allocation.repository.AllocationPlanRepository;
import com.won.payday.allocation.repository.AllocationItemRepository;
import com.won.payday.execution.repository.AllocationExecutionRepository;
import com.won.payday.product.repository.ProductTermsRepository;
import com.won.payday.product.repository.SavingsBenefitRepository;
import com.won.payday.product.repository.FinancialProductRepository;
import com.won.payday.mydata.repository.FinanceConnectionRepository;
import com.won.payday.allocation.repository.FundReservationRepository;
import com.won.payday.allocation.repository.AllocationItemFundingRepository;
import com.won.payday.product.repository.ProductScoreEvidenceRepository;
import java.time.OffsetDateTime;
import java.util.*;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** DB 조회와 AI 전략을 분리한다. 외부 API 호출이나 금융 계산은 수행하지 않는다. */
@Service
@RequiredArgsConstructor
public class FinancialDataQueryService {
    private final PaydayUserRepository users;
    private final BankAccountRepository bankAccountRepository;
    private final PaydaySettingRepository paydaySettingRepository;
    private final FinanceSyncRepository financeSyncRepository;
    private final BankTransactionRepository bankTransactionRepository;
    private final ExpenseScheduleRepository expenseScheduleRepository;
    private final AutoTransferRepository autoTransferRepository;
    private final SavingsContractRepository savingsContractRepository;
    private final SavingsBenefitProgressRepository savingsBenefitProgressRepository;
    private final SavingsDepositRepository savingsDepositRepository;
    private final LoanRepository loanRepository;
    private final LoanScheduleRepository loanScheduleRepository;
    private final LoanRepaymentRepository loanRepaymentRepository;
    private final LoanRepaymentQuoteRepository loanRepaymentQuoteRepository;
    private final CardRepository cardRepository;
    private final CardBillRepository cardBillRepository;
    private final CardUsageRepository cardUsageRepository;
    private final CardBillLineRepository cardBillLineRepository;
    private final SecuritiesAccountRepository securitiesAccountRepository;
    private final SecuritiesHoldingRepository securitiesHoldingRepository;
    private final SecuritiesTransactionRepository securitiesTransactionRepository;
    private final PlannedCashflowRepository plannedCashflowRepository;
    private final TransactionMatchRepository transactionMatchRepository;
    private final AllocationPlanRepository allocationPlanRepository;
    private final AllocationItemRepository allocationItemRepository;
    private final AllocationExecutionRepository allocationExecutionRepository;
    private final ProductTermsRepository productTermsRepository;
    private final SavingsBenefitRepository savingsBenefitRepository;
    private final FinancialProductRepository financialProductRepository;
    private final FinanceConnectionRepository financeConnectionRepository;
    private final FundReservationRepository fundReservationRepository;
    private final AllocationItemFundingRepository allocationItemFundingRepository;
    private final ProductScoreEvidenceRepository productScoreEvidenceRepository;

    /** 로그인 고객 ID는 서버 인증에서 전달한다. 과거 시점의 잔액 복원 기능은 아니다. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public FinancialSnapshot read(long userId, OffsetDateTime dataAsOf) {
        if (userId <= 0 || dataAsOf == null) throw new BusinessException(ErrorCode.INVALID_INPUT);
        if (!users.existsById(userId)) throw new BusinessException(ErrorCode.NOT_FOUND);
        var bankAccounts = bankAccountRepository.findAllOwnedByUserId(userId).stream().map(e -> new BankAccountRow(
                e.getId(),
                e.getInstitutionCode(),
                e.getAccountType(),
                e.getAccountStatus(),
                e.getIsMinus(),
                e.getBalance(),
                e.getWithdrawableAmount(),
                e.getCurrencyCode(),
                e.getBalanceAsOf(),
                e.getSyncId()
        )).toList();
        var paydaySettings = paydaySettingRepository.findAllOwnedByUserId(userId).stream().map(e -> new PaydaySettingRow(
                e.getId(),
                e.getSalaryAccountId(),
                e.getPaydayDayOfMonth(),
                enumName(e.getPaydayShiftRule()),
                e.getLivingAccountId(),
                e.getSalaryNotificationEnabled(),
                e.getUpdatedAt()
        )).toList();
        var financeSyncs = financeSyncRepository.findAllOwnedByUserId(userId).stream().map(e -> new FinanceSyncRow(
                e.getId(),
                e.getInstitutionCode(),
                e.getScope(),
                e.getScopeKey(),
                e.getSourceSystem(),
                e.getEndpointCode(),
                enumName(e.getLookupStatus()),
                e.getRequestedAt(),
                e.getDataAsOf(),
                e.getRangeStart(),
                e.getRangeEnd(),
                e.getResultCount(),
                e.getAllPagesFetched()
        )).toList();
        var bankTransactions = bankTransactionRepository.findAllOwnedByUserId(userId).stream().map(e -> new BankTransactionRow(
                e.getId(),
                e.getAccountId(),
                e.getSyncId(),
                enumName(e.getDedupStatus()),
                e.getTransDate(),
                e.getTransAt(),
                enumName(e.getDirection()),
                e.getAmount(),
                e.getBalanceAfter(),
                enumName(e.getCategory()),
                enumName(e.getClassificationStatus()),
                e.getConsumptionIncluded(),
                e.getCashflowIncluded(),
                e.getReversalOfId(),
                e.getExpenseScheduleId(),
                e.getCounterpartyToken()
        )).toList();
        var expenseSchedules = expenseScheduleRepository.findAllOwnedByUserId(userId).stream().map(e -> new ExpenseScheduleRow(
                e.getId(),
                e.getPaymentAccountId(),
                e.getPaymentCardId(),
                e.getAmount(),
                enumName(e.getScheduleType()),
                e.getDayOfMonth(),
                e.getExpenseDate(),
                e.getStartDate(),
                e.getEndDate(),
                enumName(e.getPaymentMethod()),
                enumName(e.getSourceType()),
                enumName(e.getConfirmationStatus()),
                e.getActive(),
                enumName(e.getPurpose()),
                e.getOriginCashflowId()
        )).toList();
        var autoTransfers = autoTransferRepository.findAllOwnedByUserId(userId).stream().map(e -> new AutoTransferRow(
                e.getId(),
                e.getSourceAccountId(),
                e.getSyncId(),
                e.getDestinationBankAccountId(),
                e.getAmount(),
                e.getCycleCode(),
                e.getCycleDetailCode(),
                e.getStartDate(),
                e.getEndDate(),
                enumName(e.getStatus()),
                enumName(e.getRuleStatus())
        )).toList();
        var savingsContracts = savingsContractRepository.findAllOwnedByUserId(userId).stream().map(e -> new SavingsContractRow(
                e.getId(),
                e.getPaymentAccountId(),
                e.getSyncId(),
                e.getAppliedTermsId(),
                e.getProductName(),
                enumName(e.getProductType()),
                enumName(e.getAccumulationType()),
                e.getSubscribedAt(),
                e.getMaturityDate(),
                e.getBalance(),
                e.getWithdrawableAmount(),
                e.getBalanceAsOf(),
                e.getAppliedBaseRate(),
                e.getReportedOfferedRate(),
                e.getReportedCommitAmount(),
                e.getReportedMonthlyAmount(),
                e.getRequiredMonthlyAmount(),
                e.getPlannedMonthlyAmount(),
                e.getMonthlyDepositLimit(),
                e.getAdditionalDepositAllowed(),
                e.getCatchUpAllowed(),
                e.getLastPaidInCount(),
                e.getMissedCount(),
                e.getTaxType(),
                e.getTaxRate(),
                enumName(e.getMaturityHandling()),
                enumName(e.getStatus()),
                e.getProductId(),
                e.getMaturityPayoutAmount(),
                e.getMaturityPayoutDate(),
                e.getMaturityPayoutStatus()
        )).toList();
        var savingsBenefitProgress = savingsBenefitProgressRepository.findAllOwnedByUserId(userId).stream().map(e -> new SavingsBenefitProgressRow(
                e.getId(),
                e.getContractId(),
                e.getBenefitId(),
                e.getRecognitionStartDate(),
                e.getRecognitionEndDate(),
                e.getDeadline(),
                e.getAssessmentDate(),
                e.getRecognizedAmount(),
                e.getRecognizedCount(),
                enumName(e.getStatus()),
                e.getEvaluatedAt(),
                enumName(e.getSourceType()),
                e.getTermsId()
        )).toList();
        var savingsDeposits = savingsDepositRepository.findAllOwnedByUserId(userId).stream().map(e -> new SavingsDepositRow(
                e.getId(),
                e.getContractId(),
                e.getSyncId(),
                e.getBankTransactionId(),
                e.getTransactionDate(),
                e.getTransactionAt(),
                enumName(e.getTransactionType()),
                e.getAmount(),
                e.getBalanceAfter(),
                e.getPaidInCount(),
                enumName(e.getTransferMethod()),
                enumName(e.getStatus()),
                e.getReversalOfId()
        )).toList();
        var loans = loanRepository.findAllOwnedByUserId(userId).stream().map(e -> new LoanRow(
                e.getId(),
                e.getRepayAccountId(),
                e.getSyncId(),
                e.getAppliedTermsId(),
                e.getOriginalLoanDate(),
                e.getOriginalLoanAmount(),
                e.getRenewedAt(),
                enumName(e.getContractEventType()),
                e.getFeeRateReferenceDate(),
                e.getMaturityDate(),
                e.getRemainingPrincipal(),
                e.getBalanceAsOf(),
                e.getInterestRate(),
                enumName(e.getInterestRateType()),
                e.getRepaymentMethod(),
                e.getPaymentDayOfMonth(),
                e.getNextInterestRepayDate(),
                e.getOverdueAmount(),
                e.getPartialRepaymentAllowed(),
                e.getMinimumPartialRepayment(),
                e.getMaximumPartialRepayment(),
                e.getPrepaymentFeeRate(),
                e.getFeeExemptDate(),
                e.getExemptionPeriodStart(),
                e.getExemptionPeriodEnd(),
                e.getExemptionLimitTotal(),
                e.getExemptionLimitUsed(),
                e.getExemptionRemainingAmount(),
                e.getNextExemptionDate(),
                enumName(e.getExemptionRuleStatus()),
                enumName(e.getStatus()),
                e.getProductId(),
                e.getInterestRateEffectiveFrom(),
                e.getInterestRateEffectiveTo(),
                e.getOverduePrincipal(),
                e.getOverdueInterest(),
                e.getOverdueFee(),
                e.getOverdueInScheduledAmount()
        )).toList();
        var loanSchedules = loanScheduleRepository.findAllOwnedByUserId(userId).stream().map(e -> new LoanScheduleRow(
                e.getId(),
                e.getLoanId(),
                e.getInstallmentNo(),
                e.getDueDate(),
                e.getPrincipalDue(),
                e.getInterestDue(),
                e.getOtherDue(),
                enumName(e.getStatus()),
                enumName(e.getSourceType()),
                e.getAsOf()
        )).toList();
        var loanRepayments = loanRepaymentRepository.findAllOwnedByUserId(userId).stream().map(e -> new LoanRepaymentRow(
                e.getId(),
                e.getLoanId(),
                e.getScheduleId(),
                e.getSyncId(),
                e.getBankTransactionId(),
                e.getTransDate(),
                e.getTransAt(),
                enumName(e.getTransactionType()),
                e.getAmount(),
                e.getPrincipalAmount(),
                e.getInterestAmount(),
                e.getRefundedInterestAmount(),
                e.getPrepaymentFeeAmount(),
                e.getExemptPrincipalAmount(),
                e.getBalanceAfter(),
                enumName(e.getStatus()),
                e.getReversalOfId()
        )).toList();
        var loanRepaymentQuotes = loanRepaymentQuoteRepository.findAllOwnedByUserId(userId).stream().map(e -> new LoanRepaymentQuoteRow(
                e.getId(),
                e.getLoanId(),
                e.getExecutionDate(),
                e.getPrincipalAmount(),
                e.getPrepaymentFeeAmount(),
                e.getAccruedInterestAmount(),
                e.getSettlementInterestAmount(),
                e.getOtherSettlementAmount(),
                e.getTotalDebitAmount(),
                e.getComparisonEndDate(),
                e.getComparisonInterestAmount(),
                e.getQuoteAsOf(),
                e.getQuoteValidUntil(),
                e.getQuoteSource(),
                enumName(e.getVerificationStatus())
        )).toList();
        var cards = cardRepository.findAllOwnedByUserId(userId).stream().map(e -> new CardRow(
                e.getId(),
                e.getSyncId(),
                enumName(e.getCardType()),
                e.getSettlementAccountId(),
                e.getCheckAccountId(),
                e.getPaymentDayOfMonth(),
                e.getBillingCutoffDay(),
                e.getIsDormant(),
                e.getIsValid(),
                e.getThirdPartyPaymentAccount(),
                e.getOverdueFlag(),
                e.getExcludedCreditFeatures()
        )).toList();
        var cardBills = cardBillRepository.findAllOwnedByUserId(userId).stream().map(e -> new CardBillRow(
                e.getId(),
                e.getSyncId(),
                e.getSettlementAccountId(),
                e.getBillMonth(),
                e.getPaymentDueDate(),
                e.getPeriodStart(),
                e.getPeriodEnd(),
                e.getConfirmedAmount(),
                e.getEstimatedAmount(),
                e.getPrincipalAmount(),
                e.getFeeAmount(),
                e.getPaidAmount(),
                e.getUnpaidAmount(),
                enumName(e.getStatus()),
                e.getAsOf(),
                e.getUnpaidInConfirmedAmount()
        )).toList();
        var cardUsages = cardUsageRepository.findAllOwnedByUserId(userId).stream().map(e -> new CardUsageRow(
                e.getId(),
                e.getCardId(),
                e.getSyncId(),
                enumName(e.getDedupStatus()),
                e.getApprovalDate(),
                e.getApprovalAt(),
                e.getCanceledDate(),
                e.getCanceledAt(),
                e.getAmount(),
                enumName(e.getStatus()),
                e.getInstallmentCount(),
                enumName(e.getCategory()),
                enumName(e.getClassificationStatus()),
                e.getConsumptionIncluded(),
                e.getReversalOfId(),
                e.getMerchantToken(),
                e.getUnbilledAmount(),
                e.getExpectedPaymentDate()
        )).toList();
        var cardBillLines = cardBillLineRepository.findAllOwnedByUserId(userId).stream().map(e -> new CardBillLineRow(
                e.getId(),
                e.getBillId(),
                e.getCardId(),
                e.getCardUsageId(),
                e.getUsedDate(),
                e.getUsedAt(),
                e.getBilledPrincipalAmount(),
                e.getBilledTotalAmount(),
                e.getProductTypeCode(),
                e.getInstallmentTotal(),
                e.getInstallmentCurrent(),
                e.getRemainingPrincipal(),
                enumName(e.getMatchStatus()),
                e.getExcludedFromStrategy()
        )).toList();
        var securitiesAccounts = securitiesAccountRepository.findAllOwnedByUserId(userId).stream().map(e -> new SecuritiesAccountRow(
                e.getId(),
                e.getSyncId(),
                e.getAccountType(),
                e.getIsCma(),
                e.getIsAccountLink(),
                e.getLinkedBankAccountId(),
                e.getCashBalance(),
                e.getWithdrawableAmount(),
                e.getCreditLoanAmount(),
                e.getMortgageAmount(),
                e.getBaseDate(),
                e.getValuationAt(),
                e.getCurrencyCode()
        )).toList();
        var securitiesHoldings = securitiesHoldingRepository.findAllOwnedByUserId(userId).stream().map(e -> new SecuritiesHoldingRow(
                e.getId(),
                e.getAccountId(),
                e.getSyncId(),
                e.getAppliedTermsId(),
                e.getProductCode(),
                e.getProductName(),
                e.getProductType(),
                e.getProductTypeDetail(),
                e.getHoldingQuantity(),
                e.getAcquisitionAmount(),
                e.getValuationAmount(),
                e.getBaseDate(),
                e.getValuationAt(),
                e.getIsExecution(),
                enumName(e.getAssetClass()),
                e.getClassificationPolicyVersion(),
                e.getRiskGrade(),
                e.getPrincipalGuaranteed(),
                e.getProductId(),
                e.getScoreEvidenceId(),
                e.getHistoricalReturnRatio(),
                e.getRiskGradeSource()
        )).toList();
        var securitiesTransactions = securitiesTransactionRepository.findAllOwnedByUserId(userId).stream().map(e -> new SecuritiesTransactionRow(
                e.getId(),
                e.getAccountId(),
                e.getSyncId(),
                e.getBankTransactionId(),
                e.getProductCode(),
                e.getTransDate(),
                e.getTransAt(),
                e.getTransType(),
                e.getQuantity(),
                e.getUnitPrice(),
                e.getAmount(),
                e.getSettlementAmount(),
                e.getBalanceAfter(),
                enumName(e.getStatus())
        )).toList();
        var plannedCashflows = plannedCashflowRepository.findAllOwnedByUserId(userId).stream().map(e -> new PlannedCashflowRow(
                e.getId(),
                e.getPaymentAccountId(),
                e.getExpenseScheduleId(),
                e.getAutoTransferId(),
                e.getLoanScheduleId(),
                e.getCardBillId(),
                e.getSavingsContractId(),
                enumName(e.getSourceKind()),
                e.getOccurrenceKey(),
                e.getScheduledDate(),
                e.getExpectedProcessingDate(),
                e.getProcessedAt(),
                e.getChangeDeadline(),
                e.getAmount(),
                enumName(e.getStatus()),
                enumName(e.getCertainty()),
                enumName(e.getSourceType()),
                e.getMatchedTransactionId(),
                e.getRetryStatus(),
                enumName(e.getDirection())
        )).toList();
        var transactionMatches = transactionMatchRepository.findAllOwnedByUserId(userId).stream().map(e -> new TransactionMatchRow(
                e.getId(),
                e.getBankTransactionId(),
                e.getOtherBankTransactionId(),
                e.getCardUsageId(),
                e.getCardBillId(),
                e.getLoanRepaymentId(),
                e.getSavingsDepositId(),
                e.getSecuritiesTransactionId(),
                e.getPlannedCashflowId(),
                enumName(e.getMatchType()),
                e.getMatchedAmount(),
                enumName(e.getMatchStatus()),
                e.getMatchedAt()
        )).toList();
        var allocationPlans = allocationPlanRepository.findAllOwnedByUserId(userId).stream().map(e -> new AllocationPlanRow(
                e.getId(),
                e.getDepositTxnId(),
                e.getDepositAmount(),
                e.getPrincipalAmount(),
                e.getThisPayday(),
                e.getNextPayday(),
                enumName(e.getStatus()),
                e.getConfirmedAt(),
                e.getPlanVersion(),
                e.getSelectedRole(),
                e.getAppliedDataVersion(),
                e.getSelectedAt(),
                e.getAppliedAt(),
                e.getCalculationPolicyVersion(),
                e.getScorePolicyVersion()
        )).toList();
        var allocationItems = allocationItemRepository.findAllOwnedByUserId(userId).stream().map(e -> new AllocationItemRow(
                e.getId(),
                e.getPlanId(),
                e.getPaymentAccountId(),
                e.getPlannedCashflowId(),
                e.getLoanId(),
                e.getSavingsContractId(),
                e.getSecuritiesAccountId(),
                e.getQuoteId(),
                enumName(e.getCategory()),
                enumName(e.getPurpose()),
                e.getPlannedAmount(),
                e.getReservedAmount(),
                e.getReleasedAmount(),
                enumName(e.getExecutionTiming()),
                e.getScheduledDate(),
                enumName(e.getStatus()),
                enumName(e.getEffectStatus()),
                e.getExecutionTotalAmount(),
                e.getPlanVersion()
        )).toList();
        var allocationExecutions = allocationExecutionRepository.findAllOwnedByUserId(userId).stream().map(e -> new AllocationExecutionRow(
                e.getId(),
                e.getItemId(),
                e.getQuoteId(),
                enumName(e.getExecutionKind()),
                e.getRequestedAmount(),
                e.getExecutedAmount(),
                enumName(e.getStatus()),
                e.getMockTransactionId(),
                e.getApprovedAt(),
                e.getCheckedAt(),
                e.getExecutedAt(),
                e.getPlanId(),
                e.getPlanVersion(),
                e.getApprovalId(),
                e.getAcceptedAt()
        )).toList();

        var financeConnections = financeConnectionRepository.findAllOwnedByUserId(userId).stream().map(e -> new FinanceConnectionRow(
                e.getId(),
                e.getInstitutionCode(),
                enumName(e.getStatus()),
                e.getConsentedAt(),
                e.getRevokedAt(),
                e.getUpdatedAt(),
                e.getConsentScopes(),
                e.getTermsVersion(),
                e.getConsentExpiresAt()
        )).toList();
        var fundReservations = fundReservationRepository.findAllOwnedByUserId(userId).stream().map(e -> new FundReservationRow(
                e.getId(),
                e.getAccountId(),
                e.getPlannedCashflowId(),
                e.getReservationKey(),
                enumName(e.getPurpose()),
                e.getReservedAmount(),
                e.getRemainingAmount(),
                enumName(e.getStatus()),
                enumName(e.getSourceType()),
                e.getEvidenceJson(),
                e.getAsOf()
        )).toList();
        var allocationItemFundings = allocationItemFundingRepository.findAllOwnedByUserId(userId).stream().map(e -> new AllocationItemFundingRow(
                e.getId(),
                e.getItemId(),
                e.getReservationId(),
                e.getSourceItemId(),
                e.getAmount(),
                e.getConsumedAmount(),
                e.getReleasedAmount(),
                e.getCreatedAt()
        )).toList();
        var productScoreEvidence = productScoreEvidenceRepository.findAllById(securitiesHoldings.stream().map(SecuritiesHoldingRow::scoreEvidenceId).filter(Objects::nonNull).distinct().toList()).stream().map(e -> new ProductScoreEvidenceRow(
                e.getId(),
                e.getProductId(),
                e.getPolicyVersion(),
                e.getInstrumentKind(),
                e.getOfficialRiskGrade(),
                e.getCreditRating(),
                e.getRatingAgency(),
                e.getRatingStatus(),
                e.getInternalScore(),
                e.getScoreStatus(),
                e.getBasisType(),
                e.getSourceUrl(),
                e.getSourceAsOf(),
                e.getEvidenceKey()
        )).toList();

        var termIds = Stream.of(
                loans.stream().map(LoanRow::appliedTermsId),
                savingsContracts.stream().map(SavingsContractRow::appliedTermsId),
                securitiesHoldings.stream().map(SecuritiesHoldingRow::appliedTermsId))
                .flatMap(s -> s).filter(Objects::nonNull).distinct().sorted().toList();
        var productTerms = productTermsRepository.findAllById(termIds).stream().map(e -> new ProductTermsRow(
                e.getId(),
                e.getProductId(),
                e.getTermsVersion(),
                e.getEffectiveFrom(),
                e.getEffectiveTo(),
                e.getAppliesToExisting(),
                e.getVerifiedAt(),
                enumName(e.getVerificationStatus()),
                e.getRulesJson()
        )).toList();
        var productIds = Stream.of(productTerms.stream().map(ProductTermsRow::productId),
                savingsContracts.stream().map(SavingsContractRow::productId),
                loans.stream().map(LoanRow::productId),
                securitiesHoldings.stream().map(SecuritiesHoldingRow::productId),
                productScoreEvidence.stream().map(ProductScoreEvidenceRow::productId))
                .flatMap(stream -> stream).filter(Objects::nonNull).distinct().sorted().toList();
        var financialProducts = financialProductRepository.findAllById(productIds).stream().map(e -> new FinancialProductRow(
                e.getId(),
                e.getInstitutionCode(),
                e.getProductName(),
                enumName(e.getProductType()),
                enumName(e.getSaleStatus()),
                enumName(e.getVerificationStatus())
        )).toList();
        var savingsBenefits = termIds.stream().flatMap(id -> savingsBenefitRepository.findAllByTermsIdOrderByIdAsc(id).stream()).toList().stream().map(e -> new SavingsBenefitRow(
                e.getId(),
                e.getTermsId(),
                e.getConditionCode(),
                e.getConditionName(),
                enumName(e.getConditionType()),
                e.getThresholdAmount(),
                e.getThresholdCount(),
                e.getMinimumEligibleAmount(),
                e.getBonusRate(),
                e.getBonusGroupCode(),
                e.getGroupBonusCap(),
                e.getTotalBonusCap(),
                e.getPerformancePeriodRule(),
                e.getAssessmentDateRule(),
                e.getBonusPrincipalScope(),
                e.getBonusInterestPeriodRule(),
                e.getMaturityRequired(),
                enumName(e.getVerificationStatus())
        )).toList();

        // 최신 v2.1 참조: 고객 범위와 현재 버전, 공개 점수 근거를 원천과 대조한다.
        assertReferences("payday_setting.living_account_id", paydaySettings.stream().map(PaydaySettingRow::livingAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("fund_reservation.account_id", fundReservations.stream().map(FundReservationRow::accountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("fund_reservation.planned_cashflow_id", fundReservations.stream().map(FundReservationRow::plannedCashflowId).toList(), plannedCashflows.stream().map(PlannedCashflowRow::id).toList());
        assertReferences("allocation_item_funding.item_id", allocationItemFundings.stream().map(AllocationItemFundingRow::itemId).toList(), allocationItems.stream().map(AllocationItemRow::id).toList());
        assertReferences("allocation_item_funding.source_item_id", allocationItemFundings.stream().map(AllocationItemFundingRow::sourceItemId).toList(), allocationItems.stream().map(AllocationItemRow::id).toList());
        assertReferences("allocation_item_funding.reservation_id", allocationItemFundings.stream().map(AllocationItemFundingRow::reservationId).toList(), fundReservations.stream().map(FundReservationRow::id).toList());
        assertReferences("securities_holding.score_evidence_id", securitiesHoldings.stream().map(SecuritiesHoldingRow::scoreEvidenceId).toList(), productScoreEvidence.stream().map(ProductScoreEvidenceRow::id).toList());
        assertReferences("allocation_execution.plan_id", allocationExecutions.stream().map(AllocationExecutionRow::planId).toList(), allocationPlans.stream().map(AllocationPlanRow::id).toList());
        var evidenceById = new HashMap<Long, ProductScoreEvidenceRow>();
        productScoreEvidence.forEach(e -> evidenceById.put(e.id(), e));
        for (var holding : securitiesHoldings) {
            if (holding.scoreEvidenceId() != null
                    && !Objects.equals(holding.productId(), evidenceById.get(holding.scoreEvidenceId()).productId())) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "보유 상품과 점수 근거가 일치하지 않습니다.");
            }
        }
        var itemsById = new HashMap<Long, AllocationItemRow>();
        allocationItems.forEach(item -> itemsById.put(item.id(), item));
        for (var execution : allocationExecutions) {
            var item = itemsById.get(execution.itemId());
            if (item == null || !Objects.equals(execution.planId(), item.planId())
                    || !Objects.equals(execution.planVersion(), item.planVersion())) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "실행 증빙과 배분 항목의 버전이 일치하지 않습니다.");
            }
        }

        // 외래 키의 존재 검사와 별도로 고객 소유권 범위의 일치 여부를 확인한다.
        assertReferences("bank_account.sync_id", bankAccounts.stream().map(BankAccountRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("payday_setting.salary_account_id", paydaySettings.stream().map(PaydaySettingRow::salaryAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("bank_transaction.account_id", bankTransactions.stream().map(BankTransactionRow::accountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("bank_transaction.sync_id", bankTransactions.stream().map(BankTransactionRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("bank_transaction.reversal_of_id", bankTransactions.stream().map(BankTransactionRow::reversalOfId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("bank_transaction.expense_schedule_id", bankTransactions.stream().map(BankTransactionRow::expenseScheduleId).toList(), expenseSchedules.stream().map(ExpenseScheduleRow::id).toList());
        assertReferences("expense_schedule.payment_account_id", expenseSchedules.stream().map(ExpenseScheduleRow::paymentAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("expense_schedule.payment_card_id", expenseSchedules.stream().map(ExpenseScheduleRow::paymentCardId).toList(), cards.stream().map(CardRow::id).toList());
        assertReferences("auto_transfer.source_account_id", autoTransfers.stream().map(AutoTransferRow::sourceAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("auto_transfer.sync_id", autoTransfers.stream().map(AutoTransferRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("auto_transfer.destination_bank_account_id", autoTransfers.stream().map(AutoTransferRow::destinationBankAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("savings_contract.payment_account_id", savingsContracts.stream().map(SavingsContractRow::paymentAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("savings_contract.sync_id", savingsContracts.stream().map(SavingsContractRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("savings_contract.applied_terms_id", savingsContracts.stream().map(SavingsContractRow::appliedTermsId).toList(), productTerms.stream().map(ProductTermsRow::id).toList());
        assertReferences("savings_benefit_progress.contract_id", savingsBenefitProgress.stream().map(SavingsBenefitProgressRow::contractId).toList(), savingsContracts.stream().map(SavingsContractRow::id).toList());
        assertReferences("savings_benefit_progress.benefit_id", savingsBenefitProgress.stream().map(SavingsBenefitProgressRow::benefitId).toList(), savingsBenefits.stream().map(SavingsBenefitRow::id).toList());
        assertReferences("savings_deposit.contract_id", savingsDeposits.stream().map(SavingsDepositRow::contractId).toList(), savingsContracts.stream().map(SavingsContractRow::id).toList());
        assertReferences("savings_deposit.sync_id", savingsDeposits.stream().map(SavingsDepositRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("savings_deposit.bank_transaction_id", savingsDeposits.stream().map(SavingsDepositRow::bankTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("savings_deposit.reversal_of_id", savingsDeposits.stream().map(SavingsDepositRow::reversalOfId).toList(), savingsDeposits.stream().map(SavingsDepositRow::id).toList());
        assertReferences("loan.repay_account_id", loans.stream().map(LoanRow::repayAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("loan.sync_id", loans.stream().map(LoanRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("loan.applied_terms_id", loans.stream().map(LoanRow::appliedTermsId).toList(), productTerms.stream().map(ProductTermsRow::id).toList());
        assertReferences("loan_schedule.loan_id", loanSchedules.stream().map(LoanScheduleRow::loanId).toList(), loans.stream().map(LoanRow::id).toList());
        assertReferences("loan_repayment.loan_id", loanRepayments.stream().map(LoanRepaymentRow::loanId).toList(), loans.stream().map(LoanRow::id).toList());
        assertReferences("loan_repayment.schedule_id", loanRepayments.stream().map(LoanRepaymentRow::scheduleId).toList(), loanSchedules.stream().map(LoanScheduleRow::id).toList());
        assertReferences("loan_repayment.sync_id", loanRepayments.stream().map(LoanRepaymentRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("loan_repayment.bank_transaction_id", loanRepayments.stream().map(LoanRepaymentRow::bankTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("loan_repayment.reversal_of_id", loanRepayments.stream().map(LoanRepaymentRow::reversalOfId).toList(), loanRepayments.stream().map(LoanRepaymentRow::id).toList());
        assertReferences("loan_repayment_quote.loan_id", loanRepaymentQuotes.stream().map(LoanRepaymentQuoteRow::loanId).toList(), loans.stream().map(LoanRow::id).toList());
        assertReferences("card.sync_id", cards.stream().map(CardRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("card.settlement_account_id", cards.stream().map(CardRow::settlementAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("card.check_account_id", cards.stream().map(CardRow::checkAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("card_bill.sync_id", cardBills.stream().map(CardBillRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("card_bill.settlement_account_id", cardBills.stream().map(CardBillRow::settlementAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("card_usage.card_id", cardUsages.stream().map(CardUsageRow::cardId).toList(), cards.stream().map(CardRow::id).toList());
        assertReferences("card_usage.sync_id", cardUsages.stream().map(CardUsageRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("card_usage.reversal_of_id", cardUsages.stream().map(CardUsageRow::reversalOfId).toList(), cardUsages.stream().map(CardUsageRow::id).toList());
        assertReferences("card_bill_line.bill_id", cardBillLines.stream().map(CardBillLineRow::billId).toList(), cardBills.stream().map(CardBillRow::id).toList());
        assertReferences("card_bill_line.card_id", cardBillLines.stream().map(CardBillLineRow::cardId).toList(), cards.stream().map(CardRow::id).toList());
        assertReferences("card_bill_line.card_usage_id", cardBillLines.stream().map(CardBillLineRow::cardUsageId).toList(), cardUsages.stream().map(CardUsageRow::id).toList());
        assertReferences("securities_account.sync_id", securitiesAccounts.stream().map(SecuritiesAccountRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("securities_account.linked_bank_account_id", securitiesAccounts.stream().map(SecuritiesAccountRow::linkedBankAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("securities_holding.account_id", securitiesHoldings.stream().map(SecuritiesHoldingRow::accountId).toList(), securitiesAccounts.stream().map(SecuritiesAccountRow::id).toList());
        assertReferences("securities_holding.sync_id", securitiesHoldings.stream().map(SecuritiesHoldingRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("securities_holding.applied_terms_id", securitiesHoldings.stream().map(SecuritiesHoldingRow::appliedTermsId).toList(), productTerms.stream().map(ProductTermsRow::id).toList());
        assertReferences("securities_transaction.account_id", securitiesTransactions.stream().map(SecuritiesTransactionRow::accountId).toList(), securitiesAccounts.stream().map(SecuritiesAccountRow::id).toList());
        assertReferences("securities_transaction.sync_id", securitiesTransactions.stream().map(SecuritiesTransactionRow::syncId).toList(), financeSyncs.stream().map(FinanceSyncRow::id).toList());
        assertReferences("securities_transaction.bank_transaction_id", securitiesTransactions.stream().map(SecuritiesTransactionRow::bankTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("planned_cashflow.payment_account_id", plannedCashflows.stream().map(PlannedCashflowRow::paymentAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("planned_cashflow.expense_schedule_id", plannedCashflows.stream().map(PlannedCashflowRow::expenseScheduleId).toList(), expenseSchedules.stream().map(ExpenseScheduleRow::id).toList());
        assertReferences("expense_schedule.origin_cashflow_id", expenseSchedules.stream().map(ExpenseScheduleRow::originCashflowId).toList(), plannedCashflows.stream().map(PlannedCashflowRow::id).toList());
        assertReferences("planned_cashflow.auto_transfer_id", plannedCashflows.stream().map(PlannedCashflowRow::autoTransferId).toList(), autoTransfers.stream().map(AutoTransferRow::id).toList());
        assertReferences("planned_cashflow.loan_schedule_id", plannedCashflows.stream().map(PlannedCashflowRow::loanScheduleId).toList(), loanSchedules.stream().map(LoanScheduleRow::id).toList());
        assertReferences("planned_cashflow.card_bill_id", plannedCashflows.stream().map(PlannedCashflowRow::cardBillId).toList(), cardBills.stream().map(CardBillRow::id).toList());
        assertReferences("planned_cashflow.savings_contract_id", plannedCashflows.stream().map(PlannedCashflowRow::savingsContractId).toList(), savingsContracts.stream().map(SavingsContractRow::id).toList());
        assertReferences("planned_cashflow.matched_transaction_id", plannedCashflows.stream().map(PlannedCashflowRow::matchedTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("transaction_match.bank_transaction_id", transactionMatches.stream().map(TransactionMatchRow::bankTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("transaction_match.other_bank_transaction_id", transactionMatches.stream().map(TransactionMatchRow::otherBankTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("transaction_match.card_usage_id", transactionMatches.stream().map(TransactionMatchRow::cardUsageId).toList(), cardUsages.stream().map(CardUsageRow::id).toList());
        assertReferences("transaction_match.card_bill_id", transactionMatches.stream().map(TransactionMatchRow::cardBillId).toList(), cardBills.stream().map(CardBillRow::id).toList());
        assertReferences("transaction_match.loan_repayment_id", transactionMatches.stream().map(TransactionMatchRow::loanRepaymentId).toList(), loanRepayments.stream().map(LoanRepaymentRow::id).toList());
        assertReferences("transaction_match.savings_deposit_id", transactionMatches.stream().map(TransactionMatchRow::savingsDepositId).toList(), savingsDeposits.stream().map(SavingsDepositRow::id).toList());
        assertReferences("transaction_match.securities_transaction_id", transactionMatches.stream().map(TransactionMatchRow::securitiesTransactionId).toList(), securitiesTransactions.stream().map(SecuritiesTransactionRow::id).toList());
        assertReferences("transaction_match.planned_cashflow_id", transactionMatches.stream().map(TransactionMatchRow::plannedCashflowId).toList(), plannedCashflows.stream().map(PlannedCashflowRow::id).toList());
        assertReferences("allocation_plan.deposit_txn_id", allocationPlans.stream().map(AllocationPlanRow::depositTxnId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("allocation_item.plan_id", allocationItems.stream().map(AllocationItemRow::planId).toList(), allocationPlans.stream().map(AllocationPlanRow::id).toList());
        assertReferences("allocation_item.payment_account_id", allocationItems.stream().map(AllocationItemRow::paymentAccountId).toList(), bankAccounts.stream().map(BankAccountRow::id).toList());
        assertReferences("allocation_item.planned_cashflow_id", allocationItems.stream().map(AllocationItemRow::plannedCashflowId).toList(), plannedCashflows.stream().map(PlannedCashflowRow::id).toList());
        assertReferences("allocation_item.loan_id", allocationItems.stream().map(AllocationItemRow::loanId).toList(), loans.stream().map(LoanRow::id).toList());
        assertReferences("allocation_item.savings_contract_id", allocationItems.stream().map(AllocationItemRow::savingsContractId).toList(), savingsContracts.stream().map(SavingsContractRow::id).toList());
        assertReferences("allocation_item.securities_account_id", allocationItems.stream().map(AllocationItemRow::securitiesAccountId).toList(), securitiesAccounts.stream().map(SecuritiesAccountRow::id).toList());
        assertReferences("allocation_item.quote_id", allocationItems.stream().map(AllocationItemRow::quoteId).toList(), loanRepaymentQuotes.stream().map(LoanRepaymentQuoteRow::id).toList());
        assertReferences("allocation_execution.item_id", allocationExecutions.stream().map(AllocationExecutionRow::itemId).toList(), allocationItems.stream().map(AllocationItemRow::id).toList());
        assertReferences("allocation_execution.quote_id", allocationExecutions.stream().map(AllocationExecutionRow::quoteId).toList(), loanRepaymentQuotes.stream().map(LoanRepaymentQuoteRow::id).toList());
        assertReferences("allocation_execution.mock_transaction_id", allocationExecutions.stream().map(AllocationExecutionRow::mockTransactionId).toList(), bankTransactions.stream().map(BankTransactionRow::id).toList());
        assertReferences("product_terms.product_id", productTerms.stream().map(ProductTermsRow::productId).toList(), financialProducts.stream().map(FinancialProductRow::id).toList());
        assertReferences("savings_benefit.terms_id", savingsBenefits.stream().map(SavingsBenefitRow::termsId).toList(), productTerms.stream().map(ProductTermsRow::id).toList());
        var contractTerms = new HashMap<Long, Long>();
        savingsContracts.forEach(c -> contractTerms.put(c.id(), c.appliedTermsId()));
        var benefitTerms = new HashMap<Long, Long>();
        savingsBenefits.forEach(b -> benefitTerms.put(b.id(), b.termsId()));
        for (var progress : savingsBenefitProgress) {
            if (!Objects.equals(contractTerms.get(progress.contractId()), benefitTerms.get(progress.benefitId()))
                    || !Objects.equals(progress.termsId(), contractTerms.get(progress.contractId()))) {
                throw new BusinessException(ErrorCode.INVALID_INPUT, "고객 적금의 적용 약정과 우대 실적이 일치하지 않습니다.");
            }
        }
        rejectFuture(financeConnections.stream().map(FinanceConnectionRow::updatedAt).toList(), dataAsOf);
        rejectFuture(fundReservations.stream().map(FundReservationRow::asOf).toList(), dataAsOf);
        rejectFuture(allocationItemFundings.stream().map(AllocationItemFundingRow::createdAt).toList(), dataAsOf);
        rejectFuture(allocationPlans.stream().map(AllocationPlanRow::appliedAt).toList(), dataAsOf);
        rejectFuture(allocationExecutions.stream().map(AllocationExecutionRow::acceptedAt).toList(), dataAsOf);
        rejectFuture(financeSyncs.stream().map(FinanceSyncRow::requestedAt).toList(), dataAsOf);
        rejectFuture(financeSyncs.stream().map(FinanceSyncRow::dataAsOf).toList(), dataAsOf);
        rejectFuture(bankAccounts.stream().map(BankAccountRow::balanceAsOf).toList(), dataAsOf);
        rejectFuture(paydaySettings.stream().map(PaydaySettingRow::updatedAt).toList(), dataAsOf);
        rejectFuture(savingsContracts.stream().map(SavingsContractRow::balanceAsOf).toList(), dataAsOf);
        rejectFuture(loans.stream().map(LoanRow::balanceAsOf).toList(), dataAsOf);
        rejectFuture(loanSchedules.stream().map(LoanScheduleRow::asOf).toList(), dataAsOf);
        rejectFuture(cardBills.stream().map(CardBillRow::asOf).toList(), dataAsOf);
        rejectFuture(securitiesAccounts.stream().map(SecuritiesAccountRow::valuationAt).toList(), dataAsOf);
        rejectFuture(securitiesHoldings.stream().map(SecuritiesHoldingRow::valuationAt).toList(), dataAsOf);
        rejectFuture(loanRepaymentQuotes.stream().map(LoanRepaymentQuoteRow::quoteAsOf).toList(), dataAsOf);
        rejectFuture(savingsBenefitProgress.stream().map(SavingsBenefitProgressRow::evaluatedAt).toList(), dataAsOf);
        rejectFuture(transactionMatches.stream().map(TransactionMatchRow::matchedAt).toList(), dataAsOf);
        rejectFuture(allocationPlans.stream().map(AllocationPlanRow::confirmedAt).toList(), dataAsOf);
        rejectFuture(allocationExecutions.stream().map(AllocationExecutionRow::executedAt).toList(), dataAsOf);

        return new FinancialSnapshot(userId, dataAsOf, summarize(financeSyncs),
                bankAccounts,
                paydaySettings,
                financeSyncs,
                bankTransactions,
                expenseSchedules,
                autoTransfers,
                savingsContracts,
                savingsBenefitProgress,
                savingsDeposits,
                loans,
                loanSchedules,
                loanRepayments,
                loanRepaymentQuotes,
                cards,
                cardBills,
                cardUsages,
                cardBillLines,
                securitiesAccounts,
                securitiesHoldings,
                securitiesTransactions,
                plannedCashflows,
                transactionMatches,
                allocationPlans,
                allocationItems,
                allocationExecutions,
                productTerms,
                savingsBenefits,
                financialProducts,
                financeConnections,
                fundReservations,
                allocationItemFundings,
                productScoreEvidence);
    }

    private static String enumName(Enum<?> value) { return value == null ? null : value.name(); }

    private static void assertReferences(String field, List<Long> values, List<Long> allowed) {
        var ids = new HashSet<>(allowed);
        if (values.stream().filter(Objects::nonNull).anyMatch(id -> !ids.contains(id))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "금융정보 참조 범위가 일치하지 않습니다: " + field);
        }
    }

    private static void rejectFuture(List<OffsetDateTime> timestamps, OffsetDateTime asOf) {
        if (timestamps.stream().filter(Objects::nonNull).anyMatch(t -> t.isAfter(asOf))) {
            throw new BusinessException(ErrorCode.INVALID_INPUT, "조회 기준시각보다 최신 데이터가 있습니다. 최신 기준으로 다시 조회해 주세요.");
        }
    }

    /** 기관·범위·원천·엔드포인트별 최신 조회만 집계. 실패를 보유자산 0원으로 취급하지 않는다. */
    static Map<String, LookupStatus> summarize(List<FinanceSyncRow> rows) {
        record Key(String institution, String scope, String scopeKey, String source, String endpoint) {}
        Map<Key, FinanceSyncRow> latest = new HashMap<>();
        for (var r : rows) {
            var k = new Key(r.institutionCode(), r.scope(), r.scopeKey(), r.sourceSystem(), r.endpointCode());
            latest.merge(k, r, (a, b) -> {
                int time = a.requestedAt().toInstant().compareTo(b.requestedAt().toInstant());
                return time > 0 || time == 0 && a.id() > b.id() ? a : b;
            });
        }
        Map<String, LookupStatus> out = new LinkedHashMap<>();
        for (String scope : List.of("BANK", "CARD", "LOAN", "SAVINGS", "SECURITIES")) {
            var matches = latest.values().stream().filter(r -> scope.equals(r.scope())).toList();
            if (matches.isEmpty()) { out.put(scope, LookupStatus.FAILED); continue; }
            if (matches.stream().allMatch(r -> "NOT_CONNECTED".equals(r.lookupStatus()))) {
                out.put(scope, LookupStatus.NOT_CONNECTED);
            } else if (matches.stream().allMatch(r -> "SUCCESS".equals(r.lookupStatus())
                    && Boolean.TRUE.equals(r.allPagesFetched()) && r.resultCount() != null)) {
                out.put(scope, LookupStatus.SUCCESS);
            } else if (matches.stream().anyMatch(r -> "SUCCESS".equals(r.lookupStatus()) || "PARTIAL".equals(r.lookupStatus()))) {
                out.put(scope, LookupStatus.PARTIAL);
            } else {
                out.put(scope, LookupStatus.FAILED);
            }
        }
        return Map.copyOf(out);
    }
}

