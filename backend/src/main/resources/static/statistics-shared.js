'use strict';
window.StatisticsShared = (() => {
  const byId = id => document.getElementById(id);
  async function api(path) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 20000);
    try {
      const response = await fetch('/ui/combined-statistics'+path,{signal:controller.signal});
      if (response.redirected || response.status === 401) { throw new Error('登录已过期，请重新登录。'); }
      if (!response.ok) {
        const error = await response.json().catch(() => ({}));
        throw new Error(error.message || '暂时无法完成，请稍后重试。');
      }
      return response.status === 204 || response.headers.get('content-length') === '0' ? null : response.json().catch(() => null);
    } catch (error) {
      if (error.name === 'AbortError') { throw new Error('连接超时，请检查网络后重试。'); }
      throw error;
    } finally { clearTimeout(timer); }
  }
  function notice(message, failure=false) { const node = byId('notice'); node.textContent=message; node.hidden=!message; node.className=failure ? 'error' : 'success'; }
  function option(value, label) { const node = document.createElement('option'); node.value=value; node.textContent=label; return node; }
  function cell(value) { const node=document.createElement('td'); node.textContent=String(value ?? '—'); return node; }
  function day(date=new Date()) { return new Intl.DateTimeFormat('en-CA',{timeZone:'Asia/Shanghai',year:'numeric',month:'2-digit',day:'2-digit'}).format(date); }
  function dateRange(from,to) {
    const valid=value=>typeof value==='string'&&/^\d{4}-\d{2}-\d{2}$/.test(value)
      &&Number.isFinite(Date.parse(value))&&new Date(value).toISOString().slice(0,10)===value;
    return valid(from)&&valid(to)&&to>=from&&Date.parse(to)-Date.parse(from)<=30*86400000 ? {from,to} : {};
  }
  async function preferenceStore(page,audience) {
    let key;
    try {
      const account=await RequestDeadline.run(async signal=>{
        const response=await fetch('/ui/me',{signal});
        return response.ok&&!response.redirected ? response.json() : null;
      },3000,'读取账号超时。');
      if(account){
        if(account.role?.toLowerCase()===audience&&account.username){
          const digest=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(account.username));
          const scope=Array.from(new Uint8Array(digest),byte=>byte.toString(16).padStart(2,'0')).join('');
          key=`guanke:${page}:${audience}:${scope}`;
        }
      }
    }catch { /* The page remains usable without remembering preferences. */ }
    return {
      read(){try{return key?JSON.parse(sessionStorage.getItem(key))||{}:{}}catch{return {}; }},
      save(values){try{if(key)sessionStorage.setItem(key,JSON.stringify(values));}catch { /* Storage is optional. */ }},
    };
  }
  let chartLibrary;
  function loadCharts() {
    if(window.echarts){return Promise.resolve(window.echarts);}
    if(!chartLibrary){chartLibrary=new Promise((resolve,reject)=>{
      const script=document.createElement('script');script.src='/webjars/echarts/5.6.0/dist/echarts.min.js';script.async=true;
      const failed=()=>{clearTimeout(timer);script.remove();chartLibrary=null;reject(new Error('图表暂时不可用，仍可查看明细或导出数据。'));};
      const timer=setTimeout(failed,10000);
      script.onload=()=>{clearTimeout(timer);if(window.echarts){resolve(window.echarts);}else{failed();}};
      script.onerror=failed;document.head.append(script);
    });}
    return chartLibrary;
  }
  return {api,byId,notice,option,cell,day,dateRange,preferenceStore,loadCharts};
})();
