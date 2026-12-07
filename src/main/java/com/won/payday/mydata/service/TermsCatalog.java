package com.won.payday.mydata.service;

import com.won.payday.ai.prompt.V5PromptRegistry;
import com.won.payday.global.exception.BusinessException;
import com.won.payday.global.exception.ErrorCode;
import com.won.payday.member.service.SetupReceipts;
import com.won.payday.mydata.dto.MydataDtos.Institution;
import com.won.payday.mydata.dto.TermsDtos.Catalog;
import com.won.payday.mydata.dto.TermsDtos.Document;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** #139 교육용 문서 카탈로그. 기존 demo-v1 원문으로 소급하지 않는다. */
@Component
public class TermsCatalog {
    public static final String VERSION = "demo-v2";
    public static final String SERVICE = "SERVICE_TERMS";
    private static final String NOTICE = """
            우리WON 청년 IT 아카데미 교육 프로젝트의 모의 금융정보 이용 문서입니다. 실제 금융기관 약관이나 실계좌 연결이 아닙니다.
            동의 유효기간은 정보 보유기간과 다릅니다. 보유·정리 일정 및 철회 요청 경로는 확정된 체험 운영 안내에서 확인해야 합니다.
            운영 안내가 확정되지 않은 상태에서는 공개 체험에 사용하지 않습니다. 로그아웃만으로 동의가 철회되거나 정보가 삭제되지는 않습니다.
            """;
    private final boolean enforced;
    private final Catalog catalog;

