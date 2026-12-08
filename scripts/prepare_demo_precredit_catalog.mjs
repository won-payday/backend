// #194/#208: only the pinned, independently reviewed P02 pre-credit projection.
// The output is review-only; operator approval binds the exact SHA-256, not a file name.
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import {fileURLToPath} from "node:url";
import {project,loadInputs} from "./project_demo_date_v21.mjs";
import {compile} from "./project_signup_templates.mjs";
const ROOT=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const [date,dir,...rest]=process.argv.slice(2);
if(!date||!dir||rest.length)throw Error("Usage: node scripts/prepare_demo_precredit_catalog.mjs YYYY-MM-DD NEW_DIRECTORY");
const manifest=JSON.parse(fs.readFileSync(path.join(ROOT,"src/main/resources/mock/payroll/pending-deposits.json"),"utf8"));
if(manifest.version!==1||!Array.isArray(manifest.deposits))throw Error("Invalid pending manifest");
const found=manifest.deposits.filter(p=>p.date===date&&p.persona==="P02"&&p.defaultForDate===true);
if(found.length!==1)throw Error("No approved P02 pre-credit source for date");
const {base,sql,expected,proposed,holidays}=loadInputs();
const projection=project(base,sql,expected,proposed,date,holidays,found[0],null,true);
const catalog=compile(projection.sql,projection.seed,false,false,true);
if(catalog.approved||catalog.version!=="2026-12-demo-date-"+date+"-pre-credit-p02")throw Error("Invalid operator catalog");
const raw=Buffer.from(JSON.stringify(catalog,null,2)+"\n","utf8");
if(raw.length>2*1024*1024)throw Error("catalog size limit");
fs.mkdirSync(dir);
fs.writeFileSync(path.join(dir,"catalog.json"),raw,{flag:"wx"});
const digest=crypto.createHash("sha256").update(raw).digest("hex");
fs.writeFileSync(path.join(dir,"catalog.sha256"),digest+"\n",{flag:"wx"});
fs.writeFileSync(path.join(dir,"verification.json"),JSON.stringify({status:"REVIEW_ONLY",approved:false,date,persona:"P02",catalogSha256:digest,projection:projection.report},null,2)+"\n",{flag:"wx"});
console.log(JSON.stringify({status:"REVIEW_ONLY",date,persona:"P02",catalogSha256:digest}));
