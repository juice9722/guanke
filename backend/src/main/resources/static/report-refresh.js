'use strict';
(function(global){
 function create({eligible,refresh,onError=()=>{},onRecovered=()=>{},setTimer=global.setTimeout.bind(global),clearTimer=global.clearTimeout.bind(global),baseDelay=5000,maxDelay=60000}){
  let enabled=false,paused=false,running=false,timer=null,generation=0,failures=0;
  function cancel(){if(timer!==null){clearTimer(timer);timer=null;}}
  function schedule(delay){if(enabled&&!paused&&!running&&timer===null)timer=setTimer(tick,delay);}
  async function tick(){
   timer=null;if(!enabled||paused||running)return;
   if(!eligible()){schedule(baseDelay);return;}
   const epoch=generation;running=true;let delay=baseDelay;
   try{
    await refresh();
    if(epoch!==generation)return;
    const recovered=failures>0;failures=0;if(recovered)onRecovered();
   }catch(error){
    if(epoch!==generation)return;
    failures++;
    if(error.status===401||error.status===403){enabled=false;cancel();onError(error,null);return;}
    delay=Math.min(maxDelay,baseDelay*2**Math.min(failures,6));onError(error,delay);
   }finally{running=false;schedule(epoch===generation?delay:baseDelay);}
  }
  return {
   start(){if(enabled)return;enabled=true;paused=false;failures=0;generation++;schedule(baseDelay);},
   pause(){paused=true;generation++;cancel();},
   resume(){if(!enabled)return;paused=false;generation++;schedule(0);},
   stop(){enabled=false;generation++;cancel();},
   state(){return {enabled,paused,running,failures,pendingTimer:timer!==null};}
  };
 }
 global.ReportRefresh={create};
})(window);
