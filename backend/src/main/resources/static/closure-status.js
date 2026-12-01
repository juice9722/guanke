'use strict';
(() => {
 const receipt=sessionStorage.getItem('closureReceipt');
 if(!receipt)return;
 const parent=document.querySelector('main');
 const button=document.createElement('button');button.type='button';button.textContent='查看注销进度';
 const result=document.createElement('p');result.setAttribute('role','status');parent.append(button,result);
 button.onclick=async()=>{
  button.disabled=true;const controller=new AbortController(),timer=setTimeout(()=>controller.abort(),10000);
  try{const response=await fetch('/api/auth/closure-status/'+encodeURIComponent(receipt),{signal:controller.signal});
   if(!response.ok)throw new Error('暂时无法查询注销进度');const data=await response.json();
   result.textContent=data.state==='DONE'?'账号注销和资料清理已完成。':data.state==='NEEDS_ATTENTION'?
    '账号已停止使用，部分资料清理需要管理员协助。回执：'+receipt:'账号已停止使用，资料正在清理中，请稍后查看。';
  }catch(error){result.textContent=error.name==='AbortError'?'查询超时，请稍后重试。':error.message;}
  finally{clearTimeout(timer);button.disabled=false;}
 };
})();
