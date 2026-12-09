// Explicit human-approved digest staging. Never use review output as approval by itself.
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import os from "node:os";
import {fileURLToPath} from "node:url";
import {execFileSync} from "node:child_process";

const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const [date,p01,p02,d01,d02,...rest]=process.argv.slice(2);
if(!/^\d{4}-\d{2}-\d{2}$/.test(date??"")||!p01||!p02||rest.length
  ||![d01,d02].every(d=>/^[a-f0-9]{64}$/.test(d??"")))
  throw Error("Usage: node scripts/stage_judge_precredit_release.mjs DATE P01_REVIEW_DIR P02_REVIEW_DIR APPROVED_P01_SHA256 APPROVED_P02_SHA256");
const target=path.join(root,"src/main/resources/mock/signup/judge-precredit");
if(fs.existsSync(target))throw Error("Existing judge pack: do not overwrite");
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"judge-precredit-review-"));
const digest=raw=>crypto.createHash("sha256").update(raw).digest("hex");
try {
  const output=new Map();
  for(const [persona,dir,approved] of [["P01",p01,d01],["P02",p02,d02]]){
    const file=path.join(dir,"catalog.json");
    if(!fs.lstatSync(file).isFile()||fs.statSync(file).size>2*1024*1024)throw Error("Invalid catalog file");
    const raw=fs.readFileSync(file),report=JSON.parse(fs.readFileSync(path.join(dir,"verification.json"),"utf8"));
    if(digest(raw)!==approved||fs.readFileSync(path.join(dir,"catalog.sha256"),"utf8").trim()!==approved
      ||report.status!=="REVIEW_ONLY"||report.approved!==false||report.date!==date||report.persona!==persona
      ||report.catalogSha256!==approved)throw Error("Approved review digest mismatch");
    const generated=path.join(tmp,persona);
    execFileSync(process.execPath,[path.join(root,"scripts/prepare_demo_precredit_catalog.mjs"),date,generated,
      ...(persona==="P01"?["--student-p01"]:[])],{cwd:root,stdio:"inherit"});
    if(!raw.equals(fs.readFileSync(path.join(generated,"catalog.json"))))throw Error("Current source differs from approved review");
    output.set(persona,raw);
  }
  const staged=path.join(tmp,"staged");
  fs.mkdirSync(staged);
  for(const [persona,raw] of output)fs.writeFileSync(path.join(staged,persona+".json"),raw,{flag:"wx"});
  fs.writeFileSync(path.join(staged,"manifest.json"),JSON.stringify({format:1,date,approved:true,sha256:{P01:d01,P02:d02}},null,2)+"\n",{flag:"wx"});
  // Destination must not exist; copy exclusively. No automatic Git commit or deployment.
  fs.mkdirSync(target);
  try {
    for(const file of ["P01.json","P02.json","manifest.json"])
      fs.copyFileSync(path.join(staged,file),path.join(target,file),fs.constants.COPYFILE_EXCL);
  } catch(error) {
    fs.rmSync(target,{recursive:true,force:true});throw error;
  }
  console.log(JSON.stringify({status:"STAGED_FOR_REVIEW",date,personas:["P01","P02"]}));
} finally {
  fs.rmSync(tmp,{recursive:true,force:true});
}
