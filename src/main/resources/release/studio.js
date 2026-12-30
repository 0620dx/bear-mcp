const el=id=>document.getElementById(id);
const roles=['owner','lin','mei'];
const phases={DRAFT:'草稿',TESTED:'试调通过',LIVE:'已发布',OFF:'已停用'};
const words={
 SOURCE_RETIRED:'旧版库存接口已停服，请迁移至 /inventory/v2，或停用该工具。',
 INVALID_DOCUMENT:'需要 OpenAPI 3.0 / 3.1 JSON 文档（至多 200 条路径）',INVALID_SELECTION:'请选择文档中有效的库存 GET',
 NAME_EXISTS:'标识已存在，请更换名称；本次没有写入任何草稿',INVALID_SAMPLE:'预期件数须为非负整数',
 MODEL_NOT_CONFIGURED:'尚未配置本机模型，请设置 BEAR_LOCAL_MODEL 或明确选择本地规则',
 INVALID_MODEL_RESPONSE:'模型服务未连接或建议不符合字段要求，未写入草稿',DUPLICATE_USE:'依赖重复或已达上限',
 NO_CHANGE:'配置与线上相同，请先修改',SAMPLE_MISMATCH:'库存与样例不符，已阻止切换，请核对模拟 ERP 与样例',
 STOP_PILOT:'请先停止试用',SCOPE_CHANGED:'升级不能修改标识或权限',INVALID_VERSION:'请先处理候选版本再回退',
 DUPLICATE:'该工具正在审批或已有有效授权',INVALID_DURATION:'请使用正整数分钟数，审批不得延长申请时间',
 NOT_ACTIONABLE:'状态已改变，请刷新',EMPTY_TEXT:'请填写用途或处理意见',RATE_LIMIT:'本分钟的调用已用完，请稍后重试',
 BUSY:'该账号已有两个并行请求',CLIENT_DENIED:'客户端无权使用该工具',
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
 const button=typeof id==='string'?el(id):id;
 button.onclick=async()=>{
  if(working)return;
  working=true;notice();button.disabled=true;el('user').disabled=true;
  try{await fn()}catch(e){notice(e.message)}
  finally{working=false;button.disabled=false;el('user').disabled=false;buttons();document.dispatchEvent(new Event('studio-idle'))}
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
 el('hubPanel').hidden=true;el('hubNav').classList.remove('active');
 el('overview').hidden=el('refreshOverview').hidden=true;el('overviewNav').classList.remove('active');
 el('manual').open=false;
 el('flowPanel').hidden=true;el('flowNav').classList.remove('active');
 el('library').hidden=true;el('shelf').classList.remove('active');
 el('team').hidden=el('healthPanel').hidden=el('factory').hidden=el('versions').hidden=true;
 for(const id of ['change','create'])el(id).classList.remove('active');
 el('permissions').classList.remove('active');el('ops').classList.remove('active');
 el('workspace').hidden=audit;el('audit').hidden=!audit;
 el('home').classList.toggle('active',!audit);el('history').classList.toggle('active',audit);
 el('title').textContent=audit?'调用审计':admin?'库存工具工作台':'我的工具';
 el('subtitle').textContent=audit?'按调用编号核对身份、工具和执行结果。':admin?'将模拟 ERP 的只读接口发布为 MCP 工具，验证授权与实时数据。':'目录只显示当前平台与 ERP 同时允许的工具。';
}
function current(){return items.find(x=>x.name===el('tools').value)}
function buttons(){
 el('hubNav').hidden=!unified||!bound;
 el('create').hidden=el('change').hidden=el('ops').hidden=!admin||!session;
 el('searchBox').hidden=admin||!bound;
 el('apply').disabled=!bound||!el('applyTool').value;
 const t=current(), live=t?.status==='LIVE';
 el('run').disabled=!bound||!t;
 el('run').textContent=live||!admin?'运行工具':'试调草稿';
 el('publish').hidden=!admin||live;el('disable').hidden=!admin||!live;
 el('publish').disabled=!bound||t?.status!=='TESTED';
 el('connect').disabled=el('save').disabled=!bound;
 el('link').hidden=bound;el('unlink').hidden=!bound;el('logout').hidden=!session;
 el('client').disabled=!bound||!live;el('history').hidden=!admin||!session;
 el('save').disabled=!bound||!!live;
 for(const id of ['source','name','description','siteKey','skuKey','audience','sellable','asOf'])el(id).disabled=!!live;
 el('status').textContent=bound?'● 已绑定同名 ERP 账号':'尚未绑定 · 仅使用合成数据';
 el('manage').hidden=!admin;el('status').classList.toggle('online',bound);
 el('s3').hidden=!admin;el('runTitle').textContent=admin?'试调与发布':'库存查询';
 document.querySelector('.columns').classList.toggle('reader',!admin);
 el('guide').textContent=!bound?'点击登录并授权，在弹出的模拟 ERP 中确认测试身份。':
 admin?'发布时可选「需申请」，切换到运营账号后在「访问权限」提交申请。':'需要临时使用其他工具？请到「访问权限」提交申请。审批通过后刷新目录。';
}
function defaults(){
 Object.entries({source:'/inventory',name:'stock_live',description:'按站点和商品 SKU 查询当前可售库存',siteKey:'site',skuKey:'sku',audience:'both',sellable:'available',asOf:'as_of'}).forEach(([k,v])=>el(k).value=v);
 el('phase').textContent='新工具';
}
function forget(){
 searchId++;
 document.dispatchEvent(new Event('library-clear'));
 sessionStorage.removeItem('bear.session');session='';bound=false;items=[];admin=el('user').value==='owner';
 el('findTool').value='';el('usage').hidden=true;
 el('purposeText').textContent=el('argsExample').textContent='';
 el('records').replaceChildren();el('tools').replaceChildren(new Option('暂无工具',''));
 el('connected').textContent='未登记';el('state').textContent='请先授权';
 el('site').value='SA';el('sku').value='B-100';el('trace').value=el('code').value='';el('connection').value='海外仓 ERP';
 for(const id of ['requests','applyTool','tickets','members','changes','counts','impact','checkStatus','limits'])el(id).replaceChildren();
 el('purpose').value='';el('manual').open=false;
 defaults();clearResult();screen();buttons();if(unified)landing();
}
function select(keep=false){
 const t=current();
 if(!keep)clearResult();
 if(admin&&t){
  for(const k of ['source','name','description','siteKey','skuKey','audience']) el(k).value=t[k];
  for(const k of ['sellable','asOf'])el(k).value=t.fields[k];
  el('phase').textContent=phases[t.status];
 }
 el('usage').hidden=admin||!t;
 if(!t||admin)el('argsExample').textContent=el('purposeText').textContent='';
 if(!admin&&t){
  el('purposeText').textContent=t.description;
  el('argsExample').textContent=JSON.stringify({[t.siteKey]:t.site,[t.skuKey]:'B-100'});
  el('clientHelp').textContent='接入 MCP：在上方复制临时票据，传给 LiveStdio 的 BEAR_TOOL_TICKET，BEAR_STUDIO_PORT='+location.port+'。';
 }
 el('state').textContent=t?(t.status==='LIVE'?'已发布 · 使用本人权限实时查询':'试调的是已保存配置，修改后请重新保存。'):'目录为空，请先发布或检查授权。';
 buttons();
}
let searchTimer,searchId=0;
function readable(v){
 return v.tools.filter(t=>!t.name.startsWith('hub_') || !unified).filter(t=>!t.name.startsWith('flow_')||el('flowNav').hidden).map(t=>({name:t.name,description:t.description,site:v.site,siteKey:t.inputSchema.required[0],skuKey:t.inputSchema.required[1],status:'LIVE'}));
}
async function refresh(name=el('tools').value,keep=false){
 searchId++;
 if(!session)return;
 el('findTool').value='';
 if(admin){
  const catalog=await api('catalog');
  items=Object.values(catalog.tools);
  if(catalog.connection)el('connection').value=catalog.connection;
  el('connected').textContent=catalog.connection?'已登记':'未登记';
 }else{
  const v=await api('tools');
  if(v.reason)notice(reason(v.reason));
  if(v.site)el('site').value=v.site;
  items=readable(v);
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
 await refresh();buttons();if(unified)await overview();else notice('授权成功。当前会话已绑定本人 ERP 测试账号。',true);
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
 const {id,ticket,until}=await api('client',{only:current().name,minutes:Number(el('ttl').value)});
 try{await navigator.clipboard.writeText(ticket);notice('临时票据已复制，最晚 '+date(until)+' 到期。仅用于本机 BEAR_TOOL_TICKET。',true)}
 catch{await api('revoke-client',{id});notice('复制失败，本次票据已撤销。请允许浏览器写入剪贴板后重试')}
});
action('logout',async()=>{popup=null;await api('logout',{});forget()});
action('unlink',async()=>{await api('unbind',{});document.dispatchEvent(new Event('library-clear'));bound=false;clearResult();screen();await refresh();notice('已解除绑定，关联的 MCP 票据已失效。',true)});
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
 for(const k of ['source','name','description','siteKey','skuKey','audience'])draft[k]=el(k).value.trim();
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
  for(const x of [new Date(row.at).toLocaleString(),row.user,row.tool,row.version||"—",row.channel,row.site,row.status,row.elapsedMs+' ms',row.traceId]){
   const cell=document.createElement('td');cell.textContent=x;tr.append(cell);
  }
  if(row.runId)tr.lastChild.append(node('p','回放 '+row.runId),node('p','录制 '+row.workflowId));
  el('records').append(tr);
 }
}
action('history',async()=>{screen(true);await audit()});
action('search',audit);
action('home',async()=>{screen();await refresh()});
async function init(){
 const health=await (await fetch('/health')).json();erp=health.erp;unified=!!health.console;
 el('flowNav').hidden=!health.flows;
 el('erp').href=erp+'/';el('endpoint').textContent=erp+'/inventory';
 if(!session)return forget();
 const me=await api('me');el('user').value=me.user;bound=me.bound;admin=me.user==='owner';
 screen();buttons();await refresh();if(unified&&bound)await overview();
}
const labels={APPROVED:'已批准',PENDING:'待审批',REJECTED:'已拒绝',REVOKED:'已撤销',EXPIRED:'已到期',RETIRED:'工具停用',
 ROLE:'调整岗位',BIND:'绑定',LOGOUT:'退出',UNBIND:'解除绑定',CLIENT_CREATE:'签发票据',CLIENT_REVOKE:'撤销票据',
 REQUEST:'申请权限',CONNECT:'登记连接',OFF:'停用',DRAFT:'保存草稿',LIVE:'发布',TESTED:'试调通过'};
