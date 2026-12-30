(()=>{
 const status={QUEUED:'排队中',RUNNING:'执行中',FAILED:'查询失败',PAUSED:'重启暂停',DONE:'查询完成',CANCELLED:'已取消'};
 const delivery={READY:'等待确认',SENT:'已送达',REJECTED:'拒收 · 可重试',SENDING:'发送中',UNKNOWN:'送达未确认',SKIPPED:'无需通知',NONE:'—'};
 const modes={LOW:'低库存或待核实才提醒',ALL:'每次生成摘要',REPORT:'仅保留报告'};
 const channel={feishu:'飞书',wecom:'企业微信'};
 Object.assign(words,{FLOW_CAPACITY:'演示容量已满',RESERVED_FLOW:'flow_ 前缀仅用于工作流',INVALID_THRESHOLD:'请检查库存阈值',
  INVALID_when:'请输入站点时间',
  SEND_DENIED:'查询权限不包含发送权限',APPROVE_CLOCK:'请先重新批准定时身份',SERVICE_DENIED:'定时身份没有该工具权限',
  JOB_CHANGED:'任务状态已改变，请刷新',JOB_UNAVAILABLE:'任务不存在或无权查看',CONFIRM_REQUIRED:'请先核对目标群和内容',
  RESTART:'服务重启后需重新提交只读步骤'});
 const val=id=>el(id).value.trim(),txt=(id,t)=>el(id).textContent=t;
 let data,jobId='',catalog,poll,epoch=0,lastRef='',pendingKey;
 const selected=()=>data?.plans.find(x=>x.name===val('flowSelect'));
 const task=()=>data?.jobs.find(x=>x.id===jobId);
 function reset(){
  epoch++;clearTimeout(poll);data=catalog=null;pendingKey=null;jobId=lastRef='';
  for(const id of ['flowSelect','flowRows','flowSteps','jobMessage','jobResults','jobMeta','flowSource','recipient','flowExample','clockState'])el(id).replaceChildren();
  el('jobView').hidden=el('clockBox').hidden=el('builder').hidden=true;
  el('confirmSend').checked=el('simulateReject').checked=false;
 }
 document.addEventListener('library-clear',reset);
 function renderPlan(){
  const p=selected();const box=el('flowSteps');box.replaceChildren();
  el('clockBox').hidden=!admin||!p;
  el('flowRun').disabled=el('flowTicket').disabled=!p?.available;
  if(!p){box.append(node('p','暂无可用流程'));txt('flowExample','');return}
  const steps=['读取 '+p.tool+' v'+p.version+' · '+p.skus.join('、'),
   '库存 ≤ '+p.threshold+' 件 · '+(p.failure==='STOP'?'异常中止':'缺失或超时待核实'),
   modes[p.mode]+(p.mode==='REPORT'?'':' · '+channel[p.channel])];
  steps.forEach((t,i)=>{const row=node('div');row.append(node('b','0'+(i+1)),t);box.append(row)});
  if(!p.available)box.append(node('p','工具版本或权限已变化，请重新核对并新建流程。','warn'));
  txt('flowExample',p.name+' · 参数 {"requestId":"stock-001"}，同一编号再次调用可查进度。票据仅限该流程，15 分钟内有效，不能发消息。BEAR_STUDIO_PORT='+location.port);
  const c=p.clock;
  txt('clockState',c?.error?reason(c.error):c?.enabled?'下次执行：'+new Date(c.next).toLocaleString('zh-CN',{timeZone:data.zone})+' · '+data.zone:c?.last?'上次任务 '+c.last.slice(0,8)+' · 当前无后续排期':'未启用，重新批准将替换当前排期。');
 }
 function rowOf(...cells){
  const tr=node('tr');for(const cell of cells)tr.append(node('td',String(cell)));return tr;
 }
 function renderTask(){
  const job=task();
  el('jobView').hidden=!job;
  if(!job)return;
  const ref=job.id+job.delivery+job.attempt;
  if(lastRef!==ref){lastRef=ref;el('confirmSend').checked=el('simulateReject').checked=false}
  txt('jobTitle',job.name+' · '+job.rows.length+' / '+job.total);
  txt('jobStatus',status[job.status]);
  txt('jobMeta',job.user+' · '+job.site+' · 第 '+job.attempt+' 次执行 · '+job.id);
  const bar=el('jobProgress');bar.max=job.total;bar.value=job.rows.length;
  const box=el('jobResults');box.replaceChildren();
  if(job.error)box.append(node('strong',job.step+' · '+reason(job.error)));
  else if(job.status==='RUNNING')box.append(node('p','当前步骤：'+job.step));
  if(job.rows.length){
   const scroll=node('div','','scroll');const grid=node('table');
   const h=node('tr');for(const t of ['商品','可售件数','结论','快照时间']) h.append(node('th',t));grid.append(h);
   const details=node('details');details.append(node('summary','查看调用编号'));
   for(const r of job.rows){
    grid.append(rowOf(r.sku,r.quantity??'—',r.error?reason(r.error):r.low?'低库存':'正常',r.asOf?date(r.asOf):'—'));
    details.append(node('p',r.sku+' · '+r.traceId));
   }
   scroll.append(grid);box.append(scroll,details);
   if(admin)for(const r of job.rows)if(r.traceId)details.append(traceButton(r.traceId,'查看 '+r.sku+' 调用审计'));
  }
  if(job.delivery==='SKIPPED')box.append(node('p','未触发通知条件，仅保留查询报告。'));
  el('jobCancel').hidden=!['QUEUED','RUNNING'].includes(job.status);
  el('jobRetry').hidden=!['FAILED','PAUSED'].includes(job.status);
  el('jobSend').hidden=!job.message;
  if(job.message){
   txt('deliveryState',delivery[job.delivery]);txt('jobMessage',job.message);
   txt('recipient',channel[job.channel]+' · '+job.group+' · 确认人：owner · 已尝试 '+job.sendCount+' 次');
   el('sendActions').hidden=!data.canSend||!['READY','REJECTED'].includes(job.delivery);
   txt('deliveryHint',!data.canSend?'只有维护人可确认发送自己或定时身份的任务。':
    job.delivery==='UNKNOWN'?'回执不确定，请人工核对，系统不会自动重发。':
    job.delivery==='REJECTED'?'本次明确拒收。可重新确认并只重试发送，不会重复查询。':'只发送摘要至本机模拟机器人，不连接真实群聊。');
  }
 }
 function records(){
  const list=el('flowRows');list.replaceChildren();txt('flowTotal',data.jobs.length+' 条');
  if(!data.jobs.length)list.append(node('p','还没有任务，选择工作流后点击「提交任务」。'));
  if(!task())jobId=data.jobs[0]?.id||'';
  for(const j of data.jobs){
   const btn=node('button','','row'+(j.id===jobId?' selected':''));
   btn.append(node('strong',j.name),node('span',j.user+' · '+date(j.created),'muted'),node('span',status[j.status],'pill push'),
    node('span',delivery[j.delivery],'pill '+(j.delivery==='SENT'?'green':'')));
   btn.onclick=()=>{if(!working){jobId=j.id;records()}};
   list.append(btn);
  }
  renderTask();
 }
 async function load(open=false,name=val('flowSelect')){
  if(!session||!bound)throw Error('请先登录并授权 ERP');
  const seq=++epoch;clearTimeout(poll);
  let response;
  try{response=await api('flows')}catch(e){reset();throw e}
  if(seq!==epoch||(!open&&el('flowPanel').hidden))return;
  if(open&&admin){
   catalog=await api('catalog');
   el('flowSource').replaceChildren(...Object.values(catalog.tools).filter(t=>t.status==='LIVE')
    .map(t=>new Option(t.name+' v'+catalog.tracks[t.name].history.length,t.name)));
  }
  data=response;
  if(open)panel('flowPanel','flowNav','工作流与通知','异步读取库存，按条件生成摘要。预览与发送分开，消息仅送至本机模拟收件箱。');
  el('builder').hidden=!admin;
  txt('flowSite','本人站点 · '+data.site);
  el('flowSelect').replaceChildren(...data.plans.map(p=>new Option(p.title+' · '+p.name,p.name)));
  if(data.plans.some(x=>x.name===name))el('flowSelect').value=name;
  renderPlan();records();
  if(data.jobs.some(j=>['QUEUED','RUNNING'].includes(j.status)||j.delivery==='SENDING')||data.plans.some(p=>p.clock?.enabled)){
   const busy=data.jobs.some(j=>['QUEUED','RUNNING'].includes(j.status));
   poll=setTimeout(async function refresh(){
    if(seq!==epoch||el('flowPanel').hidden)return;
    if(working){poll=setTimeout(refresh,600);return}
    try{await load()}catch(e){if(!el('flowPanel').hidden){reset();notice(e.message)}}
   },busy?650:2200);
  }
 }
 document.addEventListener('studio-idle',()=>{if(!el('flowPanel').hidden&&data)renderPlan()});
 action('flowNav',()=>load(true));action('flowRefresh',()=>load(true));
 el('flowSelect').onchange=()=>{pendingKey=null;renderPlan()};
 action('flowRun',async()=>{
  const name=val('flowSelect');
  if(!pendingKey||pendingKey.name!==name)pendingKey={name,id:crypto.randomUUID()};
  const result=await api('tools/'+name,{requestId:pendingKey.id});
  pendingKey=null;jobId=result.id;await load();notice('任务已受理。同一请求编号不会重复执行。',true);
 });
 action('flowTicket',async()=>{
  const v=await api('client',{only:val('flowSelect'),minutes:15});
  try{await navigator.clipboard.writeText(v.ticket);notice('流程票据已复制，用于本机 BEAR_TOOL_TICKET。',true)}
  catch{await api('revoke-client',{id:v.id});throw Error('复制失败，已注销票据。')}
 });
 action('flowCreate',async()=>{
  const tool=val('flowSource'),name=val('flowName');
  if(!/^flow_[a-z0-9_]{1,38}$/.test(name))throw Error('标识需以 flow_ 开头，后面使用小写英文、数字或下划线');
  if(!catalog.tracks[tool])throw Error('请先发布工具');
  await api('flows',{tool,name,version:catalog.tracks[tool].history.length,title:val('flowTitle'),
   skus:val('flowSkus').split(/[,，]/).map(x=>x.trim()),threshold:el('threshold').valueAsNumber,
   failure:val('onError'),mode:val('flowMode'),channel:val('flowChannel')});
  await load(true,name);notice('已发布，可从 MCP 客户端刷新目录。',true);
 });
 for(const [id,op] of [['jobCancel','cancel'],['jobRetry','retry']])action(id,async()=>{
  await api('flows/job',{id:jobId,action:op});await load();
 });
 for(const [id,time] of [['setDaily','daily'],['setOnce','once'],['clockOff','off']])action(id,async()=>{
  await api('flows/clock',{name:val('flowSelect'),when:time==='daily'?val('flowTime'):time});
  await load();notice(time==='off'?'任务授权已关闭。':'已批准定时身份执行，只生成预览。',true);
 });
 action('jobConfirm',async()=>{
  if(!el('confirmSend').checked)throw Error('请先核对目标群和内容');
  const result=await api('flows/send',{id:jobId,confirm:true,simulateFailure:el('simulateReject').checked});
  await load();notice(delivery[result.delivery],result.delivery==='SENT');
 });
})();
