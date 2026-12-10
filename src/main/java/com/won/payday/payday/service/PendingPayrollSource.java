package com.won.payday.payday.service;

import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import java.io.IOException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 승인된 합성 원천 manifest만 읽는다. 요청으로 금액/계좌/회사/입금 시각을 받지 않는다. */
@Component
public class PendingPayrollSource {
    private static final String RESOURCE="mock/payroll/pending-deposits.json";
    private final List<Pending> deposits;
    private final List<Pending> studentDeposits;
    private final List<Pending> judgeDeposits;
    private static final LocalDate QR_EARLY_DATE=LocalDate.of(2026,12,10);
    private static final OffsetDateTime QR_EARLY_SOURCE=OffsetDateTime.parse("2026-12-10T03:00:00+09:00");

    public record Manifest(int version,List<Pending> deposits) {}
    public record Pending(String depositRef,LocalDate date,boolean defaultForDate,String persona,
            String accountRef,String company,String companyToken,String withheldRef,String sourceScope,
            OffsetDateTime sourceAsOf,Long amountKrw,Long beforeBalanceKrw,Long beforeWithdrawableKrw,
            Integer beforeSourceCount,List<String> priorSalaryRefs) {
        public Pending {
            if(depositRef==null||!depositRef.matches("[A-Za-z0-9_-]{1,128}")||date==null
                    ||persona==null||persona.isBlank()||accountRef==null||accountRef.isBlank()
                    ||company==null||company.isBlank()||!CompanyMatchToken.of(company).equals(companyToken)
                    ||withheldRef==null||withheldRef.isBlank()||withheldRef.equals(depositRef)
                    ||sourceScope==null||!sourceScope.equals(persona+":MOCK_AGGREGATED")
                    ||sourceAsOf==null||sourceAsOf.atZoneSameInstant(SalaryPrincipalService.KST).toLocalDate().isAfter(date)
                    ||amountKrw==null||amountKrw<=0||beforeBalanceKrw==null||beforeBalanceKrw<0
                    ||beforeWithdrawableKrw==null||beforeWithdrawableKrw<0||beforeWithdrawableKrw>beforeBalanceKrw
                    ||beforeSourceCount==null||beforeSourceCount<0||priorSalaryRefs==null||priorSalaryRefs.isEmpty()
                    ||priorSalaryRefs.stream().anyMatch(r->r==null||r.isBlank()||r.equals(withheldRef)||r.equals(depositRef))
                    ||new HashSet<>(priorSalaryRefs).size()!=priorSalaryRefs.size())
                throw new IllegalArgumentException("합성 급여 원천 manifest 오류");
            Math.addExact(beforeBalanceKrw,amountKrw);
            Math.addExact(beforeWithdrawableKrw,amountKrw);
            Math.addExact(beforeSourceCount,1);
            priorSalaryRefs=priorSalaryRefs.stream().sorted().toList();
        }
        public long afterBalanceKrw(){return Math.addExact(beforeBalanceKrw,amountKrw);}
        public long afterWithdrawableKrw(){return Math.addExact(beforeWithdrawableKrw,amountKrw);}
    }

    public PendingPayrollSource() {
        try(var stream=new ClassPathResource(RESOURCE).getInputStream()) {
            deposits=validate(JsonMapper.builder().build().readValue(stream,Manifest.class));
            try(var student=new ClassPathResource("mock/payroll/student-pending-deposits.json").getInputStream()) {
                studentDeposits=validate(JsonMapper.builder().build().readValue(student,Manifest.class));
                if(studentDeposits.stream().anyMatch(p->!"P01".equals(p.persona())||p.defaultForDate()))
                    throw new IllegalArgumentException("학생 전용 원천 오류");
            }
            try(var judge=new ClassPathResource("mock/payroll/judge-pending-deposits.json").getInputStream()) {
                judgeDeposits=validate(JsonMapper.builder().build().readValue(judge,Manifest.class));
                if(judgeDeposits.stream().anyMatch(p->!List.of("P03","P04").contains(p.persona())||p.defaultForDate()))
                    throw new IllegalArgumentException("심사위원 전용 원천 오류");
            }
        } catch(IOException e) {
            throw new IllegalStateException("승인된 합성 급여 원천을 읽을 수 없습니다.",e);
        }
    }

