// The overview reads the same authorized APIs as each detail screen.
let unified=false;
const icons={
 hubNav:'M3 6h18v14H3z M8 6V3h8v3 M3 11h18 M10 11v3h4v-3',
 overviewNav:'M3 3h7v7H3z M14 3h7v7h-7z M3 14h7v7H3z M14 14h7v7h-7z',
 home:'M12 2 3 7v10l9 5 9-5V7z M3 7l9 5 9-5 M12 12v10 M8 4l9 5',
 flowNav:'M3 3h6v6H3z M15 15h6v6h-6z M6 9v6q0 3 3 3h6 M13 6h5v5',
 shelf:'M12 6C9 4 6 4 3 5v14q5-1 9 1 4-2 9-1V5q-5-1-9 1v14',
 create:'M5 4h8 M5 10h6 M5 16h4 M16 11v10 M11 16h10',
 change:'M6 8a3 3 0 1 0 0-6 3 3 0 1 0 0 6 M6 8v8 M6 16a3 3 0 1 0 0 6 3 3 0 1 0 0-6 M18 8a3 3 0 1 0 0-6 3 3 0 1 0 0 6 M18 8q0 6-6 6H6',
 permissions:'M12 2 4 5v6q0 7 8 11 8-4 8-11V5z M8 11l3 3 5-5',
 history:'M4 9H1V6 M3 9a9 9 0 1 1 1 9 M12 7v6l4 2',
 ops:'M2 12h5l3-9 4 18 3-9h5',
 erp:'M4 6C4 1 20 1 20 6S4 11 4 6v12c0 5 16 5 16 0V6 M4 12c0 5 16 5 16 0'
};
function icon(name){
 const svg=document.createElementNS('http://www.w3.org/2000/svg','svg');
 svg.setAttribute('viewBox','0 0 24 24');svg.setAttribute('aria-hidden','true');
 const path=document.createElementNS(svg.namespaceURI,'path');path.setAttribute('d',icons[name]);
 svg.append(path);return svg;
}
function go(id){
 if(working)return;
 el(id).click();window.scrollTo(0,0);
}
function traceButton(id,label){
 const b=node('button',label,'quiet');
 b.onclick=()=>{el('trace').value=id;go('history')};
 return b;
}
function landing(){
 panel('overview','overviewNav','工作概览','本机演示环境 · 所有账号和库存均为合成数据');
 el('welcome').hidden=false;el('overviewData').hidden=true;
 clearOverview();
}
function clearOverview(){
 for(const id of ['metrics','pulse','focus','recents'])el(id).replaceChildren();
}
function shortcut(id,label,style='quiet'){
 const b=node('button',label,style);b.onclick=()=>{if(id==='history')el('trace').value='';go(id)};return b;
}
function heading(title,nav,link){
 const h=node('div','','row');h.append(node('h2',title),shortcut(nav,link+' →','push quiet'));return h;
}
async function overview(){
 if(!session||!bound)return landing();
 const old=session;
 let tools,flows,library,team,audit;
 try{
  [tools,flows,library,team,audit]=await Promise.all([api('tools'),el('flowNav').hidden?{jobs:[],plans:[]}:api('flows'),
   api('library'),api('access'),admin?api('audit'):null]);
  if(tools.reason)throw Error(reason(tools.reason));
 }catch(e){
  if(old!==session)return;
  panel('overview','overviewNav','工作概览','概览不可用，请检查 ERP 授权和连接后重试。');
  el('welcome').hidden=el('overviewData').hidden=true;el('refreshOverview').hidden=false;
  clearOverview();
  throw e;
 }
 if(old!==session)return;
 const visible=readable(tools);
 const extra=unified?tools.tools.filter(t=>t.name.startsWith('hub_')):[];
 const pending=team.applications.filter(r=>r.state==='PENDING');
 const alerts=flows.jobs.filter(j=>j.delivery==='READY'||j.delivery==='REJECTED');
 const docs=library.entries.filter(e=>e.status==='LIVE');
 const recent=audit?.entries||[];
 panel('overview','overviewNav','工作概览',person(el('user').value)+'　/　'+tools.site+' 站　·　更新于 '+new Date().toLocaleTimeString('zh-CN',{hour12:false}));
 el('welcome').hidden=true;el('overviewData').hidden=el('refreshOverview').hidden=false;
 const tiles=el('metrics');tiles.replaceChildren();
 function metric(nav,title,num,caption){
  const tile=shortcut(nav,'','metric');
  const head=node('span','', 'row');head.append(icon(nav),node('b',title));
  tile.append(head,node('strong',String(num)),node('small',caption));tiles.append(tile);
 }
 metric('home','库存工具',visible.length,'工具工作台 · 本人可用');
 if(!el('flowNav').hidden)metric('flowNav','工作流',flows.plans.filter(p=>p.available).length,flows.jobs.length+' 条可见任务 · 最近 60 条');
 else metric('permissions','待审批',pending.length,'当前可见申请');
 metric('shelf','技能与资料',docs.length,'生效中 · 含模板与口径');
 if(admin)metric('history','成功调用',recent.filter(r=>r.status==='OK').length,'最近 '+recent.length+' 次 · 含试调');
 else metric('permissions','有效票据',team.clients.length,'仅用于本机工具调用');
 const pulse=el('pulse');pulse.replaceChildren();
 const job=flows.jobs[0];
 if(job){
  pulse.append(heading('最近一次巡检','flowNav','查看任务'));
  const jhead=node('div','','row job-head');
  const done=job.status==='DONE';
  jhead.append(node('strong',job.name),node('span',date(job.created),'muted'),
   node('span',done?'查询完成':({RUNNING:'执行中',QUEUED:'排队中',FAILED:'失败',CANCELLED:'已取消',PAUSED:'已暂停'})[job.status],'pill push '+(done?'green':'warn')));
  pulse.append(jhead);
  const steps=node('div','','runline');
  for(const [n,k] of [[job.rows.length+' / '+job.total,'商品已查'],[done?job.low+' 项':'—','低库存'],[done?job.unknown+' 项':'—','待核实']]){
   const d=node('div');d.append(node('strong',n),node('small',k));steps.append(d);
  }
  pulse.append(steps);
  const phase={READY:'摘要待确认',REJECTED:'机器人拒收',SENT:'已送达本机',UNKNOWN:'回执待核对',SKIPPED:'无需通知',NONE:'未生成摘要',SENDING:'发送中'};
  pulse.append(node('p',job.site+' 站　/　'+phase[job.delivery]+'　·　库存来自模拟 ERP'));
 }else{
  pulse.append(heading('业务工具','home','去查询'),node('h3','从一次库存查询开始'),
   node('p','打开工具工作台，查询 B-100。切换到模拟 ERP 修改数量，再次查询以核对返回值。'));
  if(!el('flowNav').hidden)pulse.append(shortcut('flowNav','进入工作流 →','primary actions'));
 }
 const focus=el('focus');focus.replaceChildren(node('h2','工作提醒'));
 function task(id,label,detail){
  const b=shortcut(id,'','todo');b.append(icon(id),node('span',label),node('b',detail,'push'));focus.append(b);
 }
 if(unified)task('hubNav',admin?'新建 API 或录制工具':'工具中心',extra.length+' 个可用 →');
 task('permissions',admin?'待审批申请':'我的申请待审批',pending.length+' 项');
 if(!el('flowNav').hidden)task('flowNav',admin?'待确认或重试的通知':'有摘要的待处理任务',alerts.length+' 条');
 if(admin)task('change','工具版本与依赖','核对 →');
 else task('shelf','技能与业务口径','查看 →');
 const list=el('recents');list.replaceChildren();
 if(admin){
  list.append(heading('最近调用','history','全部审计'));
  const scroll=node('div','','scroll'),table=node('table'),tr=node('tr');
  for(const label of ['时间','工具','账号 / 站点','入口','耗时','结果','追踪'])tr.append(node('th',label));
  table.append(tr);
  for(const x of recent.slice(0,6)){
   const row=node('tr');for(const v of [date(x.at),x.tool,x.user+' / '+x.site,x.channel,x.elapsedMs+' ms'])row.append(node('td',v));
   const result=node('td'),trace=node('td');
   result.append(node('span',x.status==='OK'?'成功':reason(x.status),'pill '+(x.status==='OK'?'green':'warn')));
   trace.append(traceButton(x.traceId,x.traceId.slice(0,8)+' ↗'));row.append(result,trace);table.append(row);
  }
  scroll.append(table);list.append(recent.length?scroll:node('p','暂无调用。'));
 }else{
  list.append(heading('我的工具','home','打开工作台'));
  for(const t of visible){
   const b=shortcut('home','','todo');b.append(icon('home'),node('strong',t.name),node('span',t.description,'muted'));
   b.onclick=()=>{el('tools').value=t.name;go('home')};list.append(b);
  }
  for(const t of extra){
   const b=node('button',t.name+' · '+t.description,'todo');
   b.onclick=()=>{if(!working){el('hubNav').dataset.select=t.name;go('hubNav')}};
   list.append(b);
  }
  if(!visible.length&&!extra.length)list.append(node('p','暂无可用工具，请检查 ERP 授权，或在访问权限中申请。'));
 }
}
document.addEventListener('DOMContentLoaded',()=>{
 for(const id of Object.keys(icons))el(id).prepend(icon(id));
 const close=()=>{document.body.classList.remove('navOpen');el('toggleNav').setAttribute('aria-expanded','false')};
 el('toggleNav').onclick=()=>{const on=document.body.classList.toggle('navOpen');el('toggleNav').setAttribute('aria-expanded',String(on))};
 document.addEventListener('keydown',e=>{if(e.key==='Escape'){close();el('manual').open=false}});
 document.addEventListener('click',e=>{
  if(!e.target.closest('#toggleNav'))close();
  if(!e.target.closest('#manual'))el('manual').open=false;
  if(e.target.closest('nav button')){
   window.scrollTo(0,0);
   if(e.isTrusted&&e.target.closest('#history'))el('trace').value='';
  }
 },true);
 el('startAuth').onclick=()=>go('link');
 action('overviewNav',overview);action('refreshOverview',overview);
 document.addEventListener('library-clear',clearOverview);
});
