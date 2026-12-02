package com.won.payday.expense.service;

import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.dto.ExpenseDtos.Expense;
import com.won.payday.expense.dto.ExpenseDtos.ExpenseEdit;
import com.won.payday.expense.dto.ExpenseDtos.Expenses;
import com.won.payday.expense.dto.ExpenseDtos.ExpensesInput;
import com.won.payday.expense.dto.ExpenseDtos.Purpose;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.global.domain.FinanceEnums.Certainty;
import com.won.payday.global.domain.FinanceEnums.ExpenseConfirmationStatus;
import com.won.payday.global.domain.FinanceEnums.ExpenseScheduleType;
import com.won.payday.global.domain.FinanceEnums.ExpenseSourceType;
import com.won.payday.global.domain.FinanceEnums.PaymentMethod;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowSourceType;
import com.won.payday.global.domain.FinanceEnums.PlannedCashflowStatus;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupMutationService;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.service.MockMydataService;
import com.won.payday.mydata.service.MockMydataService.VerifiedSync;
import com.won.payday.payday.service.PayrollSettingsService;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class RecurringExpenseService {
    private final MockMydataService mydata;
    private final BankAccountRepository bank;
    private final ExpenseScheduleRepository schedules;
    private final PlannedCashflowRepository flows;
    private final ExpenseClassificationService classification;
    private final SetupReceipts receipts;
    private final SetupMutationService mutation;
    private final JdbcTemplate jdbc;

    @Transactional
    public Expenses read(long owner) {
        var verified=mydata.requireVerifiedSync(owner);
        var result=new Expenses(list(owner),classification.unclear(owner));
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return result;
    }

    @Transactional
    public Expenses patch(long owner,String key,ExpensesInput input) {
        var verified=mydata.requireVerifiedSync(owner);
        if(input==null || input.changes()==null || input.changes().isEmpty() || input.changes().size()>100) throw invalid();
        var fingerprint=SetupReceipts.hash(input);
        if(receipts.existing(owner,"EXPENSE",key,fingerprint).isPresent()) return read(owner);
        var accounts=bank.findAllOwnedByUserId(owner);
        var existing=schedules.findAllOwnedByUserId(owner);
        var seen=new HashSet<String>();
        LocalDate anchor=verified.sourceAsOf().atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
        boolean changed=false;
        for(var edit:input.changes()) {
            validate(edit);
            if(edit.scheduleId()!=null && !seen.add(edit.scheduleId())) throw invalid();
            var schedule=edit.scheduleId()==null?ExpenseSchedule.forRecurring(owner):
                existing.stream().filter(e->SetupReferences.ref(owner,"expense",e.getId()).equals(edit.scheduleId()))
                    .findFirst().orElseThrow(()->new BusinessException(ErrorCode.NOT_FOUND));
            if(schedule.getScheduleType()!=ExpenseScheduleType.RECURRING || schedule.getPaymentCardId()!=null) throw conflict();
            if(edit.purpose()!=Purpose.LIVING || !"BANK".equals(edit.paymentMethod()))
                throw new BusinessException(ErrorCode.EXPENSE_CONFLICT,"카드·대출·저축 일정은 기존 원천과의 연결 확인 후 변경할 수 있습니다.");
            BankAccount account=PayrollSettingsService.resolve(accounts,verified,edit.paymentAccountRef());
            String label=edit.counterpartyLabel().strip();
            if(schedule.getId()==null && !edit.active()) throw invalid();
            if(edit.active() && schedules.findAllOwnedByUserId(owner).stream().anyMatch(e->
                    !Objects.equals(e.getId(),schedule.getId())
                    && e.getScheduleType()==ExpenseScheduleType.RECURRING && Boolean.TRUE.equals(e.getActive())
                    && Objects.equals(e.getName(),label) && Objects.equals(e.getPaymentAccountId(),account.getId())
                    && Objects.equals(e.getDayOfMonth(),edit.dueDay()) && Objects.equals(e.getAmount(),edit.amountKrw()))) throw conflict();
            boolean differs=schedule.getId()==null || !Objects.equals(schedule.getName(),label)
                || !Objects.equals(schedule.getAmount(),edit.amountKrw()) || !Objects.equals(schedule.getDayOfMonth(),edit.dueDay())
                || !Objects.equals(schedule.getPaymentAccountId(),account.getId()) || !Objects.equals(schedule.getActive(),edit.active())
                || schedule.getConfirmationStatus()!=ExpenseConfirmationStatus.CONFIRMED || schedule.getPaymentMethod()!=PaymentMethod.BANK;
            if(schedule.getEndDate()!=null && schedule.getEndDate().isBefore(anchor) && edit.active()) throw conflict();
            var related=schedule.getId()==null?List.<PlannedCashflow>of():flows.findAllOwnedByUserId(owner).stream()
                .filter(f->Objects.equals(f.getExpenseScheduleId(),schedule.getId())).toList();
            var open=related.stream().filter(f->f.getStatus()!=PlannedCashflowStatus.PAID && f.getStatus()!=PlannedCashflowStatus.CANCELLED).toList();
            boolean alreadyProjected=open.size()==1 && open.getFirst().getStatus()==PlannedCashflowStatus.SCHEDULED
                && open.getFirst().getExpectedProcessingDate()!=null && Objects.equals(open.getFirst().getAmount(),edit.amountKrw())
                && Objects.equals(open.getFirst().getPaymentAccountId(),account.getId());
            if(!differs && (edit.active()?alreadyProjected:open.isEmpty())) continue;
            if(open.size()>1 || open.stream().anyMatch(f->!editable(f))) throw conflict();
            boolean sameDate=schedule.getId()!=null && Objects.equals(schedule.getDayOfMonth(),edit.dueDay());
            schedule.setName(label);
            schedule.setAmount(edit.amountKrw());
            schedule.setDayOfMonth(edit.dueDay());
            schedule.setPaymentAccountId(account.getId());
            schedule.setPaymentMethod(PaymentMethod.BANK);
            schedule.setSourceType(ExpenseSourceType.USER_INPUT);
            schedule.setConfirmationStatus(ExpenseConfirmationStatus.CONFIRMED);
            schedule.setActive(edit.active());
            if(schedule.getStartDate()==null) schedule.setStartDate(anchor);
            schedules.saveAndFlush(schedule);
            if(!edit.active()) {
                open.forEach(f->{f.setStatus(PlannedCashflowStatus.CANCELLED); flows.saveAndFlush(f);});
            } else {
                PlannedCashflow f=open.isEmpty()?null:open.getFirst();
                LocalDate start=schedule.getStartDate().isAfter(anchor)?schedule.getStartDate():anchor;
                LocalDate due=f!=null && sameDate?f.getScheduledDate():nextOccurrence(start,edit.dueDay());
                if(related.stream().anyMatch(p->p.getStatus()==PlannedCashflowStatus.PAID && p.getScheduledDate().equals(due))) throw conflict();
                if(schedule.getEndDate()!=null && due.isAfter(schedule.getEndDate())) throw conflict();
                if(f==null) {
                    String occurrence="expense:"+schedule.getId()+":"+due;
                    // 취소된 동일 사용자 일정의 재활성화는 같은 건만 재사용한다.
                    var cancelled=related.stream().filter(p->due.equals(p.getScheduledDate()) && p.getStatus()==PlannedCashflowStatus.CANCELLED).toList();
                    if(cancelled.size()>1) throw conflict();
                    f=cancelled.isEmpty()?null:cancelled.getFirst();
                    if(f!=null && !unreferenced(f)) throw conflict();
                    if(f==null) f=PlannedCashflow.forExpense(owner,schedule.getId(),occurrence);
                }
                boolean keepDate=sameDate && f.getExpectedProcessingDate()!=null && due.equals(f.getScheduledDate())
                    && Objects.equals(f.getPaymentAccountId(),account.getId());
                f.setPaymentAccountId(account.getId());
                f.setAmount(edit.amountKrw());
                f.setScheduledDate(due);
                if(!keepDate) f.setExpectedProcessingDate(due); // 고객 지정일 전망; 은행의 실제 처리일 보장 아님.
                f.setStatus(PlannedCashflowStatus.SCHEDULED);
                f.setCertainty(keepDate && f.getCertainty()==Certainty.CONFIRMED?Certainty.CONFIRMED:Certainty.ESTIMATED);
                f.setSourceType(PlannedCashflowSourceType.USER_INPUT);
                flows.saveAndFlush(f);
            }
            changed=true;
        }
        if(changed) mutation.invalidateAnalysis(owner);
        receipts.save(owner,"EXPENSE",key,fingerprint,java.util.Map.of("applied",true));
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return read(owner);
    }

    public List<Expense> list(long owner) {
        var accounts=bank.findAllOwnedByUserId(owner);
        return schedules.findAllOwnedByUserId(owner).stream().filter(e->e.getScheduleType()==ExpenseScheduleType.RECURRING)
            .map(e->new Expense(SetupReferences.ref(owner,"expense",e.getId()),e.getName(),e.getAmount(),e.getDayOfMonth(),
                e.getPaymentMethod().name(),accounts.stream().filter(a->Objects.equals(a.getId(),e.getPaymentAccountId()))
                    .map(BankAccount::getSourceAccountKey).findFirst().orElse(null),
                Purpose.LIVING,Boolean.TRUE.equals(e.getActive()),e.getAmount()==null?"UNKNOWN":e.getConfirmationStatus().name())).toList();
    }

    public boolean ready(long owner,VerifiedSync verified) {
        var accounts=bank.findAllOwnedByUserId(owner);
        var planned=flows.findAllOwnedByUserId(owner);
        LocalDate anchor=verified.sourceAsOf().atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
        return schedules.findAllOwnedByUserId(owner).stream().filter(e->e.getScheduleType()==ExpenseScheduleType.RECURRING && Boolean.TRUE.equals(e.getActive()))
            .filter(e->e.getEndDate()==null || !e.getEndDate().isBefore(anchor))
            .allMatch(e->e.getAmount()!=null && e.getDayOfMonth()!=null && e.getConfirmationStatus()==ExpenseConfirmationStatus.CONFIRMED
                && e.getPaymentMethod()==PaymentMethod.BANK && e.getPaymentCardId()==null
                && accounts.stream().anyMatch(a->Objects.equals(a.getId(),e.getPaymentAccountId()) && PayrollSettingsService.eligible(a,verified))
                && planned.stream().filter(p->Objects.equals(p.getExpenseScheduleId(),e.getId())
                    && p.getStatus()!=PlannedCashflowStatus.CANCELLED && p.getStatus()!=PlannedCashflowStatus.PAID).count()==1
                && planned.stream().anyMatch(p->Objects.equals(p.getExpenseScheduleId(),e.getId())
                    && p.getStatus()==PlannedCashflowStatus.SCHEDULED && p.getExpectedProcessingDate()!=null
                    && Objects.equals(p.getAmount(),e.getAmount()) && Objects.equals(p.getPaymentAccountId(),e.getPaymentAccountId())));
    }

    private boolean editable(PlannedCashflow f) {
        return f.getStatus()==PlannedCashflowStatus.SCHEDULED && unreferenced(f);
    }
    private boolean unreferenced(PlannedCashflow f) {
        if(f.getMatchedTransactionId()!=null || f.getProcessedAt()!=null || f.getChangeDeadline()!=null || f.getRetryStatus()!=null) return false;
        Long count=jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM transaction_match WHERE planned_cashflow_id=?)
                 + (SELECT count(*) FROM allocation_item WHERE planned_cashflow_id=?)
                 + (SELECT count(*) FROM fund_reservation WHERE planned_cashflow_id=?)
            """,Long.class,f.getId(),f.getId(),f.getId());
        return Objects.equals(count,0L);
    }
    static LocalDate nextOccurrence(LocalDate from,int day) {
        YearMonth month=YearMonth.from(from);
        LocalDate date=month.atDay(Math.min(day,month.lengthOfMonth()));
        if(date.isBefore(from)) { month=month.plusMonths(1); date=month.atDay(Math.min(day,month.lengthOfMonth())); }
        return date;
    }
    private static void validate(ExpenseEdit e) {
        if(e==null || e.counterpartyLabel()==null || e.counterpartyLabel().isBlank() || e.counterpartyLabel().length()>100
            || e.amountKrw()==null || e.amountKrw()<0 || e.amountKrw()>9007199254740991L
            || e.dueDay()==null || e.dueDay()<1 || e.dueDay()>31 || e.active()==null || e.purpose()==null
            || (e.scheduleId()!=null && e.scheduleId().isBlank())) throw new BusinessException(ErrorCode.INVALID_SCHEDULE);
    }
    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
    private static BusinessException conflict() { return new BusinessException(ErrorCode.EXPENSE_CONFLICT); }
}
