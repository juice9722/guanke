const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const {webcrypto} = require('node:crypto');
const resources = path.join(__dirname, '../backend/src/main/resources');
const drain = async () => { for (let i = 0; i < 6; i++) await new Promise(setImmediate); };
const deferred = () => {
  let resolve, reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return {promise, resolve, reject};
};

function environment({route, chartAvailable = true, saved, audience = 'teacher'} = {}) {
  const nodes = new Map(), calls = [], writes = [];
  const chart = {clears: 0, clear() {this.clears++;}, setOption() {}, resize() {}};
  class Element {
    constructor(id) {
      this.id = id; this.children = []; this.listeners = {}; this.value = ''; this.textContent = '';
      this.hidden = false; this.attributes = {}; this.classList = {remove(){}, toggle(){}};
    }
    append(...children) {this.children.push(...children);}
    replaceChildren(...children) {this.children = children; this.textContent = '';}
    addEventListener(name, callback) {this.listeners[name] = callback;}
    setAttribute(name, value) {this.attributes[name] = value;}
    removeAttribute(name) {delete this.attributes[name]; if (name === 'href') delete this.href;}
    async fire(type, target = this) {return this.listeners[type]?.({preventDefault() {}, target});}
  }
  const el = id => {
    if (!nodes.has(id)) nodes.set(id, new Element(id));
    return nodes.get(id);
  };
  el('kind').value = 'FEELING';
  el('kind').append(...['FEELING', 'REQUEST', 'RESPONSE', 'ANSWER', 'CHECK'].map(value => ({value})));
  el('lesson').append({value:''}); el('group').append({value:''});
  const context = vm.createContext({
    console, URLSearchParams, Date, Intl, Promise, Set, Map,
    document: {body: {dataset: {audience}}, createElement: tag => new Element(tag)},
    ResizeObserver: class {observe() {}}, ...(chartAvailable ? {echarts: {init: () => chart}} : {}),
    StatisticsShared: {
      byId: el, loadCharts: async () => {throw new Error('synthetic chart download unavailable');},
      preferenceStore: async (page, role) => ({read: () => saved || {},save: value => writes.push({page,role,value})}),
      dateRange: (from,to) => from && to && from <= to ? {from,to} : {},
      api: async url => {
        calls.push(url);
        const custom = route?.(url, calls);
        if (custom !== undefined) return custom;
        if (url === '/lessons') return [{id:17,name:'需求分析',groupId:'g1'},{id:18,name:'数据库设计',groupId:'g2'}];
        if (url === '/groups') return [{id:'g1',name:'测试班',teacher:'jiang',teacherName:'江河'},
          {id:'g2',name:'实验班（周芷宁）',teacher:'zhou',teacherName:'周芷宁'}];
        if (url.startsWith('?')) return {total: 0, participants: 0, anonymousTotal: 0, buckets: []};
        throw new Error('Unexpected request ' + url);
      },
      notice: (text, failure = false) => {el('notice').textContent = text; el('notice').hidden = !text; el('notice').failure = failure;},
      option: (id, name) => ({value:String(id),textContent:name}),
      cell: text => Object.assign(new Element('td'), {textContent:String(text)}),
      day: () => '2026-11-03',
    },
  });
  vm.runInContext(fs.readFileSync(path.join(resources, 'static/combined-statistics.js'), 'utf8'), context);
  return {el, calls, chart, writes};
}

test('statistics data and export remain available if the chart library fails', async () => {
  const env = environment({chartAvailable:false, route:url=>url.startsWith('?') ?
    {total:3,participants:2,anonymousTotal:1,buckets:[{date:'2026-11-10',code:'ENGAGED',count:3,anonymousCount:1}]} : undefined});
  await drain();
  assert.equal(env.el('total').textContent,3);
  assert.equal(env.el('export').hidden,false);
  assert.deepEqual(env.el('buckets').children[0].children.map(cell=>cell.textContent),['2026-11-10','投入','3']);
  assert.match(env.el('trend').textContent,/图表暂不可用/);
  assert.equal(env.el('notice').hidden,true);
});

test('previous valid filters are restored after options arrive and are scoped to the role', async () => {
  const env=environment({audience:'admin',saved:{lesson:'17',group:'g1',kind:'REQUEST',from:'2026-10-06',to:'2026-10-07'}});
  await drain();
  assert.equal(env.calls.at(-1),'?from=2026-10-06&to=2026-10-07&kind=REQUEST&groupId=g1&lessonId=17');
  env.el('kind').value='RESPONSE'; await env.el('filters').fire('change',env.el('kind'));
  assert.equal(env.writes.at(-1).page,'combined-statistics');
  assert.equal(env.writes.at(-1).role,'admin');
  assert.deepEqual(JSON.parse(JSON.stringify(env.writes.at(-1).value)),
    {lesson:'17',group:'g1',kind:'RESPONSE',from:'2026-10-06',to:'2026-10-07'});
});

