const {test}=require('node:test');
const assert=require('node:assert/strict');
const {readFileSync}=require('node:fs');
const vm=require('node:vm');
const helper=readFileSync('backend/src/main/resources/static/report-refresh.js','utf8');
const studio=readFileSync('backend/src/main/resources/static/studio.js','utf8');
function clock(){
 let next=0;const timers=new Map();
 return {timers,setTimer(fn,delay){timers.set(++next,{fn,delay});return next;},clearTimer(id){timers.delete(id);},
  pop(){assert.equal(timers.size,1);const [id,item]=timers.entries().next().value;timers.delete(id);return item;}};
}
function setup(options={}){
 const time=clock(),context={window:{}};vm.runInNewContext(helper,context);
 return {time,poller:context.window.ReportRefresh.create({eligible:()=>true,refresh:async()=>{},...options,setTimer:time.setTimer,clearTimer:time.clearTimer})};
}
test('eligibility skips network and stop/pause release timers',async()=>{
 let eligible=false,calls=0;const {time,poller}=setup({eligible:()=>eligible,refresh:async()=>{calls++;}});
 poller.start();assert.equal(time.timers.size,1);await time.pop().fn();assert.equal(calls,0);
 eligible=true;await time.pop().fn();assert.equal(calls,1);
 poller.pause();assert.equal(time.timers.size,0);poller.resume();assert.equal(time.pop().delay,0);
 poller.stop();poller.resume();assert.equal(time.timers.size,0);
});
test('an outstanding request cannot overlap or reschedule after stop',async()=>{
 let finish,calls=0,errors=0;const {time,poller}=setup({refresh:()=>{calls++;return new Promise(resolve=>{finish=resolve;});},onError:()=>errors++});
 poller.start();const running=time.pop().fn();poller.start();poller.resume();assert.equal(time.timers.size,0);assert.equal(calls,1);
 poller.stop();finish();await running;assert.equal(time.timers.size,0);assert.equal(errors,0);assert.equal(poller.state().running,false);
});
test('pause while in flight suppresses late failures and resumes one loop',async()=>{
 let reject,errors=0;const {time,poller}=setup({refresh:()=>new Promise((_,fail)=>{reject=fail;}),onError:()=>errors++});
 poller.start();const running=time.pop().fn();poller.pause();reject(new Error('offline'));await running;
 assert.equal(errors,0);assert.equal(poller.state().failures,0);assert.equal(time.timers.size,0);
 poller.resume();assert.equal(time.timers.size,1);
});
test('network failures back off to60s and successful recovery resets cadence',async()=>{
 let failing=true,recovered=0;const delays=[];
 const {time,poller}=setup({refresh:async()=>{if(failing)throw new Error('network');},onError:(_,delay)=>delays.push(delay),onRecovered:()=>recovered++});
 poller.start();for(let i=0;i<5;i++)await time.pop().fn();
 assert.deepEqual(delays,[10000,20000,40000,60000,60000]);
 failing=false;await time.pop().fn();assert.equal(recovered,1);assert.equal(poller.state().failures,0);assert.equal(time.pop().delay,5000);
 poller.stop();
});
test('authentication and permission failures stop automatic requests',async()=>{
 for(const status of [401,403]){
  let observed;const {time,poller}=setup({refresh:async()=>{throw Object.assign(new Error('denied'),{status});},onError:(error,delay)=>{observed=[error.status,delay];}});
  poller.start();await time.pop().fn();assert.deepEqual(observed,[status,null]);assert.equal(time.timers.size,0);assert.equal(poller.state().enabled,false);
 }
});
function pageContext(){
 const update={textContent:''},list={scrollTop:27},history={open:true},historyBody={scrollTop:45};let renders=0;
 const context={refreshVersion:0,selectedLesson:'lesson-one',selectedGroup:'group-one',view:'report',page:0,
  snapshot:{events:[]},report:{requests:[]},JSON,document:{scrollingElement:{scrollTop:180},querySelector:selector=>
   ({'.request-list':list,'.history-fold':history,'.history-fold .nested-content':historyBody}[selector])},
  displayedScope:null,restoring:false,$:()=>update,reportRefreshAllowed:()=>true,rememberPosition:()=>{},
  StudioPosition:{scope:()=> 'report-scope'},render:()=>{renders++;history.open=false;historyBody.scrollTop=0;list.scrollTop=0;}};
 const position=studio.slice(studio.indexOf('function positionScope('),studio.indexOf('function rememberPosition('));
 const body=studio.slice(studio.indexOf('async function refresh('),studio.indexOf('let lastReportInteraction'));
 vm.createContext(context);vm.runInContext(position+body,context);
 return {context,update,list,history,historyBody,renders:()=>renders};
}
test('late background results cannot replace another classroom, view or page',async()=>{
 for(const [field,value] of [['selectedLesson','lesson-two'],['selectedGroup','group-two'],['view','members'],['page',1]]){
  const page=pageContext();const pending=[];page.context.api=()=>new Promise(resolve=>pending.push(resolve));
  const running=page.context.refresh(true);page.context[field]=value;pending[0]({events:['late']});pending[1]({requests:[]});await running;
  assert.equal(page.renders(),0);assert.deepEqual(page.context.snapshot,{events:[]});
 }
});
test('manual activity or a new request invalidates pending background data',async()=>{
 for(const change of [context=>context.refreshVersion++,context=>{context.reportRefreshAllowed=()=>false;}]){
  const page=pageContext();const pending=[];page.context.api=()=>new Promise(resolve=>pending.push(resolve));
  const running=page.context.refresh(true);change(page.context);pending[0]({events:['late']});pending[1]({requests:[]});await running;assert.equal(page.renders(),0);
 }
});
test('identical data does not redraw and changed data preserves reading position',async()=>{
 const page=pageContext();page.context.api=async path=>path.endsWith('/report')?{requests:[]}:{events:[]};
 await page.context.refresh(true);assert.equal(page.renders(),0);
 page.context.api=async path=>path.endsWith('/report')?{requests:[{code:'PENDING',count:3}]}:{events:['new']};
 await page.context.refresh(true);assert.equal(page.renders(),1);assert.equal(page.context.document.scrollingElement.scrollTop,180);
 assert.equal(page.list.scrollTop,27);assert.equal(page.history.open,true);assert.equal(page.historyBody.scrollTop,45);
 assert.match(page.update.textContent,/未回应请求 3 项/);
});
test('a saved request page that no longer exists falls back to the first page',async()=>{
 const page=pageContext();page.context.page=2;
 const visited=[];
 page.context.api=async path=>{visited.push(path);return path.endsWith('/report')?{requests:[]}
  :{events:path.includes('page=0')?['current']:[]};};
 await page.context.refresh(false,{top:180,listTop:27,historyOpen:true,historyTop:45});
 assert.deepEqual(visited.filter(path=>path.includes('?page=')),[
  '/teaching/lessons/lesson-one?page=2&view=REQUESTS','/teaching/lessons/lesson-one?page=0&view=REQUESTS']);
 assert.equal(page.context.page,0);
 assert.equal(page.renders(),1);
 assert.equal(page.list.scrollTop,0);
 assert.equal(page.history.open,true);
});
