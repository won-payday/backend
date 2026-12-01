// Optional documentation-only generator. Requires Node.js; no application dependencies.
// Never executes SQL. Run from any directory.
// node docs/erd/v2.1/render_reference.mjs --check
// node docs/erd/v2.1/render_reference.mjs --write
import {readFileSync,writeFileSync} from "node:fs";
function renderSchema(model) {
  const deferred=new Set(["allocation_plan.confirmed_run_id","allocation_plan.selected_candidate_id"]);
  const statements=[];
  for(const [table,d] of Object.entries(model)){
    statements.push("-- "+d.description,`CREATE TABLE ${table} (\n${d.columns.map(c=>`    ${c.name} ${c.sql}`).join(",\n")}\n);`,"");
  }
  const all=Object.entries(model).flatMap(([table,d])=>d.constraints.map(q=>({table,q})));
  const regular=all.filter(x=>!x.q.startsWith("FOREIGN KEY"));
  const composite=all.filter(x=>x.q.startsWith("FOREIGN KEY"));
  const singles=Object.entries(model).flatMap(([table,d])=>d.columns.filter(c=>c.references&&!deferred.has(table+"."+c.name)).map(c=>`ALTER TABLE ${table} ADD FOREIGN KEY (${c.name}) REFERENCES ${c.references}(id);`));
  const indexes=Object.values(model).flatMap(d=>d.indexes??[]);
  return ["-- Payday ERD v2.1 REVIEW CANDIDATE | 2026-12-01 review correction | PostgreSQL 17","-- Reference only: empty isolated DB. Not migration. DO NOT run on DEV/PRD.","BEGIN;",...statements,"-- Keys and checks first: referenced UNIQUE keys must exist before composite FKs.",...regular.map(x=>`ALTER TABLE ${x.table} ADD ${x.q};`),"","-- Foreign keys: deferred composite FK alone enforces plan ownership for confirmed_run_id / selected_candidate_id.",...singles,...composite.map(x=>`ALTER TABLE ${x.table} ADD ${x.q};`),"","-- Indexes",...indexes,"COMMIT;",""].join("\n");
}
function checkDictionary(model, text){
  const sections=[...text.matchAll(/^### `([a-z_]+)` · P[01]$/gm)];
  if(sections.length!==Object.keys(model).length||new Set(sections.map(x=>x[1])).size!==sections.length)throw Error("duplicate or missing table section");
  for(let i=0;i<sections.length;i++){
    const table=sections[i][1],d=model[table];
    if(!d)throw Error("unexpected table "+table);
    const block=text.slice(sections[i].index,sections[i+1]?.index??text.length);
    const cols=[...block.matchAll(/^\| `([a-z_]+)` \| `/gm)].map(x=>x[1]);
    if(JSON.stringify(cols)!==JSON.stringify(d.columns.map(c=>c.name)))throw Error("column order mismatch "+table);
    for(const q of d.constraints)if(!block.includes("- `"+q+"`"))throw Error("constraint missing "+table+": "+q);
    for(const q of d.indexes??[])if(!block.includes("- `"+q+"`"))throw Error("index missing "+table+": "+q);
  }
}
const here=path=>new URL(path,import.meta.url);
const model=JSON.parse(readFileSync(here("schema_model.json"),"utf8"));
const result=renderSchema(model);
const mode=process.argv[2]??"--check";
if(mode==="--write")writeFileSync(here("schema.sql"),result,"utf8");
else if(mode==="--check"){
  if(readFileSync(here("schema.sql"),"utf8")!==result)throw Error("schema.sql differs from model; review --write diff");
  checkDictionary(model,readFileSync(here("DATA_DICTIONARY.md"),"utf8"));
  console.log("Reference SQL and dictionary structure match model (not a PostgreSQL execution test).");
}else throw Error("Use --check or --write");
