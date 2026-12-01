const {test}=require('node:test');
const assert=require('node:assert/strict');
const {inspect,attach}=require('../backend/src/main/resources/static/password-feedback.js');

function setup(){
  const node=()=>({value:'',dataset:{},attrs:{},listeners:{},textContent:'',hidden:false,
    addEventListener(name,fn){this.listeners[name]=fn;},
    setAttribute(name,value){this.attrs[name]=value;},removeAttribute(name){delete this.attrs[name];},
    setCustomValidity(value){this.validationMessage=value;},focus(){this.focused=true;},
    closest(){return {insertAdjacentElement(){}};}});
  const password=node(),confirmation=node(),rules=[node(),node()],lines=[];
  const form=node();
  form.querySelector=selector=>selector==='[data-password-primary]'?password:selector==='[name=confirmPassword]'?confirmation:null;
  form.querySelectorAll=()=>rules;
  global.document={createElement:()=>{const line=node();lines.push(line);return line;}};
  attach(form,0);
  delete global.document;
  return {password,confirmation,rules,lines,form,input(field,value){field.value=value;field.listeners.input();}};
}

test('untouched password and confirmation are neutral; invalid edits stay red until corrected',()=>{
  const f=setup();
  assert.equal(f.password.attrs['aria-invalid'],undefined);
  assert.equal(f.rules[0].dataset.state,'neutral');
  assert.ok(f.lines.every(line=>line.hidden));
  f.input(f.password,'a');
  assert.equal(f.password.attrs['aria-invalid'],'true');
  f.input(f.password,'abcdefghi');
  assert.equal(f.password.attrs['aria-invalid'],'true');
  assert.match(f.lines[0].textContent,/至少两类/);
  f.input(f.password,'Lesson29!');
  assert.equal(f.password.attrs['aria-invalid'],undefined);
  assert.ok(f.lines[0].hidden);
  assert.ok(f.rules.every(rule=>rule.dataset.state==='valid'));
  assert.ok(f.lines[1].hidden);
});
test('editing confirmation and later changing the source password revalidates the pair',()=>{
  const f=setup();f.input(f.password,'Lesson29!');f.input(f.confirmation,'Lesson2');
  assert.equal(f.confirmation.attrs['aria-invalid'],'true');
  f.input(f.confirmation,'Lesson29!');assert.ok(f.lines[1].hidden);
  f.input(f.password,'Lesson30!');assert.equal(f.confirmation.attrs['aria-invalid'],'true');
  f.input(f.confirmation,'Lesson30!');assert.ok(f.lines[1].hidden);
});
test('clearing an edited password retains required feedback; reset restores neutral state',async()=>{
  const f=setup();f.input(f.password,'a');f.input(f.password,'');
  assert.match(f.lines[0].textContent,/请填写/);
  f.form.listeners.reset();await Promise.resolve();
  assert.ok(f.lines[0].hidden);assert.equal(f.rules[0].dataset.state,'neutral');
});
test('submitting an untouched empty password shows inline required feedback',()=>{
  const f=setup();let prevented=false;
  f.password.listeners.invalid({preventDefault(){prevented=true;}});
  assert.ok(prevented);assert.ok(f.password.focused);assert.equal(f.password.attrs['aria-invalid'],'true');
});
test('length boundaries, two classes, common passwords and account equality remain enforced',()=>{
  for(const value of ['Abcdef1','Abcdef1234567890!','abcdefgh','password123','Teacher1']){
    assert.notEqual(inspect(value,'teacher1').error,'');
  }
  for(const value of ['Abcdef12','Abcdef1234567890','课程学习状态测试12']){
    assert.equal(inspect(value).error,'');
  }
});
