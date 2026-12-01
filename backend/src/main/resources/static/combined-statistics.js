'use strict';
(() => {
  const {api,byId:$,notice,option,cell,day,dateRange,preferenceStore,loadCharts}=StatisticsShared;
  const preferences=preferenceStore('combined-statistics',document.body.dataset.audience);
  const details=typeof ClassroomEventDetails==='undefined'?null:ClassroomEventDetails;
  let chart=typeof echarts==='undefined'?null:echarts.init($('trend'));
  const names={ENGAGED:'投入',CONFUSED:'困惑',BORED:'无聊',QUESTION:'有个问题',REPEAT:'请再讲一遍',SLOWER:'请慢一点',EXAMPLE:'请举例',EXPLAIN:'补充讲解',AGAIN:'现在再讲一遍',LATER:'稍后集中说明',UNDERSTOOD:'已理解',PARTIAL:'部分理解',UNCLEAR:'未理解',UNDERSTANDING:'理解检查',EXIT:'课末检查',SLOWING:'放慢节奏',EXAMPLE_NOW:'现在举例'};
  let generation=0;
  let store, savedRange={}, groups=[], lessons=[];
  const teacherPrefix='teacher:';
  const admin=document.body.dataset.audience==='admin';
  const edited=new Set();
  $('from').value=day();$('to').value=day();
  function remember() {
    savedRange={...savedRange,...dateRange($('from').value,$('to').value)};
    store?.save({lesson:$('lesson').value,group:$('group').value,kind:$('kind').value,...savedRange});
  }
  function query() {
    const params=new URLSearchParams({from:$('from').value,to:$('to').value,kind:$('kind').value});
    const group=$('group').value;
    if(group.startsWith(teacherPrefix))params.set('teacher',group.slice(teacherPrefix.length));
    else if(group)params.set('groupId',group);
    if($('lesson').value)params.set('lessonId',$('lesson').value);
    return params;
  }
  function groupLabel(group) {
    const name=group.teacherName;
    if(!admin||!name||group.name.endsWith('（'+name+'）')||group.name.endsWith('('+name+')'))return group.name;
    return group.name+'（'+name+'）';
  }
  function selectIfPresent(field,value) {
    field.value=Array.from(field.children).some(item=>item.value===value)?value:'';
  }
  function updateLessons(selection) {
    const group=$('group').value;
    const visible=groups.filter(item=>!group||(group.startsWith(teacherPrefix)
      ?item.teacher===group.slice(teacherPrefix.length):item.id===group));
    const labels=new Map(visible.map(item=>[item.id,groupLabel(item)]));
    const field=$('lesson');
    field.replaceChildren(option('','全部课堂'),...lessons.filter(lesson=>labels.has(lesson.groupId))
      .map(lesson=>option(lesson.id,visible.length>1?labels.get(lesson.groupId)+' / '+lesson.name:lesson.name)));
    selectIfPresent(field,selection);
  }
  function clearResults(message) {
    details?.clear();
    $('total').textContent='—';$('people').textContent='—';
    $('export').hidden=true;$('export').removeAttribute('href');chart?.clear();
    $('trend-empty').hidden=true;
    $('trend').classList.remove('is-empty');
    $('trend').setAttribute('aria-label',message);
    const tr=document.createElement('tr'),td=cell(message);td.colSpan=3;tr.append(td);$('buckets').replaceChildren(tr);
  }
  async function refresh() {
    const version=++generation,params=query(),scope=params.toString();clearResults('正在读取统计…');notice('正在读取统计…');
    try {
      const data=await api('?'+scope);
      if(version!==generation||query().toString()!==scope){return;}
      $('total').textContent=data.total;$('people').textContent=data.participants;
      $('buckets').replaceChildren(...data.buckets.map(bucket=>{const tr=document.createElement('tr');tr.append(cell(bucket.date),cell(names[bucket.code]||bucket.code),cell(bucket.count));return tr;}));
      if(!data.buckets.length){const tr=document.createElement('tr'),td=cell('该范围没有记录。');td.colSpan=3;tr.append(td);$('buckets').append(tr);}
      const days=[], end=Date.parse(data.to||$('to').value), start=Date.parse(data.from||$('from').value);
      for(let d=start;d<=end&&days.length<31;d+=86400000)days.push(new Date(d).toISOString().slice(0,10));
      const daily=new Map(), codes=new Set();
      for(const bucket of data.buckets){
        codes.add(bucket.code);
        daily.set(bucket.date+':'+bucket.code,bucket.count);
      }
      function draw(){
        chart.setOption({
          aria:{enabled:true},animation:false,tooltip:{trigger:'axis'},legend:{type:'scroll',bottom:0},
          grid:{left:48,right:24,top:44,bottom:80},
          xAxis:{type:'category',data:days,axisLabel:{rotate:0,hideOverlap:true,formatter:value=>value.slice(5)}},
          yAxis:{type:'value',minInterval:1,name:'次数'},
          series:[...codes].map(code=>({name:names[code]||code,type:days.length===1?'bar':'line',
            barMaxWidth:40,data:days.map(date=>daily.get(date+':'+code)||0),
            label:{show:true,position:'top',formatter:({value})=>value>0?String(value):''},
            labelLayout:{hideOverlap:true}})),
        },true);
      }
      if(!data.buckets.length){chart?.clear();}else if(chart){draw();}else{
        $('trend').textContent='正在读取图表，统计明细已可查看。';
        loadCharts().then(library=>{
          if(version!==generation||query().toString()!==scope)return;
          $('trend').textContent='';chart=library.init($('trend'));draw();
        }).catch(()=>{if(version===generation)$('trend').textContent='图表暂不可用，请查看下方汇总明细或导出 CSV。';});
      }
      $('trend-empty').hidden=data.buckets.length>0;
      $('trend').classList.toggle('is-empty',!data.buckets.length);
      $('trend').setAttribute('aria-label',data.buckets.length?'每日各类事件次数，完整数值见下表。':'该范围没有记录。');
      $('export').href='/ui/combined-statistics/export?'+scope;$('export').hidden=false;notice('');
      details?.update(scope);
    }catch(error){if(version===generation&&query().toString()===scope){clearResults('读取失败，请重新查询。');notice(error.message,true);}}
  }
  $('filters').addEventListener('submit',event=>{event.preventDefault();remember();return refresh();});
  function changed(event){
    edited.add(event.target.id);
    if(event.target.id==='group')updateLessons($('lesson').value);
    remember();generation++;clearResults('条件已更改，请重新查询。');notice('条件已更改，请查询后查看新结果。');
  }
  $('filters').addEventListener('input',changed);
  $('filters').addEventListener('change',changed);
  new ResizeObserver(()=>chart?.resize()).observe($('trend'));
  Promise.all([api('/groups'),api('/lessons'),preferences]).then(([groupChoices,lessonChoices,preference])=>{
    store=preference;
    groups=groupChoices;
    lessons=lessonChoices;
    if(admin){
      const teachers=new Map(groups.filter(group=>group.teacher).map(group=>[group.teacher,group.teacherName]));
      const counts=new Map();
      for(const name of teachers.values())counts.set(name,(counts.get(name)||0)+1);
      $('group').append(...Array.from(teachers,([teacher,name])=>option(teacherPrefix+teacher,
        '全部（'+name+'）'+(counts.get(name)>1?' · '+teacher:''))));
    }
    $('group').append(...groups.map(group=>option(group.id,groupLabel(group))));
    const saved=store.read();
    savedRange=dateRange(saved.from,saved.to);
    if(savedRange.from&&!edited.has('from')&&!edited.has('to')){
      $('from').value=savedRange.from;$('to').value=savedRange.to;
    }
    for(const id of ['group','kind']){
      const field=$(id);
      if(!edited.has(id)&&Array.from(field.children).some(item=>item.value===saved[id]))field.value=saved[id];
    }
    updateLessons(edited.has('lesson')?$('lesson').value:saved.lesson);
    if(edited.size)remember();
    return refresh();
  }).catch(error=>notice(error.message,true));
})();
