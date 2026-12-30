const el=id=>document.getElementById(id);
const people=['owner','lin','mei'];
const identities=[...people,'watch'];
const entry=new URLSearchParams(location.hash.slice(1));
const target=entry.get('from');
const popup=window.opener && /^http:\/\/127\.0\.0\.1:\d+$/.test(target);
el('fixture').hidden=!!popup;
if(people.includes(entry.get('user'))) el('user').value=entry.get('user');
function changed(){el('pin').value='610'+people.indexOf(el('user').value);el('code').hidden=true;el('msg').textContent='';}
el('user').onchange=changed;changed();
async function api(path,data){
 const r=await fetch(path,data?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)}:{});
 if(!r.ok)throw Error('请核对模拟账号、口令或输入值');
 return r.json();
}
el('grant').onclick=async()=>{
 try{
  const {code}=await api('/code',{user:el('user').value,pin:el('pin').value});
  if(popup){window.opener.postMessage({code},target);window.close();return;}
  el('code').hidden=false;el('code').value=code;el('code').select();
  el('msg').textContent='复制一次性绑定码到工作台，2 分钟内有效。';
 }catch(e){el('msg').textContent=e.message}
};
function display(v){
 el('quantity').value=v.quantity;el('slow').checked=v.slow;el('retired').checked=!!v.retired;
 identities.forEach(p=>el(p).checked=v.revoked.includes(p));
}
async function save(v){
 try{await api('/fixture',v);display(v);el('feedback').textContent='已保存。返回工作台重新查询即可。'}
 catch(e){el('feedback').textContent=e.message}
}
el('apply').onclick=()=>save({quantity:el('quantity').valueAsNumber,retired:el('retired').checked,slow:el('slow').checked,revoked:identities.filter(p=>el(p).checked)});
el('reset').onclick=()=>save({quantity:24,retired:false,slow:false,revoked:[]});
if(!popup){
 api('/status').then(display).catch(e=>el('feedback').textContent=e.message);
 let data;
 function render(){
  const user=data.people.find(u=>u.user===el('scopeUser').value);
  el('scopeList').replaceChildren();
  for(const r of data.resources){
   const label=document.createElement('label'),box=document.createElement('input');
   box.type='checkbox';box.value=r.id+'.read';box.disabled=!user.base.includes(box.value);
   box.checked=!box.disabled&&!user.blocked.includes(box.value);
   label.append(box,' '+r.title);el('scopeList').append(label);
  }
 }
 async function load(){
  data=await api('/access-demo');render();
 }
 el('scopeUser').onchange=()=>{el('scopeMessage').textContent='';if(data)render()};
 el('scopeSave').onclick=async()=>{
  if(!data)return;
  try{
   el('scopeSave').disabled=el('scopeUser').disabled=true;
   const blocked=[...el('scopeList').querySelectorAll('input:enabled:not(:checked)')].map(x=>x.value);
   await api('/access-demo',{user:el('scopeUser').value,blocked});await load();
   el('scopeMessage').textContent=' 已保存，下一次请求生效。';
  }catch(e){el('scopeMessage').textContent=e.message}
  finally{el('scopeSave').disabled=el('scopeUser').disabled=false}
 };
 load().catch(e=>el('scopeMessage').textContent=e.message);
}