    static List<Pending> validate(Manifest manifest) {
        if(manifest==null||manifest.version()!=1||manifest.deposits()==null||manifest.deposits().isEmpty()
                ||manifest.deposits().stream().anyMatch(Objects::isNull))
            throw new IllegalArgumentException("합성 급여 원천 manifest 버전/목록 오류");
        var refs=new HashSet<String>();var dates=new HashSet<LocalDate>();var cycles=new HashSet<List<String>>();
        for(var p:manifest.deposits()) {
            if(!refs.add(p.depositRef())||p.defaultForDate()&&!dates.add(p.date())
                    ||!cycles.add(List.of(p.persona(),p.accountRef(),p.date().toString())))
                throw new IllegalArgumentException("합성 급여 원천 중복");
        }
        return List.copyOf(manifest.deposits());
    }

    public List<Pending> forDay(LocalDate date) {
        return deposits.stream().filter(p -> p.date().equals(date)).toList();
    }

    /** 관리자 승인 배정의 D194 P02 고객만 기존 검산 원천을 소유자별 참조로 투영한다.
     * 금액·시각·scope는 고정 승인 manifest에서만 가져온다. 일반 기관 API에는 이 경로가 없다.
     */
    public List<Pending> forAdminOwner(LocalDate date,long owner,String loginId) {
        if(owner<=0||loginId==null)throw new BusinessException(ErrorCode.INVALID_INPUT);
        if(loginId.matches("STU[A-Z0-9]{1,7}"))return studentDeposits.stream()
                .filter(p->p.date().equals(date)).map(PendingPayrollSource::qrSource).map(p->namespace(p,owner)).toList();
        // 공통 QR은 별도 P01~P04 자료만 사용하며 실제 배정과 소유권은 관리자/가입 서비스가 대조한다.
        if(loginId.matches("J9[A-F0-9]{8}"))return judgeSources(date).stream().map(p->namespace(p,owner)).toList();
        if(!loginId.matches("D194[A-Z0-9]{5}[1-6]"))return forDay(date);
        return forDay(date).stream().filter(p->p.persona().equals("P02")&&p.defaultForDate())
                .map(p->namespace(p,owner)).toList();
    }

    /** pack 미등록 시 기존 고정 J9 매핑의 원천만 보존. SG 또는 신규 심사위원 전용 원천은 절대 허용하지 않는다. */
    public List<Pending> forLegacyJudge(LocalDate date,long owner,String loginId) {
        if(owner<=0||loginId==null||!loginId.matches("J9[A-F0-9]{8}"))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        return forDay(date);
    }

    public Pending resolveLegacyJudge(LocalDate date,String ref,long owner,String loginId) {
        if(ref==null||ref.isBlank())throw new BusinessException(ErrorCode.INVALID_INPUT);
        var found=forLegacyJudge(date,owner,loginId).stream().filter(p->p.depositRef().equals(ref)).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return found.getFirst();
    }

    private List<Pending> judgeSources(LocalDate date) {
        return java.util.stream.Stream.of(studentDeposits.stream(),
                deposits.stream().filter(p->p.persona().equals("P02")&&p.defaultForDate()),
                judgeDeposits.stream()).flatMap(java.util.function.Function.identity())
                .filter(p->p.date().equals(date)).map(PendingPayrollSource::qrSource)
                .sorted(java.util.Comparator.comparing(Pending::persona)).toList();
    }

    /** 심사위원 전용 자료. 기존 기관의 resolve 및 날짜 기본 선택에는 합치지 않는다. */
    public Pending judge(LocalDate date,String persona) {
        var found=judgeSources(date).stream().filter(p->p.persona().equals(persona)).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return found.getFirst();
    }

