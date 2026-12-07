import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {spawnSync} from "node:child_process";
import {fileURLToPath} from "node:url";
import {createHash} from "node:crypto";
import {gzipSync,gunzipSync} from "node:zlib";
import {verifyPack} from "./verify_rolling_signup_pack.mjs";
import {project,projectRolling,loadInputs,ROLLING_FIRST,ROLLING_LAST} from "./project_demo_date_v21.mjs";
import {compile} from "./project_signup_templates.mjs";

const ROOT=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const {base,sql,expected,proposed,holidays}=loadInputs();

test("기존 촬영 5일 검산 보고서 변경 없음",()=>{
  const reports=JSON.parse(fs.readFileSync(path.join(ROOT,"docs/seed/v2.1/demo-date/verification.json"),"utf8")).dates;
  for(const report of reports)assert.deepEqual(project(base,sql,expected,proposed,report.date,holidays,null).report,report);
});

test("지원 날짜의 자정·월말·연말·공휴일 5종 원장 및 독립 금액 검증",()=>{
  let count=0;
  for(let ms=Date.parse(ROLLING_FIRST+"T00:00:00Z");ms<=Date.parse(ROLLING_LAST+"T00:00:00Z");ms+=86400000){
    const date=new Date(ms).toISOString().slice(0,10);
    const {seed,report}=projectRolling(base,sql,expected,proposed,date,holidays);
    assert.equal(report.status,"ROLLING_STATIC_REVIEW_ONLY");
    assert.equal(report.sourceAsOf,date+"T00:00:00+09:00");
    assert.equal(Date.parse(report.quote.validUntil)-Date.parse(report.sourceAsOf),86400000);
    assert.ok(report.salaryDates.at(-1)<date&&report.nextPayday>date);
    assert.equal(report.people.length,5);
    for(const person of report.people){
      const exp=expected.personas.find(p=>p.id===person.id);
      assert.equal(person.salaryKrw,exp.salary);
      assert.equal(person.selectableMaxKrw,exp.selectableMax);
      assert.equal(person.mandatoryKrw,exp.mandatory);
      assert.equal(person.discretionaryKrw,exp.discretionary);
    }
    assert.ok(seed.tables.bank_transaction.every(t=>!t.trans_at||Date.parse(t.trans_at)<=Date.parse(report.sourceAsOf)));
    assert.ok(seed.tables.finance_sync.every(t=>t.requested_at===report.sourceAsOf&&t.data_as_of===report.sourceAsOf));
    count++;
  }
  assert.equal(count,358);
});

test("달력 범위 외·잘못된 날짜 및 원천 변조 차단",()=>{
  for(const date of ["2026-12-07","2027-12-01","2027-02-29","2028-02-29","2027-13-01"])
    assert.throws(()=>projectRolling(base,sql,expected,proposed,date,holidays));
  const changed=structuredClone(expected);
  changed.personas[0].salary++;
  assert.throws(()=>projectRolling(base,sql,changed,proposed,ROLLING_FIRST,holidays),/independent remaining salary|latest salary/);
});

test("대표 날짜의 CLI 생성/검토용 5종 가입 번들 및 미승인 가드",()=>{
  const dir=fs.mkdtempSync(path.join(os.tmpdir(),"payday-rolling-review-"));
  try{
    const masters=[];
    for(const date of ["2026-12-08","2026-12-31","2027-01-01","2027-02-01","2027-02-09","2027-02-28","2027-03-01","2027-11-30"]){
      const out=path.join(dir,date);
      const gen=spawnSync(process.execPath,["scripts/project_demo_date_v21.mjs",date,"--out",out,"--rolling-signup"],{cwd:ROOT,encoding:"utf8"});
      assert.equal(gen.status,0,gen.stderr);
      const dest=path.join(out,"catalog.json");
      const args=["scripts/project_signup_templates.mjs",path.join(out,"customer_seed.json"),path.join(out,"seed_customers.sql")];
      const compiled=spawnSync(process.execPath,[...args,dest,"--review"],{cwd:ROOT,encoding:"utf8"});
      assert.equal(compiled.status,0,compiled.stderr);
      const catalog=JSON.parse(fs.readFileSync(dest,"utf8"));
      assert.equal(catalog.approved,false);
      assert.equal(catalog.date,date);
      assert.deepEqual(Object.keys(catalog.plans),["P01","P02","P03","P04","P05"]);
      masters.push(JSON.stringify(catalog.master));
      const denied=spawnSync(process.execPath,[...args,path.join(out,"approved.json"),"--approved"],{cwd:ROOT,encoding:"utf8"});
      assert.notEqual(denied.status,0);
      assert.match(denied.stderr,/rolling catalog is review-only/);
      assert.equal(fs.existsSync(path.join(out,"approved.json")),false);
    }
    assert.ok(new Set(masters).size>1);
  }finally{fs.rmSync(dir,{recursive:true,force:true});}
});

test("날짜별 불변 약정과 우대조건을 분리하고 원래 약정 키 및 고객 참조는 유지",()=>{
  const versions=new Set();
  for(let ms=Date.parse(ROLLING_FIRST+"T00:00:00Z");ms<=Date.parse(ROLLING_LAST+"T00:00:00Z");ms+=86400000){
    const date=new Date(ms).toISOString().slice(0,10);
    const v=projectRolling(base,sql,expected,proposed,date,holidays);
    for(const term of v.seed.tables.product_terms){
      const original=base.tables.product_terms.find(t=>t._key===term._key);
      assert.equal(term.terms_version,original.terms_version+"-ROLLING-V1-"+date.replaceAll("-",""));
      assert.equal(term.verification_status,"UNKNOWN");
      assert.equal(term.rules_json.source,"MOCK_CONTRACT");
      assert.ok(!versions.has(term.terms_version));
      versions.add(term.terms_version);
    }
    assert.deepEqual(v.seed.tables.savings_benefit,base.tables.savings_benefit);
    for(const table of ["savings_contract","loan","savings_benefit_progress"]){
      const references=rows=>rows.map(r=>[r._key,r.applied_terms_id,r.terms_id,r.benefit_id]);
      assert.deepEqual(references(v.seed.tables[table]),references(base.tables[table]));
    }
  }
  assert.equal(versions.size,358*4);
});

