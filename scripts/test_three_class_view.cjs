const test=require('node:test');
const assert=require('node:assert/strict');
const {present,distribution,previewFrame}=require('../backend/src/main/resources/static/three-class-view.js');
test('old results have no three-class representation',()=>assert.equal(present(null),null));
test('unknown stays separate from the three classified categories',()=>{
  const view=present({summary:{counts:{engaged:1,confused:0,bored:0,unknown:1},total_tracks:2,classified_tracks:1,coverage:0.5},tracks:[{track_id:0,label:'engaged',valid_frames:3},{track_id:1,label:'unknown',valid_frames:1}]});
  assert.equal(view.total,2);assert.equal(view.classified,1);assert.equal(view.coverage,0.5);
  assert.deepEqual(view.tracks,[{position:1,label:'投入',validFrames:3},{position:2,label:'无法判断',validFrames:1}]);
  assert.equal(view.counts[3].count,1);
});
test('no tracks retains null coverage rather than zero certainty',()=>{
  assert.equal(present({summary:{counts:{engaged:0,confused:0,bored:0,unknown:0},total_tracks:0,classified_tracks:0,coverage:null},tracks:[]}).coverage,null);
});
test('distribution excludes unclassified samples and leaves an all-unknown result empty',()=>{
  const counts=[{code:'engaged',count:2},{code:'confused',count:1},{code:'bored',count:1},{code:'unknown',count:9}];
  const view=distribution(counts);
  assert.equal(view.fill,'conic-gradient(#315f49 0% 50%, #98601d 50% 75%, #546179 75% 100%)');
  assert.deepEqual(view.items.map(item=>item.count),[2,1,1]);
  assert.equal(distribution(counts.map(item=>({...item,count:item.code==='unknown'?item.count:0}))).fill,'');
});
test('preview chooses one sampled instant and uses only the boxes observed at that instant',()=>{
  const result={
    three_class_analysis:{tracks:[{track_id:2,label:'engaged'},{track_id:3,label:'bored'},{track_id:7,label:'confused'}]},
    observations:[
      {time_seconds:0.4,track_id:3,quality:'VALID_FACE',bbox:[3,5,80,70]},
      {time_seconds:1,track_id:2,quality:'VALID_FACE',bbox:[8,5,70,60]},
      {time_seconds:1,track_id:3,quality:'FACE_UNAVAILABLE',bbox:[90,2,95,7]},
      {time_seconds:1,track_id:7,quality:'VALID_FACE',bbox:[100,2,150,67]},
      {time_seconds:1,track_id:99,quality:'VALID_FACE',bbox:[3,3,111,111]},
    ],
  };
  const frame=previewFrame(result);
  assert.equal(frame.time,1);
  assert.deepEqual(frame.markers.map(marker=>marker.box),[[8,5,70,60],[90,2,95,7],[100,2,150,67]]);
  assert.deepEqual(frame.markers.map(marker=>marker.code),['engaged','unknown','confused']);
  assert.match(frame.markers[0].label,/🙂/);
});
