// Admin only. All state transitions are checked again by Studio.
(()=>{
 let catalog, line, live, parsed, dirty=false;
 const sampleDoc={openapi:'3.0.3',info:{title:'海外仓',version:'2'},paths:{
  '/inventory':{get:{operationId:'stock_basic',summary:'查询旧版可售库存',responses:{200:{description:'库存'}}}},
  '/inventory/v2':{get:{operationId:'stock_next',summary:'新版库存查询',responses:{200:{description:'库存'}}}},
  '/orders':{post:{operationId:'create_order',responses:{200:{description:'写操作'}}}}
 }};
 const scope={approval:'需申请',warehouse:'仓储岗',lin:'沙特运营',mei:'卡塔尔运营',both:'全部测试账号'};
 const value=id=>el(id).value.trim();
 const set=(id,v)=>el(id).value=v;
 function clearDoc(){
  parsed=null;el('options').replaceChildren();el('skip').textContent='';el('import').disabled=true;
 }
 function selectable(){el('import').disabled=!el('options').querySelector(':checked')}
 el('documentText').oninput=clearDoc;
 el('file').onchange=async()=>{
  clearDoc();const f=el('file').files[0];if(!f)return;
  if(f.size>500000)return notice('文件过大，仅支持 500 KB 以内的 JSON');
  set('documentText',await f.text());
 };
 action('example',()=>{clearDoc();set('documentText',JSON.stringify(sampleDoc,null,2))});
 action('inspect',async()=>{
  clearDoc();
  try{parsed=JSON.parse(value('documentText'))}catch{throw Error('请检查文档是否为有效 JSON')}
  const v=await api('import',{document:parsed,selected:[]});
  el('skip').textContent=v.drafts.length+' 条可导入 · 跳过 '+v.skipped+' 条';
  for(const t of v.drafts){
   const box=node('input');box.type='checkbox';box.value=t.source;box.onchange=selectable;
   const label=node('label');label.append(box,' GET '+t.source+' → '+t.name,node('span',t.description+' · 需申请'));
   el('options').append(label);
  }
 });
 action('import',async()=>{
  const selected=[...el('options').querySelectorAll(':checked')].map(b=>b.value);
  if(!parsed||!selected.length)throw Error('请重新解析并选择接口');
  const v=await api('import',{document:parsed,selected});
  clearDoc();screen();await refresh(v.drafts[0].name);notice('已创建 '+v.drafts.length+' 个草稿，逐个试调后方可发布。',true);
 });
 action('suggest',async()=>{
  const {draft:t,mode}=await api('assist',{goal:value('goal'),mode:value('mode')});
  screen();defaults();el('tools').selectedIndex=-1;select();
  for(const k of ['source','name','description','siteKey','skuKey','audience'])set(k,t[k]);
  for(const k of ['sellable','asOf'])set(k,t.fields[k]);
  notice((mode==='rules'?'本地规则':'模型')+'建议已填入，尚未保存。请检查用途、数量字段及开放范围。',true);
 });
 action('create',async()=>{
  catalog=await api('catalog');clearDoc();
  panel('factory','create','工具生产','把只读接口转换为待审核草稿。导入、复制和生成建议都不会发布工具。');
  el('copyFrom').replaceChildren(...Object.keys(catalog.tools).map(k=>new Option(k,k)));
  el('copyTool').disabled=!el('copyFrom').value;
 });
 action('copyTool',async()=>{
  const name=value('copyFrom'),target=value('copyTo');
  await api('lifecycle',{action:'copy',name,revision:catalog.tracks[name].revision,target});
  screen();await refresh(target);notice('已复制为需申请的草稿。',true);
 });
 function proposed(){
  const {name,audience}=live;
  return {name,audience,source:value('nextSource'),description:value('nextDescription'),
   siteKey:value('nextSite'),skuKey:value('nextSku'),fields:{...live.fields,sellable:value('nextQty'),asOf:value('nextTime')}};
 }
 function diff(){
  const past=Number(value('past')), comparing=!dirty&&!line.candidate&&past;
  const t=comparing?line.history[past-1]:proposed();
  el('compareTag').textContent=comparing?'历史 v'+past:dirty?'未保存':line.candidate?'候选':'待编辑';
  const body=el('diff');body.replaceChildren();
  function row(label,a,b){
   const r=node('tr');r.append(node('td',label),node('td',a),node('td',b,a!==b?'warn':''));
   body.append(r);
  }
  const raw=t=>t.source.endsWith('v2')?'availableQty':'sellable';
  row('接口',live.source,t.source);row('原始数量',raw(live),raw(t));
  row('输入',live.siteKey+' / '+live.skuKey,t.siteKey+' / '+t.skuKey);
  for(const k of new Set([...Object.keys(live.fields),...Object.keys(t.fields)]))
   row('输出 · '+k,live.fields[k]||'—',t.fields[k]||'—');
  row('开放范围',scope[live.audience],scope[t.audience]);row('用途',live.description,t.description);
  const other=Object.values(catalog.tools).filter(x=>x.source===live.source&&x.status==='LIVE');
  el('impactSource').textContent=live.source+' · '+raw(live)+' 的线上工具：'+other.map(x=>x.name).join('、');
  const list=el('consumers');list.replaceChildren();
  for(const tool of other)for(const d of catalog.tracks[tool.name].uses){
   const self=tool.name===live.name;
   const missing=d.field!=='*'&&!Object.values(self?t.fields:tool.fields).includes(d.field);
   const compatible=self && !missing && live.siteKey===t.siteKey && live.skuKey===t.skuKey &&
    Object.entries(live.fields).every(([k,v])=>t.fields[k]===v);
   const r=node('div','','row entry');
   r.append(node('strong',d.name),node('span',d.kind+' · '+d.owner+' · '+tool.name+'.'+d.field,'muted'),
    node('span',missing?'字段缺失':compatible?'字段兼容':self?'请复核':'同源','pill '+(missing?'warn':compatible?'good':'')));
   if(self){
    const btn=node('button','移除','quiet push');
    action(btn,()=>move('unlink',{consumer:d.name,owner:d.owner,kind:d.kind,field:d.field}));r.append(btn);
   }
   list.append(r);
  }
  for(const m of catalog.materials||[]){
   if(m.tool!==live.name)continue;
   const r=node('div','','row entry');
   r.append(node('strong',m.id),node('span',m.kind+' · 绑定 v'+m.pin,'muted'),
    node('span',m.pin===line.history.length?'升级后需重新发布':'版本已变化','pill warn'));
   list.append(r);
  }
  if(!list.childElementCount)list.append(node('p','暂无已登记依赖。'));
  el('testCandidate').disabled=dirty||!line.candidate||!!line.pilot;
  el('pilot').disabled=el('release').disabled=dirty||line.candidate?.status!=='TESTED';
  el('pilot').disabled||=!!line.pilot;
  el('rollback').disabled=!comparing;
 }
 function draw(){
  const name=value('versionTool');el('versionBody').hidden=!name;
  el('probe').hidden=true;dirty=false;
  if(!name){el('liveTag').textContent='暂无已发布工具';el('stageTag').textContent='';return}
  live=catalog.tools[name];line=catalog.tracks[name];const t=line.candidate||live;
  el('liveTag').textContent='线上 v'+line.history.length;
  el('stageTag').textContent=line.pilot?'试用中 · '+line.pilot:line.candidate?phases[t.status]:'暂无候选';
  for(const [id,v] of Object.entries({nextSource:t.source,nextDescription:t.description,nextSite:t.siteKey,nextSku:t.skuKey,
    nextQty:t.fields.sellable,nextTime:t.fields.asOf,sampleSku:line.sample.sku,expected:line.sample.expected}))set(id,v);
  el('depField').replaceChildren(...['*',...Object.values(live.fields)].map(k=>new Option(k,k)));
  el('past').replaceChildren(...line.history.slice(0,-1).map((x,i)=>new Option('v'+(i+1),i+1)).reverse());
  if(line.history.length<2)el('past').add(new Option('暂无旧版',''));
  el('stopPilot').disabled=!line.pilot;el('discard').disabled=!line.candidate;
  for(const x of document.querySelectorAll('#revisionForm input,#revisionForm select,#stage,#sample,#upgrade,#compatible'))x.disabled=!!line.pilot;
  diff();
 }
 async function loadVersions(name){
  catalog=await api('catalog');
  panel('versions','change','版本管理','先保存候选并回归试调，再选择试用或全量发布。未发布的编辑不会改变线上调用。');
  const list=Object.values(catalog.tools).filter(t=>t.status==='LIVE');
  el('versionTool').replaceChildren(...list.map(t=>new Option(t.name,t.name)));
  if(list.some(t=>t.name===name))set('versionTool',name);
  draw();
 }
 async function move(op,data={}){
  const name=live.name;
  const v=await api('lifecycle',{action:op,name,revision:line.revision,...data});
  await loadVersions(name);
  if(v.probe.data){
   el('probe').hidden=false;
   el('probe').textContent='GET '+v.probe.source+' · 回归通过\n'+JSON.stringify(v.probe.data,null,2);
  }
  notice(({stage:'已保存候选，不影响线上。',test:'回归通过，可开始试用。',release:'已全量发布，请客户端刷新目录。',
   rollback:'已验证旧接口并回退，保留当前授权。',pilot:'已开始指定账号试用。',stop:'已停止试用。',discard:'已丢弃候选。',
   sample:'已保存回归样例。',link:'已登记依赖。',unlink:'已移除依赖。'})[op],true);
 }
 document.addEventListener('studio-idle',()=>{
  if(!el('factory').hidden)selectable();
  if(el('versions').hidden||el('versionBody').hidden||!line)return;
  el('stopPilot').disabled=!line.pilot;el('discard').disabled=!line.candidate;
  diff();
 });
 action('change',()=>loadVersions(value('tools')));action('reload',()=>loadVersions(value('versionTool')));
 el('versionTool').onchange=draw;el('past').onchange=diff;
 el('revisionForm').oninput=()=>{dirty=true;diff()};
 action('compatible',()=>{
  set('nextSource','/inventory/v2');set('nextQty',live.fields.sellable);set('nextTime',live.fields.asOf);
  set('nextSite',live.siteKey);set('nextSku',live.skuKey);dirty=true;diff();
 });
 action('upgrade',()=>{set('nextSource','/inventory/v2');set('nextQty','units');dirty=true;diff()});
 action('stage',()=>move('stage',{tool:proposed()}));
 action('testCandidate',()=>move('test'));
 action('sample',()=>move('sample',{sku:value('sampleSku'),expected:el('expected').valueAsNumber}));
 action('pilot',()=>move('pilot',{user:value('pilotUser')}));
 action('stopPilot',()=>move('stop'));
 action('release',()=>move('release'));
 action('discard',()=>move('discard'));
 action('rollback',()=>move('rollback',{version:Number(value('past'))}));
 action('linkUse',()=>move('link',{kind:value('kind'),consumer:value('consumer'),owner:value('steward'),field:value('depField')}));
})();
