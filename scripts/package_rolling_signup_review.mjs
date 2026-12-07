// #167: hash-pinned immutable REVIEW pack. Approval is a separate reviewed release.
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import {gzipSync} from "node:zlib";
import {projectRolling,loadInputs,ROLLING_FIRST,ROLLING_LAST} from "./project_demo_date_v21.mjs";
import {compile} from "./project_signup_templates.mjs";

const [dir,...rest]=process.argv.slice(2);
if(!dir||rest.length)throw Error("Usage: node scripts/package_rolling_signup_review.mjs NEW_DIRECTORY");
const {base,sql,expected,proposed,holidays}=loadInputs();
fs.mkdirSync(dir);
const sha256={};
let totalBytes=0;
for(let ms=Date.parse(ROLLING_FIRST+"T00:00:00Z");ms<=Date.parse(ROLLING_LAST+"T00:00:00Z");ms+=86400000){
  const date=new Date(ms).toISOString().slice(0,10);
  const v=projectRolling(base,sql,expected,proposed,date,holidays);
  const catalog=compile(v.sql,v.seed,false);
  const raw=Buffer.from(JSON.stringify(catalog),"utf8");
  const compressed=gzipSync(raw,{level:9});
  if(raw.length>2*1024*1024||compressed.length>512*1024)throw Error("catalog size limit "+date);
  sha256[date]=crypto.createHash("sha256").update(compressed).digest("hex");
  fs.writeFileSync(path.join(dir,date+".json.gz"),compressed,{flag:"wx"});
  totalBytes+=compressed.length;
}
const manifest={format:1,generator:"rolling-v1",approved:false,sha256};
fs.writeFileSync(path.join(dir,"manifest.json"),JSON.stringify(manifest,null,2)+"\n",{flag:"wx"});
console.log(JSON.stringify({status:"REVIEW_ONLY",dates:Object.keys(sha256).length,totalBytes}));
