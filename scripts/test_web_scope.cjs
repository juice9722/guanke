const {test}=require('node:test');
const assert=require('node:assert/strict');
const vm=require('node:vm');
const fs=require('node:fs');
const path=require('node:path');
const assets=path.join(__dirname,'../backend/src/main/resources/static');
const drain=()=>new Promise(resolve=>setImmediate(resolve));
const deferred=()=>{let resolve;const promise=new Promise(r=>resolve=r);return {promise,resolve};};
function environment(saved,route){
  const elements=new Map(),calls=[],storage=new Map([['classroom-scope:teacher',JSON.stringify(saved)]]);
  class Element{
    constructor(){this.value='';this.hidden=false;this.disabled=false;this.children=[];this.files=[];this.attributes={};this.style={};this.classList={add(){}};}
    replaceChildren(...children){this.children=children;}
    add(option){this.children.push(option);}
    insertRow(){const row=new Element();this.children.push(row);return row;}
    insertCell(){return this.insertRow();}
    createTHead(){return this.insertRow();}
    createTBody(){return this.insertRow();}
    append(...children){this.children.push(...children);}
    setAttribute(name,value){this.attributes[name]=value;}
    removeAttribute(name){delete this[name];}
    querySelectorAll(selector){return this.children.flatMap(child=>[child,...(child.querySelectorAll?.(selector)||[])])
      .filter(child=>selector==='.task-open'&&child.className?.includes('task-open'));}
    focus(){this.focused=true;}
    reset(){elements.get('#file').files=[];}
    querySelector(){return element('#upload button[type="submit"]');}
  }
  function element(id){if(!elements.has(id))elements.set(id,new Element());return elements.get(id);}
  const chart={clear(){},resize(){},setOption(){}};
  const context=vm.createContext({console,AbortController,URLSearchParams,setTimeout,clearTimeout,
    FormData:class{append(){}},crypto:{randomUUID:()=>String(Math.random())},setInterval(){},location:{search:''},window:{addEventListener(){}},
    sessionStorage:{getItem:k=>storage.get(k),setItem:(k,v)=>storage.set(k,v)},
    document:{querySelector:element,createElement:()=>new Element(),hidden:false},
    Option:class{constructor(name,id){this.textContent=name;this.value=id;}},echarts:{init:()=>chart},
    fetch:async(url,options)=>{calls.push(url);const data=await route(url,options);return {ok:true,status:200,json:async()=>data};}});
  vm.runInContext(fs.readFileSync(path.join(assets,'classroom-scope.js'),'utf8'),context);
  context.ClassroomScope=context.window.ClassroomScope;
  vm.runInContext(fs.readFileSync(path.join(assets,'three-class-view.js'),'utf8'),context);
  vm.runInContext(fs.readFileSync(path.join(assets,'dashboard.js'),'utf8'),context);
  return {context,element,calls,storage};
}
const groups=[{id:'A',name:'Software'},{id:'B',name:'DSP'},{id:'C',name:'Other'}];
function common(url){if(url==='/ui/me')return {username:'teacher'};if(url==='/ui/teaching/groups')return groups;}
test('empty saved group never falls back to another group classroom',async()=>{
  const env=environment({group:'B',lesson:'11'},url=>common(url)||[]);
  await drain();await drain();
  assert.equal(env.element('#group').value,'B');assert.equal(env.element('#room').value,'');
  assert.equal(env.element('#file').disabled,true);assert.equal(env.element('#export').hidden,true);
  assert.equal(env.calls.some(url=>url.includes('/classrooms/')),false);
  assert.deepEqual(JSON.parse(env.storage.get('classroom-scope:teacher')),{group:'B',lesson:''});
  env.context.ClassroomScope.write('other-user','A','11');
  assert.equal(env.context.ClassroomScope.read('teacher').group,'B');
});
test('late task response cannot repopulate a newly selected empty group',async()=>{
  const oldTask=deferred();
  const env=environment({group:'A',lesson:'11'},url=>common(url)||
    (url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:url==='/ui/classrooms/11/tasks'?oldTask.promise:[]));
  await drain();await drain();assert.ok(env.calls.includes('/ui/classrooms/11/tasks'));
  env.element('#group').value='B';await env.element('#group').onchange();
  assert.equal(env.element('#file').disabled,true);
  oldTask.resolve([{id:'old-task',status:'SUCCEEDED',createdAt:'2026-09-26',attempts:1,result:null}]);
  await drain();await drain();
  assert.equal(env.element('#task-count').textContent,'0');assert.equal(env.element('#export').hidden,true);
  assert.equal(env.element('#export').href,undefined);assert.equal(env.element('#room').value,'');
});
test('out-of-order classroom list is ignored and selection stays within the new group',async()=>{
  const lateLessons=deferred();
  const env=environment({group:'B',lesson:''},url=>common(url)||
    (url==='/ui/teaching/groups/C/lessons'?lateLessons.promise:[]));
  await drain();await drain();
  env.element('#group').value='C';const pending=env.element('#group').onchange();
  env.element('#group').value='B';await env.element('#group').onchange();
  lateLessons.resolve([{id:33,name:'Stale'}]);await pending;
  assert.equal(env.element('#room').value,'');assert.equal(env.element('#file').disabled,true);
  assert.equal(env.calls.includes('/ui/classrooms/33/tasks'),false);
});
test('saved classroom is restored only if it belongs to the selected group',async()=>{
  const env=environment({group:'A',lesson:'33'},url=>common(url)||
    (url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:[]));
  await drain();await drain();
  assert.equal(env.element('#room').value,'11');assert.equal(env.element('#file').disabled,false);
  assert.equal(env.element('#export').href,'/ui/classrooms/11/export');
  assert.equal(env.calls.includes('/ui/classrooms/33/tasks'),false);
});