function node(tag,text='',cls=''){
 const n=document.createElement(tag);n.className=cls;n.textContent=text;return n;
}
const date=n=>new Date(n).toLocaleString('zh-CN',{hour12:false});
const person=u=>({owner:'维护人',lin:'沙特运营',mei:'卡塔尔运营'})[u]+' · '+u;
function panel(id,nav,title,hint){
 screen();
 el('workspace').hidden=true;el('home').classList.remove('active');
 el(id).hidden=false;el(nav).classList.add('active');
 el('title').textContent=title;el('subtitle').textContent=hint;
}
function requestCard(a){
 const entry=node('div','','entry'),header=node('div','','row');
 const pending=a.state==='PENDING', approved=a.state==='APPROVED';
 header.append(node('strong',a.tool),node('span',a.site,'tag'),
   node('span',labels[a.state], 'push pill '+(approved?'green':pending?'warn':'')));
 entry.append(header,node('p',person(a.user)+'　·　申请 '+a.minutes+' 分钟　·　'+date(a.created)),
  node('p','用途：'+a.reason));
 if(a.note)entry.append(node('p','处理意见：'+a.note));
 if(a.until)entry.append(node('p','有效期至 '+date(a.until)));
 if(!admin||(!pending&&!approved))return entry;
 const row=node('div','','row actions'),minutes=node('input'),memo=node('input','','grow');
 minutes.type='number';minutes.min='1';minutes.max=String(a.minutes);minutes.value=String(a.minutes);
 minutes.setAttribute('aria-label','批准分钟数');
 memo.placeholder=pending?'填写审批意见':'填写撤权原因';memo.maxLength=100;
 if(pending)row.append(minutes,node('small','分钟'));
 row.append(memo);
 for(const [op,title] of pending?[['APPROVED','批准'],['REJECTED','拒绝']]:[['REVOKED','撤销授权']]){
  const button=node('button',title,op==='APPROVED'?'primary':'danger');
  action(button,async()=>{
   if(!memo.value.trim())throw Error('请填写处理意见');
   await api('decide',{id:a.id,action:op,minutes:pending?minutes.valueAsNumber:0,note:memo.value.trim()});
   await access();notice(a.tool+' · '+labels[op],true);
  });
  row.append(button);
 }
 entry.append(row);return entry;
}
async function access(){
 if(!session)throw Error('请先登录并授权 ERP');
 const v=await api('access');
 panel('team','permissions',admin?'团队访问权限':'我的访问权限','平台授权只在本人 ERP 权限范围内生效。到期或被撤销后，旧请求也会重新判权。');
 el('applyBox').hidden=admin;
 el('changePanel').hidden=!admin;
 el('applyTool').replaceChildren(...v.requestable.map(t=>new Option(t,t)));
 if(!v.requestable.length)el('applyTool').add(new Option('暂无可申请工具',''));
 el('requestTitle').textContent=admin?'访问审批':'我的申请';
 const sorted=v.applications.sort((a,b)=>Number(b.state==='PENDING')-Number(a.state==='PENDING'));
 el('pending').textContent=sorted.filter(a=>a.state==='PENDING').length+' 待审批';
 el('requests').replaceChildren(...sorted.map(requestCard));
 if(!sorted.length)el('requests').append(node('p',admin?'暂无申请。运营人员可申请已发布的限时工具。':'暂无记录。申请通过后请刷新工具目录。','empty'));
 el('members').replaceChildren();
 for(const [user,role] of Object.entries(v.roles).sort()){
  const row=node('div','','row entry'),change=node('button',role==='operator'?'转仓储岗':'转运营岗','push');
  row.append(node('strong',person(user)),node('span',role==='operator'?'运营岗':'仓储岗','tag'));
  if(admin){
   action(change,async()=>{
    await api('role',{user,role:role==='operator'?'warehouse':'operator'});
    await access();notice('已调整岗位，该用户旧票据已注销。',true)
   });
   row.append(change);
  }
  el('members').append(row);
 }
 el('tickets').replaceChildren();
 for(const c of v.clients){
  const item=node('div','','entry'),row=node('div','','row'),button=node('button','撤销票据','danger push');
  action(button,async()=>{await api('revoke-client',{id:c.id});await access();notice('票据已撤销',true)});
  row.append(node('strong',c.only||'当前授权范围内全部工具'),button);
  item.append(row,node('p',c.user+' · '+date(c.until)+' 到期'),node('small',c.id));el('tickets').append(item);
 }
 if(!v.clients.length)el('tickets').append(node('p','暂无有效票据','empty'));
 el('changes').replaceChildren();
 for(const e of v.changes){
  const row=node('tr');
  for(const col of [date(e.time),e.actor,labels[e.action]||e.action,e.target,e.detail])row.append(node('td',col));
  el('changes').append(row);
 }
}
action('permissions',access);action('refreshAccess',access);
action('apply',async()=>{
 const purpose=el('purpose').value.trim();if(!purpose)throw Error('请填写申请用途');
 await api('request',{tool:el('applyTool').value,minutes:Number(el('duration').value),reason:purpose});
 el('purpose').value='';await access();notice('已提交给维护人审批。',true);
});
async function monitor(){
 const v=await api('monitor');
 panel('healthPanel','ops','运行监测','手动检查模拟连接、受影响的工具和近期请求分类。');
 el('checkStatus').textContent=v.network!=='OK'?reason(v.network):v.binding==='OK'?'连接与本人授权正常':reason(v.binding);
 el('impact').textContent='依赖此连接的已发布工具（'+v.tools.length+'）：'+(v.tools.join('、')||'无');
 if(v.retired){
  el('checkStatus').textContent+=' · 旧接口已停服';
  el('impact').textContent+='。仍在使用旧接口：'+(v.blocked.join('、')||'无')+'。请迁移或停用受影响的工具。';
 }
 el('limits').textContent='最近 '+v.samples+' 次调用（最多 60 次），含试调。每个账号每分钟 '+v.perMinute+' 次，最多 '+v.parallel+' 个并行调用。';
 el('counts').replaceChildren();
 for(const [k,label] of Object.entries({success:'成功',denied:'权限拒绝',limited:'限流',timeout:'超时',upstream:'上游故障',other:'其他错误'})){
  const block=node('div',label);block.append(node('strong',v.counts[k]||0));el('counts').append(block)
 }
}
action('ops',monitor);action('checkNow',monitor);
el('findTool').oninput=()=>{
 const q=el('findTool').value.trim().toLowerCase();
 const id=++searchId, userSession=session;
 clearTimeout(searchTimer);
 items=[];el('tools').replaceChildren(new Option('正在检查权限…',''));select();
 searchTimer=setTimeout(async()=>{
  if(id!==searchId||session!==userSession||!bound||admin)return;
  try{
   const v=await api('tools');
   if(id!==searchId||session!==userSession||!bound||admin)return;
   items=readable(v).filter(t=>(t.name+' '+t.description).toLowerCase().includes(q));
   el('tools').replaceChildren(...items.map(t=>new Option(t.name+' · 已发布',t.name)));
   if(!items.length)el('tools').add(new Option('无匹配工具',''));
   if(v.reason)notice(reason(v.reason));select();
  }catch(e){notice(e.message)}
 },180);
};
init().catch(e=>notice(e.message));
