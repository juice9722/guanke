const groupSelect = document.querySelector("#group");
const roomSelect = document.querySelector("#room");
const token = document.querySelector("meta[name=csrf-token]").content;
const csrfHeader = document.querySelector("meta[name=csrf-header]").content;
const message = document.querySelector("#message");
const resultNode = id => document.querySelector('#' + id);
let heatmap = null;
let selectedTask = '', detail = null, detailController = null;
let previewController = null, lastTasks = '';
const previewFiles = new Map();
const labels = {
  ENGAGED: "投入",
  CONFUSED: "困惑",
  BORED: "无聊",
  NEED_HELP: "需要帮助",
  PENDING: "待处理",
  RUNNING: "处理中",
  SUCCEEDED: "已完成",
  FAILED: "失败",
};
let username='', scopeVersion=0, scopeController=null, taskController=null, uploading=false, uploadKey='';
const fileInput=document.querySelector('#file');
const scopeEmpty=document.querySelector('#scope-empty');
async function api(path, options = {}) {
  const {controller = new AbortController(), timeout = 20000, ...request} = options;
  const timer=setTimeout(()=>controller.abort(),timeout);
  try {
    const response = await fetch('/ui'+path, {...request, signal:controller.signal, headers:{[csrfHeader]:token,...request.headers}});
    if(response.redirected || response.status===401)throw new Error('登录已过期，请重新登录。');
    if(!response.ok){const body=await response.json().catch(()=>({}));throw new Error(body.message||`请求失败 (${response.status})`);}
    return await response.json();
  } finally {clearTimeout(timer);}
}
function showError(error) {
  message.textContent = error.name==='AbortError'?'请求超时，未确认成功，请核对后重试。':error.message;
  message.hidden = false;
}
function setOptions(select,items,preferred,empty){
  select.replaceChildren();
  items.forEach(item=>select.add(new Option(item.name,String(item.id))));
  if(!items.length)select.add(new Option(empty,''));
  select.value=ClassroomScope.select(items,preferred);
  select.disabled=!items.length;
}
function rememberTask(id) {
  if (!username || !roomSelect.value) return;
  try { sessionStorage.setItem(`analysis-task:${username}:${roomSelect.value}`, id); }
  catch { /* Result selection remains available on this page. */ }
}
function savedTask(room) {
  try { return sessionStorage.getItem(`analysis-task:${username}:${room}`) || ''; }
  catch { return ''; }
}
function rememberPreview(id, file) {
  previewFiles.delete(id);
  previewFiles.set(id, file);
  if (previewFiles.size > 3) previewFiles.delete(previewFiles.keys().next().value);
}
function clearResults(text){
  taskController?.abort();taskController=null;
  selectedTask='';lastTasks='';
  clearDetail(text);
  document.querySelector('#task-count').textContent='0';
  document.querySelector('#export').hidden=true;
  document.querySelector('#export').removeAttribute('href');
  document.querySelector('#connection').textContent='';
  message.hidden=true;renderTasks([],text);
}
function clearDetail(state) {
  detailController?.abort();
  detailController=null;
  detail=null;
  previewController?.abort();
  previewController=null;
  const canvas=resultNode('preview-canvas');
  canvas.width=0;
  canvas.hidden=true;
  resultNode('preview-status').textContent='';
  resultNode('result-id').textContent=selectedTask ? selectedTask.slice(0,8) : '';
  resultNode('result-state').textContent=state;
  resultNode('result-state').hidden=!state;
  ['result-metrics','classification-distribution','classification-fold','result-preview','heatmap'].forEach(id=>{resultNode(id).hidden=true;});
  heatmap?.clear();
}
function resetUpload(){
  uploadKey='';
  document.querySelector('#upload').reset();
  document.querySelector('#file-label').textContent='选择文件';
  uploadButton.hidden=true;fileInput.disabled=true;
}
async function loadLessons(preferred){
  const version=++scopeVersion, group=groupSelect.value;
  scopeController?.abort();const controller=new AbortController();scopeController=controller;
  ClassroomScope.write(username,group,'');
  setOptions(roomSelect,[],'','正在读取课堂…');resetUpload();clearResults('正在读取课堂…');
  scopeEmpty.hidden=true;
  try{
    const lessons=group?await api(`/teaching/groups/${group}/lessons`,{controller}):[];
    if(version!==scopeVersion)return;
    setOptions(roomSelect,lessons,preferred,'暂无课堂');
    ClassroomScope.write(username,group,roomSelect.value);
    fileInput.disabled=!roomSelect.value;
    scopeEmpty.textContent=group?'这个班级还没有课堂，可在“班级与课堂”中创建。':'还没有班级，可在“班级与课堂”中创建。';
    scopeEmpty.hidden=!!roomSelect.value;
    if(roomSelect.value)renderTasks([],'正在读取任务…');
    await refresh();
  }catch(error){if(version!==scopeVersion)return;setOptions(roomSelect,[],'','课堂读取失败');clearResults('课堂读取失败，请重新选择班级或刷新页面。');showError(error);}
  finally{if(scopeController===controller)scopeController=null;}
}
async function initialize(){
  const [me,groups]=await Promise.all([api('/me'),api('/teaching/groups')]);
  username=me.username;document.querySelector('#identity').textContent=me.realName||username;
  const saved=ClassroomScope.read(username);
  setOptions(groupSelect,groups,saved.group,'暂无班级');
  await loadLessons(groupSelect.value===saved.group?saved.lesson:'');
}
function percentage(value) {
  return value == null ? "无有效数据" : `${(value * 100).toFixed(1)}%`;
}
function renderResult(task) {
  const result=task.result;
  const classification=ThreeClassView.present(result.three_class_analysis);
  resultNode('result-state').hidden=true;
  resultNode('result-metrics').hidden=false;
  resultNode('unknown-metric').hidden=!classification;
  resultNode('rate-label').textContent=classification?'已分类':'抬头率';
  resultNode('coverage-label').textContent=classification?'分类覆盖率':'有效观测覆盖率';
  if(classification){
    resultNode('rate').textContent=classification.classified+' / '+classification.total;
    resultNode('coverage').textContent=percentage(classification.coverage);
    resultNode('unknown-count').textContent=classification.counts.find(item=>item.code==='unknown').count;
    const counts=resultNode('classification-counts');
    const distribution = ThreeClassView.distribution(classification.counts);
    const pie = resultNode('classification-pie');
    pie.style.background = distribution.fill;
    pie.hidden = !distribution.fill;
    resultNode('classification-empty').hidden = !!distribution.fill;
    counts.replaceChildren(...distribution.items.map(item=>{
      const row=document.createElement('li'), swatch=document.createElement('span'),
        label=document.createElement('span'), count=document.createElement('strong');
      swatch.className='classification-swatch';
      swatch.style.backgroundColor=item.color;
      swatch.setAttribute('aria-hidden','true');
      label.textContent=ThreeClassView.symbol(item.code);
      count.textContent=item.count;
      row.append(swatch,label,count);
      return row;
    }));
    resultNode('classification-distribution').hidden=false;
    resultNode('classification-fold').hidden=false;
    renderClassificationTable(classification.tracks,result.three_class_analysis.tracks);
    const preview=ThreeClassView.previewFrame(result);
    if(preview && task.mediaSha256){
      resultNode('result-preview').hidden=false;
      resultNode('choose-preview').hidden=false;
      const localFile=previewFiles.get(task.id);
      if(localFile)showPreview(localFile,task,preview);
    }
    return;
  }
  resultNode('rate').textContent=percentage(result.summary?.head_up_rate);
  resultNode('coverage').textContent=percentage(result.summary?.coverage);
  renderLegacyChart(task);
}
function renderClassificationTable(tracks, rawTracks){
  const table=document.createElement('table');table.className='table';
  const head=table.createTHead().insertRow();
  ['编号','分类结果','有效帧'].forEach(value=>{
    const cell=document.createElement('th');cell.scope='col';cell.textContent=value;head.append(cell);
  });
  const body=table.createTBody();
  tracks.forEach((track,index)=>{
    const row=body.insertRow(), code=rawTracks[index].label;
    [track.position,code==='unknown'?track.label:ThreeClassView.symbol(code),track.validFrames]
      .forEach(value=>row.insertCell().textContent=value);
  });
  if(!tracks.length){
    const cell=body.insertRow().insertCell();cell.colSpan=3;cell.textContent='没有检测到可分析的人脸';
  }
  resultNode('classification-details').replaceChildren(table);
}
async function showPreview(file, task, frame) {
  previewController?.abort();
  const controller=new AbortController();
  previewController=controller;
  const canvas=resultNode('preview-canvas'), status=resultNode('preview-status');
  canvas.hidden=true;
  status.textContent='正在读取画面…';
  try {
    if(!await AnalysisPreview.sameFile(file,task.mediaSha256))throw new Error('请选用这项任务上传时的原素材。');
    if(controller.signal.aborted || detail!==task)return;
    await AnalysisPreview.draw(canvas,file,frame,controller.signal);
    if(controller.signal.aborted || detail!==task)return;
    rememberPreview(task.id,file);
    canvas.hidden=false;
    resultNode('choose-preview').hidden=true;
    resultNode('classification-fold').hidden=frame.markers.length === task.result.three_class_analysis.summary.total_tracks;
    status.textContent=new Intl.NumberFormat('zh-CN',{maximumFractionDigits:2}).format(frame.time)+' 秒';
  }catch(error){if(!controller.signal.aborted)status.textContent=error.message;}
  finally {if(previewController===controller)previewController=null;}
}
async function renderLegacyChart(task) {
  const result=task.result;
  const observations = result?.observations || [];
  const hasPredictions = observations.some(item => item.learning_state?.engagement != null);
  if (!hasPredictions) return;
  const chart=resultNode('heatmap');
  try{
    const library=await StatisticsShared.loadCharts();
    if(detail!==task)return;
    chart.hidden=false;
    heatmap ||= library.init(chart);
  }catch{
    if(detail===task){resultNode('result-state').hidden=false;resultNode('result-state').textContent='热力图暂不可用。';}
    return;
  }
  heatmap.resize();
  const data = [];
  for (let row = 0; row < 3; row++)
    for (let col = 0; col < 3; col++) {
      const values = observations
        .filter(
          (o) =>
            o.region === `${row}-${col}` &&
            o.learning_state?.engagement != null,
        )
        .map((o) => o.learning_state.engagement);
      data.push({
        value: [
          col,
          row,
          values.length
            ? values.reduce((a, b) => a + b, 0) / values.length
            : -1,
        ],
        itemStyle: values.length ? {} : { color: "#edf0ea" },
      });
    }
  heatmap.setOption({
    animation: false,
    tooltip: {
      formatter: (p) =>
        p.value[2] < 0
          ? "无有效预测"
          : `投入估计等级：${p.value[2].toFixed(2)} / 3`,
    },
    grid: { top: 15, bottom: 50, left: 45, right: 15 },
    xAxis: {
      type: "category",
      data: ["左区", "中区", "右区"],
      splitArea: { show: true },
    },
    yAxis: { type: "category", data: ["上区", "中区", "下区"], inverse: true },
    visualMap: {
      min: 0,
      max: 3,
      orient: "horizontal",
      bottom: 0,
      left: "center",
      inRange: { color: ["#e6eecf", "#98b58c", "#315f49"] },
      text: ["高", "低"],
    },
    series: [
      {
        type: "heatmap",
        data,
        label: {
          show: true,
          formatter: (p) =>
            p.value[2] < 0 ? "暂无数据" : p.value[2].toFixed(1),
        },
        itemStyle: { borderWidth: 6, borderColor: "#fff" },
      },
    ],
  }, true);
}
async function selectTask(task) {
  selectedTask=task.id;
  rememberTask(task.id);
  resultNode('preview-file').value='';
  clearDetail(task.status==='SUCCEEDED'?'正在读取结果…':labels[task.status]);
  if(task.status!=='SUCCEEDED')return;
  const controller=new AbortController(), version=scopeVersion;
  detailController=controller;
  try{
    const loaded=await api('/tasks/'+encodeURIComponent(task.id),{controller});
    if(controller!==detailController||version!==scopeVersion||selectedTask!==task.id)return;
    if(!loaded?.result)throw new Error('未读取到分析结果，请重新打开此项任务。');
    detail=loaded;
    renderResult(loaded);
  }catch(error){
    if(controller===detailController && version===scopeVersion){
      detail=null;
      resultNode('result-state').textContent=error.name==='AbortError'?'读取结果超时，请重试。':error.message;
      resultNode('result-state').hidden=false;
    }
  }finally{if(detailController===controller)detailController=null;}
}
function renderTasks(tasks, emptyText="暂无任务，上传一份课堂素材开始分析") {
  const tbody = document.querySelector("#tasks");
  tbody.replaceChildren();
  if (!tasks.length) {
    const row = tbody.insertRow();
    const cell = row.insertCell();
    cell.colSpan = 5;
    cell.className = "empty";
    cell.textContent = emptyText;
    return;
  }
  tasks.forEach((task) => {
    const row = tbody.insertRow();
    const taskCell = row.insertCell();
    if(task.status==='SUCCEEDED'){
      const open=document.createElement('button');
      open.type='button';
      open.className='btn btn-outline-primary task-open';
      open.textContent=task.id.slice(0,8);
      open.setAttribute('aria-label','查看任务 '+task.id.slice(0,8)+' 的结果');
      open.setAttribute('aria-current',String(task.id===selectedTask));
      open.onclick=()=>{
        for(const button of tbody.querySelectorAll('.task-open'))button.setAttribute('aria-current',String(button===open));
        selectTask(task);
        resultNode('analysis-result').focus();
      };
      taskCell.append(open);
    }else taskCell.textContent=task.id.slice(0,8);
    [
      new Date(task.createdAt).toLocaleString(),
      labels[task.status],
      task.attempts,
    ].forEach((value) => {
      row.insertCell().textContent = value;
    });
    const action = row.insertCell();
    action.textContent =
      task.errorCode ||
      (task.result
        ? (task.result.three_class_analysis ? `${task.result.three_class_analysis.summary.classified_tracks} 条有效分类 · ${task.result.three_class_analysis.summary.unknown_tracks} 条无法判断` : `${task.result.summary.visible_observations}次观测 · ${task.result.model_version}`)
        : labels[task.status]);
    if (task.status === "FAILED" && task.attempts < 3) {
      const button = document.createElement("button");
      button.textContent = "重试";
      button.className = "secondary";
      button.onclick = () =>
        api(`/tasks/${task.id}/retry`, { method: "POST" })
          .then(refresh)
          .catch(showError);
      action.append(" ", button);
    }
  });
}
async function refresh() {
  const id=roomSelect.value,version=scopeVersion;
  if(!id){clearResults('当前班级暂无课堂');return;}
  taskController?.abort();const controller=new AbortController();taskController=controller;
  try{
    const tasks=await api(`/classrooms/${id}/tasks`,{controller});
    if(controller!==taskController||version!==scopeVersion||roomSelect.value!==id)return;
    resultNode('task-count').textContent=tasks.length;
    const link=resultNode('export');link.hidden=false;link.href='/ui/classrooms/'+id+'/export';
    const preferred=selectedTask || savedTask(id);
    const next=tasks.find(task=>task.id===preferred) || tasks.find(task=>task.status==='SUCCEEDED') || tasks[0];
    if(next && (next.id!==selectedTask || (!detail && !detailController && next.status==='SUCCEEDED')))selectTask(next);
    if(!next){
      selectedTask='';
      clearDetail('还没有分析结果。');
    } else if(next.status!=='SUCCEEDED' && !detailController && !detail){
      resultNode('result-state').textContent=labels[next.status];
    }
    const current=JSON.stringify([selectedTask,tasks]);
    if(current!==lastTasks){renderTasks(tasks);lastTasks=current;}
    message.hidden=true;
  }catch(error){if(controller===taskController&&version===scopeVersion)showError(error);}
  finally{if(taskController===controller)taskController=null;}
}
groupSelect.onchange=()=>loadLessons('');
roomSelect.onchange=()=>{
  scopeVersion++;ClassroomScope.write(username,groupSelect.value,roomSelect.value);
  resetUpload();clearResults('正在读取任务…');fileInput.disabled=!roomSelect.value;refresh();
};
const uploadButton = document.querySelector('#upload button[type="submit"]');
uploadButton.hidden = true;
document.querySelector('#file').onchange = () => {
  const file=document.querySelector('#file').files[0];
  uploadKey=file?crypto.randomUUID():'';
  uploadButton.hidden = !file;
  document.querySelector('#file-label').textContent=file?.name || '选择文件';
};
document.querySelector("#upload").onsubmit = async (event) => {
  event.preventDefault();
  if (uploading) return;
  if (!roomSelect.value) {
    showError(new Error("请先选择课堂"));
    return;
  }
  if(!fileInput.files[0]){showError(new Error("请先选择文件"));return;}
  uploadKey ||= crypto.randomUUID();
  const button = event.target.querySelector("button");
  const id=roomSelect.value;
  uploading=true;groupSelect.disabled=true;roomSelect.disabled=true;fileInput.disabled=true;
  button.disabled = true;button.textContent="正在提交…";
  try {
    const data = new FormData();
    data.append("file", document.querySelector("#file").files[0]);
    const uploaded=await api(`/classrooms/${id}/tasks`, {
      timeout:120000,
      method: "POST",
      headers: { "Idempotency-Key": uploadKey },
      body: data,
    });
    if(uploaded?.id){
      rememberPreview(uploaded.id,fileInput.files[0]);
      selectedTask=uploaded.id;
      rememberTask(uploaded.id);
      clearDetail('正在分析…');
    }
    message.hidden = true;
    event.target.reset();uploadKey="";
    document.querySelector('#file-label').textContent='选择文件';
    uploadButton.hidden = true;
    await refresh();
  } catch (error) {
    showError(error);
  } finally {
    uploading=false;groupSelect.disabled=false;roomSelect.disabled=false;fileInput.disabled=false;
    button.disabled = false;button.textContent="提交分析";
  }
};
resultNode('choose-preview').onclick=()=>resultNode('preview-file').click();
resultNode('preview-file').onchange=event=>{
  const file=event.target.files[0], frame=ThreeClassView.previewFrame(detail?.result);
  if(file && frame && detail.mediaSha256)showPreview(file,detail,frame);
  event.target.value='';
};
window.addEventListener('resize',()=>heatmap?.resize());
initialize().catch(showError);
setInterval(()=>{if(!document.hidden&&!taskController&&!scopeController&&!uploading&&roomSelect.value)refresh();},5000);


window.addEventListener('pageshow',event=>{if(event.persisted)location.reload();});
