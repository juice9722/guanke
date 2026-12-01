'use strict';
const ClassroomEventDetails = (() => {
const {byId:$,loadCharts}=StatisticsShared;
const labels={AGAIN:'🧑‍🏫 现在再讲一遍',EXAMPLE_NOW:'📝 现在举个例子',ENGAGED:'🙂 投入',CONFUSED:'🤔 困惑',BORED:'😴 无聊',REPEAT:'🙋 请再讲一遍',SLOWER:'🐢 请慢一点',EXAMPLE:'📝 举例',QUESTION:'❓ 提问',SEEN:'👀 已看到',THANKS:'👍 感谢反馈',EXPLAIN:'💡 补充讲解',SLOWING:'🐢 放慢节奏',LATER:'⏳ 稍后说明',ANSWER:'💬 文字说明',UNDERSTOOD:'💡 理解了',PARTIAL:'🧩 部分理解',UNCLEAR:'❓ 还没理解',UNDERSTANDING:'📊 随堂理解检查',EXIT:'📝 课末回顾',PENDING:'待回应',RESPONDED:'已回应',DEFERRED:'稍后处理',RESOLVED:'已解决',WITHDRAWN:'已撤回',RECORDED:'已记录',OPEN:'收集中',CLOSED:'已关闭'};
const colors=['#356b58','#8c75b5','#d2a05f','#4b8d78','#b46d83','#687586'];
const percentages=new Intl.NumberFormat('zh-CN',{style:'percent',minimumFractionDigits:1,maximumFractionDigits:1});
const kinds={FEELING:'学生感受',REQUEST:'学生课堂请求',RESPONSE:'教师回应',ANSWER:'理解检查回复',CHECK:'教师发起的检查'};
let scope='',version=0,page=0,total=0;
let chartLibrary,hoursChart,shareChart;
function renderShare(data,colors){
 $('share-scope').textContent=`${data.from} 至 ${data.to} · ${kinds[data.kind]||data.kind} · 共 ${data.total} 次`;
 $('share-rows').replaceChildren();$('share-empty').hidden=data.total>0;$('share-content').hidden=data.total===0;
 if(data.total===0){shareChart?.clear();return;}
 const slices=data.distribution.map((item,index)=>{
  const name=labels[item.code]||item.code,percent=percentages.format(item.count/data.total),color=colors[index%colors.length];
  const row=$('share-rows').insertRow(),label=row.insertCell(),swatch=document.createElement('span');
  swatch.className='statistics-share-swatch';swatch.style.backgroundColor=color;swatch.setAttribute('aria-hidden','true');
  label.append(swatch,document.createTextNode(name));row.insertCell().textContent=item.count;row.insertCell().textContent=percent;
  return {name,value:item.count,percent,itemStyle:{color}};
 });
 if(!chartLibrary){return;}
 if(!shareChart){shareChart=chartLibrary.init($('shares'));}
 shareChart.resize();shareChart.setOption({animation:!window.matchMedia('(prefers-reduced-motion: reduce)').matches,
  tooltip:{trigger:'item',renderMode:'richText',formatter:entry=>`${entry.name}\n${entry.value} 次 · ${entry.data.percent}`},
  series:[{type:'pie',radius:['38%','55%'],stillShowZeroSum:false,minShowLabelAngle:4,
   label:{position:'outside',alignTo:'edge',edgeDistance:5,distanceToLabelLine:3,color:'#193d34',formatter:entry=>entry.data.percent},
   labelLine:{length:4,length2:8},labelLayout:{hideOverlap:true},
   emphasis:{scale:false},data:slices}]},true);
}

function drawHours(data){
  $('hours-empty').hidden=data.hourly.length>0;
  $('hours').hidden=data.hourly.length===0;
  if(!data.hourly.length){hoursChart?.clear();return;}
  if(!chartLibrary)return;
  hoursChart??=chartLibrary.init($('hours'));
  const counts=new Map(data.hourly.map(x=>[x.code+':'+x.hour,x.count]));
  const codes=[...new Set(data.hourly.map(x=>x.code))];
  hoursChart.resize();
  hoursChart.setOption({color:colors,aria:{enabled:true},animation:false,tooltip:{trigger:'axis'},legend:{type:'scroll',bottom:0},
    grid:{left:48,right:20,top:38,bottom:70},xAxis:{type:'category',axisLabel:{hideOverlap:true},data:Array.from({length:24},(_,i)=>String(i).padStart(2,'0'))},
    yAxis:{type:'value',minInterval:1,name:'次数'},
    series:codes.map(code=>({name:labels[code]||code,type:'line',data:Array.from({length:24},(_,hour)=>counts.get(code+':'+hour)||0),
      label:{show:true,position:'top',formatter:({value})=>value>0?String(value):''},labelLayout:{hideOverlap:true}}))},true);
}
function clear(){
  version++;
  scope='';
  $('event-details').hidden=true;
  $('event-details-error').hidden=true;
  $('record-export').hidden=true;
  $('record-export').removeAttribute('href');
  $('records').replaceChildren();
  $('share-rows').replaceChildren();
  if(hoursChart){hoursChart.dispose();hoursChart=null;}
  if(shareChart){shareChart.dispose();shareChart=null;}
  $('hours').textContent='';
  $('shares').textContent='';
}
async function query(nextPage, refreshCharts){
  const requestVersion=++version, params=new URLSearchParams(scope);
  params.set('page',nextPage);
  const errorNode=$('event-details-error');
  errorNode.hidden=true;$('previous').disabled=true;$('next').disabled=true;
  try{
    const data=await RequestDeadline.run(async signal=>{
      const response=await fetch('/ui/teaching/statistics?'+params,{signal});
      if(response.redirected)throw new Error('登录已过期，请重新登录。');
      const result=await response.json();
      if(!response.ok)throw new Error(result.message||'读取事件明细失败。');
      return result;
    },20000,'读取事件明细超时，请重试。');
    if(requestVersion!==version)return;
    page=nextPage;total=data.recordTotal??data.total;
    $('page-label').textContent=`第 ${page+1} / ${Math.max(1,Math.ceil(total/50))} 页`;
    $('record-export').href='/ui/teaching/statistics/export?'+scope;
    $('record-export').hidden=false;
    $('records').replaceChildren();
    for(const item of data.records){
      const row=$('records').insertRow();
      [new Date(item.createdAt).toLocaleString('zh-CN',{timeZone:'Asia/Shanghai'}),item.lessonId,
        item.author==='_erased_'?'已注销用户':item.author,labels[item.code]||item.code,item.note,labels[item.state]||item.state]
        .forEach(value=>row.insertCell().textContent=value);
    }
    if(!data.records.length){
      const cell=$('records').insertRow().insertCell();cell.colSpan=6;cell.textContent='该范围没有记录。';
    }
    if(refreshCharts){
      $('hour-title').textContent=data.from+' · 24 小时变化';
      $('event-details').hidden=false;
      drawHours(data);renderShare(data,colors);
      if(!chartLibrary&&(data.hourly.length||data.total)){
        const chartScope=scope;
        loadCharts().then(library=>{
          chartLibrary=library;
          if(scope===chartScope&&!$('event-details').hidden){drawHours(data);renderShare(data,colors);}
        }).catch(()=>{
          if(scope===chartScope&&!$('event-details').hidden){
            if(data.hourly.length)$('hours').textContent='图表暂不可用。';
            if(data.total)$('shares').textContent='图表暂不可用。';
          }
        });
      }
    }
  }catch(error){
    if(requestVersion!==version)return;
    if(refreshCharts){
      $('event-details').hidden=true;
      const notice=$('notice');notice.textContent=error.message;notice.hidden=false;notice.className='error';
    }else{
      errorNode.textContent=error.message;errorNode.hidden=false;
    }
  }finally{
    if(requestVersion===version){$('previous').disabled=page===0;$('next').disabled=(page+1)*50>=total;}
  }
}
function update(filter){
  scope=filter;page=0;total=0;
  return query(0,true);
}
$('previous').onclick=()=>{if(page>0)return query(page-1,false);};
$('next').onclick=()=>{if((page+1)*50<total)return query(page+1,false);};
window.addEventListener('resize',()=>{hoursChart?.resize();shareChart?.resize();});
return {clear,update};
})();
