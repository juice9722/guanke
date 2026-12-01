'use strict';
const csrfToken=document.querySelector('meta[name=csrf-token]').content;
const csrfName=document.querySelector('meta[name=csrf-header]').content;
const statusLine=document.querySelector('#account-status');
let dialogVersion=0,busy=false,verified=false,loginPath='/login';
const newFields=document.querySelector('#new-password-fields');
const passwordSubmit=document.querySelector('#password-submit');
const oldField=document.querySelector('[name=oldPassword]');
let verificationTimer,verificationVersion=0,verificationPending='',pendingVersion=-1;
const verificationLine=document.querySelector('#password-verification');
function resetVerification(){verified=false;verificationVersion++;oldField.removeAttribute('aria-invalid');newFields.disabled=true;passwordSubmit.disabled=true;verificationLine.textContent='';}
oldField.addEventListener('input',()=>{resetVerification();statusLine.hidden=true;clearTimeout(verificationTimer);if(oldField.value.length>=8)verificationTimer=setTimeout(verifyCurrent,700);});
oldField.addEventListener('blur',()=>{clearTimeout(verificationTimer);if(oldField.value&&!verified)verifyCurrent();});
async function verifyCurrent(){
 if(!passwordDialog.open||!oldField.value||verificationPending===oldField.value&&pendingVersion===verificationVersion)return;
 const version=++verificationVersion,current=oldField.value,dialog=dialogVersion;
 verificationPending=current;pendingVersion=version;
 verificationLine.textContent='正在验证…';
 try{await request('/me/password/verify',{currentPassword:current});
  if(version!==verificationVersion||dialog!==dialogVersion||!passwordDialog.open)return;
  verified=true;newFields.disabled=false;passwordSubmit.disabled=false;oldField.removeAttribute('aria-invalid');verificationLine.textContent='✓ 当前密码正确';
 }catch(error){if(version!==verificationVersion||dialog!==dialogVersion||!passwordDialog.open)return;verified=false;newFields.disabled=true;passwordSubmit.disabled=true;oldField.setAttribute('aria-invalid','true');verificationLine.textContent=error.message;}
 finally{if(verificationPending===current)verificationPending='';}
}
const passwordDialog=document.querySelector('#password-dialog');
document.querySelector('#edit-password').onclick=()=>{dialogVersion++;statusLine.hidden=true;passwordDialog.showModal();};
document.querySelector('#cancel-password').onclick=()=>passwordDialog.close();
passwordDialog.addEventListener('close',()=>{clearTimeout(verificationTimer);dialogVersion++;document.querySelector('#password-form').reset();resetVerification();});
async function request(path,body){
 const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),20000);
 try{
  const response=await fetch('/ui'+path,{method:body?'POST':'GET',headers:{[csrfName]:csrfToken,'Content-Type':'application/json'},body:body?JSON.stringify(body):undefined,signal:controller.signal});
  if(response.redirected){location.href=response.url;throw new Error('请重新登录');}
  const text=await response.text();let data={};try{data=text?JSON.parse(text):{};}catch{}
  if(!response.ok)throw new Error(data.message||`请求失败 (${response.status})`);return data;
 }catch(error){if(error.name==='AbortError')throw new Error('请求超时，未确认成功，请核对后重试。');throw error;}
 finally{clearTimeout(timer);}
}
function show(message,error=false){const target=passwordDialog.open?statusLine:document.querySelector('#account-load-error');target.hidden=false;target.className=error?'notice error':'notice';target.textContent=message;}
async function action(work){if(busy)return;busy=true;try{await work();}catch(error){show(error.message,true);}finally{busy=false;}}
document.querySelector('#password-form').onsubmit=async event=>{
 event.preventDefault();if(busy)return;busy=true;passwordSubmit.disabled=true;oldField.readOnly=true;
 const version=dialogVersion;const current=oldField.value;statusLine.hidden=true;
 try{
  if(!verified)throw new Error('请先验证当前密码');
  {
   const values=Object.fromEntries(new FormData(event.target));
   if(values.newPassword!==values.confirmPassword)throw new Error('两次输入的新密码不一致');
   await request('/me/password',{oldPassword:current,newPassword:values.newPassword});
   event.target.reset();location.href=loginPath+'?password-changed';
  }
 }catch(error){
  if(!passwordDialog.open||version!==dialogVersion)return;
  if(error.message.includes('当前密码错误'))resetVerification();
  show(error.message,true);
  if(!verified){oldField.setAttribute('aria-invalid','true');oldField.focus();}
 }finally{busy=false;passwordSubmit.disabled=!verified;oldField.readOnly=false;}
};

action(async()=>{const me=await request('/me');document.querySelector('#password-form').setAttribute('data-login-account',me.username);const admin=me.role==='ADMIN',teacher=me.role==='TEACHER';loginPath=admin?'/admin/login':'/login';document.querySelectorAll('.admin-only').forEach(el=>el.hidden=!admin);document.querySelectorAll('.teacher-only').forEach(el=>el.hidden=!teacher);document.querySelector('#account-home').href=admin?'/users':'/studio';document.querySelector('#account-username').textContent=me.realName&&me.realName!==me.username?me.realName+' · '+me.username:me.username;document.querySelector('#edit-password').disabled=false;document.querySelector('#identity').textContent=me.realName||me.username;document.querySelector('#account-avatar').textContent=me.username.slice(0,1).toUpperCase();document.querySelector('#closure-setting').hidden=admin;if(me.passwordChangeRequired){show('请先修改管理员重置的临时密码。');document.querySelector('#edit-password').click();}});

const closureDialog=document.querySelector('#closure-dialog');
document.querySelector('#open-closure').onclick=()=>closureDialog.showModal();
document.querySelector('#cancel-closure').onclick=()=>closureDialog.close();
closureDialog.addEventListener('close',()=>document.querySelector('#closure-form').reset());
document.querySelector('#closure-form').onsubmit=async event=>{
 event.preventDefault();if(busy)return;busy=true;
 const form=event.target,submit=form.querySelector('button[type=submit],button:not([type])');submit.disabled=true;
 try{const data=Object.fromEntries(new FormData(form));const receipt=await request('/me/closure',{password:data.password,confirmed:data.confirmed==='on'});
  form.reset();sessionStorage.setItem('closureReceipt',receipt.id);location.href='/login?closure-requested';
 }catch(error){document.querySelector('#closure-error').textContent=error.message;}
 finally{busy=false;submit.disabled=false;}
};
