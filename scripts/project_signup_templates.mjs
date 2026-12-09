import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

// prepareRollingMaster is used only by the pinned-source review entrypoint,
// never by the generic file-based CLI or the production signup API.
export function compile(sql, seed, approved, prepareRollingMaster=false, operatorPreCredit=false) {
  const personas=["P01","P02","P03","P04","P05"], marker="__SIGNUP_OWNER__";
  const commonTables=new Set(["product_terms","savings_benefit","product_score_evidence"]);
  const customerTables=new Set(["finance_sync","bank_account","payday_setting","expense_schedule","card","savings_contract","savings_benefit_progress","auto_transfer","loan","loan_schedule","securities_account","securities_holding","securities_transaction","bank_transaction","transaction_match","loan_repayment","savings_deposit","card_bill","card_usage","card_bill_line","planned_cashflow","loan_repayment_quote"]);
  const refPattern=/\(SELECT id FROM payday_seed_ids WHERE k='([^']+)'\)/g;
  const rowPattern=/^WITH inserted AS \(INSERT INTO ([a-z_]+) \(([^)]+)\) VALUES \((.*)\) RETURNING id\) INSERT INTO payday_seed_ids SELECT '([^']+)', id FROM inserted;$/;
  const keyCols=new Set(["source_account_key","source_row_key","external_txn_id","source_key","destination_account_key","source_card_key","source_bill_key","source_holding_key","occurrence_key","quote_key"]);
  const rows=[], master=[], keyOwner=new Map(), commonKeys=new Set(), seen=new Set(), updates=[];
  const assert=(condition,msg)=>{if(!condition)throw Error(msg);};
  const quote=s=>"'"+s.replaceAll("'","''")+"'";
  const unquote=s=>{assert(/^'(?:[^']|'')*'$/.test(s),"expected SQL string literal");return s.slice(1,-1).replaceAll("''","'");};
  const mapSql=s=>s.replaceAll("payday_seed_ids","pg_temp.signup_seed_ids");
  const refs=s=>Array.from(s.matchAll(refPattern),m=>m[1]);
  function split(s) {
    let vals=[], pos=0, depth=0, inQuote=false;
    for(let i=0;i<s.length;i++){
      let c=s[i];
      if(c==="'"){if(inQuote&&s[i+1]==="'"){i++;continue;}inQuote=!inQuote;}
      else if(!inQuote){if(c==="(")depth++;else if(c===")")depth--;else if(c===","&&depth===0){vals.push(s.slice(pos,i).trim());pos=i+1;}}
    }
    assert(!inQuote&&depth===0,"unbalanced SQL value");
    vals.push(s.slice(pos).trim());return vals;
  }
  assert(seed.metadata.source==="SYNTHETIC_MOCK"&&seed.profiles.length===5&&personas.every((p,i)=>seed.profiles[i].personaId===p),"invalid synthetic profile set");
  const asOf=seed.metadata.asOf, date=asOf.slice(0,10);
  assert(/^\d{4}-\d{2}-\d{2}T/.test(asOf)&&seed.profiles.every(p=>p.dataAsOf===asOf),"inconsistent source date");
  const preCreditPersona=seed.metadata.preCredit?.persona;
  const preCreditVersion="2026-12-demo-date-"+date+"-pre-credit-"+String(preCreditPersona).toLowerCase();
  const preCredit=operatorPreCredit&&seed.metadata.datasetVersion===preCreditVersion
    &&seed.metadata.validationStatus==="PRE_CREDIT_STATIC_ONLY"&&["P01","P02","P03","P04"].includes(preCreditPersona)
    &&seed.metadata.preCredit.date===date&&!approved&&!prepareRollingMaster;
  assert(operatorPreCredit?preCredit:!String(seed.metadata.datasetVersion).includes("pre-credit")&&seed.metadata.datasetVersion,"standard or explicit operator pre-credit template required");
  // Rolling review requires real DB/master verification before public approval.
  assert(!approved||(!String(seed.metadata.datasetVersion).startsWith("rolling-signup-review-")&&seed.metadata.validationStatus!=="ROLLING_STATIC_REVIEW_ONLY"),"rolling catalog is review-only; approval requires separate implementation and verification");
  const rolling=String(seed.metadata.datasetVersion).startsWith("rolling-signup-review-")
    &&seed.metadata.validationStatus==="ROLLING_STATIC_REVIEW_ONLY";
  const dailyMaster=rolling||preCredit;
  const termSuffix=preCredit?"-PRECREDIT-V1-":"-ROLLING-V1-";
  const termPattern=new RegExp("^MOCK-CONTRACT-[A-Z0-9-]+"+termSuffix+"[0-9]{8}$");
  assert(!prepareRollingMaster||(rolling&&!approved),"rolling master preparation is review-only");
  assert(!sql.includes(marker),"reserved owner marker in source");
  for(const line of sql.split(/\r?\n/)){
    if(!line||line.startsWith("--"))continue;
    const m=line.match(rowPattern);
    if(m){
      const [,table,columns,values,key]=m;
      assert(!seen.has(key)&&/^[A-Za-z0-9:_-]+$/.test(key),"duplicate/invalid seed key "+key);seen.add(key);
      const cols=columns.split(", ").map(s=>s.trim()), vals=split(values);
      assert(cols.length===vals.length&&cols.every(c=>/^[a-z_]+$/.test(c)),"column/value mismatch "+key);
      if(table==="users"){assert(personas.includes(key),"unexpected user");keyOwner.set(key,key);continue;}
      if(commonTables.has(table)){commonKeys.add(key);rows.push({table,cols,vals,key,common:true});continue;}
      assert(customerTables.has(table),"unexpected customer table "+table);
      const owners=new Set(refs(values).map(k=>keyOwner.get(k)).filter(Boolean));
      const prefix=personas.find(p=>key.startsWith(p+"-"));
      if(prefix)owners.add(prefix);
      assert(owners.size===1,"customer ownership ambiguity "+key);
      const owner=[...owners][0];keyOwner.set(key,owner);
      rows.push({table,cols,vals,key,owner});
    }else if(line.startsWith("INSERT INTO payday_seed_ids SELECT ")){
      const k=line.match(/^INSERT INTO payday_seed_ids SELECT '([^']+)', /)?.[1];
      assert(k&&/^(PRODUCT|TERM):/.test(k)&&!seen.has(k),"unexpected master mapping");
      for(const ref of refs(line))assert(commonKeys.has(ref),"unresolved master ref "+ref);
      commonKeys.add(k);seen.add(k);master.push(mapSql(line).replace(/ FROM (product_code|product_terms) /," FROM public.$1 "));
    }else if(line.startsWith("UPDATE ")){updates.push(line);}
    else assert(line==="\\set ON_ERROR_STOP on"||line==="BEGIN;"||line==="COMMIT;"||line.startsWith("SET LOCAL ")||line.startsWith("DO $guard$ ")||line.startsWith("LOCK TABLE ")||line==="CREATE TEMP TABLE payday_seed_ids (k text PRIMARY KEY, id bigint NOT NULL) ON COMMIT DROP;","unsupported seed statement");
  }
  assert(personas.every(p=>keyOwner.get(p)===p),"missing persona");
  const plans=Object.fromEntries(personas.map(p=>[p,[]]));
  const namespaced=(s,owner,max=128)=>{
    assert(s.length+23<=max,"namespaced identifier too long");
    assert(/^[A-Za-z0-9:_-]+$/.test(s),"unsupported source identifier");
    return "SG"+marker+"-"+s;
  };
  const localIdentifiers=new Map(personas.map(p=>[p,new Set()]));
  for(const row of rows.filter(r=>!r.common)){
    for(let i=0;i<row.cols.length;i++)if(keyCols.has(row.cols[i])&&row.vals[i]!=="NULL")localIdentifiers.get(row.owner).add(unquote(row.vals[i]));
  }
  function rewriteJson(v,owner){
    if(typeof v==="string")return localIdentifiers.get(owner).has(v)?namespaced(v,owner):v;
    if(Array.isArray(v))return v.map(x=>rewriteJson(x,owner));
    if(v&&typeof v==="object")return Object.fromEntries(Object.entries(v).map(([k,x])=>[k,rewriteJson(x,owner)]));
    return v;
  }
  const byKey=new Map(rows.map(r=>[r.key,r]));
  for(const line of updates){
    const score=line.match(/^UPDATE securities_holding SET score_evidence_id=\(SELECT id FROM payday_seed_ids WHERE k='([^']+)'\) WHERE id=\(SELECT id FROM payday_seed_ids WHERE k='([^']+)'\);$/);
    if(score){const row=byKey.get(score[2]);assert(row?.table==="securities_holding"&&commonKeys.has(score[1])&&!row.cols.includes("score_evidence_id"),"unsupported score link");row.cols.push("score_evidence_id");row.vals.push("(SELECT id FROM payday_seed_ids WHERE k='"+score[1]+"')");continue;}
    if(line.startsWith("UPDATE savings_contract SET maturity_payout_status='UNKNOWN' WHERE id IN (")){
      const keys=refs(line);assert(keys.length>0,"missing maturity links");
      for(const k of keys){const row=byKey.get(k);assert(row?.table==="savings_contract"&&!row.cols.includes("maturity_payout_status"),"unsupported maturity link");row.cols.push("maturity_payout_status");row.vals.push("'UNKNOWN'");}continue;
    }
    throw Error("unsupported seed update");
  }
  const available=new Set(master.map(s=>s.match(/SELECT '([^']+)'/)[1]));
  const requireMapping=key=>"DO $guard$ BEGIN IF NOT EXISTS (SELECT 1 FROM pg_temp.signup_seed_ids WHERE k="+quote(key)+") THEN RAISE EXCEPTION 'rolling master exact match failed'; END IF; END $guard$;";
  const reviewSteps=prepareRollingMaster?master.flatMap(s=>[s,requireMapping(s.match(/SELECT '([^']+)'/)[1])]):[];
  const rollingTerms=new Set();
  const benefitCounts=new Map();
  for(const r of rows.filter(r=>r.common)){
    for(const ref of refs(r.vals.join(",")))assert(available.has(ref),"unresolved common dependency "+ref);
    // 가입 런타임은 여전히 정확 일치 조회만 수행한다. 별도 검토 SQL만
    // 날짜별 불변 합성 약정과 우대 행을 추가할 수 있다.
    if(dailyMaster&&r.table==="product_terms"){
      const val=c=>r.vals[r.cols.indexOf(c)];
      const term=seed.tables.product_terms.find(t=>t._key===r.key);
      const version=unquote(val("terms_version"));
      assert(term&&term.terms_version===version&&termPattern.test(version)
        &&version.endsWith(date.replaceAll("-",""))&&version.length<=64
        &&val("verification_status")==="'UNKNOWN'"&&val("verified_at")==="NULL"
        &&JSON.parse(unquote(val("rules_json").slice(0,-7))).source==="MOCK_CONTRACT"
        &&!r.cols.includes("source_url"),"unapproved rolling term");
      // Explicitly require no real source URL for the synthetic version.
      r.cols.push("source_url");r.vals.push("NULL");
      rollingTerms.add(r.key);benefitCounts.set(r.key,0);
    }
    if(dailyMaster&&r.table==="savings_benefit"){
      const linked=refs(r.vals[r.cols.indexOf("terms_id")]);
      assert(linked.length===1&&rollingTerms.has(linked[0])
        &&r.vals[r.cols.indexOf("verification_status")]==="'UNKNOWN'","unapproved rolling benefit");
      benefitCounts.set(linked[0],benefitCounts.get(linked[0])+1);
    }
    if(prepareRollingMaster&&["product_terms","savings_benefit"].includes(r.table)){
      const conflict=r.table==="product_terms"?"product_id, terms_version":"terms_id, condition_code";
      reviewSteps.push(mapSql("INSERT INTO public."+r.table+" ("+r.cols.join(", ")+") VALUES ("+r.vals.join(", ")
        +") ON CONFLICT ("+conflict+") DO NOTHING;"));
    }
    const where=r.cols.map((c,i)=>({c,v:r.vals[i]})).filter(x=>x.c!=="created_at").map(x=>x.c+" IS NOT DISTINCT FROM "+x.v).join(" AND ");
    const lookup=mapSql("INSERT INTO payday_seed_ids SELECT "+quote(r.key)+", id FROM public."+r.table+" WHERE "+where+";");
    master.push(lookup);
    if(prepareRollingMaster)reviewSteps.push(lookup,requireMapping(r.key));
    available.add(r.key);
  }
  for(const r of rows.filter(r=>!r.common)){
    for(const ref of refs(r.vals.join(","))){
      assert(commonKeys.has(ref)||keyOwner.get(ref)===r.owner,"cross-customer reference "+r.key+" -> "+ref);
      assert(available.has(ref)||ref===r.owner,"forward/missing reference "+r.key+" -> "+ref);
    }
    const vals=r.vals.map((v,i)=>{
      const c=r.cols[i];
      if(keyCols.has(c)&&v!=="NULL")return quote(namespaced(unquote(v),r.owner,c==="external_txn_id"?64:128));
      if((c==="evidence_json"||c==="assumptions_json")&&v.endsWith("::jsonb")){
        const raw=unquote(v.slice(0,-7));return quote(JSON.stringify(rewriteJson(JSON.parse(raw),r.owner)))+"::jsonb";
      }
      return v;
    });
    plans[r.owner].push(mapSql("WITH inserted AS (INSERT INTO public."+r.table+" ("+r.cols.join(", ")+") VALUES ("+vals.join(", ")+") RETURNING id) INSERT INTO payday_seed_ids SELECT "+quote(r.key)+", id FROM inserted;"));
    available.add(r.key);
  }
  // 가입 한도 집계가 SG<양수 내부 ID>- 은행 원천에 의존하므로 모든 계좌의 owner/키 규칙을 확인한다.
  for(const p of personas){
    const accounts=rows.filter(r=>r.owner===p&&r.table==="bank_account");
    assert(accounts.length>0,"missing bank account");
    for(const row of accounts){
      assert(row.vals[row.cols.indexOf("user_id")]==="(SELECT id FROM payday_seed_ids WHERE k='"+p+"')","invalid bank owner");
      const key=unquote(row.vals[row.cols.indexOf("source_account_key")]);
      assert(plans[p].some(s=>s.includes("INSERT INTO public.bank_account ")&&s.includes(quote(namespaced(key,p)))),"missing namespaced bank key");
    }
  }
  const catalog={version:seed.metadata.datasetVersion,date,sourceAsOf:asOf,approved,master,plans};
  if(dailyMaster)assert(rollingTerms.size===4&&[...benefitCounts.values()].reduce((a,b)=>a+b,0)===4,"rolling master cardinality");
  if(!prepareRollingMaster)return catalog;
  // One transaction, one existing review DB, no updates/deletes and no customer writes.
  // Exact reselect after ON CONFLICT rejects a same-version value mismatch.
  // The count additionally rejects unexpected benefit rows on an otherwise matching term.
  const check=[
    "(SELECT count(*) FROM pg_temp.signup_seed_ids) <> "+master.length,
    ...[...benefitCounts].map(([key,count])=>"(SELECT count(*) FROM public.savings_benefit WHERE terms_id=(SELECT id FROM pg_temp.signup_seed_ids WHERE k="+quote(key)+")) <> "+count)
  ].join(" OR ");
  const masterSql=[
    "-- #167 immutable synthetic masters, isolated review only; never use as DEV SQL.",
    "\\set ON_ERROR_STOP on",
    "BEGIN;",
    "SET LOCAL standard_conforming_strings = on;",
    "SET LOCAL lock_timeout = '5s';",
    "SET LOCAL statement_timeout = '60s';",
    "DO $guard$ BEGIN IF current_database() <> 'payday_seed_review' OR current_setting('server_version_num')::int / 10000 <> 17 THEN RAISE EXCEPTION 'isolated PostgreSQL 17 review database required'; END IF; END $guard$;",
    "SELECT pg_advisory_xact_lock(149, 1);",
    "LOCK TABLE public.product_terms, public.savings_benefit IN SHARE ROW EXCLUSIVE MODE;",
    "CREATE TEMP TABLE signup_seed_ids (k text PRIMARY KEY, id bigint NOT NULL) ON COMMIT DROP;",
    ...reviewSteps,
    "DO $guard$ BEGIN IF "+check+" THEN RAISE EXCEPTION 'rolling master exact match failed'; END IF; END $guard$;",
    "COMMIT;",
    ""
  ].join("\n");
  return {catalog,masterSql};
}

function main(){
  const [jsonPath, sqlPath, output, approval, ...rest] = process.argv.slice(2);
  if (!jsonPath || !sqlPath || !output || !['--review','--approved'].includes(approval) || rest.length) throw Error('Usage: node scripts/project_signup_templates.mjs <dated customer_seed.json> <dated seed_customers.sql> <output> --review|--approved');
  const catalog = compile(fs.readFileSync(sqlPath,'utf8'), JSON.parse(fs.readFileSync(jsonPath,'utf8')), approval === '--approved');
  fs.writeFileSync(output, JSON.stringify(catalog,null,2)+'\n',{flag:'wx'});
}
if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url))main();