test('administrator can select all classes for one teacher; switching teachers drops unrelated lessons', async () => {
  const env=environment({audience:'admin',saved:{lesson:'17',group:'teacher:jiang'}});
  await drain();
  assert.equal(env.calls.at(-1),'?from=2026-11-03&to=2026-11-03&kind=FEELING&teacher=jiang&lessonId=17');
  assert.ok(env.el('group').children.some(x=>x.textContent==='全部（江河）'));
  assert.ok(env.el('group').children.some(x=>x.textContent==='实验班（周芷宁）'));
  env.el('group').value='teacher:zhou'; await env.el('filters').fire('change',env.el('group'));
  assert.equal(env.el('lesson').value,'');
  assert.deepEqual(Array.from(env.el('lesson').children, x=>x.textContent),['全部课堂','数据库设计']);
  await env.el('filters').fire('submit');
  assert.match(env.el('export').href,/teacher=zhou$/);
});

test('removed or invalid filter options safely fall back to unrestricted choices', async () => {
  const env=environment({saved:{lesson:'999',group:'foreign',kind:'OTHER',from:'2026-11-13',to:'2026-11-12'}});
  await drain();
  assert.equal(env.calls.at(-1),'?from=2026-11-03&to=2026-11-03&kind=FEELING');
});

test('editing a filter before the options finish loading preserves the current edit', async () => {
  const pending=deferred();
  const env=environment({saved:{kind:'REQUEST'},route:url=>url==='/lessons'?pending.promise:undefined});
  env.el('kind').value='RESPONSE'; await env.el('filters').fire('change',env.el('kind'));
  pending.resolve([]);await drain();
  assert.match(env.calls.at(-1),/kind=RESPONSE/);
});

test('statistics filter edit clears old values, chart and export before the next query', async () => {
  const env = environment({route: url => url.startsWith('?') ? {total: 9, participants: 2, buckets: [{date: '2026-11-03', code: 'ENGAGED', count: 9}]} : undefined});
  await drain(); assert.equal(env.el('total').textContent, 9);
  env.el('kind').value = 'REQUEST'; await env.el('filters').fire('input',env.el('kind'));
  assert.equal(env.el('total').textContent, '—');
  assert.equal(env.el('export').hidden, true);
  assert.ok(env.chart.clears > 0);
  assert.match(env.el('trend').attributes['aria-label'], /条件已更改/);
});

test('statistics empty success stays exportable and a late failure cannot replace newer results', async () => {
  const pending = deferred(); let reads = 0;
  const env = environment({route: url => url.startsWith('?') && ++reads === 2 ? pending.promise : undefined});
  await drain(); const first = env.el('filters').fire('submit'); await drain();
  await env.el('filters').fire('submit'); await drain();
  pending.reject(new Error('old statistics failure')); await first; await drain();
  assert.equal(env.el('total').textContent, 0);
  assert.equal(env.el('export').hidden, false);
  assert.equal(env.el('notice').hidden,true);
  assert.equal(env.el('trend').attributes['aria-label'], '该范围没有记录。');
});

test('current statistics read failure leaves no old metric or download link', async () => {
  let fail = false;
  const env = environment({route: url => url.startsWith('?') && fail ? Promise.reject(new Error('synthetic statistics offline')) : undefined});
  await drain(); assert.equal(env.el('export').hidden, false);
  fail = true; await env.el('filters').fire('submit');
  assert.equal(env.el('total').textContent, '—');
  assert.equal(env.el('export').hidden, true);
  assert.equal(env.el('export').href, undefined);
  assert.match(env.el('buckets').children[0].children[0].textContent, /读取失败/);
});

test('session preferences separate identities and ignore invalid dates', async () => {
  let identity={username:'zoe',role:'TEACHER'};
  const data=new Map(),window={};
  const context=vm.createContext({
    window,crypto:webcrypto,TextEncoder,AbortSignal:{},AbortController,setTimeout,clearTimeout,
    fetch:async()=>({ok:true,json:async()=>identity}),
    sessionStorage:{getItem:key=>data.get(key),setItem:(key,value)=>data.set(key,value)},
  });
  for (const name of ['request-deadline.js','statistics-shared.js']) {
    vm.runInContext(fs.readFileSync(path.join(resources,'static',name),'utf8'),context);
  }
  const {preferenceStore,dateRange}=window.StatisticsShared;
  const first=await preferenceStore('combined-statistics','teacher');
  first.save({course:'c1',kind:'REQUEST'});
  assert.equal(first.read().course,'c1');
  assert.equal([...data.keys()][0].includes('zoe'),false);
  identity={username:'yara',role:'TEACHER'};
  assert.equal((await preferenceStore('combined-statistics','teacher')).read().course,undefined);
  identity={username:'zoe',role:'ADMIN'};
  assert.equal((await preferenceStore('combined-statistics','admin')).read().course,undefined);
  assert.equal((await preferenceStore('combined-statistics','teacher')).read().course,undefined);
  assert.equal(dateRange('2026-02-30','2026-03-03').from,undefined);
  assert.equal(dateRange('2026-01-01','2026-02-01').from,undefined);
  assert.equal(dateRange('2026-01-01','2026-01-31').from,'2026-01-01');
});
