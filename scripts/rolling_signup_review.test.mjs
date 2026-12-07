import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import {spawnSync} from "node:child_process";
import {fileURLToPath} from "node:url";
import {project,projectRolling,loadInputs,ROLLING_FIRST,ROLLING_LAST} from "./project_demo_date_v21.mjs";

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
