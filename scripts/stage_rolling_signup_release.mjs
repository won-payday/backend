// #149: stage a previously reviewed pack, without enabling signup or writing to a DB.
import fs from "node:fs";
import path from "node:path";
import os from "node:os";
import crypto from "node:crypto";
import {gunzipSync} from "node:zlib";
import {spawnSync} from "node:child_process";
import {fileURLToPath} from "node:url";
import {verifyPack} from "./verify_rolling_signup_pack.mjs";

const root=path.resolve(path.dirname(fileURLToPath(import.meta.url)),"..");
const [artifactDir,mode,approvedDigest,approvalRef,...rest]=process.argv.slice(2);
const assert=(ok,message)=>{if(!ok)throw Error(message);};
assert(artifactDir&&!rest.length&&(
  mode==="--check"&&approvedDigest===undefined&&approvalRef===undefined||
  mode==="--stage"&&/^[a-f0-9]{64}$/.test(approvedDigest||"")&&
    /^https:\/\/github\.com\/won-payday\/backend\/issues\/149(?:#issuecomment-\d+)?$/.test(approvalRef||"")
),"Usage: node scripts/stage_rolling_signup_release.mjs EXTRACTED_ARTIFACT --check | EXTRACTED_ARTIFACT --stage APPROVED_REVIEW_MANIFEST_SHA256 APPROVAL_ISSUE_URL");
const source=path.resolve(artifactDir,"rolling-pack");
const evidencePath=path.resolve(artifactDir,"rolling-review-evidence.json");
const stat=fs.lstatSync(evidencePath);
assert(stat.isFile()&&stat.size>0&&stat.size<=65536,"invalid CI evidence file");
const evidence=JSON.parse(fs.readFileSync(evidencePath,"utf8"));
const review=verifyPack(source);
const digest=review.manifestSha256;
assert(evidence.approved===false&&evidence.status==="REVIEW_ONLY"&&
  /^[a-f0-9]{40}$/.test(evidence.headSha)&&/^[a-f0-9]{40}$/.test(evidence.checkedOutSha)&&
  /^\d+$/.test(evidence.runId)&&/^\d+$/.test(evidence.runAttempt)&&
  evidence.manifestSha256===digest&&evidence.dates===358&&evidence.staticScenarios===1790&&
  evidence.syntheticCommittedExecution==="PASS","CI evidence mismatch");
const coverage=new Set();
assert(Array.isArray(evidence.postgresFinanceCases)&&evidence.postgresFinanceCases.length===20,"missing finance evidence");
for(const line of evidence.postgresFinanceCases){
  const match=/^ROLLING_FINANCE date=(2026-12-08|2026-12-31|2027-02-09|2027-02-28) persona=(P0[1-5]) salary=\d+ cap=\d+ mandatory=\d+ surplus=\d+ PASS$/.exec(line);
  assert(match,"invalid finance evidence");coverage.add(match[1]+"/"+match[2]);
}
assert(coverage.size===20,"duplicate finance evidence");
if(mode==="--stage")assert(approvedDigest===digest,"approval digest does not match review evidence");
const temp=fs.mkdtempSync(path.join(os.tmpdir(),"payday-rolling-release-"));
try {
  const regenerated=path.join(temp,"regenerated");
  const result=spawnSync(process.execPath,["scripts/package_rolling_signup_review.mjs",regenerated],{cwd:root,stdio:"inherit"});
  assert(result.status===0,"current source regeneration failed");
  verifyPack(regenerated);
  const manifest=JSON.parse(fs.readFileSync(path.join(source,"manifest.json"),"utf8"));
  for(const date of Object.keys(manifest.sha256)){
    const filename=date+".json.gz";
    const raw=dir=>gunzipSync(fs.readFileSync(path.join(dir,filename)),{maxOutputLength:2*1024*1024});
    assert(raw(source).equals(raw(regenerated)),"review artifact differs from current source: "+date);
  }
  console.log(JSON.stringify({status:"REVIEW_CONTENT_MATCH",approved:false,manifestSha256:digest,
    runId:evidence.runId,runAttempt:evidence.runAttempt,headSha:evidence.headSha,dates:358,financeCases:20}));
  if(mode==="--check")returnWithoutStaging();
  else {
    // Explicit human approval remains a separate team process. A matching digest and
    // issue URL do not authenticate team consent; only run this mode after it is recorded.
    const parent=path.join(root,"src/main/resources/mock/signup");
    assert(fs.lstatSync(parent).isDirectory(),"signup resource root missing");
    const destination=path.join(parent,"rolling");
    assert(!fs.existsSync(destination),"rolling directory already exists; refusing overwrite");
    const staged=fs.mkdtempSync(path.join(parent,".rolling-stage-"));
    try {
      for(const filename of fs.readdirSync(source)){
        if(filename!=="manifest.json")fs.copyFileSync(path.join(source,filename),path.join(staged,filename),fs.constants.COPYFILE_EXCL);
      }
      fs.writeFileSync(path.join(staged,"manifest.json"),JSON.stringify({...manifest,approved:true},null,2)+"\n",{flag:"wx"});
      const release=verifyPack(staged,true,regenerated);
      assert(!fs.existsSync(destination),"rolling destination appeared");
      fs.renameSync(staged,destination);
      console.log(JSON.stringify({...release,status:"STAGED_NOT_COMMITTED",reviewManifestSha256:digest,approvalRef}));
    }finally{fs.rmSync(staged,{recursive:true,force:true});}
  }
}finally{fs.rmSync(temp,{recursive:true,force:true});}
function returnWithoutStaging(){console.log("Check only: no release resources or approval flags changed.");}
