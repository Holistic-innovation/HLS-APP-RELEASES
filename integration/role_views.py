from pathlib import Path
import re
PREFIX='assets/www/'
removed_books=('assets/workbook-library/','assets/workbook-a/','assets/workbook-b/')
obsolete={'workbook-library-data.js','preschool-catalog.js','workbook-library.js','teacher-follow.js'}
def removed(path):
 name=path.removeprefix(PREFIX)
 return name.startswith(removed_books) or name in obsolete
def page(html):
 for asset in obsolete:
  html=html.replace('<script src="'+asset+'"></script>','')
 start='<div class="workspace">'
 assert start in html
 staff='<button type="button" onclick="location.hash=\'open-smart-staff\'">Smart Staff</button>'
 live='<button type="button" onclick="window.openLiveClass()">Live Class</button>'
 html=html.replace(start,'<div class="staff-actions" aria-label="Staff tools">'+staff+live+'</div>'+start,1)
 html=html.replace('<nav id="nav">','<div class="staff-actions">'+staff+'</div><nav id="nav">',1)
 return html.replace('</head>','<style>.staff-actions{display:flex;gap:8px;align-items:center;padding:8px 14px;background:white}.staff-actions button,#staff-classroom button{padding:10px 16px;border-radius:8px;border:1px solid #14605d;background:white;color:#0b504e;font:600 15px system-ui}.staff-actions button:first-child{background:#075b56;color:white}#staff-classroom{position:fixed;inset:0;z-index:10000;background:#f5faf9;padding:18px;overflow:auto;color:#133735}#staff-classroom[hidden]{display:none!important}#staff-classroom select{font-size:16px;padding:8px;max-width:100%}#staff-classroom video{max-width:100%}#staff-classroom .hls-dock-media{display:none}#staff-classroom .hls-dock-expanded .hls-dock-media{display:flex;flex-wrap:wrap}#staff-classroom .hls-dock-actions{display:flex;flex-wrap:wrap}</style></head>')
def live(js):
 js=js.replace("const teacher=typeof window.openTeacherBooks==='function';","const teacher=true;")
 i=js.index(" const display=document.querySelector('#hwb-display');")
 end=js.index(' let session=',i)
 js=js[:i]+""" const room=document.createElement('section');
 room.id='staff-classroom';room.hidden=true;
 room.innerHTML='<h2>Live Class</h2><label>Assigned class <select aria-label="Assigned class"></select></label><p role="status"></p>';
 const classBox=room.querySelector('select'),message=room.querySelector('p');
 room.prepend(button('Back to dashboard',()=>{if((session||starting)&&!confirm('End this live class and return?'))return;room.hidden=true;if(session||starting)void finish(true)}));
 room.append(panel);document.querySelector('#app').append(room);
 window.openLiveClass=async()=>{
  if(!user()){alert('Sign in and approve this device to open Live Class.');return}
  room.hidden=false;if(session||starting)return;
  const owner=user();classBox.replaceChildren();message.textContent='Loading assigned classes…';
  try{const ctx=await core.call('/rest/v1/rpc/hls_live_my_context',{});
   if(!owner||owner!==user()||room.hidden)return;
   for(const c of ctx.classes||[])classBox.add(new Option(c.name,c.id));
   message.textContent=classBox.length?'Choose a class to begin.':'No assigned classes are available.';controls()
  }catch(e){message.textContent=e.message}
 };
 core.subscribe(()=>{if(!room.hidden&&!user()){room.hidden=true;classBox.replaceChildren();if(session||starting)void finish(true)}});
"""+js[end:]
 js=re.sub(r"^ const shareBar=.*\n const classBox=.*\n","",js,flags=re.M)
 js=re.sub(r"^  panel.hidden=.*","  panel.hidden=!user() || room.hidden;",js,flags=re.M)
 js=re.sub(r"^  if\(teacher&&shareBtn.*\n","",js,flags=re.M)
 js=js.replace('shareBtn.click();','').replace("if(shareBtn.textContent==='Stop sharing')shareBtn.disabled=true;","")
 js=js.replace("+' of 4 seats occupied'","+' learners joined'").replace("+(Number.isInteger(capacity)?' of '+capacity+' class places occupied':' learners joined')","+' learners joined'")
 js=js.replace("window.hlsFocusView?.('video');","if(!document.fullscreenElement)cameras.requestFullscreen?.().catch(()=>{});")
 js=js.replace("Waiting for learners · 0 of 4 seats occupied","Waiting for learners to join")
 assert 'shareBtn' not in js and 'openTeacherBooks' not in js
 js=re.sub(r" const cycleVideo=.*?dockHead.append\([^;]+;",lambda _:Path(__file__).with_name("live-camera.js").read_text(),js,flags=re.S) if " const cycleVideo=" in js else js.replace("dockHead.append(dockTitle,label,videoToggle);",Path(__file__).with_name("live-camera.js").read_text())
 js=js.replace("const sid=session,token=attempt;","cameras.classList.remove('staff-video-full');exitFull.hidden=true;const sid=session,token=attempt;")
 js=js.replace("toggle.hidden=!!session;","flip.hidden=!media;expand.hidden=!media;toggle.hidden=!!session;")
 if 'const links=new Map()' not in js:js=js.replace(' const self=video(true);',' const links=new Map();\n const self=video(true);')
 return js
