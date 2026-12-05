const assert=require('node:assert/strict'),vm=require('node:vm'),fs=require('node:fs');
(async()=>{
const track=facing=>({kind:'video',enabled:true,readyState:'live',getSettings:()=>({facingMode:facing}),stop(){this.readyState='ended'}});
let current=track('user'),initial=current;
const stream={getVideoTracks:()=>[current],removeTrack(){},addTrack(t){current=t}};
const senders=Array.from({length:3},()=>({track:initial,async replaceTrack(t){this.track=t}}));
const classes=new Set();const elem={classList:{add:x=>classes.add(x),remove:x=>classes.delete(x)},append(){},play:async()=>{}};
let mode;const scope={media:stream,links:new Map(senders.map((s,i)=>[i,{pc:{getSenders:()=>[s]}}])),navigator:{mediaDevices:{getUserMedia:async o=>{mode=o.video.facingMode.exact;return{getVideoTracks:()=>[track(mode)]}}}},label:{},button:(text,click)=>({text,click}),cameras:elem,self:elem,panel:elem,document:{createElement:()=>({}),head:elem},dockHead:elem,dockTitle:{},videoToggle:{}};
vm.createContext(scope);vm.runInContext(fs.readFileSync('live-camera.js','utf8')+';globalThis.actions={flip,expand,exitFull}',scope);
await scope.actions.flip.click();assert.equal(mode,'environment');assert(senders.every(s=>s.track===current));assert.equal(initial.readyState,'ended');
await scope.actions.flip.click();assert.equal(mode,'user');scope.actions.expand.click();assert(classes.has('staff-video-full'));scope.actions.exitFull.click();assert(!classes.has('staff-video-full'));console.log('front/back, three peer senders, stream cleanup, fullscreen entry and exit passed');
})().catch(e=>{console.error(e);process.exitCode=1});
