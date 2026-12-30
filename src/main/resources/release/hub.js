// The browser edits a projection. Only the server can approve sources or mark a revision tested.
(()=>{
 let catalog,selected,source,recording,rows=[],kind,epoch=0;
 const val=id=>el(id).value.trim(),show=(id,on)=>el(id).hidden=!on;
 const text=(id,s)=>el(id).textContent=s;
 const states={DRAFT:'草稿',TESTED:'已试调',LIVE:'已发布',OFF:'已停用'};
 Object.assign(words,{
  RECORDING_MISMATCH:'没有匹配的已登记录制，或步骤已改变。请维护人核对来源配置。',
  RECORDING_UNSUPPORTED:'仅支持已登记的本机单页 Playwright 点击与 XPath 提取。不能导入脚本、表单输入、提案或历史结果。',
  SOURCE_NOT_ALLOWED:'该来源未登记，请检查本机来源清单。',
  MISSING_OUTPUT:'录制中没有 XPath 提取步骤。请在 Browser-Agent 添加提取标签。',
  RUNNER_OFFLINE:'未检测到本机 Browser-Agent 执行环境，请检查 Node、Playwright 与 BEAR_BROWSER_AGENT_HOME。',
  RUNNER_BUSY:'浏览器正在回放另一项任务，稍后再试。',
  REPLAY_FAILED:'回放未通过。请检查浏览器环境、页面结构和提取字段是否唯一。',
  REPLAY_TIMEOUT:'浏览器回放超时，没有返回旧值。',UPSTREAM_FAILED:'只读接口未返回有效结果。',UPSTREAM_SCOPE:'接口返回的站点与授权不符。',
  OUTPUT_MISMATCH:'字段缺失或格式不符。请核对字段映射。',RESERVED_HUB:'hub_ 前缀只用于工具中心。'
 });
 const getSource=id=>catalog.sources.find(s=>s.id===id);
 const live=()=>selected?.status==='LIVE';
 function clearOutput(){show('hubOutput',false);text('hubOutput','')}
 function choose(){
  selected=source=recording=null;rows=[];epoch++;
  clearOutput();show('hubChoose',true);show('hubEditor',false);
  el('hubChoose').querySelector('.hubKinds').hidden=!admin;
  text('hubPrompt',admin?'选择工具来源':'暂无可用工具');
  text('hubIntro',admin?'从数据来源开始，保存草稿、试调成功后即可发布。':'请联系维护人检查你的工具权限和当前站点。');
  for(const item of el('hubList').children)item.classList.remove('selected');
 }
 function list(){
  const box=el('hubList');box.replaceChildren();
  for(const item of catalog.items){
   const b=node('button','',item===selected?'selected':'');
   b.append(node('b',item.name),node('span',states[item.status],'pill'),node('small',item.description));
   b.onclick=()=>{if(!working){notice();edit(getSource(item.source)?.kind,item)}};box.append(b);
  }
  if(!catalog.items.length)box.append(node('p','还没有工具。'));
 }
 function field(type,path,name,enabled=true){
  const row=node('label'),label=node('span'),input=node('input');
  if(type==='outputs'){
   const box=node('input');box.type='checkbox';box.checked=enabled;label.append(box);
   box.onchange=()=>input.disabled=!box.checked;input.disabled=!enabled;
  }
  label.append(document.createTextNode((type==='inputs'?'输入 · ':'输出 · ')+path));
  input.value=name;input.maxLength=40;input.dataset.group=type;input.dataset.path=path;
  row.append(label,input);el('hubFields').append(row);
 }
 function fields(ep,spec){
  source=ep;const box=el('hubEndpoint');box.replaceChildren();el('hubFields').replaceChildren();
  if(!ep){if(spec&&admin)box.append(node('p','来源已移除，不能继续执行。请重新登记或停用。','warn'));return}
  box.append(node('b',ep.title+'　/　'+(ep.site==='*'?'跟随本人站点':ep.site+' 站')),node('div',ep.url));
  if(ep.recording){
   const steps=ep.recording.steps;let i=0;
   for(const step of steps)box.append(node('div',step.kind==='click'?'点击 '+step.selector:'提取 '+step.label+' → field'+(++i)));
   box.append(node('div','登记版本 · '+ep.recording.id));
   if(!spec)el('hubDesc').value=ep.id==='stock_page'?'读取沙特站 B-100 页面上的可售件数':'按已登记录制读取'+ep.title;
   if(!catalog.runner)box.append(node('p',words.RUNNER_OFFLINE,'warn'));
  }
  for(const path of Object.keys(ep.inputs))field('inputs',path,spec?.inputs[path]||path);
  for(const path of ep.paths){
   const alias=ep.id==='stock_page'?'available':path==='sellable'?'available':path.split('.').at(-1);
   field('outputs',path,spec?.outputs[path]||alias,!spec||!!spec.outputs[path]);
  }
 }
 function edit(type,spec=null){
  choose();selected=spec;kind=type;
  const web=type==='WEB',ep=spec?getSource(spec.source):null;
  show('hubChoose',false);show('hubEditor',true);show('hubForm',admin);
  text('hubHeading',spec?.name||(web?'新建 Browser-Agent 工作流':'新建 API 工具'));
  text('hubStatus',states[spec?.status]||'未保存');
  el('hubStatus').className='pill push '+(live()?'green':'');
  el('hubForm').disabled=live();
  el('hubName').disabled=!!spec;
  el('hubName').value=spec?.name||(web?'hub_browser_stock':'hub_product');
  el('hubAudience').value=spec?.audience||'owner';
  el('hubDesc').value=spec?.description||(web?'读取沙特站 B-100 页面上的可售件数':'按商品编码查询本站商品名称和在售状态');
  show('hubUpload',web&&!live());show('hubPick',!web);
  show('hubRows',false);el('hubFile').value='';
  el('hubSource').replaceChildren(...catalog.sources.filter(s=>s.kind==='GET').map(s=>new Option(s.title+' · '+s.url,s.id)));
  if(spec&&!web)el('hubSource').value=spec.source;
  if(ep?.recording){
   const r=ep.recording;
   recording={status:'recorded',id:r.id,startUrl:r.startUrl,endUrl:r.startUrl,
    steps:r.steps.map(s=>({kind:s.kind,url:r.startUrl,target:{selector:s.selector,selectorType:'xpath',label:s.label}}))};
  }
  fields(spec?ep:web?null:getSource(val('hubSource')),spec);
  show('hubSave',!live());show('hubRunBox',!!spec);
  show('hubPublish',admin&&!live());el('hubPublish').disabled=spec?.status!=='TESTED';
  show('hubOff',admin&&live());show('hubTicket',live());
  text('hubRunTitle',admin?(live()?'04　正式调用':'04　试调与发布'):'运行工具');
  text('hubRun',live()?'运行工具':'试调草稿');
  text('hubHelp',live()?spec.description+' · 票据仅限此工具，15 分钟有效。':'更新配置需重新保存并试调。成功后才能发布。');
  const args=el('hubArgs');args.replaceChildren();
  if(spec)for(const [path,key] of Object.entries(spec.inputs)){
   const label=node('label',key),input=node('input');input.dataset.arg=key;
   input.value=ep?.inputs[path]||(path==='sku'?'B-100':'');label.append(input);args.append(label);
  }
  list();
 }
 function dirty(){
  show('hubRunBox',false);clearOutput();text('hubStatus','待保存');
 }
 async function load(name){
  catalog=await api('hub');
  panel('hubPanel','hubNav','工具中心','在一个地方创建、调试和发布只读工具。');
  text('hubCount',catalog.site+' 站　/　'+catalog.items.length+' 个工具');
  show('hubNew',admin);
  const t=catalog.items.find(x=>x.name===name)||(!admin?catalog.items[0]:null);
  if(t)edit(getSource(t.source)?.kind,t);else{choose();list()}
 }
 action('hubNav',()=>{const name=el('hubNav').dataset.select;delete el('hubNav').dataset.select;return load(name)});action('hubRefresh',()=>load(selected?.name));
 action('hubNew',choose);action('hubApi',()=>edit('GET'));action('hubWeb',()=>edit('WEB'));
 el('hubSource').onchange=()=>{
  dirty();const ep=getSource(val('hubSource'));fields(ep);
  if(!selected){
   el('hubDesc').value=ep.id==='products'?'按商品编码查询本站商品名称和在售状态':'按本人站点查询'+ep.title;
   el('hubName').value='hub_'+(ep.id==='products'?'product':ep.id.replace('/','_'));
  }
 };
 el('hubForm').oninput=dirty;
 el('hubFile').onchange=async e=>{
  const f=e.target.files[0];if(!f)return;
  const seq=++epoch;notice();rows=[];recording=null;fields(null);dirty();show('hubRows',false);
  try{
   if(f.size>5242880)throw Error();
   const str=(await f.text()).trim();if(seq!==epoch)return;
   let obj;try{obj=JSON.parse(str)}catch{obj=str.split(/\r?\n/).filter(x=>x.trim()).map(x=>JSON.parse(x))}
   rows=Array.isArray(obj)?obj:[obj];if(!rows.length||rows.length>200)throw Error();
   el('hubRow').replaceChildren(...rows.map((w,i)=>new Option((i+1)+' · '+String(w?.name||w?.id||'无效录制').slice(0,70),i)));
   show('hubRows',true);
  }catch{if(seq===epoch)notice('请选择有效的 JSON 或 JSONL，最多 5 MiB、200 条。')}
 };
 el('hubRow').onchange=()=>{recording=null;fields(null);dirty()};
 async function inspect(row){
  ++epoch;dirty();fields(null);recording=null;
  if(!row||row.status!=='recorded'||!Array.isArray(row.steps))throw Error(words.RECORDING_UNSUPPORTED);
  // Never send captures, values, screenshots, cookies or unrelated records to the gateway.
  const reduced={id:row.id,driver:row.driver,status:row.status,format:row.format,startUrl:row.startUrl,endUrl:row.endUrl,
   bundled:row.bundled,interrupted:row.interrupted,replaySafety:row.replaySafety,
   steps:row.steps.map(s=>({kind:s.kind,url:s.url,sensitive:s.sensitive||Object.hasOwn(s,'value'),
    target:{selector:s.target?.selector,selectorType:s.target?.selectorType,label:s.target?.label}}))};
  const ep=await api('hub/inspect',{recording:reduced});
  recording=reduced;fields(ep);notice('录制与已登记版本一致。请核对输出和权限后保存。',true);
 }
 action('hubInspect',()=>inspect(rows[Number(val('hubRow'))]));
 action('hubExample',()=>{show('hubRows',false);el('hubFile').value='';return inspect(catalog.sample)});
 action('hubSave',async()=>{
  if(source?.site==='SA'&&val('hubAudience')==='mei')throw Error('该来源只支持 SA，无法向 QA 账号开放。');
  if(!source)throw Error('请选择来源；录制文件需先点「核对录制」。');
  const body={name:val('hubName'),description:val('hubDesc'),audience:val('hubAudience'),source:source.id,
   inputs:{},outputs:{},revision:selected?.revision||'',recording:kind==='WEB'?recording:null};
  if(!/^hub_[a-z0-9_]{1,44}$/.test(body.name))throw Error('标识以 hub_ 开头，后面使用小写字母、数字或下划线。');
  for(const input of el('hubFields').querySelectorAll('input[data-group]:enabled')){
   body[input.dataset.group][input.dataset.path]=input.value.trim();
  }
  const t=await api('hub/save',body);await load(t.name);notice('草稿已保存，下一步：试调。',true);
  el('hubRunBox').scrollIntoView({block:'center'});
 });
 const ref=()=>({name:selected.name,revision:selected.revision});
 action('hubRun',async()=>{
  const args=Object.fromEntries([...el('hubArgs').querySelectorAll('input')].map(i=>[i.dataset.arg,i.value.trim()]));
  show('hubOutput',true);text('hubOutput','执行中，请稍候…');
  el('hubPublish').disabled=true;
  try{
   const result=live()?await api('tools/'+selected.name,args):await api('hub/test',{...ref(),arguments:args});
   if(!live()){
    selected.status='TESTED';list();text('hubStatus','已试调');el('hubPublish').disabled=false;
   }
   text('hubOutput',JSON.stringify(result,null,2));
   el('hubOutput').scrollIntoView({block:'nearest'});
  }catch(e){
   if(!live()){selected.status='DRAFT';list();text('hubStatus','草稿')}
   text('hubOutput',e.message+'\n'+(e.body?.traceId||''));throw e;
  }
 });
 for(const [id,op] of [['hubPublish','publish'],['hubOff','disable']])action(id,async()=>{
  const t=await api('hub/'+op,ref());await load(t.name);
  notice(op==='publish'?'已发布。HTTP 与 MCP 客户端刷新目录后可用。':'已停用，旧请求不再可用。',true);
 });
 action('hubTicket',async()=>{
  const v=await api('client',{only:selected.name,minutes:15});
  try{await navigator.clipboard.writeText(v.ticket);notice('临时票据已复制，仅用于本机 LiveStdio。',true)}
  catch{await api('revoke-client',{id:v.id});throw Error('复制失败，已注销票据。')}
 });
 document.addEventListener('library-clear',()=>{
  choose();catalog=null;el('hubList').replaceChildren();el('hubFile').value='';
  for(const id of ['hubRow','hubSource','hubArgs','hubFields','hubEndpoint'])el(id).replaceChildren();
 });
})();
