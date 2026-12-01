'use strict';
const $ = (id) => document.getElementById(id);
const labels = {AGAIN:'🧑‍🏫 现在再讲一遍',EXAMPLE_NOW:'📝 现在举个例子',ENGAGED:'🙂 投入',CONFUSED:'🤔 困惑',BORED:'😴 无聊',REPEAT:'🙋 请再讲一遍',SLOWER:'🐢 请慢一点',EXAMPLE:'📝 举个例子',QUESTION:'❓ 有个问题',SEEN:'👀 已看到',THANKS:'👍 感谢反馈',EXPLAIN:'💡 现在补充讲解',SLOWING:'🐢 我会放慢一点',LATER:'⏳ 稍后集中说明',ANSWER:'💬 补充说明',UNDERSTANDING:'📊 随堂理解检查',EXIT:'📝 课末回顾',UNDERSTOOD:'💡 理解了',PARTIAL:'🧩 部分理解',UNCLEAR:'❓ 还没理解',READY:'课堂尚未开始',LIVE:'反馈收集中',PAUSED:'反馈已暂停',ENDED:'课堂已结束',ARCHIVED:'课堂已归档',PENDING:'未回应',DEFERRED:'稍后处理',RESPONDED:'已回应',RESOLVED:'已解决',WITHDRAWN:'已撤回',OPEN:'收集中',CLOSED:'已关闭',RECORDED:'已记录'};
let me, groups=[], lessons=[], selectedGroup='', selectedLesson='', view=StudioNavigation.current(), snapshot, report, page=0, busy=false;
let charts=[],refreshVersion=0;
let displayedScope, suspendedPosition, restoring=false;
function node(tag, cls, text) { const el=document.createElement(tag); if(cls) el.className=cls; if(text!==undefined) el.textContent=text; return el; }
let noticeTimer;
function notify(message,error=false,retry=null){
 const notice=$('notice');clearTimeout(noticeTimer);delete notice.dataset.source;
 notice.hidden=false;notice.className=error?'error':'';
 notice.replaceChildren(node('span','',message));if(retry)notice.append(button('重试',retry));
 if(!error&&!retry)noticeTimer=setTimeout(()=>{notice.hidden=true;},2500);
}
async function api(path,body){
 const controller=new AbortController();const timer=setTimeout(()=>controller.abort(),20000);
 try {const headers={};if(body!==undefined){headers['Content-Type']='application/json';headers[document.querySelector('meta[name=csrf-header]').content]=document.querySelector('meta[name=csrf-token]').content;}
 const response=await fetch('/ui'+path,{method:body===undefined?'GET':'POST',headers,body:body===undefined?undefined:JSON.stringify(body),signal:controller.signal});
 if(response.redirected || response.status===401){const error=new Error('登录已过期，请重新登录。');error.status=401;throw error;}
 const text=await response.text();if(!response.ok){let message;try{message=JSON.parse(text).message;}catch{}const error=new Error(message || `请求未完成（${response.status}）`);error.status=response.status;throw error;}
 return text?JSON.parse(text):null;
 }finally{clearTimeout(timer);}
}
async function run(action){if(busy)return;busy=true;document.querySelectorAll('.scope-toolbar select').forEach(el=>el.disabled=true);try{await action();}catch(error){notify(error.name==='AbortError'?'请求超时，未确认成功；请核对记录后重试。':error.message,true,action);}finally{busy=false;document.querySelectorAll('.scope-toolbar select').forEach(el=>el.disabled=false);}}
function button(text,action,primary=false){const el=node('button',`btn ${primary?'btn-primary':'btn-outline-primary'}`,text);el.type='button';el.addEventListener('click',()=>run(action));return el;}
function section(title,sub){const el=node('section','card');el.append(node('h2','',title));if(sub)el.append(node('p','muted',sub));return el;}
function empty(title,description){const el=node('section','card empty-state');el.append(node('span','','◌'),node('h2','',title),node('p','',description));return el;}
function currentGroup(){return groups.find(g=>g.id===selectedGroup);}
function currentLesson(){return lessons.find(l=>String(l.id)===selectedLesson);}
function selectOptions(el,items,value,placeholder){el.replaceChildren();if(!items.length)el.append(new Option(placeholder,''));items.forEach(item=>el.append(new Option(item.name,String(item.id))));el.value=value;}
async function loadGroups(){groups=await api('/teaching/groups');if(!groups.some(g=>g.id===selectedGroup))selectedGroup=groups[0]?.id||'';selectOptions($('group'),groups,selectedGroup,'暂无班级');await loadLessons();}
async function loadLessons(){
 lessons=selectedGroup?await api(`/teaching/groups/${selectedGroup}/lessons`):[];
 if(!lessons.some(l=>String(l.id)===selectedLesson)){
  selectedLesson=StudioPosition.lesson(me.username,selectedGroup,lessons)||String(lessons[0]?.id??'');
 }
 selectOptions($('lesson'),lessons,selectedLesson,'暂无课堂');
 ClassroomScope.write(me.username,selectedGroup,selectedLesson);
 await loadPosition();
}
function positionScope(){return StudioPosition.scope(view,selectedGroup,selectedLesson);}
function currentPosition(){
 return {
  page,
  top:Math.round(document.scrollingElement?.scrollTop||0),
  listTop:Math.round(document.querySelector('.request-list')?.scrollTop||0),
  historyOpen:document.querySelector('.history-fold')?.open===true,
  historyTop:Math.round(document.querySelector('.history-fold .nested-content')?.scrollTop||0)
 };
}
function restorePosition(position){
 const history=document.querySelector('.history-fold');
 if(history)history.open=position.historyOpen;
 const historyBody=document.querySelector('.history-fold .nested-content');
 if(historyBody)historyBody.scrollTop=position.historyTop;
 const list=document.querySelector('.request-list');
 if(list)list.scrollTop=position.listTop;
 if(document.scrollingElement)document.scrollingElement.scrollTop=position.top;
}
function rememberPosition(){
 if(!me||restoring||displayedScope!==positionScope())return;
 StudioPosition.write(me.username,displayedScope,{...currentPosition(),lesson:selectedLesson});
}
async function loadPosition(){
 const scope=positionScope();
 if(scope===displayedScope){await refresh();return;}
 const position=StudioPosition.read(me.username,scope);
 page=position.page;
 snapshot=null;report=null;disposeCharts();
 $('report-footer').hidden=true;$('lesson-status').hidden=true;
 $('content').replaceChildren(empty('正在读取…',''));
 await refresh(false,position);
}
async function openView(next){
 if(next===view&&displayedScope===positionScope())return;
 rememberPosition();
 view=StudioNavigation.select(next);
 history.replaceState(null,'','#'+view);
 await loadPosition();
}
async function refresh(background=false,position){
 const version=background?refreshVersion:++refreshVersion,lesson=selectedLesson,group=selectedGroup,currentView=view,currentPage=page;
 const withReport=selectedLesson&&view==='report';
 const result=await Promise.all([
  view==='report'&&selectedLesson?api(`/teaching/lessons/${selectedLesson}?page=${page}&view=REQUESTS`):null,
  withReport?api(`/teaching/lessons/${selectedLesson}/report`):null
 ]);
 if(version!==refreshVersion||lesson!==selectedLesson||group!==selectedGroup||currentView!==view||currentPage!==page)return;
 if(background&&!reportRefreshAllowed())return;
 if(background&&JSON.stringify([snapshot,report])===JSON.stringify(result))return;
 if(page>0&&result[0]?.events.length===0){
  const previous=page;
  page=0;
  try{await refresh(false,{...(position||currentPosition()),listTop:0});}
  catch(error){if(lesson===selectedLesson&&group===selectedGroup&&currentView===view)page=previous;throw error;}
  return;
 }
 const preserved=position||currentPosition();
 [snapshot,report]=result;
 render();
 displayedScope=positionScope();
 restorePosition(preserved);
 rememberPosition();
 if(background){
  const pending=report?.requests?.filter(x=>x.code==='PENDING').reduce((sum,x)=>sum+x.count,0)||0;
  $('report-update').textContent=`课堂反馈已更新，未回应请求 ${pending} 项。`;
 }
}
let lastReportInteraction=0;
function reportRefreshAllowed(){
 const focused=document.activeElement;
 return !!me&&view==='report'&&!!selectedLesson&&!!report&&!document.hidden&&!busy&&!restoring&&!$('editor').open
  &&Date.now()-lastReportInteraction>=4000
  &&!focused?.matches?.('input,textarea,select,[contenteditable=true]')
  &&!(focused?.closest?.('#content')&&focused.tabIndex>=0);
}
const reportPolling=ReportRefresh.create({eligible:reportRefreshAllowed,refresh:()=>refresh(true),
 onError:(error,delay)=>{if(busy||$('editor').open)return;const notice=$('notice');if(!notice.hidden&&notice.dataset.source!=='polling')return;notify(delay===null?error.message:'连接暂时中断，正在重试；当前显示上次读取的数据。',true);notice.dataset.source='polling';},
 onRecovered:()=>{if($('notice').dataset.source==='polling'){$('notice').hidden=true;delete $('notice').dataset.source;}}
});
let inboxCursor=-1, messageLesson;
const classroomMessages=ReportRefresh.create({
 eligible:()=>me?.role==='TEACHER'&&!document.hidden&&!restoring,
 refresh:async()=>{
  const catchUp=inboxCursor===-1?'&catchUpPending=true':'';
  const batch=await api(`/teaching/notifications?after=${inboxCursor}${catchUp}`);
  if(document.hidden||restoring)return;
  if(batch.items.length){
   const first=batch.items[0];
   messageLesson=first.lessonId;
   const more=batch.items.length>1?` · 另有 ${batch.items.length-1} 条新消息`:'';
   $('classroom-message').hidden=false;
   $('classroom-message-text').textContent=`${first.classroom} · ${labels[first.code]||first.code}${more}`;
  }
  inboxCursor=batch.cursor;
  try{sessionStorage.setItem('guanke-messages:'+me.username,String(inboxCursor));}catch{}
 }
});
$('classroom-message-dismiss').onclick=()=>{$('classroom-message').hidden=true;};
$('classroom-message-open').onclick=()=>run(async()=>{
 const target=messageLesson;
 const {lesson}=await api(`/teaching/lessons/${target}?view=REQUESTS`);
 rememberPosition();
 selectedGroup=lesson.groupId;
 selectedLesson=String(lesson.id);
 view='report';
 await loadGroups();
 if(messageLesson===target)$('classroom-message').hidden=true;
 document.querySelector('.request-section')?.scrollIntoView();
});
['pointerdown','keydown','wheel'].forEach(type=>document.addEventListener(type,()=>{lastReportInteraction=Date.now();},{passive:true}));
document.addEventListener('visibilitychange',()=>{
 if(document.hidden)rememberPosition();
 for(const poller of [reportPolling,classroomMessages]){
  if(document.hidden)poller.pause();else if(!restoring)poller.resume();
 }
});
window.addEventListener('pagehide',event=>{
 rememberPosition();
 refreshVersion++;
 for(const poller of [reportPolling,classroomMessages])poller.pause();
 if(event.persisted){
  suspendedPosition=currentPosition();
  restoring=true;
  document.querySelector('.workspace').hidden=true;
  $('identity').hidden=true;$('editor').hidden=true;
 }
});
let chartLibrary;
function loadCharts(){
 if(window.echarts)return Promise.resolve();
 if(!chartLibrary)chartLibrary=new Promise((resolve,reject)=>{
  const script=document.createElement('script');script.src='/webjars/echarts/5.6.0/dist/echarts.min.js';script.async=true;
  const timer=setTimeout(()=>{script.remove();chartLibrary=null;reject(new Error('图表读取超时'));},30000);
  script.onload=()=>{clearTimeout(timer);resolve();};
  script.onerror=()=>{clearTimeout(timer);script.remove();chartLibrary=null;reject(new Error('图表读取失败'));};
  document.head.append(script);
 });
 return chartLibrary;
}
function drawTrend(trend,data){const minutes=[...new Set(data.map(x=>x.minute))];const chart=echarts.init(trend);chart.setOption({color:['#4b8d78','#7f78bd','#c69448'],tooltip:{trigger:'axis'},legend:{bottom:0},grid:{left:35,right:15,top:20,bottom:65},xAxis:{type:'category',data:minutes.map(m=>new Date(m).toLocaleTimeString('zh-CN',{hour:'2-digit',minute:'2-digit'}))},yAxis:{type:'value',minInterval:1},series:['ENGAGED','CONFUSED','BORED'].map(code=>({name:labels[code],type:minutes.length===1?'bar':'line',barMaxWidth:24,smooth:false,data:minutes.map(m=>data.find(x=>x.minute===m&&x.code===code)?.count||0)}))});charts.push(chart);}
function disposeCharts(){charts.forEach(c=>c.dispose());charts=[];}
function render(){
 disposeCharts();const parent=$('content');parent.replaceChildren();
 StudioNavigation.select(view);
 const copy={report:['反馈报告','课堂报告','查看学生请求，回顾课堂反馈。'],members:['班级与课堂','班级与课堂','集中维护成员、加入入口与课堂记录。']}[view];
 $('page-title').textContent=copy[0];document.title=copy[0]+' · 观课';$('export-report').hidden=view!=='report'||!report;$('report-footer').hidden=view!=='report'||!report;
 $('context-selection').hidden=!groups.length;$('lesson-selection').hidden=view==='members';history.replaceState(null,'','#'+view);
 const status=$('lesson-status');status.replaceChildren();status.hidden=view!=='report'||!report;if(!status.hidden){status.append(node('span','pill',labels[report.lesson.state]||report.lesson.state));if(report.lesson.topic)status.append(node('span','lesson-topic','当前知识点 · '+report.lesson.topic));}
 if(view==='members'){renderMembers(parent);return;}
 if(!groups.length){const card=empty('还没有班级','在班级与课堂页面创建班级，再邀请学生通过安卓端加入。');parent.append(card);return;}
 if(!selectedLesson){const card=empty('还没有课堂','在班级与课堂页面为本次上课建立独立记录。');parent.append(card);return;}
 if(!report||!snapshot){parent.append(empty('正在读取报告…',''));return;}
 renderReport(parent);
}
function renderLessons(parent){
 const box=section('课堂列表');box.classList.add('classroom-list');
 if(!lessons.length)box.append(node('p','muted','暂无课堂记录，点击新建课堂开始。'));
 else{const wrap=node('div','table-wrap');const table=node('table','table lesson-table');const head=node('tr');['课堂','状态'].forEach(title=>head.append(node('th','',title)));const thead=node('thead');thead.append(head);table.append(thead);const body=node('tbody');lessons.forEach(lesson=>{const row=node('tr');const state=node('td');state.append(node('span','pill',labels[lesson.state]||lesson.state));row.append(node('td','lesson-name',lesson.name),state);body.append(row);});table.append(body);wrap.append(table);box.append(wrap);}const actions=node('div','actions');actions.append(button('新建课堂',createLesson));box.append(actions);parent.append(box);
}
function modal(title,description,fields,submit,submitLabel='确认'){$('dialog-title').textContent=title;$('dialog-description').textContent=description;$('dialog-description').hidden=!description;$('dialog-error').textContent='';$('dialog-fields').replaceChildren();$('editor-form').querySelector('button[type="submit"]').textContent=submitLabel;
 fields.forEach(f=>{const label=node('label','form-label',f.label);label.htmlFor='input-'+f.name;const input=node(f.multiline?'textarea':'input','form-control');input.id='input-'+f.name;input.name=f.name;input.maxLength=f.max||100;input.required=f.required!==false;input.value=f.value||'';if(f.multiline)input.rows=3;$('dialog-fields').append(label,input);});
 $('editor-form').onsubmit=async event=>{event.preventDefault();if(busy)return;busy=true;const submitButton=event.submitter;submitButton.disabled=true;try{await submit(Object.fromEntries(new FormData($('editor-form'))));$('editor').close();}catch(error){$('dialog-error').textContent=error.message;}finally{busy=false;submitButton.disabled=false;}};
 $('editor').showModal();
}
function createLesson(){modal('新建课堂','',[{name:'name',label:'课堂名称',value:''}],async values=>{const item=await api(`/teaching/groups/${selectedGroup}/lessons`,values);selectedLesson=String(item.id);await loadLessons();},'创建');}
function createGroup(){modal('创建班级','',[{name:'name',label:'班级名称'}],async input=>{const group=await api('/teaching/groups',input);selectedGroup=group.id;await loadGroups();},'创建');}
function renameGroup(){const group=currentGroup();modal('修改班级名称','',[{name:'name',label:'班级名称',value:group.rawName||group.name}],async values=>{await api(`/teaching/groups/${selectedGroup}/name`,values);await loadGroups();notify('班级名称已修改');},'保存');}
function renderMembers(parent){
 const group=currentGroup();
 if(!group){const card=empty('创建你的第一个班级','创建班级后，可以新建课堂并邀请学生加入。');card.append(button('创建班级',createGroup,true));parent.append(card);return;}
 const title=node('div','section-head class-heading');title.append(node('h2','',group.name),button('修改班级名称',renameGroup));parent.append(title);
 const grid=node('div','grid-two spaced');
 const members=section('班级成员');grid.append(members);
 const info=section('班级加入设置');const code=node('div','member-row');code.append(node('span','code',group.joinCode),button('复制',async()=>{await navigator.clipboard.writeText(group.joinCode);notify('加入码已复制');}));info.append(node('p','join-code-label','加入码'),code,button(group.joiningOpen?'关闭加入入口':'开启加入入口',async()=>{const open=!group.joiningOpen;await api(`/teaching/groups/${selectedGroup}/joining`,{open});await loadGroups();notify(open?'加入入口已开启':'加入入口已关闭');}));grid.append(info);parent.append(grid);
 renderLessons(parent);
 const tools=node('div','actions');tools.append(button('创建新的班级',createGroup));parent.append(tools);
 api(`/teaching/groups/${selectedGroup}/members`).then(rows=>{
  if(!members.isConnected)return;
  members.querySelector('h2').textContent=`班级成员 · ${rows.length} 人`;
  if(!rows.length)members.append(node('p','muted','暂无成员，分享加入码邀请学生。'));
  rows.forEach(item=>{const row=node('div','member-row');row.append(node('span','',item.realName||'未填写姓名'),button('移出',()=>modal(`确认移出学生：${item.realName||'未填写姓名'}？`,'',[],async()=>{await api(`/teaching/groups/${selectedGroup}/remove`,{username:item.username});await loadGroups();notify('学生已移出班级');})));members.append(row);});
 }).catch(e=>notify(e.message,true,loadGroups));
}
const understandingLevels=['UNDERSTOOD','PARTIAL','UNCLEAR'];
function understandingDistribution(result,members){
 const values=understandingLevels.map(code=>result.answers.find(item=>item.code===code)?.count||0);
 const total=values.reduce((sum,value)=>sum+value,0);
 const summary=total>members?`已回复 ${total} 人 · 当前班级 ${members} 人`:`已回复 ${total} / ${members} 人`;
 const block=node('div','understanding-results');
 block.append(node('p','',summary));
 if(!total)return block;
 const bar=node('div','understanding-bar');
 understandingLevels.forEach((code,index)=>{
  const count=values[index];
  if(!count)return;
  const segment=node('div','understanding-segment');
  segment.style.flexGrow=count;
  const line=node('span','understanding-color level-'+code.toLowerCase());
  line.setAttribute('aria-hidden','true');
  segment.append(node('span','understanding-label',`${labels[code]} ${count} 人`),line);
  bar.append(segment);
 });
 block.append(bar);
 return block;
}
function renderReport(parent){
 if(!report){parent.append(empty('暂时无法读取报告','请重新选择课堂或稍后重试。'));return;}
 const grid=node('div','report-grid');const summary=node('div','report-summary');
 const current=section('最近5分钟的感受');const total=report.feelings.reduce((sum,item)=>sum+item.count,0);
 const totalLine=node('div','feeling-total');totalLine.append(node('strong','',String(total)),node('span','','人表达 · 班级成员 '+report.members+' 人'));current.append(totalLine);
 if(total){report.feelings.forEach(item=>{const row=node('div','feeling-line');const meter=node('progress');meter.max=total;meter.value=item.count;meter.setAttribute('aria-label',labels[item.code]);row.append(node('span','',labels[item.code]),meter,node('span','',String(item.count)));current.append(row);});}
 else current.append(node('p','quiet-empty','还未收到近期反馈。'));
 const checks=section('理解检查');checks.querySelector('h2').append(node('span','count-badge',String(report.checks.length)));
 if(report.lesson.state==='LIVE'){
  const actions=node('div','actions');
  actions.append(button('发起随堂理解检查',()=>startCheck('UNDERSTANDING'),true),
    button('发起课末回顾',()=>startCheck('EXIT')));
  checks.append(actions);
 }
 if(!report.checks.length)checks.append(node('p','quiet-empty','尚未发起理解检查。'));
 const checkList=node('div','check-list');
 report.checks.forEach(result=>{
  const row=node('div','check-row');
  row.append(node('h3','',labels[result.check.code]||'理解检查'),node('p','',result.check.note),
   node('p','muted',new Date(result.check.createdAt).toLocaleString('zh-CN')),
   understandingDistribution(result,report.members));
  if(result.check.state==='OPEN'&&report.lesson.state==='LIVE'){
   row.append(button('结束本轮',()=>modal('结束本轮检查？','',[],async()=>{
    await api(`/teaching/lessons/${selectedLesson}/events/${result.check.id}/state`,{state:'CLOSED'});
    await refresh();
   })));
  }
  checkList.append(row);
 });
 checks.append(checkList);
 summary.append(current,checks);
 const trendBox=section('感受变化与课堂节奏');trendBox.classList.add('report-trend');const trend=node('div','chart');trendBox.append(trend);grid.append(summary,trendBox);parent.append(grid);
 if(report.trend.length){const data=report.trend;trend.textContent='正在读取图表…';loadCharts().then(()=>{if(trend.isConnected){trend.textContent='';drawTrend(trend,data);}}).catch(()=>{if(trend.isConnected)trend.textContent='图表暂不可用，可导出反馈数据查看。';});}
 else{trend.classList.add('is-empty');trend.append(node('p','quiet-empty','暂无反馈。'));}
 renderRequests(parent);
 const history=node('details','history-fold');history.append(node('summary','','教师回应记录'));const actions=node('div','nested-content');report.actions.slice(-30).reverse().forEach(e=>actions.append(node('p','muted',`${new Date(e.createdAt).toLocaleTimeString('zh-CN')}  ${labels[e.code]}  ${e.note}`)));if(!report.actions.length)actions.append(node('p','muted','暂无教师回应。'));history.append(actions);$('response-history').replaceChildren(history);

}
function startCheck(code){
 const lesson=selectedLesson;
 const review=code==='EXIT';
 const fields=review?[]:[{name:'note',label:'本轮问题',max:500,multiline:true}];
 let requestKey=crypto.randomUUID(),previousNote;
 modal(review?'发起课末回顾？':'随堂理解检查',review?'请学生回复对本节课的整体理解程度。':'',fields,async values=>{
  const note=review?'这节课的内容，你理解得怎么样？':values.note.trim();
  if(!note)throw new Error('请填写本轮问题');
  if(previousNote!==undefined&&note!==previousNote)requestKey=crypto.randomUUID();
  previousNote=note;
  await api(`/teaching/lessons/${lesson}/events`,{kind:'CHECK',code,note,requestKey});
  await refresh();
  notify('已发送');
 },'发送');
}
const requestResponses={REPEAT:['AGAIN'],SLOWER:['SLOWING'],EXAMPLE:['EXAMPLE_NOW'],QUESTION:['EXPLAIN','LATER']};
function renderRequests(parent){
 const box=section('学生请求');box.classList.add('request-section');const head=node('div','section-head');head.append(box.querySelector('h2'));box.append(head);const list=node('div','request-list');list.tabIndex=0;list.setAttribute('aria-label','学生请求列表');box.append(list);
 if(!snapshot.events.length)box.append(node('p','muted','暂无学生请求。'));
 let previousState='';
 snapshot.events.forEach(event=>{
  const response=snapshot.responses?.[event.id];
  const state=event.state==='WITHDRAWN'?'已撤回':response?'已回应':'未回应';
  if(state!==previousState){list.append(node('h3','request-state-heading',state));previousState=state;}
  const row=node('article','event');const head=node('div','event-head');
  head.append(node('h4','',[labels[event.code],event.note].filter(Boolean).join('：')),node('span','pill',state));
  if(response)head.append(node('span','muted',labels[response.code]));
  row.append(head,node('p','event-meta',`${snapshot.displayNames?.[event.author]||event.author} · ${new Date(event.createdAt).toLocaleString('zh-CN')}`));
  if(event.state==='PENDING'&&['LIVE','ENDED'].includes(report.lesson.state)){
   const actions=node('div','actions');
   for(const code of requestResponses[event.code]||[]){
    const requestKey=crypto.randomUUID();
    actions.append(button(labels[code],async()=>{
     await api(`/teaching/lessons/${event.lessonId}/events`,{kind:'RESPONSE',code,parentId:event.id,requestKey});
     await refresh();
     notify('已回应');
    }));
   }
   row.append(actions);
  }
  list.append(row);
 });
 if(page>0||snapshot.hasNext){const controls=node('div','actions');if(page>0)controls.append(button('上一页',()=>turnPage(-1)));controls.append(node('span','muted',`第 ${page+1} 页`));if(snapshot.hasNext)controls.append(button('下一页',()=>turnPage(1)));box.append(controls);}
 parent.append(box);
}
async function turnPage(delta){
 const previous=page;
 const position=currentPosition();
 page+=delta;
 try{await refresh(false,{...position,listTop:0});}
 catch(error){page=previous;throw error;}
}
function exportReport(){const cells=value=>'"'+String(value??'').replace(/^[=+@-]/,"'$&").replaceAll('"','""')+'"';const rows=[['类型','时间／轮次','项目','人数／次数']];report.checks.forEach(c=>c.answers.forEach(a=>rows.push(['理解检查',c.check.note,labels[a.code],a.count])));report.trend.forEach(t=>rows.push(['感受事件次数',t.minute,labels[t.code],t.count]));report.actions.forEach(a=>rows.push(['教师回应',a.createdAt,labels[a.code],a.note]));const url=URL.createObjectURL(new Blob(['\uFEFF'+rows.map(r=>r.map(cells).join(',')).join('\r\n')],{type:'text/csv;charset=utf-8'}));const link=node('a');link.href=url;link.download=`观课-${selectedLesson}-报告.csv`;link.click();setTimeout(()=>URL.revokeObjectURL(url),1000);}
$('export-report').onclick=exportReport;
$('cancel').onclick=()=>$('editor').close();
$('group').onchange=()=>run(async()=>{rememberPosition();selectedGroup=$('group').value;selectedLesson='';selectOptions($('lesson'),[],'','正在读取课堂…');$('content').replaceChildren(empty('正在读取课堂',''));$('report-footer').hidden=true;$('lesson-status').hidden=true;await loadLessons();});
$('lesson').onchange=()=>run(async()=>{rememberPosition();selectedLesson=$('lesson').value;ClassroomScope.write(me.username,selectedGroup,selectedLesson);await loadPosition();});
document.querySelectorAll('[data-view]').forEach(el=>el.onclick=event=>{
 if(event.metaKey||event.ctrlKey||event.shiftKey||event.altKey)return;
 event.preventDefault();run(()=>openView(el.dataset.view));
});
window.addEventListener('resize',()=>charts.forEach(c=>c.resize()));
run(async()=>{
 me=await api('/me');
 if(me.role!=='TEACHER')throw new Error('教师工作台仅供教师使用。');
 $('identity').textContent=me.realName||me.username;
 try{
  const saved=sessionStorage.getItem('guanke-messages:'+me.username);
  if(saved!==null&&/^[0-9]+$/.test(saved)&&Number.isSafeInteger(Number(saved)))inboxCursor=Number(saved);
 }catch{}
 classroomMessages.start();
 if(document.hidden)classroomMessages.pause();else classroomMessages.resume();
 const savedScope=ClassroomScope.read(me.username);
 selectedGroup=savedScope.group||'';
 selectedLesson=savedScope.lesson||'';
 const requested=location.hash.slice(1);
 view=['report','members'].includes(requested)?requested:'report';
 document.querySelectorAll('.teacher-only').forEach(e=>e.hidden=false);
 await loadGroups();
 reportPolling.start();
 if(document.hidden)reportPolling.pause();
});

window.addEventListener('pageshow',async event=>{
 if(!event.persisted)return;
 try{
  const current=await api('/me');
  if(current?.username!==me?.username||current?.role!=='TEACHER'){
   location.reload();
   return;
  }
  document.querySelector('.workspace').hidden=false;
  $('identity').hidden=false;$('editor').hidden=false;
  if(suspendedPosition)restorePosition(suspendedPosition);
  restoring=false;
  if(!document.hidden){reportPolling.resume();classroomMessages.resume();}
 }catch(error){
  if(error.status===401)location.replace('/login');
  else location.reload();
 }
});
