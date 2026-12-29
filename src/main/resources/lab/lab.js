const el = id => document.getElementById(id);
const titles = {inventory_lookup:'库存查询', ask_business_data:'经营问数', cod_reconcile:'COD 回款核对'};
const policies = {
  ops:'运营角色只开放库存查询。',
  analyst:'此测试 Token 仅选择了库存与经营问数。',
  split:'订单属于沙特站，财务属于卡塔尔站。授权站点没有交集，无法对账。',
  finance:'三项业务权限都覆盖沙特站。切换到「站点错配」，观察对账工具的变化。'
};
let selected, revision = 0;
function clear(message) {
  el('meta').textContent = el('result').textContent = '';
  el('summary').textContent = message;
  el('copy').disabled = true;
  el('copy').textContent = '复制 JSON';
}
function example(site) {
  el('args').value = JSON.stringify({site:site || selected.sites[0],
    [selected.parameter]:selected.options[0]}, null, 2);
}
function summary(body) {
  if (body.error) return ({
    FORBIDDEN:'权限不足，当前身份无权执行该请求',
    INVALID_INPUT:'请检查参数名称、类型和示例取值',
    BODY_TOO_LARGE:'请求体超过 8 KiB'
  })[body.error] || body.error;
  const d = body.data;
  if ('available' in d) return d.sku + ' · 可售 ' + d.available + ' 件';
  if ('delta' in d) return 'GMV 变化 ' + d.delta.toLocaleString() + ' ' + d.currency + '（' + d.changePct + '%）';
  if ('difference' in d) return '待核对差额 ' + d.difference + ' ' + d.currency;
  return '执行成功';
}
async function run() {
  const id = ++revision, start = performance.now();
  clear('正在请求…');
  el('run').disabled = true;
  try {
    const res = await fetch(el('path').textContent,{method:'POST',headers:{'Content-Type':'application/json'},body:el('args').value});
    const body = await res.json();
    if (revision !== id) return;
    el('meta').className = res.ok ? 'ok' : 'bad';
    el('meta').textContent = 'HTTP ' + res.status + '　·　' + Math.round(performance.now()-start) + ' ms';
    el('summary').textContent = summary(body);
    el('result').textContent = JSON.stringify(body, null, 2);
    el('copy').disabled = false;
  } catch {
    if (revision === id) clear('无法读取响应，请检查本地服务');
  } finally {
    if (revision === id) el('run').disabled = false;
  }
}
function select(tool, url) {
  selected = tool;
  for (const b of el('tools').children) b.setAttribute('aria-pressed', b.value === tool.name);
  el('path').textContent = url + '/' + tool.name;
  el('desc').textContent = tool.description;
  example();
  run();
}
async function load() {
  const id = ++revision, profile = el('profile').value, url = '/api/demo/' + profile + '/tools';
  el('tools').replaceChildren();
  el('count').textContent = '–';
  el('args').value = el('desc').textContent = el('path').textContent = '';
  el('policy').textContent = policies[profile];
  clear('正在读取工具列表…');
  for (const key of ['run','deny','reset','args']) el(key).disabled = true;
  try {
    const res = await fetch(url);
    const {tools} = await res.json();
    if (revision !== id) return;
    if (!res.ok || !Array.isArray(tools)) throw Error();
    el('health').className = 'ok';
    el('health').textContent = '●　服务已连接';
    el('count').textContent = tools.length;
    if (!tools.length) return clear('当前身份没有可用工具');
    for (const t of tools) {
      const b = document.createElement('button'), small = document.createElement('small');
      b.value = small.textContent = t.name;
      b.append(titles[t.name] || t.name, small);
      b.onclick = () => select(t,url);
      el('tools').append(b);
    }
    for (const key of ['deny','reset','args']) el(key).disabled = false;
    select(tools[0],url);
  } catch {
    if (revision !== id) return;
    el('health').className = 'bad';
    el('health').textContent = '●　服务不可用';
    clear('请确认实验服务正在运行');
  }
}
el('profile').onchange = load;
el('run').onclick = run;
el('deny').onclick = () => {example('QA'); run();};
el('reset').onclick = () => {example(); run();};
el('args').oninput = () => {revision++; clear('参数已修改，请重新运行'); el('run').disabled = false;};
el('copy').onclick = async () => {
  try {await navigator.clipboard.writeText(el('result').textContent);el('copy').textContent='已复制';}
  catch {el('copy').textContent='请手动复制';}
};
load();
