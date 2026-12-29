const el=id=>document.getElementById(id);
const roles=['owner','lin','mei'];
const phases={DRAFT:'草稿',TESTED:'试调通过',LIVE:'已发布',OFF:'已停用'};
const words={
 BIND_REQUIRED:'请重新绑定同名 ERP 账号',ERP_REVOKED:'ERP 已撤销库存权限',ERP_TIMEOUT:'库存接口超时，数量未知',
 SITE_DENIED:'没有该站点的访问权限',ERP_SITE_DENIED:'ERP 拒绝跨站点访问',SKU_NOT_FOUND:'商品不存在，并非零库存',
 LOGIN_REQUIRED:'请重新登录',ACCOUNT_MISMATCH:'绑定失败：ERP 与平台账号不同',INVALID_CODE:'绑定码无效或已过期',
 CONNECT_FIRST:'请先验证并登记连接',DISABLE_FIRST:'同名工具已发布，请先停用或换名',PREVIEW_FIRST:'请先成功试调',
 ERP_UNAVAILABLE:'ERP 暂不可用，未返回库存',INVALID_MAPPING:'字段格式错误或重名',PLATFORM_DENIED:'该工具未向当前账号开放',
 NOT_PUBLISHED:'工具未发布或已停用',STALE_TOOL:'工具已变更，请刷新目录'
};
const reason=s=>words[s]||s;
let session=sessionStorage.getItem('bear.session')||'', bound=false, admin=false, popup, items=[], erp;
let working=false;
function notice(msg='',ok=false){
 el('notice').textContent=msg;el('notice').hidden=!msg;el('notice').className=ok?'good':'warn';
}
function action(id,fn){
 el(id).onclick=async()=>{
  if(working)return;
  working=true;notice();el(id).disabled=true;el('user').disabled=true;
  try{await fn()}catch(e){notice(e.message)}
  finally{working=false;el(id).disabled=false;el('user').disabled=false;buttons()}
 };
}
async function api(path,data){
 const res=await fetch('/api/'+path,{method:data?'POST':'GET',headers:{Authorization:'Bearer '+session,'Content-Type':'application/json'},body:data?JSON.stringify(data):undefined});
 const v=await res.json();
 if(res.status===401){forget();throw Error('登录已失效，请重新授权')}
 if(!res.ok){const e=Error(reason(v.error));e.body=v;e.status=res.status;throw e}
 return v;
}
function clearResult(){
 el('summary').textContent='—';el('outcome').textContent='等待调用';el('result').textContent='运行后显示实际返回的 JSON';
}
function screen(audit=false){
 el('workspace').hidden=audit;el('audit').hidden=!audit;
 el('home').classList.toggle('active',!audit);el('history').classList.toggle('active',audit);
 el('title').textContent=audit?'调用审计':admin?'库存工具工作台':'我的工具';
 el('subtitle').textContent=audit?'按调用编号核对身份、工具和执行结果。':admin?'将模拟 ERP 的只读接口发布为 MCP 工具，验证授权与实时数据。':'目录只显示当前平台与 ERP 同时允许的工具。';
}
function current(){return items.find(x=>x.name===el('tools').value)}
function buttons(){
 const t=current(), live=t?.status==='LIVE';
 el('run').disabled=!bound||!t;
 el('run').textContent=live||!admin?'运行工具':'试调草稿';
 el('publish').hidden=!admin||live;el('disable').hidden=!admin||!live;
 el('publish').disabled=!bound||t?.status!=='TESTED';
 el('connect').disabled=el('save').disabled=!bound;
 el('link').hidden=bound;el('unlink').hidden=!bound;el('logout').hidden=!session;
 el('client').disabled=!bound||!live;el('history').hidden=!admin||!session;
 el('save').disabled=!bound||!!live;
 for(const id of ['name','description','siteKey','skuKey','audience','sellable','asOf'])el(id).disabled=!!live;
 el('status').textContent=bound?'● 已绑定同名 ERP 账号':'尚未绑定 · 仅使用合成数据';
 el('manage').hidden=!admin;
 el('s3').hidden=!admin;el('runTitle').textContent=admin?'试调与发布':'库存查询';
 document.querySelector('.columns').classList.toggle('reader',!admin);
 el('guide').textContent=!bound?'点击登录并授权，在弹出的模拟 ERP 中确认测试身份。':
 admin?'验证连接 → 保存草稿 → 试调 → 发布。切换运营账号后可验证实际访问范围。':'在模拟 ERP 改库存或撤权后，重新运行同一请求，或刷新目录。';
}
function defaults(){
 Object.entries({name:'stock_live',description:'按站点和商品 SKU 查询当前可售库存',siteKey:'site',skuKey:'sku',audience:'both',sellable:'available',asOf:'as_of'}).forEach(([k,v])=>el(k).value=v);
 el('phase').textContent='新工具';
}
function forget(){
 sessionStorage.removeItem('bear.session');session='';bound=false;items=[];admin=el('user').value==='owner';
 el('records').replaceChildren();el('tools').replaceChildren(new Option('暂无工具',''));
 el('connected').textContent='未登记';el('state').textContent='请先授权';
 el('site').value='SA';el('sku').value='B-100';el('trace').value=el('code').value='';el('connection').value='海外仓 ERP';
 defaults();clearResult();screen();buttons();
}
function select(keep=false){
 const t=current();
 if(!keep)clearResult();
 if(admin&&t){
  for(const k of ['name','description','siteKey','skuKey','audience']) el(k).value=t[k];
  for(const k of ['sellable','asOf'])el(k).value=t.fields[k];
  el('phase').textContent=phases[t.status];
 }
 el('state').textContent=t?(t.status==='LIVE'?'已发布 · 使用本人权限实时查询':'试调的是已保存配置，修改后请重新保存。'):'目录为空，请先发布或检查授权。';
 buttons();
}
async function refresh(name=el('tools').value,keep=false){
 if(!session)return;
 if(admin){
  const catalog=await api('catalog');
  items=Object.values(catalog.tools);
  if(catalog.connection)el('connection').value=catalog.connection;
  el('connected').textContent=catalog.connection?'已登记':'未登记';
 }else{
  const v=await api('tools');
  if(v.reason)notice(reason(v.reason));
  if(v.site)el('site').value=v.site;
  items=v.tools.map(t=>({name:t.name,siteKey:t.inputSchema.required[0],skuKey:t.inputSchema.required[1],status:'LIVE'}));
 }
 el('tools').replaceChildren(...items.map(t=>new Option(t.name+' · '+phases[t.status],t.name)));
 if(!items.length)el('tools').add(new Option('无可用工具',''));
 if(items.some(t=>t.name===name))el('tools').value=name;
 select(keep);
}
async function login(){
 if(session)return;
 const u=el('user').value;
 const v=await api('login',{user:u,pin:'710'+roles.indexOf(u)});
 session=v.session;sessionStorage.setItem('bear.session',session);
}
async function bind(code){
 await login();await api('bind',{code});bound=true;el('code').value='';
 await refresh();buttons();notice('授权成功。当前会话已绑定本人 ERP 测试账号。',true);
}
action('link',async()=>{
 popup=window.open(erp+'/#user='+el('user').value+'&from='+encodeURIComponent(location.origin),'bearERP','width=600,height=530');
 if(!popup)throw Error('请允许本机窗口弹出，或在模拟 ERP 复制一次性绑定码。');
});
window.addEventListener('message',async e=>{
 if(!popup||e.source!==popup||e.origin!==erp||!e.data?.code||working)return;
 popup=null;working=true;el('user').disabled=true;
 try{await bind(e.data.code)}catch(err){notice(err.message)}
 finally{el('user').disabled=false;working=false;buttons()}
});
action('redeem',()=>bind(el('code').value.trim()));
action('client',async()=>{
 const {ticket}=await api('client',{only:current().name});
 try{await navigator.clipboard.writeText(ticket);notice('临时票据已复制，仅用于本机 BEAR_TOOL_TICKET。',true)}
 catch{notice('请允许浏览器写入剪贴板后重试')}
});
action('logout',async()=>{popup=null;await api('logout',{});forget()});
action('unlink',async()=>{await api('unbind',{});bound=false;clearResult();await refresh();notice('已解除绑定，关联的 MCP 票据已失效。',true)});
el('user').onchange=async()=>{
 popup=null;notice();const previous=session;
 if(previous)fetch('/api/logout',{method:'POST',headers:{Authorization:'Bearer '+previous,'Content-Type':'application/json'},body:'{}'}).catch(()=>{});
 forget();
};
action('connect',async()=>{
 await api('connect',{name:el('connection').value.trim(),endpoint:el('endpoint').textContent});
 el('connected').textContent='已登记';notice('库存接口可用，当前账号有 inventory.read 权限。',true)
});
action('save',async()=>{
 const draft={fields:{sellable:el('sellable').value.trim(),asOf:el('asOf').value.trim()}};
 for(const k of ['name','description','siteKey','skuKey','audience'])draft[k]=el(k).value.trim();
 const t=await api('drafts',draft);await refresh(t.name);notice('已保存草稿。运行成功后方可发布。',true)
});
action('new',async()=>{
 defaults();el('name').value='';el('tools').selectedIndex=-1;select();el('name').focus()
});
el('tools').onchange=()=>select();
action('refresh',()=>refresh());
action('run',async()=>{
 const t=current(), args={[t.siteKey]:el('site').value,[t.skuKey]:el('sku').value.trim()};
 clearResult();
 try{
  const live=t.status==='LIVE';
  const v=live?await api('tools/'+t.name,args):await api('preview',{name:t.name,arguments:args});
  if(!live)await refresh(t.name,true);
  el('summary').textContent='可售 '+(t.fields?v.data[t.fields.sellable]:Object.values(v.data).find(v=>typeof v==='number'))+' 件';
  el('outcome').textContent='HTTP 200';el('result').textContent=JSON.stringify(v,null,2);
 }catch(e){
  el('summary').textContent=e.message;el('outcome').textContent=e.status?'HTTP '+e.status:'连接异常';
  el('result').textContent=JSON.stringify(e.body||{},null,2);
 }
});
for(const k of ['publish','disable'])action(k,async()=>{
 const name=current().name;
 await api(k,{name});await refresh(name);notice(k==='publish'?'已发布，客户端刷新目录即可发现。':'已停用，旧请求也会被拒绝。',true);
});
async function audit(){
 const id=el('trace').value.trim();
 el('records').replaceChildren();
 const v=await api('audit'+(id?'/'+encodeURIComponent(id):''));
 for(const row of v.entries||[v]){
  const tr=document.createElement('tr');
  for(const x of [new Date(row.at).toLocaleString(),row.user,row.tool,row.channel,row.site,row.status,row.elapsedMs+' ms',row.traceId]){
   const cell=document.createElement('td');cell.textContent=x;tr.append(cell);
  }
  el('records').append(tr);
 }
}
action('history',async()=>{screen(true);await audit()});
action('search',audit);
action('home',async()=>{screen();await refresh()});
async function init(){
 erp=(await (await fetch('/health')).json()).erp;
 el('erp').href=erp+'/';el('endpoint').textContent=erp+'/inventory';
 if(!session)return forget();
 const me=await api('me');el('user').value=me.user;bound=me.bound;admin=me.user==='owner';
 screen();buttons();await refresh();
}
init().catch(e=>notice(e.message));
