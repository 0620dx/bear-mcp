// One short-lived Browser-Agent session per call. No inherited profile or arbitrary script.
import {mkdtemp, rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {pathToFileURL} from 'node:url';
import {randomUUID} from 'node:crypto';
import assert from 'node:assert/strict';

let message='';
for await(const chunk of process.stdin)message+=chunk;
const {url,recording,paths}=JSON.parse(message);
assert(/^http:\/\/127\.0\.0\.1:\d{4,5}\/[a-zA-Z0-9_/-]+$/.test(url));
const root=await mkdtemp(join(tmpdir(),'bear-replay-'));
Object.assign(process.env,{DATA_DIR:root,SESSION_ID:randomUUID(),STEP_TIMEOUT_MS:'4500'});
const load=file=>import(pathToFileURL(join(process.argv[2],'src',file)).href);
let engine;
try {
  engine=await load('engine.js');
  const {saveWorkflow}=await load('store.js'), {listValues}=await load('field-values.js');
  const steps=recording.steps.map(({kind,selector,label})=>{
    assert(['click','extract'].includes(kind));
    const target=kind==='click'?{selector}:{selector,selectorType:'xpath',label};
    return {url,kind,target};
  });
  await saveWorkflow({id:recording.id,name:'Bear · reviewed read',startUrl:url,endUrl:url,
    status:'recorded',replaySafety:'read_only',steps});
  await engine.launchBrowser(null,true,url);
  const context=engine.controlledPage().context();
  // Only one approved, static HTML document. Disable scripts, remote assets and redirects.
  const response=await fetch(url,{redirect:'error',signal:AbortSignal.timeout(4000)});
  assert(response.ok && response.headers.get('content-type')?.startsWith('text/html'));
  const page=await response.text();
  assert(page.length<=524288);
  await context.route('**/*',route=>{
    const r=route.request();
    return r.method()==='GET'&&r.url()===url&&!r.redirectedFrom()&&r.resourceType()==='document'
      ?route.fulfill({status:200,contentType:'text/html; charset=utf-8',body:page,
        headers:{'Content-Security-Policy':"default-src 'none'; form-action 'none'; base-uri 'none'"}})
      :route.abort();
  });
  const run=await engine.replayWorkflow(recording.id,false);
  assert(run.ok && run.finalUrl===url && run.steps.length===steps.length);
  const rows=(await listValues()).filter(v=>v.source==='replay'&&v.workflowId===recording.id&&v.runId===run.id);
  const output={runId:run.id};
  let index=0;
  for(const [i,step] of steps.entries()){
    if(step.kind!=='extract')continue;
    const matches=rows.filter(v=>v.step===i+1 && v.label===step.target.label);
    assert(matches.length===1&&matches[0].values.length===1);
    const text=matches[0].values[0];
    assert(typeof text==='string' && text.trim() && text.length<=256);
    output[paths[index++]]=text;
  }
  assert(index===paths.length && rows.length===index);
  process.stdout.write(JSON.stringify(output));
} finally {
  try {await engine?.closeBrowser()}
  finally {await rm(root,{recursive:true,force:true,maxRetries:3})}
}
