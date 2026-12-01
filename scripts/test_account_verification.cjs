const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const source=fs.readFileSync('backend/src/main/resources/static/account.js','utf8');
function form(){
 const nodes=new Map();
 const el=id=>{if(!nodes.has(id))nodes.set(id,{value:'',disabled:false,open:false,content:'token',listeners:{},attrs:{},addEventListener(k,f){this.listeners[k]=f;},removeAttribute(k){delete this.attrs[k];},setAttribute(k,v){this.attrs[k]=v;},showModal(){this.open=true;},close(){this.open=false;this.listeners.close();},reset(){old.value='';},focus(){}});return nodes.get(id);};
 const old=el('[name=oldPassword]'), dialog=el('#password-dialog');
 const requests=[];const timers=[];
 const context={document:{querySelector:el,querySelectorAll:()=>[]},location:{},AbortController,setTimeout:f=>{timers.push(f);return f;},clearTimeout:()=>{},fetch:(url)=>{
  if(url==='/ui/me')return Promise.resolve({ok:true,text:async()=>JSON.stringify({username:'teacher',role:'TEACHER'})});
  return new Promise(resolve=>requests.push({resolve:ok=>resolve({ok,text:async()=>ok?'{}':'{"message":"当前密码错误"}'})}));
 }};
 vm.runInNewContext(source,context);
 el('#edit-password').onclick();
 return {el,old,dialog,requests,change(value){old.value=value;old.listeners.input();},verify:()=>vm.runInNewContext('verifyCurrent()',context),timers};
}
test('wrong current password keeps both new fields and submit disabled',async()=>{
 const f=form();f.change('wrong-secret');const work=f.verify();f.requests[0].resolve(false);await work;
 assert.equal(f.el('#new-password-fields').disabled,true);assert.equal(f.el('#password-submit').disabled,true);assert.equal(f.old.attrs['aria-invalid'],'true');
});
test('same-page verification unlocks fields and editing revokes it',async()=>{
 const f=form();f.change('test-secret');const work=f.verify();f.requests[0].resolve(true);await work;
 assert.equal(f.el('#new-password-fields').disabled,false);assert.equal(f.el('#password-verification').textContent,'✓ 当前密码正确');
 f.change('changed-secret');assert.equal(f.el('#new-password-fields').disabled,true);
});
test('blur during pending verification does not send the same check twice',async()=>{
 const f=form();f.change('test-secret');const work=f.verify();f.old.listeners.blur();assert.equal(f.requests.length,1);f.requests[0].resolve(true);await work;
});
test('out-of-order or closed-dialog success cannot unlock new password fields',async()=>{
 const f=form();f.change('old-secret');const first=f.verify();f.change('changed-secret');f.requests[0].resolve(true);await first;
 assert.equal(f.el('#new-password-fields').disabled,true);
 const second=f.verify();f.dialog.close();f.requests[1].resolve(true);await second;assert.equal(f.el('#new-password-fields').disabled,true);
});
