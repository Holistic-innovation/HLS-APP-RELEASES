 let facing='user',switching=false;
 const flip=button('Switch front/back camera',async()=>{
  const stream=media,old=stream?.getVideoTracks()[0];if(!old||switching)return;
  switching=true;flip.disabled=true;
  const before=old.getSettings().facingMode||facing, wanted=before==='environment'?'user':'environment';
  const capture=async(mode)=>{const s=await navigator.mediaDevices.getUserMedia({audio:false,video:{facingMode:{exact:mode},width:{ideal:480},height:{ideal:360}}});return s.getVideoTracks()[0]};
  async function install(track){
   if(media!==stream){track.stop();return false}
   track.enabled=old.enabled;const changed=[];
   try{for(const seat of links.values()){const sender=seat.pc.getSenders().find(s=>s.track?.kind==='video');if(sender){await sender.replaceTrack(track);changed.push(sender)}}}
   catch(e){await Promise.allSettled(changed.map(s=>s.replaceTrack(old)));track.stop();throw e}
   if(media!==stream){track.stop();return false}
   stream.removeTrack(old);stream.addTrack(track);old.stop();self.srcObject=stream;self.play().catch(()=>{});return true
  }
  try{
   let next;try{next=await capture(wanted)}catch(e){if(!['NotReadableError','AbortError'].includes(e.name))throw e;old.stop();next=await capture(wanted)}
   if(await install(next)){facing=wanted;label.textContent=wanted==='environment'?'Back camera active':'Front camera active'}
  }catch(e){if(media===stream){if(old.readyState==='ended'){try{await install(await capture(before))}catch{}}label.textContent='Could not switch cameras. Check camera availability and permission.'}}
  finally{switching=false;flip.disabled=false}
 });
 const expand=button('Video full screen',()=>{if(!media)return;panel.classList.add('hls-dock-expanded');cameras.classList.add('staff-video-full');exitFull.hidden=false});
 const exitFull=button('Exit full screen',()=>{cameras.classList.remove('staff-video-full');exitFull.hidden=true});exitFull.hidden=true;cameras.append(exitFull);
 const style=document.createElement('style');style.textContent='#staff-classroom .staff-video-full{position:fixed!important;inset:0!important;background:#07181b;z-index:10010;display:flex!important;align-items:center;justify-content:center;flex-wrap:wrap;overflow:auto}#staff-classroom .staff-video-full video{width:auto!important;height:auto!important;max-height:85vh!important;max-width:100vw!important}#staff-classroom .staff-video-full>button{position:fixed;top:12px;right:12px;z-index:2}';document.head.append(style);
 dockHead.append(dockTitle,label,videoToggle,expand,flip);