    /** 학생용 원천은 기존 공개/기관 resolve 및 기본 날짜 선택과 분리한다. */
    public Pending student(LocalDate date) {
        var found=studentDeposits.stream().filter(p->p.date().equals(date)).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return qrSource(found.getFirst());
    }

    /** 12/10 QR 합성 스냅샷만 03시로 재투영한다. 기존 기관/고정 D194 P02 원천은 06시 유지.
     * 원천 금액, 소유자 참조, 날짜와 기존 거래는 변경하지 않는다.
     */
    private static Pending qrSource(Pending p) {
        if(!QR_EARLY_DATE.equals(p.date()))return p;
        if(!p.sourceAsOf().isEqual(QR_EARLY_SOURCE.plusHours(3)))
            throw new IllegalArgumentException("12/10 QR 기준 원천 시각 불일치");
        return new Pending(p.depositRef(),p.date(),p.defaultForDate(),p.persona(),p.accountRef(),p.company(),
                p.companyToken(),p.withheldRef(),p.sourceScope(),QR_EARLY_SOURCE,p.amountKrw(),
                p.beforeBalanceKrw(),p.beforeWithdrawableKrw(),p.beforeSourceCount(),p.priorSalaryRefs());
    }

    private static Pending namespace(Pending p,long owner) {
        String prefix="SG"+owner+"-";
        String deposit=prefix+p.depositRef();
        if(deposit.length()>64)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return new Pending(deposit,p.date(),false,p.persona(),prefix+p.accountRef(),p.company(),
                p.companyToken(),prefix+p.withheldRef(),p.sourceScope(),p.sourceAsOf(),p.amountKrw(),
                p.beforeBalanceKrw(),p.beforeWithdrawableKrw(),p.beforeSourceCount(),
                p.priorSalaryRefs().stream().map(ref->prefix+ref).toList());
    }

    /** 명시적인 관리자 선택의 원천 후보. 실제 지급은 소유/원장/승인 증빙을 별도로 검산한다.
     * 일반 기관 API/기존 자동 ALL/고정 D194 승인에는 이 경로를 사용하지 않는다.
     */
    public List<Pending> forManualMockOwner(LocalDate date,long owner,String loginId) {
        if(owner<=0||loginId==null||!loginId.matches("[A-Z0-9]{1,10}"))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        if(loginId.matches("D194[A-Z0-9]{5}[1-6]"))return List.of();
        if(loginId.matches("STU[A-Z0-9]{1,7}")||loginId.matches("J9[A-F0-9]{8}"))
            return forAdminOwner(date,owner,loginId);
        if(loginId.matches("PAYDAY(?:0[2-5])?"))return forDay(date);
        return judgeSources(date).stream().map(plan->namespace(plan,owner)).toList();
    }

    public Pending resolveManualMock(LocalDate date,String ref,long owner,String loginId) {
        if(ref==null||ref.isBlank())throw new BusinessException(ErrorCode.INVALID_INPUT);
        var found=forManualMockOwner(date,owner,loginId).stream().filter(p->p.depositRef().equals(ref)).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return found.getFirst();
    }

    public Pending resolveAdmin(LocalDate date,String ref,long owner,String loginId) {
        if(ref==null||ref.isBlank())throw new BusinessException(ErrorCode.INVALID_INPUT);
        var found=forAdminOwner(date,owner,loginId).stream().filter(p->p.depositRef().equals(ref)).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return found.getFirst();
    }

    public Pending resolve(LocalDate date,String ref) {
        if(date==null||ref!=null&&ref.isBlank())throw new BusinessException(ErrorCode.INVALID_INPUT);
        var found=deposits.stream().filter(p->date.equals(p.date())
                &&(ref==null?p.defaultForDate():ref.equals(p.depositRef()))).toList();
        if(found.size()!=1)throw new BusinessException(ErrorCode.INVALID_INPUT);
        return found.getFirst();
    }
}
