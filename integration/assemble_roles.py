"""Assemble original role payloads with matching embedded Android hosts."""
from pathlib import Path
from role_views import removed,page,live
from zipfile import ZipFile, ZIP_DEFLATED
import copy, hashlib, json, re, shutil, subprocess, sys, tempfile, os

roles=[
 ('Teacher','1.7.1','1.7.7','373aafcf004fbd18f7ef174c0be49a52edf1a85ed1810cc0b766542e63b98d3d'),
 ('Administrator','1.3.2','1.3.8','d335ed769b953884eff773945aba38c993545e61937c1ee2ce6fe8ee15efc00a'),
 ('Principal','1.1.1','1.1.10','0e0fb6dcf137033142b56dc47470234ed7ac0a03bf5d54df341cdb97148580ca')]
identity="""
window.hlsStaffHostIdentity = function () {
 const panel = document.getElementById('app');
 if (!panel || panel.getClientRects().length === 0 || document.visibilityState !== 'visible') return null;
 if (typeof core.authorised === "function" && !core.authorised()) return null;
 const state = core.state();
 if (!state.session || !state.identity || !state.session.access_token) return null;
 const who = state.identity;
 if (!who.login_id || !who.account_id || !who.school || !who.school.id) return null;
 return {login: who.login_id, account: who.account_id, school: who.school.id};
};
"""
def command(args,**kwargs):
 return subprocess.run(args,check=True,**kwargs)
def cert(tool,apk):
 check=command(['java','-jar',str(tool),'verify','--verbose','--print-certs',str(apk)],capture_output=True,text=True).stdout
 return re.search(r'Signer #1 certificate SHA-256 digest: (\w+)',check).group(1)
def assemble(role,old,new,fingerprint):
 name=role.lower()
 host=Path('inputs')/f'HLS_{role}_{old}.apk'
 tools=Path('templates').resolve()
 signer=tools/'apksigner.jar'
 result=Path('output')/f'HLS_{role}_{new}_Smart_Staff.apk'
 result.parent.mkdir(exist_ok=True)
 private=Path('private')/role.upper()
 key=next(p for p in private.iterdir() if p.suffix in ('.jks','.p12'))
 secret=next(p for p in private.iterdir() if p.suffix in ('.pass','.txt'))
 assert cert(signer,host)==fingerprint, f'{role} baseline signer'
 with tempfile.TemporaryDirectory(dir='.') as tmp:
  d=Path(tmp); unsigned=d/'unsigned.apk'; aligned=d/'aligned.apk'
  with ZipFile(host) as legacy, ZipFile(tools/f'app-{name}-debug.apk') as native, ZipFile(unsigned,'w') as out:
   def dex(n): return re.fullmatch(r'classes(?:\d+)?\.dex',n) is not None
   dex_count=sum(dex(n) for n in native.namelist())
   def copy_entry(archive,entry,target,replacement=None):
    info=copy.copy(entry);info.filename=target
    if replacement is None:
     with archive.open(entry) as src,out.open(info,'w') as dst:shutil.copyfileobj(src,dst,1024*1024)
    else:out.writestr(info,replacement)
   for entry in native.infolist():
    if not entry.filename.startswith('META-INF/') or not re.search(r'(\.RSA|\.SF|MANIFEST\.MF)$',entry.filename):
     copy_entry(native,entry,entry.filename)
   patchdir=Path('src/upgrade/www')
   for entry in legacy.infolist():
    path=entry.filename
    if dex(path):
     index=int(path[7:-4] or '1')
     copy_entry(legacy,entry,f'classes{dex_count+index}.dex');continue
    if not path.startswith('assets/') or removed(path):continue
    assert path not in out.NameToInfo,path
    patch=patchdir/path.removeprefix('assets/www/')
    override=role=='Principal' and path.startswith('assets/www/') and patch.is_file()
    payload=patch.read_bytes() if override else None
    if path=='assets/www/app.js':
     js=(payload or legacy.read(entry)).decode()
     pattern=r'(const core=HolisticManaged\.create\([^\n]*?\);)'
     js,n=re.subn(pattern,lambda m:m.group(1)+identity,js,count=1)
     assert n==1
     payload=js.replace('Live Class & Book','Live Class').replace('window.openTeacherBooks()','window.openLiveClass()').encode()
     command(['node','--check'],input=js,text=True)
    if path=='assets/www/index.html':
     html=(payload or legacy.read(entry)).decode()
     html=html.replace(old+'</small>',new+'</small>').replace('1.1.3</small>',new+'</small>')
     payload=page(html).encode()
    if path=='assets/www/live-call.js':
     payload=live((payload or legacy.read(entry)).decode()).encode()
     command(['node','--check'],input=payload)
    copy_entry(legacy,entry,path,payload)
   if role=='Principal':
    for p in patchdir.iterdir():
     target='assets/www/'+p.name
     if p.is_file() and not removed(target) and target not in out.NameToInfo:out.write(p,target,compress_type=ZIP_DEFLATED)
  env=dict(os.environ,LD_LIBRARY_PATH=str(tools/'lib64'))
  command([str(tools/'zipalign'),'-f','4',str(unsigned),str(aligned)],env=env)
  unsigned.unlink()
  command(['java','-jar',str(signer),'sign','--ks',str(key),'--ks-pass','file:'+str(secret),'--v4-signing-enabled','false','--out',str(result),str(aligned)])
 assert cert(signer,result)==fingerprint
 command([str(tools/'zipalign'),'-c','4',str(result)],env=env)
 with ZipFile(result) as z, ZipFile(host) as source:
  assert z.testzip() is None
  assert not set(n for n in source.namelist() if n.startswith('assets/') and not removed(n))-set(z.namelist())
  assert len(z.namelist())==len(set(z.namelist()))
  assert all(z.getinfo(n).CRC==source.getinfo(n).CRC for n in source.namelist() if n.startswith('assets/') and not removed(n) and n not in ['assets/www/app.js','assets/www/index.html','assets/www/live-call.js'] and not (role=='Principal' and (patchdir/n.removeprefix('assets/www/')).is_file()))
 print('Verified',result,result.stat().st_size,flush=True)
if __name__=='__main__':
 for role in roles:assemble(*role)

