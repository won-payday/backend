package com.won.payday.expense.service;

import com.won.payday.global.domain.WonAmount;
import com.won.payday.account.domain.BankAccount;
import com.won.payday.account.repository.BankAccountRepository;
import com.won.payday.expense.domain.ExpenseSchedule;
import com.won.payday.expense.domain.PlannedCashflow;
import com.won.payday.expense.dto.ExpenseDtos.Expense;
import com.won.payday.expense.dto.ExpenseDtos.ExpenseEdit;
import com.won.payday.expense.dto.ExpenseDtos.Expenses;
import com.won.payday.expense.dto.ExpenseDtos.ExpensesInput;
import com.won.payday.expense.dto.ExpenseDtos.ItemType;
import com.won.payday.expense.dto.ExpenseDtos.Purpose;
import com.won.payday.expense.repository.ExpenseScheduleRepository;
import com.won.payday.expense.repository.PlannedCashflowRepository;
import com.won.payday.global.domain.FinanceEnums.Certainty;
import com.won.payday.global.domain.FinanceEnums.ExpenseConfirmationStatus;
import com.won.payday.global.domain.FinanceEnums.ExpenseScheduleType;
import com.won.payday.global.domain.FinanceEnums.ExpenseItemType;
import com.won.payday.global.domain.FinanceEnums.ExpensePurpose;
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
public class RecurringExpenseService implements RecurringExpenses {
    private final MockMydataService mydata;
    private final BankAccountRepository bank;
    private final ExpenseScheduleRepository schedules;
    private final PlannedCashflowRepository flows;
    private final ExpenseClassificationService classification;
    private final SetupReceipts receipts;
    private final SetupMutationService mutation;
    private final JdbcTemplate jdbc;
    private final ScheduledSecuritiesTransfers securities;

    @Override
    @Transactional
    public Expenses read(long owner) {
        var verified=mydata.requireVerifiedSync(owner);
        var accounts=bank.findAllOwnedByUserId(owner);
        var planned=flows.findAllOwnedByUserId(owner);
        var institution=new java.util.ArrayList<Expense>();
        planned.stream().filter(InstitutionExpenseMapper::sourceCandidate)
            .map(p->InstitutionExpenseMapper.sourceExpense(owner,p,accounts)).forEach(institution::add);
        for (var schedule:securities.read(owner,verified,planned)) {
            var p=schedule.flow();
            var date=p.getExpectedProcessingDate();
            institution.add(new Expense(InstitutionExpenseMapper.sourceRef(owner,p.getId()),ItemType.SECURITIES_TRANSFER,"증권계좌 정기이체",null,
                    p.getAmount(),p.getScheduledDate().getDayOfMonth(),"BANK",InstitutionExpenseMapper.accountRef(accounts,p.getPaymentAccountId()),
                    Purpose.SAVING_INVESTMENT,true,date==null?"UNKNOWN":p.getCertainty().name(),
                    date,"MOCK_SOURCE",p.getAmount(),date));
        }
        var result=new Expenses(list(owner,accounts,planned),institution,classification.unclear(owner));
        if(!verified.equals(mydata.requireVerifiedSync(owner))) throw new BusinessException(ErrorCode.SYNC_CONFLICT);
        return result;
    }

