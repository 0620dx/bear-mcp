(()=>{
 const types={skill:'Skill',prompt:'提示词模板',metric:'指标口径',sop:'操作流程',dictionary:'数据字典'};
 const states={LIVE:'已发布',DRIFT:'工具版本已变',EXPIRED:'已过期',FUTURE:'未生效',OFF:'已撤回',OFFLINE:'工具已停用'};
 Object.assign(words,{ENTRY_UNAVAILABLE:'资源已下架、过期或授权已改变，请刷新。',STALE_ENTRY:'版本已改变，请刷新后再试。',
  INVALID_TEMPLATE:'请填写中英文模板并检查变量名。',INVALID_DATES:'请检查生效和截止日期。',ENTRY_SCOPE:'更换依赖工具或类型请新建资源。',
  ENTRY_EXPIRED:'历史版本已不在有效期，请重新编辑发布。',INVALID_ROWS:'请检查输入格式、重复 SKU 和销量。',INVALID_id:'请用小写字母开头，使用小写英文、数字和单连字符。',
  OUT:'确定缺货',NO_SALES:'七天零销量',NO_SALES_DATA:'缺少销量',IN_STOCK:'有库存',SKU_NOT_FOUND:'SKU 无匹配，库存未知',
  LIBRARY:'资源变更'});
 const text=(id,t)=>el(id).textContent=t;
 const val=id=>el(id).value.trim();
 const set=(id,v)=>el(id).value=v;
 let data,selected,catalog,editing;
 function clear(){
  data=selected=editing=catalog=null;
  for(const id of ['entries','report','entryText','entryTitle','entryMeta','entryOld','entryNew','pastText','entryTool','entryPast'])el(id).replaceChildren();
  for(const id of ['entryView','entryForm','useEntry','addEntry'])el(id).hidden=true;
  for(const id of ['shelfFilter','entryId','entryName','entryBody','entryEn'])set(id,'');
  set('skuBatch','B-100,42\nB-200,7\nUNKNOWN');set('promptSku','B-100');
 }
 document.addEventListener('library-clear',clear);
 function menu(){
  const q=val('shelfFilter').toLowerCase();
  el('entries').replaceChildren();
  for(const row of data.entries){
   const t=row.item;
   if(!(types[t.kind]+t.title+t.id).toLowerCase().includes(q))continue;
   const btn=node('button','',selected===row?'selected':'');
   btn.append(node('strong',t.title),node('small',types[t.kind]+' · v'+t.version+' · '+states[row.status]));
   btn.onclick=()=>{if(!working){notice();show(row)}};
   el('entries').append(btn);
  }
  if(!el('entries').childElementCount)el('entries').append(node('p','暂无匹配资源'));
 }
 function show(row){
  selected=row;menu();el('entryForm').hidden=true;
  el('entryView').hidden=el('useEntry').hidden=true;el('report').replaceChildren();
  if(!row)return;
  const t=row.item,active=row.status==='LIVE',skill=t.kind==='skill';
  el('entryView').hidden=false;
  text('entryTitle',t.title);text('entryKind',types[t.kind]);text('entryStatus',states[row.status]);
  text('entryMeta','v'+t.version+'　·　'+t.tool+' v'+t.pin+'　·　'+t.start+' 至 '+t.end+' UTC');
  text('entryText',t.body+(t.english?'\n\n'+t.english:''));
  el('downloadSkill').hidden=!skill||!active;
  el('editEntry').hidden=!admin;el('withdraw').hidden=!admin||!t.enabled;
  text('installGuide',skill?'将 SKILL.md 放入客户端的 '+t.id+' 目录。文件只有操作说明，不包含授权。':'资料用于解释规则，实时库存以工具返回为准。');
  el('useEntry').hidden=!active||(!skill&&t.kind!=='prompt');
  el('skillInput').hidden=!skill;el('promptInput').hidden=skill;
  text('entrySite','本人站点 · '+data.site);text('useTitle',skill?'大促库存巡检':'实时填充模板');
  text('inspectNow',skill?'开始巡检':'查询并填充');text('inspectionNote',skill?'固定只读步骤，不执行正文里的代码。':'按模板替换变量，不调用模型。');
 }
 async function load(id){
  if(!session||!bound)throw Error('请先登录并授权 ERP');
  const filter=val('shelfFilter');
  clear();
  data=await api('library');
  panel('library','shelf','技能与资料','分发巡检步骤、提示词和业务口径。使用时仍按当前账号和工具版本复核。');
  el('addEntry').hidden=!admin;
  if(!id)set('shelfFilter',filter);
  const match=data.entries.find(r=>r.item.id===id)||data.entries.find(r=>r.item.kind==='skill'&&r.status==='LIVE');
  show(match||data.entries[0]);
 }
 action('shelf',()=>load());action('shelfRefresh',()=>load(selected?.item.id));
 el('shelfFilter').oninput=menu;
 const ref=()=>({id:selected.item.id,version:selected.item.version});
 action('downloadSkill',async()=>{
  const v=await api('download',ref());
  const url=URL.createObjectURL(new Blob([v.markdown],{type:'text/markdown;charset=utf-8'}));
  const link=document.createElement('a');link.href=url;link.download=v.filename;link.click();setTimeout(()=>URL.revokeObjectURL(url),3000);
  notice('已生成 '+v.folder+'/'+v.filename+'，不含票据。',true);
 });
 function formKind(){
  el('bilingual').hidden=val('entryType')!=='prompt';
  el('skillHelp').hidden=val('entryType')!=='skill';
 }
 el('entryType').onchange=formKind;
 function past(){const v=editing?.history.find(x=>x.version===Number(val('entryPast')));text('pastText',v?v.title+' · '+v.tool+' v'+v.pin+'\n'+v.body+'\n'+v.english:'')}
 el('entryPast').onchange=past;
 async function edit(row){
  catalog=await api('catalog');editing=row;
  const t=row?.item;
  const list=Object.values(catalog.tools).filter(x=>x.status==='LIVE');
  if(!list.length)throw Error('请先发布库存工具。');
  el('entryTool').replaceChildren(...list.map(x=>new Option(x.name+' v'+catalog.tracks[x.name].history.length,x.name)));
  if(t)set('entryTool',t.tool);
  for(const id of ['entryId','entryType','entryTool'])el(id).disabled=!!t;
  set('entryType',t?.kind||'skill');set('entryId',t?.id||'');set('entryName',t?.title||'');
  set('entryBody',t?.body||'');set('entryEn',t?.english||'');set('entryFrom',t?.start||data.today);
  set('entryTo',t?.end||'2099-12-31');formKind();
  el('entryPast').replaceChildren(...(row?.history||[]).filter(x=>x.enabled&&x.version<t.version).reverse().map(x=>new Option('v'+x.version,x.version)));
  el('entryHistory').hidden=!val('entryPast');past();
  el('entryView').hidden=el('useEntry').hidden=el('entryCompare').hidden=true;el('entryForm').hidden=false;
 }
 action('addEntry',()=>edit(null));action('editEntry',()=>edit(selected));action('cancelEntry',()=>show(selected));
 function input(){
  const tool=val('entryTool'),kind=val('entryType');
  if(!tool)throw Error('请先恢复依赖工具。');
  return {action:'publish',id:val('entryId'),version:editing?.item.version||0,kind,title:val('entryName'),tool,
   pin:catalog.tracks[tool].history.length,start:val('entryFrom'),end:val('entryTo'),body:val('entryBody'),english:kind==='prompt'?val('entryEn'):''};
 }
 function preview(t){
  if(!t)return '无';
  const v={site:'SA',sku:'B-100',quantity:'24',asOf:'12:00 UTC'};
  const content=t.body+'\n'+t.english;
  return t.title+' · '+t.tool+' v'+t.pin+'\n'+t.start+' — '+t.end+'\n'+(t.kind==='prompt'?content.replace(/{{(site|sku|quantity|asOf)}}/g,(_,k)=>v[k]):content);
 }
 action('previewEntry',()=>{text('entryOld',preview(editing?.item));text('entryNew',preview(input()));el('entryCompare').hidden=false});
 el('entryForm').oninput=()=>el('entryCompare').hidden=true;
 async function save(body){
  await api('library',body);await load(body.id);notice(body.action==='withdraw'?'已停止分发，已下载的文件不会自动删除。':'已保存为新版本。',true);
 }
 action('publishEntry',()=>save(input()));
 action('withdraw',()=>save({...ref(),action:'withdraw'}));
 action('restoreEntry',()=>save({...ref(),action:'restore',target:Number(val('entryPast'))}));
 function rows(){
  if(selected.item.kind==='prompt')return [{sku:val('promptSku'),sold7:null}];
  return val('skuBatch').split(/\n/).map(line=>{
   const parts=line.split(/[,，]/).map(x=>x.trim());
   if(parts.length>2||!/^\d{0,10}$/.test(parts[1]||''))throw Error(words.INVALID_ROWS);
   return {sku:parts[0],sold7:parts[1]?Number(parts[1]):null};
  });
 }
 action('inspectNow',async()=>{
  const report=el('report');report.replaceChildren();
  const v=await api('inspect',{...ref(),language:val('lang'),rows:rows()});
  if(selected.item.kind==='prompt'){
   const r=v.results[0];report.append(node('h3','填充结果'),node('p',r.text||reason(r.status)));
  }else{
   const wrap=node('div','','scroll'),table=node('table'),head=node('tr');
   for(const col of ['商品','近 7 天销量','可售件数','覆盖天数','结论'])head.append(node('th',col));
   table.append(head);
   for(const r of v.results){
    const tr=node('tr');
    for(const cell of [r.sku,r.sold7??'—',r.quantity??'—',r.days??'—'])tr.append(node('td',String(cell)));
    const status=node('td');status.append(node('span',reason(r.status),'pill '+(r.status==='IN_STOCK'?'green':'warn')));
    tr.append(status);table.append(tr);
   }
   wrap.append(table);report.append(wrap,node('p','覆盖天数 = 可售件数 × 7 ÷ 七天销量。销量为空或为零时不推算。'));
  }
  const traces=node('details');traces.append(node('summary','查看快照时间与调用编号'));
  for(const r of v.results)traces.append(node('p',r.sku+' · '+(r.asOf||r.status)+' · '+r.traceId));
  report.append(traces);
 });
})();
