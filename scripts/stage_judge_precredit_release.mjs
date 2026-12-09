// Explicit human-approved digest staging. Never use review output as approval by itself.
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import os from "node:os";
import {fileURLToPath} from "node:url";
import {execFileSync} from "node:child_process";

const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const [date,p01,p02,p03,p04,d01,d02,d03,d04,...rest]=process.argv.slice(2);
const personas=["P01","P02","P03","P04"];
const inputs=[["P01",p01,d01,["--student-p01"]],["P02",p02,d02,[]],["P03",p03,d03,["--judge-p03"]],["P04",p04,d04,["--judge-p04"]]];
if(!/^\d{4}-\d{2}-\d{2}$/.test(date??"")||rest.length
  ||!inputs.every(([,dir,d])=>dir&&/^[a-f0-9]{64}$/.test(d??"")))
  throw Error("Usage: node scripts/stage_judge_precredit_release.mjs DATE P01_DIR P02_DIR P03_DIR P04_DIR APPROVED_P01_SHA256 APPROVED_P02_SHA256 APPROVED_P03_SHA256 APPROVED_P04_SHA256");
const target=path.join(root,"src/main/resources/mock/signup/judge-precredit");
if(fs.existsSync(target))throw Error("Existing judge pack: do not overwrite");
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),"judge-precredit-review-"));
const digest=raw=>crypto.createHash("sha256").update(raw).digest("hex");
try {
  const output=new Map();
  for(const [persona,dir,approved,args] of inputs){
    const file=path.join(dir,"catalog.json");
    if(!fs.lstatSync(file).isFile()||fs.statSync(file).size>2*1024*1024)throw Error("Invalid catalog file");
    const raw=fs.readFileSync(file),report=JSON.parse(fs.readFileSync(path.join(dir,"verification.json"),"utf8"));
    if(digest(raw)!==approved||fs.readFileSync(path.join(dir,"catalog.sha256"),"utf8").trim()!==approved
      ||report.status!=="REVIEW_ONLY"||report.approved!==false||report.date!==date||report.persona!==persona
      ||report.catalogSha256!==approved)throw Error("Approved review digest mismatch");
    const generated=path.join(tmp,persona);
    execFileSync(process.execPath,[path.join(root,"scripts/prepare_demo_precredit_catalog.mjs"),date,generated,
      ...args,...(date==="2026-12-10"?["--qr-early"]:[])],{cwd:root,stdio:"inherit"});
    if(!raw.equals(fs.readFileSync(path.join(generated,"catalog.json"))))throw Error("Current source differs from approved review");
    output.set(persona,raw);
  }
  const staged=path.join(tmp,"staged");
  fs.mkdirSync(staged);
  for(const [persona,raw] of output)fs.writeFileSync(path.join(staged,persona+".json"),raw,{flag:"wx"});
  fs.writeFileSync(path.join(staged,"manifest.json"),JSON.stringify({format:1,date,approved:true,sha256:{P01:d01,P02:d02,P03:d03,P04:d04}},null,2)+"\n",{flag:"wx"});
  // Destination must not exist; copy exclusively. No automatic Git commit or deployment.
  fs.mkdirSync(target);
  try {
    for(const file of [...personas.map(p=>p+".json"),"manifest.json"])
      fs.copyFileSync(path.join(staged,file),path.join(target,file),fs.constants.COPYFILE_EXCL);
  } catch(error) {
    fs.rmSync(target,{recursive:true,force:true});throw error;
  }
  console.log(JSON.stringify({status:"STAGED_FOR_REVIEW",date,personas}));
} finally {
  fs.rmSync(tmp,{recursive:true,force:true});
}