    @Override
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
            PaymentMethod method = paymentMethod(edit.paymentMethod());
            ExpensePurpose purpose = ExpensePurpose.valueOf(edit.purpose().name());
            ExpenseItemType itemType = edit.itemType()==null?null:ExpenseItemType.valueOf(edit.itemType().name());
            if (edit.active() && purpose != ExpensePurpose.LIVING && purpose != ExpensePurpose.OTHER)
                throw new BusinessException(ErrorCode.INVALID_SCHEDULE, "금융기관 일정은 조회 전용입니다. 생활비 또는 기타를 선택해 주세요.");
            // 세부 항목과 목적이 서로 다른 분류를 가리키면 저장하지 않는다.
            if(itemType!=null && itemType.purpose()!=purpose) throw new BusinessException(ErrorCode.INVALID_SCHEDULE,
                "정기지출 항목과 목적이 맞지 않아요. 항목을 다시 선택해 주세요.");
            BankAccount account=PayrollSettingsService.resolve(accounts,verified,edit.paymentAccountRef());
            String label=edit.itemName().strip();
            String counterparty=edit.counterpartyLabel()==null||edit.counterpartyLabel().isBlank()?null:edit.counterpartyLabel().strip();
            var allFlows=flows.findAllOwnedByUserId(owner);
            PlannedCashflow origin=null;
            ExpenseSchedule schedule;
            if(edit.scheduleId()==null) {
                schedule=ExpenseSchedule.forRecurring(owner);
                if(!edit.active()) throw invalid();
            } else {
                schedule=existing.stream().filter(e->e.getScheduleType()==ExpenseScheduleType.RECURRING)
                    .filter(e->InstitutionExpenseMapper.scheduleRef(owner,e).equals(edit.scheduleId())).findFirst().orElse(null);
                if(schedule==null) {
                    if (allFlows.stream().anyMatch(p->InstitutionExpenseMapper.sourceRef(owner,p.getId()).equals(edit.scheduleId())
                            && (InstitutionExpenseMapper.sourceCandidate(p) || p.getAutoTransferId()!=null)))
                        throw new BusinessException(ErrorCode.INVALID_SCHEDULE, "금융기관 일정은 조회 전용입니다.");
                    throw new BusinessException(ErrorCode.NOT_FOUND);
                } else if(schedule.getOriginCashflowId()!=null) {
                    if (edit.active()) throw new BusinessException(ErrorCode.INVALID_SCHEDULE, "금융기관 일정은 조회 전용입니다.");
                    Long originId=schedule.getOriginCashflowId();
                    origin=allFlows.stream().filter(p->Objects.equals(p.getId(),originId)).findFirst().orElseThrow(()->conflict());
                }
            }
            // 기존 세부 항목 미지정 일정만 기존 값 그대로 비활성화한다. 임의 분류·금액 변경 및 기관 원천 변경은 금지.
            if(itemType==null && (schedule.getId()==null || edit.active() || origin!=null || schedule.getItemType()!=null
                    || schedule.getPurpose()!=purpose || !Objects.equals(schedule.getAmount(),edit.amountKrw())
                    || !Objects.equals(schedule.getDayOfMonth(),edit.dueDay()) || !Objects.equals(schedule.getPaymentAccountId(),account.getId())
                    || schedule.getPaymentMethod()!=method || !Objects.equals(schedule.getName(),label)
                    || !Objects.equals(schedule.getCounterpartyLabel(),counterparty)))
                throw new BusinessException(ErrorCode.INVALID_SCHEDULE, "세부 항목 미지정 일정은 기존 내용 그대로 비활성화해 주세요.");
            if (schedule.getId()!=null && !manualPurpose(schedule.getPurpose())
                    && (edit.active() || schedule.getPurpose()!=purpose))
                throw new BusinessException(ErrorCode.INVALID_SCHEDULE, "이전 금융 일정은 저장된 분류를 유지한 채 비활성화할 수 있습니다.");
            // 명시적인 새 고객 등록은 동일 이름/금액/납부일이어도 허용한다.
            // 네트워크 재전송만 기존 Idempotency-Key로 중복 방지한다.
            if(schedule.getPaymentCardId()!=null) throw conflict(); // 카드 사용 자체와 결제계좌 출금은 구분한다.
            if(origin!=null && (purpose!=InstitutionExpenseMapper.sourcePurpose(origin) || itemType!=InstitutionExpenseMapper.sourceItemType(origin))) throw new BusinessException(ErrorCode.INVALID_SCHEDULE,
                "조회된 금융 일정의 종류는 유지해 주세요. 다른 목적은 새 지출로 등록할 수 있습니다.");
            boolean differs=schedule.getId()==null
                || !Objects.equals(schedule.getAmount(),edit.amountKrw()) || !Objects.equals(schedule.getDayOfMonth(),edit.dueDay())
                || !Objects.equals(schedule.getPaymentAccountId(),account.getId()) || !Objects.equals(schedule.getActive(),edit.active())
                || schedule.getConfirmationStatus()!=ExpenseConfirmationStatus.CONFIRMED || schedule.getPaymentMethod()!=method
                || schedule.getPurpose()!=purpose;
            // 항목명·세부 항목·거래처는 표시 정보다(분석 입력에 쓰지 않음). 금액·날짜·계좌가 그대로면 예정 출금과 분석 버전을 건드리지 않는다.
            boolean labelsDiffer=!Objects.equals(schedule.getName(),label) || schedule.getItemType()!=itemType
                || !Objects.equals(schedule.getCounterpartyLabel(),counterparty);
            if(schedule.getEndDate()!=null && schedule.getEndDate().isBefore(anchor) && edit.active()) throw conflict();
            Long scheduleId=schedule.getId();
            var related=scheduleId==null?List.<PlannedCashflow>of():allFlows.stream()
                .filter(f->Objects.equals(f.getExpenseScheduleId(),scheduleId)).toList();
            var open=related.stream().filter(f->f.getStatus()!=PlannedCashflowStatus.PAID && f.getStatus()!=PlannedCashflowStatus.CANCELLED).toList();
            boolean alreadyProjected=open.size()==1 && open.getFirst().getStatus()==PlannedCashflowStatus.SCHEDULED
                && open.getFirst().getExpectedProcessingDate()!=null && Objects.equals(open.getFirst().getAmount(),edit.amountKrw())
                && Objects.equals(open.getFirst().getPaymentAccountId(),account.getId());
            if(!differs && (edit.active()?alreadyProjected:open.isEmpty())) {
                if(labelsDiffer) {
                    schedule.rename(label, itemType, counterparty);
                    schedules.saveAndFlush(schedule);
                }
                continue;
            }
            // 종료된 원천의 수정안은 비활성화할 수 있다. 실제 처리·참조가 있는 행은 보존한다.
            boolean retiredOverride=origin!=null && InstitutionExpenseMapper.terminalOrigin(origin) && !edit.active();
            if(!retiredOverride && (open.size()>1 || open.stream().anyMatch(f->!editable(f)))) throw conflict();
            boolean sameDate=schedule.getId()!=null && Objects.equals(schedule.getDayOfMonth(),edit.dueDay());
            schedule.rename(label, itemType, counterparty);
            schedule.confirmRecurring(edit.amountKrw(), edit.dueDay(), account.getId(), method, purpose, edit.active(), anchor);
            schedules.saveAndFlush(schedule);
            if(!edit.active()) {
                open.stream().filter(this::editable)
                    .forEach(f->{f.setStatus(PlannedCashflowStatus.CANCELLED); flows.saveAndFlush(f);});
            } else {
                PlannedCashflow f=open.isEmpty()?null:open.getFirst();
                LocalDate start=schedule.getStartDate().isAfter(anchor)?schedule.getStartDate():anchor;
                boolean originalDate=origin!=null && origin.getScheduledDate().getDayOfMonth()==edit.dueDay()
                    && Objects.equals(origin.getPaymentAccountId(),account.getId()) && origin.getExpectedProcessingDate()!=null;
                LocalDate due=f!=null && sameDate?f.getScheduledDate():originalDate?origin.getScheduledDate():nextOccurrence(start,edit.dueDay());
                String occurrence="expense:"+schedule.getId()+":"+due;
                // 기존 Seed 원천의 키는 날짜가 바뀌지 않을 때 그대로 보존한다.
                // 변경/신규 회차의 키는 예정일과 일치시키고, 동일 키/날짜의 이력은 안전하게 재사용한다.
                final PlannedCashflow previous=f;
                if(related.stream().anyMatch(p->p.getStatus()==PlannedCashflowStatus.PAID
                        && (due.equals(p.getScheduledDate()) || occurrence.equals(p.getOccurrenceKey())))) throw conflict();
                if(schedule.getEndDate()!=null && due.isAfter(schedule.getEndDate())) throw conflict();
                var cancelled=related.stream().filter(p->p.getStatus()==PlannedCashflowStatus.CANCELLED
                        && (due.equals(p.getScheduledDate()) || occurrence.equals(p.getOccurrenceKey()))).toList();
                if(cancelled.size()>1) throw conflict();
                boolean dateChanged=f==null || !due.equals(f.getScheduledDate());
                if(dateChanged && !cancelled.isEmpty()) {
                    var reuse=cancelled.getFirst();
                    if(!unreferenced(reuse)) throw conflict();
                    if(f!=null) {
                        f.setStatus(PlannedCashflowStatus.CANCELLED);
                        flows.saveAndFlush(f);
                    }
                    f=reuse;
                }
                if(f==null) f=PlannedCashflow.forExpense(owner,schedule.getId(),occurrence);
                if(dateChanged) {
                    final PlannedCashflow chosen=f;
                    if(allFlows.stream().anyMatch(p->p!=chosen && occurrence.equals(p.getOccurrenceKey()))) throw conflict();
                    f.setOccurrenceKey(occurrence);
                }
                boolean keepDate=sameDate && f==previous && f.getExpectedProcessingDate()!=null && due.equals(f.getScheduledDate())
                    && Objects.equals(f.getPaymentAccountId(),account.getId());
                Long previousAmount = f.getAmount();
                f.setPaymentAccountId(account.getId());
                f.setAmount(edit.amountKrw());
                f.setScheduledDate(due);
                if (!keepDate) {
                    f.setExpectedProcessingDate(originalDate && due.equals(origin.getScheduledDate())
                            ? origin.getExpectedProcessingDate() : due);
                }
                f.setStatus(PlannedCashflowStatus.SCHEDULED);
                // 고객 수정값은 금융기관이 확정한 새 청구/약정이 아니다.
                f.setCertainty(origin == null && keepDate && Objects.equals(previousAmount, edit.amountKrw())
                        && f.getCertainty() == Certainty.CONFIRMED
                        ? Certainty.CONFIRMED : Certainty.ESTIMATED);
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

    private List<Expense> list(long owner,List<BankAccount> accounts,List<PlannedCashflow> planned) {
        var recurring=schedules.findAllOwnedByUserId(owner).stream()
            .filter(e->e.getScheduleType()==ExpenseScheduleType.RECURRING).toList();
        var result=new java.util.ArrayList<Expense>();
        recurring.forEach(e->{
            var open=planned.stream().filter(p->Objects.equals(e.getId(),p.getExpenseScheduleId())
                && p.getStatus()==PlannedCashflowStatus.SCHEDULED).toList();
            var current=open.size()==1?open.getFirst():null;
            var original=e.getOriginCashflowId()==null?null:planned.stream()
                .filter(p->Objects.equals(p.getId(),e.getOriginCashflowId())).findFirst().orElseThrow(()->conflict());
            boolean retired=original!=null && InstitutionExpenseMapper.terminalOrigin(original);
            // 기존 수정안의 세부 항목이 비어 있으면 연결된 원천 일정의 종류를 그대로 보여준다.
            ExpenseItemType item=e.getItemType()!=null?e.getItemType():original==null?null:InstitutionExpenseMapper.sourceItemType(original);
            result.add(new Expense(InstitutionExpenseMapper.scheduleRef(owner,e),item==null?null:ItemType.valueOf(item.name()),
                e.getName(),e.getCounterpartyLabel(),e.getAmount(),e.getDayOfMonth(),
                e.getPaymentMethod().name(),InstitutionExpenseMapper.accountRef(accounts,e.getPaymentAccountId()),Purpose.valueOf(e.getPurpose().name()),
                Boolean.TRUE.equals(e.getActive())&&!retired,retired||e.getAmount()==null||current==null||current.getExpectedProcessingDate()==null?"UNKNOWN":current.getCertainty().name(),
                retired||current==null?null:current.getExpectedProcessingDate(),
                original!=null?"CUSTOMER_OVERRIDE":e.getSourceType()==ExpenseSourceType.USER_INPUT?"CUSTOMER_INPUT":"MOCK_SOURCE",
                original==null?null:original.getAmount(),original==null?null:original.getExpectedProcessingDate()));
        });
        return List.copyOf(result);
    }

    public boolean ready(long owner,VerifiedSync verified) {
        var accounts=bank.findAllOwnedByUserId(owner);
        var planned=flows.findAllOwnedByUserId(owner);
        LocalDate anchor=verified.sourceAsOf().atZoneSameInstant(ZoneId.of("Asia/Seoul")).toLocalDate();
        return schedules.findAllOwnedByUserId(owner).stream().filter(e->e.getScheduleType()==ExpenseScheduleType.RECURRING && Boolean.TRUE.equals(e.getActive()))
            .filter(e->e.getEndDate()==null || !e.getEndDate().isBefore(anchor))
            .filter(e->e.getOriginCashflowId()==null || planned.stream().noneMatch(p->
                Objects.equals(p.getId(),e.getOriginCashflowId()) && InstitutionExpenseMapper.terminalOrigin(p)))
            .allMatch(e->e.getAmount()!=null && e.getDayOfMonth()!=null && e.getPurpose()!=null
                && e.getConfirmationStatus()==ExpenseConfirmationStatus.CONFIRMED
                && (e.getPaymentMethod()==PaymentMethod.BANK || e.getPaymentMethod()==PaymentMethod.CARD) && e.getPaymentCardId()==null
                && accounts.stream().anyMatch(a->Objects.equals(a.getId(),e.getPaymentAccountId()) && PayrollSettingsService.eligible(a,verified))
                && (e.getOriginCashflowId()==null || planned.stream().anyMatch(p->Objects.equals(p.getId(),e.getOriginCashflowId()) && InstitutionExpenseMapper.sourceCandidate(p)))
                && planned.stream().filter(p->Objects.equals(p.getExpenseScheduleId(),e.getId())
                    && p.getStatus()!=PlannedCashflowStatus.CANCELLED && p.getStatus()!=PlannedCashflowStatus.PAID).count()==1
                && planned.stream().anyMatch(p->Objects.equals(p.getExpenseScheduleId(),e.getId())
                    && p.getStatus()==PlannedCashflowStatus.SCHEDULED && p.getExpectedProcessingDate()!=null
                    && Objects.equals(p.getAmount(),e.getAmount()) && Objects.equals(p.getPaymentAccountId(),e.getPaymentAccountId())));
    }

    private static PaymentMethod paymentMethod(String value) {
        if("BANK".equals(value)) return PaymentMethod.BANK;
        if("CARD".equals(value)) return PaymentMethod.CARD;
        throw new BusinessException(ErrorCode.INVALID_SCHEDULE,"결제수단과 실제 출금 예정 계좌를 확인해 주세요.");
    }
    private static boolean manualPurpose(ExpensePurpose purpose) {
        return purpose == ExpensePurpose.LIVING || purpose == ExpensePurpose.OTHER;
    }
    private boolean editable(PlannedCashflow f) {
        return f.getStatus()==PlannedCashflowStatus.SCHEDULED && unreferenced(f);
    }
    private boolean unreferenced(PlannedCashflow f) {
        if(f.getMatchedTransactionId()!=null || f.getProcessedAt()!=null || f.getChangeDeadline()!=null || f.getRetryStatus()!=null) return false;
        Long count=jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM transaction_match WHERE planned_cashflow_id=?)
                 + (SELECT count(*) FROM allocation_item WHERE planned_cashflow_id=?)
            """,Long.class,f.getId(),f.getId());
        return Objects.equals(count,0L);
    }
    static LocalDate nextOccurrence(LocalDate from,int day) {
        YearMonth month=YearMonth.from(from);
        LocalDate date=month.atDay(Math.min(day,month.lengthOfMonth()));
        if(date.isBefore(from)) { month=month.plusMonths(1); date=month.atDay(Math.min(day,month.lengthOfMonth())); }
        return date;
    }
    private static void validate(ExpenseEdit e) {
        if(e==null || (e.itemType()==null && (e.scheduleId()==null || !Boolean.FALSE.equals(e.active()))) || e.itemName()==null || e.itemName().isBlank() || e.itemName().length()>100
            || e.counterpartyLabel()!=null && e.counterpartyLabel().length()>100
            || e.amountKrw()==null || e.amountKrw()<0 || e.amountKrw()>WonAmount.MAX_KRW
            || e.dueDay()==null || e.dueDay()<1 || e.dueDay()>31 || e.active()==null || e.purpose()==null
            || (e.scheduleId()!=null && e.scheduleId().isBlank())) throw new BusinessException(ErrorCode.INVALID_SCHEDULE);
    }
    private static BusinessException invalid() { return new BusinessException(ErrorCode.INVALID_INPUT); }
    private static BusinessException conflict() { return new BusinessException(ErrorCode.EXPENSE_CONFLICT); }
}
