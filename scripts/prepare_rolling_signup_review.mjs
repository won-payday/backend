// #167: only the repository's hash-pinned synthetic source can generate these review SQL files.
import fs from "node:fs";
import path from "node:path";
import {projectRolling,loadInputs} from "./project_demo_date_v21.mjs";
import {compile} from "./project_signup_templates.mjs";

const [date,dir,...rest]=process.argv.slice(2);
if(!date||!dir||rest.length)throw Error("Usage: node scripts/prepare_rolling_signup_review.mjs YYYY-MM-DD NEW_DIRECTORY");
const {base,sql,expected,proposed,holidays}=loadInputs();
const projected=projectRolling(base,sql,expected,proposed,date,holidays);
const {catalog,masterSql}=compile(projected.sql,projected.seed,false,true);
fs.mkdirSync(dir);
fs.writeFileSync(path.join(dir,"catalog.json"),JSON.stringify(catalog,null,2)+"\n",{flag:"wx"});
fs.writeFileSync(path.join(dir,"master_review.sql"),masterSql,{flag:"wx"});
fs.writeFileSync(path.join(dir,"verification.json"),JSON.stringify(projected.report,null,2)+"\n",{flag:"wx"});
