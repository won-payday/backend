// #58 actual demo date variants. No production data or external calls.
import fs from "node:fs";
import path from "node:path";
import {fileURLToPath} from "node:url";
import crypto from "node:crypto";
const ROOT=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const SOURCES=["docs/seed/v2.1/customer/customer_seed.json","docs/seed/v2.1/customer/seed_customers.sql","src/test/resources/fixtures/verification/v2.1/selected-principal-remaining-expected.json","src/test/resources/fixtures/verification/v2.1/p01-question-remaining-proposed.json","src/main/java/com/won/payday/payday/service/PayrollCalendar.java"];
const SHAS=["b60496199469a50f6c543e535239acb8462bbab4","349346f93a7aef962b64c2789e4fcf57a22519eb","55df75005a76d4be9a8ca3612557643287fdf470","d108375aeb3f95ef51ebba689084cf666cd4e081","6ba779dcba6b1ac3767a2d562f456643b118455b"];
const ALLOWED=["2026-12-06","2026-12-07","2026-12-08","2026-12-09","2026-12-10"];
// PayrollCalendar covers 2026–2027; the next payroll must also be covered.
export const ROLLING_FIRST="2026-12-08", ROLLING_LAST="2027-11-30";
export function project(base, sql, expected, proposed, target, holidayList, preCredit, rollingNominal=null, preCreditMasters=false, qrEarly=false) {
  const assert=(c,msg)=>{if(!c)throw new Error(target+": "+msg)};
  const day=s=>Math.floor(Date.parse(s.slice(0,10)+"T00:00:00Z")/86400000);
  const iso=n=>new Date(n*86400000).toISOString().slice(0,10);
  const clone=x=>JSON.parse(JSON.stringify(x));
  const eq=(a,b)=>JSON.stringify(a)===JSON.stringify(b);
  const original="2026-11-25", orig=day(original), now=day(target), shift=now-orig, dateOf=n=>Number(iso(n).slice(8,10));
  const holidays=new Set(holidayList);
  const open=n=>{if(rollingNominal!==null)assert(/^202[67]-/.test(iso(n)),"calendar coverage");return ![0,6].includes(new Date(n*86400000).getUTCDay())&&!holidays.has(iso(n))};
  const prior=n=>{while(!open(n))n--;return n};
  const following=n=>{while(!open(n))n++;return n};
  const monthly=(year,month,d)=>prior(day(new Date(Date.UTC(year,month-1,Math.min(d,new Date(Date.UTC(year,month,0)).getUTCDate()))).toISOString().slice(0,10)));
  const oldBound=["2026-08-25","2026-09-23","2026-10-23","2026-11-25"].map(day);
  const nominal=rollingNominal??Number(target.slice(-2));
  const monthOf=n=>{const d=new Date(n*86400000);return d.getUTCFullYear()*12+d.getUTCMonth()};
  const payday=m=>monthly(Math.floor(m/12),m%12+1,nominal);
  const month=monthOf(now);
  let roundMonth=month;
  if(rollingNominal!==null){
    // The credited synthetic payday must precede the midnight snapshot.
    if(payday(month+1)<now)roundMonth=month+1;
    else if(payday(month)>=now)roundMonth=month-1;
  }
  const boundaries=rollingNominal===null?[9,10,11,12].map(m=>monthly(2026,m,nominal)):[-3,-2,-1,0].map(d=>payday(roundMonth+d));
  const next=rollingNominal===null?monthly(2027,1,nominal):payday(roundMonth+1);
  // Weekend rehearsal observes the latest credited synthetic payday, not a fabricated weekend salary.
  const credited=boundaries[3];
  assert(credited<=now,"future payday");
  const used=new Set(oldBound);
  for(const rows of Object.values(base.tables))for(const row of rows)for(const v of Object.values(row))if(typeof v==="string"&&/^\d{4}-\d{2}-\d{2}(?:T|$)/.test(v)){let n=day(v);if(n>=oldBound[0]&&n<=orig)used.add(n)}
  const map=new Map();
  for(let i=0;i<3;i++){
    let left=oldBound[i],right=oldBound[i+1],newLeft=boundaries[i],newRight=boundaries[i+1];
    const between=[...used].filter(n=>n>left&&n<right).sort((a,b)=>a-b);
    assert(between.length<newRight-newLeft,"too many distinct historical dates");
    map.set(left,newLeft);
    let last=newLeft;
    between.forEach((n,j)=>{
      let ideal=newLeft+Math.round((n-left)*(newRight-newLeft)/(right-left));
      // 12/06 has a shorter final salary interval. Keep the last paid card bill and matching debit
      // in December (not a second November bill), without collapsing other source dates.
      if(rollingNominal===null&&credited<now&&iso(n)==="2026-11-20")ideal=Math.max(ideal,day("2026-12-01"));
      const chosen=Math.max(last+1,Math.min(ideal,newRight-(between.length-j)));
      assert(chosen<newRight,"historical order");
      map.set(n,chosen); last=chosen;
    });
  }
  map.set(orig,credited);
  const relocate=n=>n<oldBound[0]?n+boundaries[0]-oldBound[0]:n>orig?n+shift:map.get(n);
  const dateMap=s=>{let n=relocate(day(s));assert(Number.isFinite(n),"unmapped date "+s);return iso(n)};
  // Midnight is an explicit synthetic snapshot, not the actual request instant.
  assert(!qrEarly||(target==="2026-12-10"&&preCreditMasters&&rollingNominal===null&&preCredit&&["P01","P02","P03","P04"].includes(preCredit.persona)),"early QR scope");
  const asOf=target+(qrEarly?"T03:00:00+09:00":rollingNominal===null?"T06:00:00+09:00":"T00:00:00+09:00");
  const validUntil=rollingNominal===null?target+"T23:59:59+09:00":iso(now+1)+"T00:00:00+09:00";
  if(rollingNominal!==null)assert(credited<now&&next>now,"rolling payday must precede snapshot");
  const reset=following(now+6), resetDate=iso(reset), originDate=(rollingNominal===null?"2025":String(Number(resetDate.slice(0,4))-1))+resetDate.slice(4), feeEnd=(rollingNominal===null?"2028":String(Number(resetDate.slice(0,4))+2))+resetDate.slice(4);
  const plannedLoan=following(now+20), plannedCardNominal=rollingNominal===null?Math.max(now+25,day("2027-01-01")):Math.min(now+25,prior(next-1)), plannedCard=following(plannedCardNominal), plannedSavings=now+10, processedSavings=following(plannedSavings);
  const round=(n,d)=>Number((2n*n+d)/(2n*d));
  const feeFor=(principal,start,end,today)=>round(BigInt(principal)*73n*BigInt(day(end)-day(today)),10000n*BigInt(day(end)-day(start)));
  assert(feeFor(1000000,"2025-12-01","2028-12-01",original)===4909,"historic fee derivation must reproduce independent L02");
  const fee=feeFor(1000000,originDate,feeEnd,target), waitingInterest=round(1000000n*45n*BigInt(reset-now),1000n*365n);
  assert(!preCreditMasters||(["P01","P02","P03","P04"].includes(preCredit?.persona)&&rollingNominal===null),"operator pre-credit master mode");
  const out=clone(base);
  const tables=out.tables;
  // Translate only typed synthetic source dates. Never move actual public evidence/disclosure dates.
  for(const [table,rows] of Object.entries(tables))for(const row of rows)for(const [field,v] of Object.entries(row)){
    if(typeof v!=="string"||!/^\d{4}-\d{2}-\d{2}(?:T|$)/.test(v))continue;
    if((table==="product_score_evidence"&&field==="source_as_of")||(table==="users"&&field==="created_at"))continue;
    if(!v.includes("T"))row[field]=day(v)===orig&&table!=="bank_transaction"?target:dateMap(v);
    else if(v.slice(0,10)===original){
      if(v.slice(11)==="12:00:00+09:00")row[field]=asOf;
      else if(v.slice(11)==="23:59:59+09:00")row[field]=validUntil;
      else {
        const hh=Number(v.slice(11,13));assert(hh>=6&&hh<=12,"unexpected anchor timestamp");
        // The complete catalog contains unused persona plans too. For the approved early QR
        // projection only, keep the synthetic same-day bank events in order before 03:00.
        const earlyBank=qrEarly&&table==="bank_transaction"&&iso(credited)===target;
        if(earlyBank)assert(hh>=9&&hh<=11,"early QR same-day bank event outside reviewed window");
        row[field]=(table==="bank_transaction"?iso(credited):rollingNominal===null?target:iso(now-1))+"T"+String(hh-6-(earlyBank?3:0)).padStart(2,"0")+v.slice(13);
      }
    }else row[field]=dateMap(v)+v.slice(10);
  }
  for(const s of tables.payday_setting){s.payday_day_of_month=nominal;s.payday_shift_rule="PREVIOUS_BUSINESS_DAY"}
  for(const e of tables.expense_schedule){
    if(e.schedule_type==="RECURRING"){
      const flow=tables.planned_cashflow.find(f=>f.expense_schedule_id===e._key);
      assert(flow,"recurring expense flow absent");e.day_of_month=dateOf(day(flow.scheduled_date));
    }
  }
  for(const b of tables.card_bill){
    const origBill=base.tables.card_bill.find(x=>x._key===b._key);
    if(origBill.status==="CONFIRMED"&&origBill.payment_due_date>original)b.payment_due_date=iso(plannedCard);
    b.payment_day_of_month=dateOf(plannedCardNominal);
    b.bill_month=b.payment_due_date.slice(0,7).replace("-","");
  }
  for(const c of tables.card){
    const future=tables.card_bill.find(b=>b.user_id===c.user_id&&b.status==="CONFIRMED");
    assert(future,"confirmed future bill absent");
    c.payment_day_of_month=dateOf(plannedCardNominal);c.billing_cutoff_day=dateOf(day(future.period_end));
  }
  for(const tr of tables.auto_transfer){tr.cycle_detail_code=String(dateOf(plannedSavings)).padStart(2,"0");tr.end_date=iso(plannedSavings)}
  for(const s of tables.savings_contract){
    // Preserve one-year contractual term. Both public terms and original fixture remain unchanged.
    const old=base.tables.savings_contract.find(x=>x._key===s._key);
    const days=day(old.maturity_date)-day(old.subscribed_at);
    s.maturity_date=iso(day(s.subscribed_at)+days);
    const terms=tables.product_terms.find(t=>t._key===s.applied_terms_id);
    assert(terms,"missing synthetic savings terms");terms.effective_from=s.subscribed_at;
  }
  for(const l of tables.loan){
    l.payment_day_of_month=dateOf(now+20);l.next_interest_repay_date=iso(plannedLoan);
    if(l._key==="P01-L001"){
      l.original_loan_date=originDate;l.fee_rate_reference_date=originDate;l.next_exemption_date=resetDate;
      const term=tables.product_terms.find(x=>x._key===l.applied_terms_id);
      assert(term&&term.rules_json.source==="MOCK_CONTRACT","P01 mock contract");
      term.effective_from=originDate;term.rules_json.annual_exemption_reset=resetDate;
    }
  }
  // Rolling and operator pre-credit have distinct immutable synthetic contract versions.
  // Do not reuse a rolling version for a different financial schedule on the same date.
  if(rollingNominal!==null||preCreditMasters){
    const suffix=(preCreditMasters?"-PRECREDIT-V1-":"-ROLLING-V1-")+target.replaceAll("-","");
    for(const term of tables.product_terms){
      const old=base.tables.product_terms.find(t=>t._key===term._key);
      assert(old&&old.rules_json.source==="MOCK_CONTRACT"&&term.rules_json.source==="MOCK_CONTRACT"
        &&old.verification_status==="UNKNOWN"&&term.verification_status==="UNKNOWN"
        &&term.verified_at===null&&/^MOCK-CONTRACT-[A-Z0-9-]+$/.test(old.terms_version),"rolling synthetic terms only");
      term.terms_version=old.terms_version+suffix;
      assert(term.terms_version.length<=64,"rolling terms version length");
    }
    assert(tables.product_terms.length===4&&tables.savings_benefit.length===4,"rolling mock master count");
    assert(tables.savings_benefit.every(b=>b.verification_status==="UNKNOWN"
      &&tables.product_terms.some(t=>t._key===b.terms_id)),"rolling mock benefit linkage");
  }
  for(const s of tables.loan_schedule)if(s.status!=="PAID"&&base.tables.loan_schedule.find(x=>x._key===s._key).due_date>original)s.due_date=iso(plannedLoan);
  for(const f of tables.planned_cashflow){
    if(f.source_kind==="CARD"){f.scheduled_date=iso(plannedCardNominal);f.expected_processing_date=iso(plannedCard)}
    else if(f.source_kind==="AUTO_TRANSFER"){f.scheduled_date=iso(plannedSavings);f.expected_processing_date=iso(processedSavings)}
    else if(f.source_kind==="LOAN"){f.scheduled_date=iso(plannedLoan);f.expected_processing_date=iso(plannedLoan)}
    else if(f.source_kind==="EXPENSE"){
      // Customer-specified rent/telecom dates are supplied mock dates, not payroll rules.
      f.expected_processing_date=f.scheduled_date;
    }else throw Error("unhandled planned source "+f.source_kind);
  }
  for(const q of tables.loan_repayment_quote){
    assert(["Q001","Q002","Q003"].includes(q._key)&&q.quote_source==="MOCK_BANK"&&q.verification_status==="MOCK_CONFIRMED","unexpected quote");
    q.execution_date=q._key==="Q001"?target:resetDate;
    q.prepayment_fee_amount=q._key==="Q001"?fee:0;
    q.total_debit_amount=q.principal_amount+q.prepayment_fee_amount+q.settlement_interest_amount+q.other_settlement_amount;
    q.quote_as_of=asOf;q.quote_valid_until=validUntil;
    q.assumptions_json={description:q._key==="Q001"?"합성 3년 체감 수수료 근사: 원금 × 0.73% × 잔여일수 / 전체일수, 원 단위 반올림; 공식 견적 아님":"모의 1천만원 면제 한도 갱신 및 별도 정산 0원 가정. 실행일 재견적 필수; 공식 견적 아님",test_only:false,execution_recheck_required:true,source_ids:["MOCK-SCENARIO-C",q._key],demo_date:target,fee_reference_date:originDate,fee_term_end:feeEnd,exemption_reset_date:resetDate};
  }
  for(const profile of out.profiles){profile.snapshotId=profile.personaId+"-"+target.replaceAll("-","");profile.dataAsOf=asOf;profile.salaryDate=iso(credited);profile.nextPayday=iso(next)}
  out.metadata.datasetVersion=(rollingNominal===null?"2026-12-demo-date-":"rolling-signup-review-")+target;
  out.metadata.asOf=asOf;out.metadata.historyStart=iso(boundaries[0]);
  out.metadata.validationStatus=rollingNominal===null?"STATIC_DATE_PROJECTION_ONLY":"ROLLING_STATIC_REVIEW_ONLY";
  out.metadata.dateProjection={originalDatasetVersion:base.metadata.datasetVersion,originalAsOf:base.metadata.asOf,sourceAsOf:asOf,actualSalaryDates:boundaries.map(iso),nextPayday:iso(next),opaqueKeysPreserved:true,source:"SYNTHETIC_MOCK",approvalAndExecutionNotVerified:true};

  const bank=new Map(tables.bank_transaction.map(t=>[t._key,t]));
  const sync=new Map(tables.finance_sync.map(s=>[s._key,s]));
  const sum=(rows,fn)=>rows.reduce((n,r)=>n+fn(r),0);
  const people=[];
  let replayCount=0;
  for(const acct of tables.bank_account){
    let tx=tables.bank_transaction.filter(t=>t.account_id===acct._key);
    // Input order is retained for same-day date-only rows; no distinct dates collapsed.
    tx=tx.map((t,i)=>({t,i})).sort((a,b)=>a.t.trans_date.localeCompare(b.t.trans_date)||String(a.t.trans_at??"").localeCompare(String(b.t.trans_at??""))||a.i-b.i).map(x=>x.t);
    let balance=out.bankOpeningBalances[acct._key];
    assert(Number.isSafeInteger(balance),"missing opening "+acct._key);
    for(const t of tx){assert(t.trans_date<=target&&(!t.trans_at||t.trans_at<=asOf),"future actual bank transaction "+t._key);balance+=t.direction==="IN"?t.amount:-t.amount;assert(balance===t.balance_after,"ledger replay "+t._key);replayCount++}
    assert(balance===acct.balance,"account ending balance "+acct._key);
  }
  for(const profile of out.profiles){
    const id=profile.personaId, exp=expected.personas.find(x=>x.id===id);
    assert(exp,"independent persona missing");
    const salaries=tables.bank_transaction.filter(t=>t.account_id===profile.salaryAccountId&&t.category==="SALARY").sort((a,b)=>a.trans_date.localeCompare(b.trans_date));
    assert(eq(salaries.map(t=>t.trans_date),boundaries.map(iso)),"four salary dates "+id);
    assert(salaries.at(-1).amount===exp.salary,"latest salary "+id);
    // Current standard fixture only: new ambiguous/refund sources require separate review.
    const creditedTxn=salaries.at(-1), acct=tables.bank_account.find(a=>a._key===profile.salaryAccountId);
    const currentRows=tables.bank_transaction.filter(t=>t.account_id===profile.salaryAccountId&&t._key!==creditedTxn._key
      && t.trans_date>=creditedTxn.trans_date&&t.dedup_status!=="DUPLICATE");
    assert(currentRows.every(t=>t.dedup_status==="CONFIRMED"&&!t.reversal_of_id&&(t.trans_date>creditedTxn.trans_date
      || (t.trans_at&&creditedTxn.trans_at&&t.trans_at!==creditedTxn.trans_at))),"review current source order "+id);
    const after=currentRows.filter(t=>t.trans_date>creditedTxn.trans_date||t.trans_at>creditedTxn.trans_at);
    assert(after.every(t=>t.category!=="SALARY"),"new salary beyond selected "+id);
    const spent=sum(after.filter(t=>t.direction==="OUT"),t=>t.amount);
    const other=sum(after.filter(t=>t.direction==="IN"),t=>t.amount);
    const held=Math.min(Math.max(0,creditedTxn.amount-spent),acct.balance);
    const cap=Math.min(held,acct.withdrawable_amount);
    assert(spent===exp.alreadySpentSalary&&other===exp.excludedOtherIncome&&held===exp.heldSalary
      &&cap===exp.selectableMax&&cap===exp.selected,"independent remaining salary "+id);
    const flows=tables.planned_cashflow.filter(f=>f.user_id===id);
    assert(flows.every(f=>f.status==="SCHEDULED"&&day(f.expected_processing_date)>=now&&day(f.expected_processing_date)<next&&day(f.scheduled_date)<=day(f.expected_processing_date)),"pending flow outside new cycle "+id);
    const living=sum(flows.filter(f=>["EXPENSE","CARD"].includes(f.source_kind)),f=>f.amount);
    const variable=sum(flows.filter(f=>f.source_kind==="EXPENSE"&&f.certainty==="ESTIMATED"),f=>f.amount);
    const debt=sum(flows.filter(f=>f.source_kind==="LOAN"),f=>f.amount);
    const saving=sum(flows.filter(f=>f.source_kind==="AUTO_TRANSFER"),f=>f.amount);
    assert(living===exp.living&&debt===exp.debt&&saving===exp.saving&&living+debt+saving===exp.mandatory&&exp.selected-living-debt-saving===exp.discretionary,"independent selected principal "+id);
    assert(flows.every(f=>f.payment_account_id===profile.salaryAccountId),"single living/payment account "+id);
    for(const f of flows){
      if(f.source_kind==="CARD"){const b=tables.card_bill.find(x=>x._key===f.card_bill_id);assert(b&&b.payment_due_date===f.expected_processing_date&&b.unpaid_amount===f.amount&&b.settlement_account_id===f.payment_account_id,"future card "+id)}
      else if(f.source_kind==="EXPENSE"){const e=tables.expense_schedule.find(x=>x._key===f.expense_schedule_id);assert(e&&(e.schedule_type==="RECURRING"?e.day_of_month===dateOf(day(f.scheduled_date)):e.expense_date===f.scheduled_date),"expense schedule "+f._key)}
      else if(f.source_kind==="AUTO_TRANSFER"){const tr=tables.auto_transfer.find(x=>x._key===f.auto_transfer_id),c=tables.savings_contract.find(x=>x._key===f.savings_contract_id);assert(tr&&c&&Number(tr.cycle_detail_code)===dateOf(day(f.scheduled_date))&&f.scheduled_date<=tr.end_date&&f.expected_processing_date<c.maturity_date,"savings schedule "+f._key)}
      else if(f.source_kind==="LOAN"){const s=tables.loan_schedule.find(x=>x._key===f.loan_schedule_id);assert(s&&s.due_date===f.scheduled_date&&s.principal_due+s.interest_due+(s.other_due??0)===f.amount,"loan schedule "+f._key)}
    }
    const completed=boundaries.slice(0,3).map((from,i)=>sum(tables.bank_transaction.filter(t=>t.account_id===profile.salaryAccountId&&t.category==="VARIABLE_INCLUDED"&&day(t.trans_date)>=from&&day(t.trans_date)<boundaries[i+1]),t=>t.amount));
    if(id==="P01")assert(eq(completed,proposed.completedVariableKrw),"P01 completed variable input");
    people.push({id,salaryKrw:exp.salary,alreadySpentSalaryKrw:spent,selectableMaxKrw:cap,livingKrw:living,fixedAndCardKrw:living-variable,variableForecastKrw:variable,debtKrw:debt,savingKrw:saving,mandatoryKrw:living+debt+saving,discretionaryKrw:exp.selected-living-debt-saving,completedVariableKrw:completed});
  }
  for(const d of tables.savings_deposit){
    const s=sync.get(d.sync_id),c=tables.savings_contract.find(x=>x._key===d.contract_id);
    assert(s&&d.transaction_date>=s.range_start&&d.transaction_date<=s.range_end&&d.transaction_date<=target&&c&&d.transaction_date>=c.subscribed_at&&d.transaction_date<c.maturity_date,"savings history range "+d._key);
    if(d.bank_transaction_id){const b=bank.get(d.bank_transaction_id);assert(b&&b.trans_date===d.transaction_date&&b.amount===d.amount,"savings bank match "+d._key)}
  }
  for(const d of tables.loan_repayment){const b=bank.get(d.bank_transaction_id),s=tables.loan_schedule.find(x=>x._key===d.schedule_id);assert(b&&s&&b.trans_date===d.trans_date&&b.amount===d.amount&&s.due_date===d.trans_date&&d.trans_date<=target,"loan bank/schedule "+d._key)}
  for(const m of tables.transaction_match)if(m.match_type==="CARD_SETTLEMENT"){
    const b=bank.get(m.bank_transaction_id),bill=tables.card_bill.find(x=>x._key===m.card_bill_id);assert(b&&bill&&b.trans_date===bill.payment_due_date&&b.amount===m.matched_amount&&bill.paid_amount===m.matched_amount,"card debit match "+m._key)
  }
  for(const user of out.profiles){
    const bills=tables.card_bill.filter(b=>b.user_id===user.personaId);
    assert(new Set(bills.map(b=>b.bill_month)).size===bills.length,"card billing month collision "+user.personaId);
  }
  for(const b of tables.card_bill)assert(b.period_start<=b.period_end&&b.period_end<b.payment_due_date,"card period "+b._key);
  for(const u of tables.card_usage)assert(u.approval_date<=target&&(!u.canceled_date||u.canceled_date<=target),"future card usage "+u._key);
  assert(tables.finance_sync.every(s=>s.requested_at===asOf&&s.data_as_of===asOf&&s.range_start<=s.range_end&&s.range_end<=target),"finance sync exact source time");
  assert(tables.loan_repayment_quote.every(q=>q.quote_as_of===asOf&&q.quote_valid_until===validUntil&&q.execution_date>=target&&day(q.execution_date)<next&&q.total_debit_amount===q.principal_amount+q.prepayment_fee_amount+q.settlement_interest_amount+q.other_settlement_amount),"quote validity and arithmetic");
  const won=tables.savings_contract.find(c=>c._key==="P01-S-WON");
  const wonPaid=sum(tables.savings_deposit.filter(d=>d.contract_id===won._key&&d.transaction_date.slice(0,7)===target.slice(0,7)),d=>d.amount);
  const wonCapacity=won.monthly_deposit_limit-wonPaid;
  const wonDays=day(won.maturity_date)-now;
  const wonInterest200k=Number(200000n*32n*BigInt(wonDays)/(1000n*365n));
  const free=tables.savings_contract.find(c=>c._key==="P01-S-FREE");
  // 12/07 명시된 모의 약정만 사용한다. 공식 상품 최소액은 추론하지 않는다.
  const mockMinimum=tables.savings_benefit.filter(b=>b._key==="FREE:MOCK-CONTRACT-20260105:AUTO_TRANSFER_11");
  assert(mockMinimum.length===1&&mockMinimum[0].minimum_eligible_amount===300000
    &&mockMinimum[0].threshold_count===11&&mockMinimum[0].verification_status==="UNKNOWN"
    &&mockMinimum[0].source_clause.includes("시연 전용 모의 가정")
    &&tables.savings_benefit.filter(b=>b.minimum_eligible_amount!==null).length===1,
    "mock recognition minimum or provenance");
  assert(["P01-S-FREE","P04-S-FREE"].every(k=>tables.savings_contract.some(c=>c._key===k
    &&c.applied_terms_id===mockMinimum[0].terms_id&&c.planned_monthly_amount===300000)),
    "shared mock contract scope");
  let weighted=0n;
  for(const d of tables.savings_deposit.filter(d=>d.contract_id===free._key))weighted+=BigInt(d.amount)*BigInt(day(free.maturity_date)-day(d.transaction_date));
  weighted+=300000n*BigInt(day(free.maturity_date)-processedSavings);
  const freeBase=Number(weighted*25n/(1000n*365n)),freeWithBonus=Number(weighted*27n/(1000n*365n));
  const report={date:target,sourceAsOf:asOf,nominalPaydayDay:nominal,salaryDates:boundaries.map(iso),nextPayday:iso(next),daysToNext:next-now,scheduled:{rent:iso(now+1),telecom:iso(now+2),variableForecast:iso(now+9),savingsNominal:iso(plannedSavings),savingsProcessing:iso(processedSavings),loan:iso(plannedLoan),cardNominal:iso(plannedCardNominal),cardProcessing:iso(plannedCard)},quote:{asOf,validUntil,immediateDate:target,waitDate:resetDate,days:reset-now,feeReferenceDate:originDate,feeTermEnd:feeEnd,immediateFeeKrw:fee,immediateDebitKrw:1000000+fee,waitingFeeKrw:0,waitingInterestKrw:waitingInterest,comparisonDifferenceKrw:fee-waitingInterest,waitingDebitKrw:1000000,waitingHalfDebitKrw:500000,p01OptionalBudgetKrw:1050000,immediateResidualKrw:1050000-1000000-fee,waitingResidualKrw:50000},saving:{wonMaturity:won.maturity_date,wonPaidCurrentMonthKrw:wonPaid,wonCapacityKrw:wonCapacity,wonDaysToMaturity:wonDays,wonAdditional200kGrossInterestKrw:wonInterest200k,freeMaturity:free.maturity_date,freePlannedInclusiveBaseGrossKrw:freeBase,freePlannedInclusiveBonusGrossKrw:freeWithBonus,freeConditionalBonusIncrementKrw:freeWithBonus-freeBase},people,replayCount,counts:{customerRows:Object.values(tables).reduce((n,r)=>n+r.length,0),financeSync:tables.finance_sync.length,quotes:tables.loan_repayment_quote.length},status:"STATIC_PASS_POSTGRES_HTTP_NOT_RUN",source:"SYNTHETIC_MOCK"};
  if(rollingNominal!==null){
    report.status="ROLLING_STATIC_REVIEW_ONLY";
    assert(Date.parse(asOf)<Date.parse(validUntil),"rolling quote validity");
    assert(tables.bank_transaction.every(t=>!t.trans_at||Date.parse(t.trans_at)<=Date.parse(asOf)),"future rolling bank transaction");
    assert(tables.planned_cashflow.every(f=>day(f.expected_processing_date)<next),"rolling future cycle");
  }
  // Rewrite only known fields on each INSERT in the already reviewed projection; preserve SQL guards and FK staging keys.
  const split=s=>{const a=[];let start=0,depth=0,quoted=false;for(let i=0;i<s.length;i++){const c=s[i];if(c==="'"){if(quoted&&s[i+1]==="'"){i++;continue}quoted=!quoted;continue}if(!quoted){if(c==="(")depth++;else if(c===")")depth--;else if(c===","&&depth===0){a.push(s.slice(start,i).trim());start=i+1}}}assert(!quoted&&depth===0,"SQL value parsing");a.push(s.slice(start).trim());return a};
  const literal=v=>v===null?"NULL":typeof v==="boolean"?v?"TRUE":"FALSE":typeof v==="number"?String(v):typeof v==="object"?"'"+JSON.stringify(v).replaceAll("'","''")+"'::jsonb":"'"+v.replaceAll("'","''")+"'";
  const omitted=new Set();
  if(preCredit){
    assert(credited===now,"pre-credit rehearsal requires an actual weekday payday");
    const profile=out.profiles.find(p=>p.personaId===preCredit.persona);
    assert(profile&&profile.source==="SYNTHETIC_MOCK","pre-credit persona not found");
    const tx=tables.bank_transaction.find(t=>t._key===profile.salaryTransactionId);
    const acct=tables.bank_account.find(t=>t._key===profile.salaryAccountId);
    const source=sync.get(tx.sync_id);
    // P01 has two independently pinned later same-day rows. They have not happened
    // in the student pre-credit variant; never delete them from a live customer.
    const later=profile.personaId==="P01"?tables.bank_transaction.filter(t=>t.account_id===acct._key
      &&t._key!==tx._key&&t.trans_date===target):[];
    if(profile.personaId==="P01"){
      assert(later.length===2&&later[0]._key==="P01-BONUS-20261125"&&later[0].direction==="IN"
        &&later[0].category==="OTHER_INCOME"&&later[0].amount===100000
        &&later[1]._key==="P01-EXCLUDED-20261125"&&later[1].direction==="OUT"
        &&later[1].category==="VARIABLE_EXCLUDED"&&later[1].amount===100000
        &&later.every(t=>t.sync_id===tx.sync_id&&t.trans_at>tx.trans_at)
        &&later[0].balance_after===tx.balance_after+100000&&later[1].balance_after===tx.balance_after,
        "student P01 withheld later transactions");
    }
    const withheld=[tx,...later];
    const prior=tables.bank_transaction.filter(t=>t.account_id===acct._key&&!withheld.includes(t));
    const exp=expected.personas.find(x=>x.id===profile.personaId);
    const before=acct.balance-tx.amount,withdrawable=acct.withdrawable_amount-tx.amount;
    assert(tx.category==="SALARY"&&tx.direction==="IN"&&tx.amount===exp.salary
      &&tx.trans_date===target&&acct.user_id===profile.personaId&&before===exp.opening
      &&before>=0&&withdrawable>=0&&prior.every(t=>t.trans_date<target)&&prior.at(-1).balance_after===before
      &&source.user_id===profile.personaId&&source.endpoint_code==="BANK-004"&&source.source_system==="MOCK_MYDATA"
      &&source.result_count>0&&tx.memo_masked.startsWith("급여: "),"pre-credit source mismatch");
    const salaries=prior.filter(t=>t.category==="SALARY").sort((a,b)=>a.trans_date.localeCompare(b.trans_date));
    assert(salaries.length>=3&&salaries.every(t=>t.counterparty_token===tx.counterparty_token),"pre-credit salary history");
    const derived={depositRef:"demo-payroll-"+profile.personaId+"-"+target,date:target,defaultForDate:preCredit.defaultForDate,
      persona:profile.personaId,accountRef:acct.source_account_key,company:tx.memo_masked.slice("급여: ".length),
      companyToken:tx.counterparty_token,withheldRef:tx.source_row_key,sourceScope:source.scope_key,sourceAsOf:asOf,
      amountKrw:tx.amount,beforeBalanceKrw:before,beforeWithdrawableKrw:withdrawable,beforeSourceCount:source.result_count-withheld.length,
      priorSalaryRefs:salaries.map(t=>t.source_row_key).sort()};
    assert(eq(derived,preCredit),"approved pending deposit manifest differs from projected source");
    assert(Object.entries(tables).every(([name,rows])=>name==="bank_transaction"||rows.every(r=>withheld.every(t=>!Object.values(r).includes(t._key)))),"withheld rows have references");
    for(const t of withheld)omitted.add("bank_transaction:"+t._key);
    tables.bank_transaction=tables.bank_transaction.filter(t=>!withheld.includes(t));
    acct.balance=before;acct.withdrawable_amount=withdrawable;source.result_count-=withheld.length;
    const last=salaries.at(-1);
    profile.salaryTransactionId=last._key;profile.salaryDate=last.trans_date;profile.nextPayday=target;
    out.metadata.datasetVersion+="-pre-credit-"+profile.personaId.toLowerCase();
    out.metadata.validationStatus="PRE_CREDIT_STATIC_ONLY";
    out.metadata.preCredit=derived;
    report.preCredit=derived;report.counts.customerRows-=withheld.length;report.replayCount-=withheld.length;
    report.status="PRE_CREDIT_STATIC_ONLY";
  }
  const lookup=new Map(), updates=new Set();
  for(const [table,rows] of Object.entries(base.tables))for(const old of rows){
    if(omitted.has(table+":"+old._key))continue;
    const row=tables[table].find(x=>x._key===old._key),changed=Object.keys(old).filter(k=>!eq(old[k],row[k]));
    if(changed.length)lookup.set(table+":"+old._key,{old,row,changed});
  }
  let rewritten=0, skipped=0;
  let rendered=sql.split("\n").map(line=>{
    const m=line.match(/^WITH inserted AS \(INSERT INTO ([a-z_]+) \(([^)]+)\) VALUES \((.*)\) RETURNING id\) INSERT INTO payday_seed_ids SELECT '([^']+)', id FROM inserted;$/);
    if(!m)return line;
    const [,table,columns,values,key]=m;
    if(omitted.has(table+":"+key)){skipped++;return "-- pre-credit: approved scheduled salary not yet posted";}
    const item=lookup.get(table+":"+key);if(!item)return line;
    const cols=columns.split(",").map(x=>x.trim()), vals=split(values);
    assert(cols.length===vals.length,"SQL column count "+key);
    for(const k of item.changed){const index=cols.indexOf(k);assert(index>=0,"projected SQL missing changed field "+key+"."+k);
      const origVal=item.old[k], expectedLiteral=literal(origVal);
      if(typeof origVal==="object"&&origVal!==null){const oldToken=vals[index];assert(oldToken.startsWith("'")&&oldToken.endsWith("'::jsonb"),"jsonb token "+key+"."+k);assert(eq(JSON.parse(oldToken.slice(1,-8).replaceAll("''","'")),origVal),"source JSON/SQL mismatch "+key+"."+k)}
      else assert(vals[index]===expectedLiteral,"source SQL mismatch "+key+"."+k+": "+vals[index]+" != "+expectedLiteral);
      vals[index]=literal(item.row[k]);rewritten++;
    }
    updates.add(table+":"+key);
    return `WITH inserted AS (INSERT INTO ${table} (${columns}) VALUES (${vals.join(", ")}) RETURNING id) INSERT INTO payday_seed_ids SELECT '${key}', id FROM inserted;`;
  }).join("\n");
  assert(skipped===omitted.size,"withheld INSERT count");
  if(preCredit){
    const marker="(SELECT count(*) FROM payday_seed_ids) <> 537";
    assert(rendered.split(marker).length===2,"pre-credit SQL count guard");
    rendered=rendered.replace(marker,"(SELECT count(*) FROM payday_seed_ids) <> "+(537-omitted.size));
  }
  assert(updates.size===lookup.size,"missing projected rows "+[...lookup.keys()].filter(k=>!updates.has(k)).slice(0,5).join(","));
  assert(rendered.includes("current_database() <> 'payday_seed_review'")&&rendered.includes("Synthetic users already exist; no overwrite")&&rendered.includes("COMMIT;"),"review guard");
  report.rewrittenRows=updates.size;report.rewrittenFields=rewritten;
  return {seed:out,sql:`-- DATED SYNTHETIC REVIEW VARIANT ${target}; original fixture unchanged; isolated review only.\n`+rendered,report};
}
// Retry only known date-layout conflicts, not financial or source errors.
export function projectRolling(base, sql, expected, proposed, target, holidays) {
  if(typeof target!=="string"||!/^\d{4}-\d{2}-\d{2}$/.test(target)
      ||target<ROLLING_FIRST||target>ROLLING_LAST
      ||new Date(target+"T00:00:00Z").toISOString().slice(0,10)!==target)throw Error("Outside verified rolling review date range");
  const day=Date.parse(target+"T00:00:00Z");
  const tried=new Set();
  for(let gap=1;gap<=10;gap++){
    const nominal=new Date(day-gap*86400000).getUTCDate();
    if(tried.has(nominal))continue;
    tried.add(nominal);
    try{return project(base,sql,expected,proposed,target,holidays,null,nominal);}
    catch(error){
      const reason=error.message.startsWith(target+": ")?error.message.slice(target.length+2):"";
      if(!/^(pending flow outside new cycle P0[1-5]|card billing month collision P0[1-5]|rolling payday must precede snapshot|too many distinct historical dates|historical order|calendar coverage)$/.test(reason))throw error;
    }
  }
  throw Error(target+": no independently consistent rolling review layout");
}
export function loadInputs(){
  const data=SOURCES.map((p,i)=>{const buf=fs.readFileSync(path.join(ROOT,p));const sha=crypto.createHash("sha1").update(Buffer.from("blob "+buf.length,"utf8")).update(Buffer.from([0])).update(buf).digest("hex");if(sha!==SHAS[i])throw Error("Source changed; review new baseline: "+p);return buf.toString("utf8");});
  // Only parse the actual HOLIDAYS Java text block, not dates in comments.
  const holidayBlock=data[4].match(/Set<LocalDate> HOLIDAYS\s*=\s*Arrays\.stream\(\(\s*"""([\s\S]*?)"""\)\.strip\(\)/);
  if(!holidayBlock)throw Error("Review PayrollCalendar HOLIDAYS format");
  const holidays=holidayBlock[1].trim().split(/\s+/);
  if(holidays.length===0||holidays.some(x=>!/^202[67]-\d{2}-\d{2}$/.test(x))||new Set(holidays).size!==holidays.length)throw Error("Invalid holiday list");
  
  return {base:JSON.parse(data[0]),sql:data[1],expected:JSON.parse(data[2]),proposed:JSON.parse(data[3]),holidays};
}
function main(){
  const args=process.argv.slice(2);
  const rolling=args.at(-1)==="--rolling-signup";
  if(rolling)args.pop();
  let persona=null;
  if(args.at(-1)==="--pre-credit-p02"){persona="P02";args.pop();}
  else if(args.at(-2)==="--pre-credit-persona"){persona=args.pop();args.pop();}
  const [date,mode,dir,...rest]=args;
  if((!rolling&&!ALLOWED.includes(date))||(rolling&&persona)||rest.length||!["--check","--sql","--out"].includes(mode)||(mode==="--out"? !dir:dir!==undefined))throw Error("Usage: node scripts/project_demo_date_v21.mjs YYYY-MM-DD --check | --sql | --out NEW_DIRECTORY [--rolling-signup]");
  const {base,sql,expected,proposed,holidays}=loadInputs();
  const manifest=JSON.parse(fs.readFileSync(path.join(ROOT,"src/main/resources/mock/payroll/pending-deposits.json"),"utf8"));
  if(manifest.version!==1||!Array.isArray(manifest.deposits))throw Error("Invalid pending deposit manifest");
  const selected=manifest.deposits.filter(d=>d.persona===persona&&d.date===date);
  if(persona&&selected.length!==1)throw Error("No uniquely approved pending deposit for requested variant");
  
  const result=rolling?projectRolling(base,sql,expected,proposed,date,holidays):project(base,sql,expected,proposed,date,holidays,persona?selected[0]:null);
  if(mode==="--sql")process.stdout.write(result.sql);
  else if(mode==="--check")console.log(JSON.stringify(result.report,null,2));
  else {fs.mkdirSync(dir);if(persona)fs.writeFileSync(path.join(dir,"pending_deposit.json"),JSON.stringify(selected[0],null,2)+"\n",{flag:"wx"});fs.writeFileSync(path.join(dir,"customer_seed.json"),JSON.stringify(result.seed,null,2)+"\n",{flag:"wx"});fs.writeFileSync(path.join(dir,"seed_customers.sql"),result.sql,{flag:"wx"});fs.writeFileSync(path.join(dir,"verification.json"),JSON.stringify(result.report,null,2)+"\n",{flag:"wx"});console.log(JSON.stringify(result.report,null,2));}
  
}
if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url))main();
