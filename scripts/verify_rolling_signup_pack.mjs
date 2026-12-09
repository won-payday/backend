// #167: review artifact / release classpath integrity. Never grants approval or writes data.
import fs from "node:fs";
import path from "node:path";
import crypto from "node:crypto";
import {gunzipSync} from "node:zlib";
import {fileURLToPath} from "node:url";
import {ROLLING_FIRST,ROLLING_LAST} from "./project_demo_date_v21.mjs";

const DATES=[];
for(let ms=Date.parse(ROLLING_FIRST+"T00:00:00Z");ms<=Date.parse(ROLLING_LAST+"T00:00:00Z");ms+=86400000)
  DATES.push(new Date(ms).toISOString().slice(0,10));
const PERSONAS=["P01","P02","P03","P04","P05"];
const check=(ok,message)=>{if(!ok)throw Error(message);};
const sha=bytes=>crypto.createHash("sha256").update(bytes).digest("hex");
const sameKeys=(object,keys)=>object!==null&&typeof object==="object"&&!Array.isArray(object)
  &&Object.keys(object).length===keys.length&&keys.every(key=>Object.hasOwn(object,key));

function readBounded(file,max,label) {
  const stat=fs.lstatSync(file);
  check(stat.isFile()&&stat.size>0&&stat.size<=max,"invalid file size/type: "+label);
  return fs.readFileSync(file);
}
function json(raw,label) {
  try{return JSON.parse(raw.toString("utf8"));}
  catch{throw Error("invalid JSON: "+label);}
}
function manifest(dir,approved) {
  check(fs.lstatSync(dir).isDirectory(),"pack must be a real directory");
  const expected=new Set(["manifest.json",...DATES.map(date=>date+".json.gz")]);
  const files=fs.readdirSync(dir,{withFileTypes:true});
  check(files.length===expected.size&&files.every(file=>file.isFile()&&expected.has(file.name)),
    "pack file set mismatch");
  const bytes=readBounded(path.join(dir,"manifest.json"),128*1024,"manifest");
  const data=json(bytes,"manifest");
  check(sameKeys(data,["format","generator","approved","sha256"])&&data.format===1
    &&data.generator==="rolling-v1"&&data.approved===approved,"manifest format/approval mismatch");
  check(sameKeys(data.sha256,DATES)&&DATES.every(date=>typeof data.sha256[date]==="string"
    &&/^[a-f0-9]{64}$/.test(data.sha256[date])),"manifest date/hash mismatch");
  return {data,digest:sha(bytes)};
}
function catalog(dir,date,manifestData) {
  const compressed=readBounded(path.join(dir,date+".json.gz"),512*1024,date);
  check(sha(compressed)===manifestData.sha256[date],"catalog digest mismatch: "+date);
  let raw;
  try{raw=gunzipSync(compressed,{maxOutputLength:2*1024*1024});}
  catch{throw Error("invalid catalog gzip/size: "+date);}
  const c=json(raw,date);
  check(sameKeys(c,["version","date","sourceAsOf","approved","master","plans"])
    &&c.approved===false&&c.version==="rolling-signup-review-"+date&&c.date===date
    &&c.sourceAsOf===date+"T00:00:00+09:00"&&Array.isArray(c.master)&&c.master.length>0
    &&sameKeys(c.plans,PERSONAS)&&PERSONAS.every(p=>Array.isArray(c.plans[p])&&c.plans[p].length>0),
    "catalog contract mismatch: "+date);
  return raw;
}

// The reference must be generated from the hash-pinned repository source in this run.
// A release's manifest flag is the only approval-layer difference; catalog bytes stay review-only.
// Compression can differ across zlib builds, so compare the full decompressed bytes as well
// as independently checking each compressed file against its own manifest.
export function verifyPack(dir,approved=false,referenceDir=null) {
  check(typeof approved==="boolean"&&(approved?typeof referenceDir==="string":referenceDir===null),
    "release verification requires regenerated review reference");
  const m=manifest(dir,approved);
  const reference=approved?manifest(referenceDir,false):null;
  for(const date of DATES) {
    const raw=catalog(dir,date,m.data);
    if(reference)check(raw.equals(catalog(referenceDir,date,reference.data)),
      "release differs from regenerated reviewed source: "+date);
  }
  return {status:approved?"RELEASE_CONTENT_MATCH":"REVIEW_ONLY",approved,
    dates:DATES.length,scenarios:DATES.length*PERSONAS.length,manifestSha256:m.digest};
}

if(process.argv[1]&&path.resolve(process.argv[1])===fileURLToPath(import.meta.url)){
  const [dir,mode,referenceDir,...rest]=process.argv.slice(2);
  check(dir&&!rest.length&&(mode==="--review"?referenceDir===undefined:mode==="--release"&&referenceDir),
    "Usage: node scripts/verify_rolling_signup_pack.mjs DIRECTORY --review | DIRECTORY --release REGENERATED_REVIEW_DIRECTORY");
  console.log(JSON.stringify(verifyPack(dir,mode==="--release",referenceDir??null)));
}