test("검토 마스터 SQL은 날짜별 합성 약정·우대 8행만 추가하고 나머지는 정확 일치 조회",()=>{
  const date="2026-12-08";
  const v=projectRolling(base,sql,expected,proposed,date,holidays);
  const {catalog,masterSql}=compile(v.sql,v.seed,false,true);
  assert.deepEqual(catalog,compile(v.sql,v.seed,false));
  assert.equal(catalog.approved,false);
  const lines=masterSql.split("\n");
  assert.equal(lines.filter(l=>l.startsWith("INSERT INTO public.product_terms ")).length,4);
  assert.equal(lines.filter(l=>l.startsWith("INSERT INTO public.savings_benefit ")).length,4);
  assert.equal(lines.filter(l=>l.startsWith("INSERT INTO public.")).length,8);
  assert.equal(lines.filter(l=>l.includes("ON CONFLICT")&&l.endsWith("DO NOTHING;")).length,8);
  assert.ok(lines.every(l=>!/^(UPDATE|DELETE|TRUNCATE|ALTER|DROP)\b/.test(l)));
  assert.match(masterSql,/current_database\(\) <> 'payday_seed_review'/);
  assert.match(masterSql,/rolling master exact match failed/);
  assert.match(masterSql,/source_url IS NOT DISTINCT FROM NULL/);
  assert.equal(masterSql,compile(v.sql,v.seed,false,true).masterSql);
  const old=project(base,sql,expected,proposed,"2026-12-08",holidays,null);
  assert.throws(()=>compile(old.sql,old.seed,false,true),/review-only/);
  assert.throws(()=>compile(v.sql,v.seed,true,true),/review-only/);
});

test("검토 pack 전체 무결성과 승인 리소스의 재생성 원천 일치 검사",()=>{
  const root=fs.mkdtempSync(path.join(os.tmpdir(),"payday-pack-integrity-"));
  const review=path.join(root,"review"),release=path.join(root,"release");
  const hash=bytes=>createHash("sha256").update(bytes).digest("hex");
  const write=(dir,m)=>fs.writeFileSync(path.join(dir,"manifest.json"),JSON.stringify(m));
  try {
    fs.mkdirSync(review);
    const m={format:1,generator:"rolling-v1",approved:false,sha256:{}};
    for(let ms=Date.parse(ROLLING_FIRST+"T00:00:00Z");ms<=Date.parse(ROLLING_LAST+"T00:00:00Z");ms+=86400000){
      const date=new Date(ms).toISOString().slice(0,10);
      // Small synthetic structural fixture; the real generator is separately exercised in CI.
      const c={version:"rolling-signup-review-"+date,date,sourceAsOf:date+"T00:00:00+09:00",
        approved:false,master:["synthetic fixture"],plans:Object.fromEntries(
          ["P01","P02","P03","P04","P05"].map(p=>[p,["synthetic "+p]]))};
      const bytes=gzipSync(JSON.stringify(c));
      fs.writeFileSync(path.join(review,date+".json.gz"),bytes);
      m.sha256[date]=hash(bytes);
    }
    write(review,m);
    assert.equal(verifyPack(review).scenarios,1790);
    assert.throws(()=>verifyPack(review,true),/requires regenerated/);
    assert.throws(()=>verifyPack(review,true,review),/approval mismatch/);
    fs.cpSync(review,release,{recursive:true});
    const approved={...m,approved:true,sha256:{...m.sha256}};
    write(release,approved);
    assert.equal(verifyPack(release,true,review).status,"RELEASE_CONTENT_MATCH");
    assert.throws(()=>verifyPack(release),/approval mismatch/);
    const name=ROLLING_FIRST+".json.gz",file=path.join(release,name);
    const original=fs.readFileSync(file);
    fs.rmSync(file);
    assert.throws(()=>verifyPack(release,true,review),/file set mismatch/);
    fs.writeFileSync(file,original);
    fs.writeFileSync(path.join(release,"unexpected.json"),"{}");
    assert.throws(()=>verifyPack(release,true,review),/file set mismatch/);
    fs.rmSync(path.join(release,"unexpected.json"));
    fs.writeFileSync(file,Buffer.from("tampered"));
    assert.throws(()=>verifyPack(release,true,review),/digest mismatch/);
    // A recalculated hash must not allow edited catalog bytes through the release guard.
    const edited=JSON.parse(gunzipSync(original));
    edited.plans.P01[0]="different synthetic source";
    const changed=gzipSync(JSON.stringify(edited));
    fs.writeFileSync(file,changed);
    approved.sha256[ROLLING_FIRST]=hash(changed);
    write(release,approved);
    assert.throws(()=>verifyPack(release,true,review),/differs from regenerated/);
    edited.approved=true;
    const invalid=gzipSync(JSON.stringify(edited));
    fs.writeFileSync(file,invalid);
    approved.sha256[ROLLING_FIRST]=hash(invalid);
    write(release,approved);
    assert.throws(()=>verifyPack(release,true,review),/catalog contract mismatch/);
  }finally{fs.rmSync(root,{recursive:true,force:true});}
});
