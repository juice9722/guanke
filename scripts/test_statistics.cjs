const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const drain=()=>new Promise(resolve=>setImmediate(resolve));
const asset=fs.readFileSync(path.join(__dirname,'../backend/src/main/resources/static/statistics.js'),'utf8');
const deadline=fs.readFileSync(path.join(__dirname,'../backend/src/main/resources/static/request-deadline.js'),'utf8');
function fixture(distribution,total,overrides={}){
  return {from:'2026-10-12',to:'2026-10-13',kind:'FEELING',total,participants:2,distribution,
    hourly:[{hour:9,code:distribution[0]?.code||'ENGAGED',count:1}],records:[{createdAt:'2026-10-12T01:00:00Z',lessonId:1,author:'synthetic',code:'ENGAGED',note:'',state:'RECORDED'}],...overrides};
}
function environment(initial,{reducedMotion=false}={}){
  const elements=new Map(),charts=new Map(),requests=[],listeners=new Map();let data=initial,failure;
  class Element{
    constructor(id){this.id=id;this.children=[];this.value=id==='kind'?'FEELING':'';this.hidden=false;this.disabled=false;this.style={};this.attributes={};}
    set textContent(value){this.text=String(value);this.children=[];}
    get textContent(){return (this.text||'')+this.children.map(child=>child.textContent).join('');}
    replaceChildren(...children){this.text='';this.children=children;}
    insertRow(){const row=new Element();this.children.push(row);return row;}
    insertCell(){return this.insertRow();}
    append(...children){this.children.push(...children);}
    setAttribute(name,value){this.attributes[name]=value;}
    removeAttribute(name){delete this[name];}
  }
  function element(id){if(!elements.has(id)){elements.set(id,new Element(id));}return elements.get(id);}
  const context=vm.createContext({console,Intl,Date,URLSearchParams,AbortSignal:{},AbortController,setTimeout,clearTimeout,
    FormData:class{constructor(){return new Map(['from','to','kind'].map(id=>[id,element(id).value]));}},
    document:{getElementById:element,createElement:()=>new Element(),createTextNode:text=>({textContent:text})},
    window:{matchMedia:()=>({matches:reducedMotion}),addEventListener:(name,callback)=>listeners.set(name,callback)},
    echarts:{init:node=>{const chart={resizes:0,clears:0,setOption(options){this.options=options;},clear(){this.clears++;this.options=null;},dispose(){this.clear();},resize(){this.resizes++;}};charts.set(node.id,chart);return chart;}},
    fetch:async url=>{requests.push(url);if(url==='/ui/me'){return {json:async()=>({username:'synthetic-admin'})};}if(failure){throw failure;}return {ok:true,redirected:false,json:async()=>data};}});
  context.StatisticsShared={byId:element,loadCharts:async()=>context.echarts};
  vm.runInContext(deadline,context);
  vm.runInContext(asset,context);
  const details=vm.runInContext('ClassroomEventDetails',context);
  const scope=(kind='FEELING')=>new URLSearchParams({from:'2026-10-12',to:'2026-10-13',kind,groupId:'g1'}).toString();
  details.update(scope());
  return {element,charts,requests,listeners,setData:value=>{data=value;},fail:message=>{failure=new Error(message);},
    async ready(){await drain();await drain();},async query(kind){details.clear();await details.update(scope(kind));await drain();}};
}
const rows=env=>env.element('share-rows').children.map(row=>row.children.map(cell=>cell.textContent));
const values=env=>Array.from(env.charts.get('shares').options.series[0].data,item=>item.value);
const shares=env=>rows(env).map(row=>row[2]);

test('full date range counts determine shares independently of participants, hourly data and displayed records',async()=>{
  const env=environment(fixture([{code:'ENGAGED',count:3},{code:'CONFUSED',count:2},{code:'BORED',count:5}],10));await env.ready();
  assert.deepEqual(shares(env),['30.0%','20.0%','50.0%']);assert.deepEqual(values(env),[3,2,5]);
  assert.deepEqual(rows(env).map(row=>row[1]),['3','2','5']);assert.match(env.element('share-scope').textContent,/2026-10-12 至 2026-10-13.*共 10 次/);
  assert.equal(env.element('share-empty').hidden,true);assert.equal(env.element('share-content').hidden,false);
  assert.equal(env.charts.get('hours').options.xAxis.data.length,24);
});