test('upload stays bound to its classroom and reuses its key after an uncertain failure',async()=>{
  const pending=deferred(), keys=[];
  const env=environment({group:'A',lesson:'11'},(url,options)=>{
    if(options.method==='POST'){keys.push(options.headers['Idempotency-Key']);return pending.promise.then(()=>{throw new Error('network interrupted');});}
    return common(url)||(url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:[]);
  });
  await drain();await drain();env.element('#file').files=[{name:'classroom.png'}];env.element('#file').onchange();
  const form=env.element('#upload');const event={preventDefault(){},target:form};
  const upload=form.onsubmit(event);
  assert.equal(env.element('#group').disabled,true);assert.equal(env.element('#room').disabled,true);
  await form.onsubmit(event);assert.equal(keys.length,1);
  pending.resolve();await upload;
  assert.equal(env.element('#group').disabled,false);
  await form.onsubmit(event);assert.equal(keys.length,2);assert.equal(keys[0],keys[1]);
});
test('failed classroom lookup clears prior controls and does not show old data',async()=>{
  const env=environment({group:'A',lesson:'11'},url=>{
    if(url==='/ui/teaching/groups/C/lessons')throw new Error('offline');
    return common(url)||(url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:[]);
  });
  await drain();await drain();assert.equal(env.element('#export').hidden,false);
  env.element('#group').value='C';await env.element('#group').onchange();
  assert.equal(env.element('#export').hidden,true);assert.equal(env.element('#file').disabled,true);
  assert.equal(env.element('#room').value,'');assert.equal(env.element('#message').hidden,false);
});

test('historical task stays selected across background refresh and a late newest task cannot overwrite its result',async()=>{
  const latest=deferred();
  const task=(id,n)=>({id,status:'SUCCEEDED',createdAt:'2026-09-26',attempts:1,
    result:{three_class_analysis:{summary:{counts:{engaged:n,confused:0,bored:0,unknown:0},classified_tracks:n,unknown_tracks:0,
      total_tracks:n,coverage:1},tracks:[]}}});
  const next=task('latest-01',5), old=task('old-002',2);
  const env=environment({group:'A',lesson:'11'},url=>common(url)||(
    url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:
      url==='/ui/classrooms/11/tasks'?[next,old]:
        url==='/ui/tasks/latest-01'?latest.promise:old));
  await drain();await drain();
  const button=env.element('#tasks').querySelectorAll('.task-open')[1];
  button.onclick();await drain();await drain();
  assert.equal(env.element('#rate').textContent,'2 / 2');
  assert.equal(env.element('#classification-pie').hidden,false);
  assert.equal(env.element('#classification-counts').children.length,3);
  assert.equal(env.element('#unknown-count').textContent,0);
  assert.equal(button.attributes['aria-current'],'true');
  latest.resolve(next);await drain();
  await env.context.refresh();
  assert.equal(env.element('#rate').textContent,'2 / 2');
  assert.equal(env.calls.filter(url=>url==='/ui/tasks/old-002').length,1);
});

test('a new visit restores the selected task in the active classroom only',async()=>{
  const env=environment({group:'A',lesson:'11'},url=>common(url)||(
    url==='/ui/teaching/groups/A/lessons'?[{id:11,name:'Lesson'}]:
      url==='/ui/classrooms/11/tasks'?['new-task','old-task'].map(id=>({id,status:'SUCCEEDED',createdAt:'2026-09-26',attempts:1})):
        {id:'old-task',result:{summary:{coverage:0}}}));
  env.storage.set('analysis-task:teacher:11','old-task');
  env.storage.set('analysis-task:someone-else:11','new-task');
  await drain();await drain();
  assert.ok(env.calls.includes('/ui/tasks/old-task'));
  assert.equal(env.calls.includes('/ui/tasks/new-task'),false);
});