    public TermsCatalog(MockMydataPolicy policy,
            @Value("${app.mydata.mock.terms-contract-enabled:false}") boolean enforced,
            @Value("${app.ai.provider:none}") String aiProvider,
            @Value("${app.ai.openai.model:}") String openAiModel,
            V5PromptRegistry prompts) {
        this.enforced=enforced;
        if(enforced && (!policy.enabled() || !VERSION.equals(policy.termsVersion())
                || policy.validitySeconds()<=0 || policy.validitySeconds()>31_536_000L))
            throw new IllegalStateException("새 약관 계약에는 승인된 모의 조회 버전 및 유효기간 설정이 필요합니다.");
        if(!enforced && VERSION.equals(policy.termsVersion()))
            throw new IllegalStateException("새 약관 버전에는 새 약관 계약 활성화가 필요합니다.");
        // #120: GPT 원문으로 동의받고 다른 공급자로 전송하지 않는다.
        // none은 외부 호출 없는 격리 검증/중단 상태만 허용하며 실제 시연 승인과 별개다.
        if(enforced && !"none".equals(aiProvider)
                && (!"openai".equals(aiProvider) || !prompts.permitsProvider("openai",openAiModel)))
            throw new IllegalStateException("새 약관의 실제 모델 사용은 #120에서 승인한 OpenAI GPT 조합만 허용합니다.");
        var documents=new ArrayList<Document>();
        documents.add(document(SERVICE,"우리WON 페이데이 체험 서비스 이용약관",List.of(),null,NOTICE+"""
                제1조 목적: 선택한 이번 급여를 생활비·대출상환·저축·투자에 배분하고 비교하는 체험입니다.
                제2조 이용: 모의 금융정보 및 체험 계정으로 이용하며 실제 계좌번호·금융기관 비밀번호·주민등록번호를 입력하지 마세요.
                제3조 AI: 정식 시연은 OpenAI GPT API를 이용합니다. 필요한 합성 금액·조건 및 구조화된 선택값만 전달하도록 설계했습니다.
                직접 식별정보·인증정보·원문 거래 메모는 전송 대상에서 제외합니다. 금융 금액과 조건은 서버에서 계산·검증합니다.
                OpenAI API 데이터는 별도 공유에 동의하지 않는 한 모델 학습에 사용되지 않으며 안전성 관련 로그는 기본 최대 30일 보관될 수 있습니다(법률·안전상 예외).
                AI 응답에는 오류가 있을 수 있습니다. 실제 금융거래·수익을 보장하지 않습니다.
                제4조 실행: 선택한 모의 실행은 체험 데이터에만 반영됩니다. 실제 송금·가입·상환·매매는 발생하지 않습니다.
                제5조 기록: 체험 계정·동의·설정·모의 실행 이력과 임시 분석 자료는 구분합니다. 실제 개인정보 처리에 관한 별도 안내가 필요합니다.
                제6조 효력: 현재 문서 버전과 내용에 대한 동의만 유효하며 철회 또는 개정 시 다시 확인해야 합니다.
                동의 거부 시 페이데이 체험을 시작할 수 없으며 실제 금융기관 이용에는 영향이 없습니다. 월급 입금 알림은 선택입니다.
                """));
        for(var institution:Institution.values()) {
            var scopes=policy.required(institution).stream().sorted().toList();
            var body=switch(institution) {
                case BANK -> """
                        시연상 처리 주체: 우리은행. 실제 처리는 교육 프로젝트 모의 서버에서 이루어집니다.
                        목적: 급여 입금·선택 원금 확인, 생활비 흐름, 예적금 자동납입·대출 약정·만기 정보 및 캘린더 검증.
                        항목: 계좌 종류·상태·잔액·출금가능액·예적금 약정과 만기(ACCOUNT), 입출금 일자·금액·분류·자동이체(TRANSACTION), 대출 잔액·금리·약정 원리금·수수료(LOAN).
                        거부 시 페이데이 급여·현금흐름 분석을 할 수 없습니다. 실제 은행 거래에는 영향이 없습니다.
                        """;
                case CARD -> """
                        시연상 제공자: 우리카드. 제공받는 자: 우리은행 페이데이. 실제 카드 정보 제공이 아닙니다.
                        목적: 소비 흐름과 카드 청구 예정액 산정 및 카드사용·청구·출금 중복 방지.
                        항목: 합성 카드 참조·종류·상태(ACCOUNT), 결제 예정일·청구액·납부상태·할부(BILL), 이용 일자·금액·유형·분류(TRANSACTION).
                        거부 시 카드 청구와 소비를 포함한 통합 분석을 할 수 없습니다. 실제 카드 사용이나 결제에는 영향이 없습니다.
                        """;
                case SECURITIES -> """
                        시연상 제공자: 우리투자증권. 제공받는 자: 우리은행 페이데이. 실제 증권 계좌 연결이 아닙니다.
                        목적: 증권 예수금·보유자산 및 정기투자 확인, 추가 저축투자 배분 검증.
                        항목: 합성 계좌·상태·예수금(ACCOUNT), 입출금·거래 일자·금액·정기이체(TRANSACTION), 보유상품·평가액·확인된 위험정보(HOLDING).
                        거부 시 증권 정보를 포함한 통합 분석을 할 수 없습니다. 실제 증권계좌 및 매매에는 영향이 없습니다.
                        """;
            };
            var title=switch(institution) {
                case BANK -> "우리은행 금융정보 모의 수집·이용 동의";
                case CARD -> "우리카드 금융정보 모의 제3자 제공 동의";
                case SECURITIES -> "우리투자증권 금융정보 모의 제3자 제공 동의";
            };
            documents.add(document(institution.name(),title,scopes,policy.validitySeconds(),NOTICE+body+"""
                    동의 효력은 서버에서 안내하는 기간까지이며 만료·철회 후 다시 동의하고 연결해야 합니다.
                    연결 전에는 동의를 거부할 수 있습니다. 연결 후 실제 제공되는 철회 경로를 확인해 주세요.
                    """));
        }
        catalog=new Catalog(enforced,List.copyOf(documents));
    }

    private static Document document(String id,String title,List<String> scopes,Long validity,String body) {
        // 문서 내용·범위·유효기간 변경을 감지한다. 내용 변경 시 버전도 별도로 개정한다.
        String hash=SetupReceipts.hash(List.of(id,title,VERSION,true,scopes,
                Objects.toString(validity,"VERSION_UNTIL_REVOKED"),body));
        return new Document(id,title,VERSION,hash,true,List.copyOf(scopes),validity,body);
    }
    public Catalog get() { return catalog; }
    public boolean enforced() { return enforced; }
    public Document document(String id) {
        return catalog.documents().stream().filter(d->d.documentId().equals(id)).findFirst()
                .orElseThrow(()->new BusinessException(ErrorCode.INVALID_SCOPE));
    }
    public void requireDocument(String id,String version,String hash) {
        var doc=document(id);
        if(version==null||version.isBlank()||hash==null||!hash.matches("[0-9a-f]{64}"))
            throw new BusinessException(ErrorCode.INVALID_INPUT);
        if(!doc.version().equals(version)||!doc.documentHash().equals(hash))
            throw new BusinessException(ErrorCode.TERMS_DOCUMENT_CHANGED);
    }
}