test('pagination changes detail rows without changing the full range percentages or export filters',async()=>{
  const data=fixture([{code:'ENGAGED',count:20},{code:'CONFUSED',count:10},{code:'BORED',count:30}],60);
  const env=environment(data);await env.ready();const original=shares(env);const exportUrl=env.element('record-export').href;
  env.setData({...data,records:[]});env.element('next').onclick();await env.ready();
  assert.ok(env.requests.at(-1).endsWith('page=1'));assert.deepEqual(shares(env),original);assert.deepEqual(values(env),[20,10,30]);
  assert.equal(env.element('record-export').href,exportUrl);assert.doesNotMatch(exportUrl,/page=/);
});

test('anonymous totals remain in charts without creating empty detail pages',async()=>{
  const env=environment(fixture([{code:'ENGAGED',count:120}],120,{recordTotal:1,anonymousTotal:119}));await env.ready();
  assert.equal(env.element('page-label').textContent,'第 1 / 1 页');
  assert.equal(env.element('next').disabled,true);assert.equal(env.element('notice').textContent,'');assert.deepEqual(values(env),[120]);
  const count=env.requests.length;env.element('next').onclick();await env.ready();assert.equal(env.requests.length,count);
});

test('querying an empty date range clears a prior pie and all percentage rows',async()=>{
  const env=environment(fixture([{code:'ENGAGED',count:1}],1));await env.ready();
  env.setData(fixture([],0,{participants:0,hourly:[],records:[]}));await env.query();
  assert.equal(env.charts.get('shares').clears,1);assert.equal(env.charts.get('shares').options,null);assert.deepEqual(rows(env),[]);
  assert.equal(env.element('share-content').hidden,true);assert.equal(env.element('share-empty').hidden,false);
});

test('single-category and recurring fractions keep honest percentages and recover from an initially empty view',async()=>{
  const env=environment(fixture([],0,{participants:0,hourly:[],records:[]}));await env.ready();assert.equal(env.charts.has('shares'),false);
  env.setData(fixture([{code:'ENGAGED',count:1}],1));await env.query();assert.deepEqual(shares(env),['100.0%']);
  env.setData(fixture([{code:'ENGAGED',count:1},{code:'CONFUSED',count:1},{code:'BORED',count:1}],3));await env.query();
  assert.deepEqual(shares(env),['33.3%','33.3%','33.3%']);assert.deepEqual(values(env),[1,1,1]);
});

test('event-type changes replace the distribution, while failed queries hide old details',async()=>{
  const env=environment(fixture([{code:'ENGAGED',count:1}],1));await env.ready();
  env.setData(fixture([{code:'AGAIN',count:2},{code:'LATER',count:1}],3,{kind:'RESPONSE'}));await env.query('RESPONSE');
  assert.deepEqual(shares(env),['66.7%','33.3%']);assert.match(rows(env)[0][0],/现在再讲一遍/);assert.match(env.element('share-scope').textContent,/教师回应/);
  env.fail('查询超时');await env.query();
  assert.equal(env.element('notice').hidden,false);assert.equal(env.element('notice').textContent,'查询超时');assert.equal(env.element('event-details').hidden,true);assert.equal(env.element('record-export').hidden,true);
});

test('reduced motion disables pie animation and resizing includes the lazily created pie',async()=>{
  const env=environment(fixture([{code:'ENGAGED',count:1}],1),{reducedMotion:true});await env.ready();
  assert.equal(env.charts.get('shares').options.animation,false);const before=env.charts.get('shares').resizes;
  env.listeners.get('resize')();assert.equal(env.charts.get('shares').resizes,before+1);assert.ok(env.charts.get('hours').resizes>=2);
});

test('editing filters during a slow query cannot redirect the shown distribution export to an unqueried range',async()=>{
  let release;const delayed=new Promise(resolve=>{release=resolve;});
  const env=environment(delayed);await env.ready();env.element('from').value='2030-01-01';env.element('to').value='2030-01-02';
  release(fixture([{code:'ENGAGED',count:1}],1));await env.ready();
  const exported=new URL(env.element('record-export').href,'https://synthetic.invalid').searchParams;
  assert.equal(exported.get('from'),'2026-10-12');assert.equal(exported.get('to'),'2026-10-13');assert.equal(exported.get('kind'),'FEELING');
  assert.match(env.element('share-scope').textContent,/2026-10-12 至 2026-10-13.*学生感受/);assert.deepEqual(shares(env),['100.0%']);
});
