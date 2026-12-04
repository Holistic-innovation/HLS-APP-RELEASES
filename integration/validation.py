from pathlib import Path
import sys,zipfile,re,struct,hashlib
from man import nodes
def dex_types(b):
 def word(n): return struct.unpack_from('<I',b,n)[0]
 strings=word(60);types=word(68);defs=word(100)
 def string(i):
  n=word(strings+4*i)
  while b[n]&128:n+=1
  n+=1
  return b[n:b.index(0,n)].decode('utf8')
 return {string(word(types+4*word(defs+32*i))) for i in range(word(96))}
for p in Path('output').glob('*.apk'):
 role=p.name.split('_')[1]
 with zipfile.ZipFile(p) as z,zipfile.ZipFile(next(Path('inputs').glob('HLS_'+role+'_*.apk'))) as old:
  manifest=list(nodes(z.read('AndroidManifest.xml')));prior=list(nodes(old.read('AndroidManifest.xml')))
  current=dict(manifest)['manifest'];base=dict(prior)['manifest']
  assert current['package']==base['package'] and current['versionCode']>base['versionCode']
  app=dict(manifest)['application'];assert not app.get('debuggable',0)
  acts=[a for t,a in manifest if t=='activity'];host=dict(prior)['activity']['name']
  assert any(a['name']==host and a.get('exported') for a in acts)
  assert any(a['name'].endswith('.CampusActivity') and not a.get('exported') for a in acts)
  allclasses=set(); ids=set()
  for path in z.namelist():
   if re.fullmatch(r'classes(?:\d+)?\.dex',path):
    b=z.read(path);ids.add(hashlib.sha256(b).digest());types=dex_types(b);assert not allclasses&types
    allclasses.update(types)
  for cls in [app['name'],host,'com.holistic.staff.pilot.CampusActivity','com.holistic.staff.pilot.RoleApplication']:
   assert 'L'+cls.replace('.','/')+';' in allclasses,cls
  for path in old.namelist():
   if re.fullmatch(r'classes(?:\d+)?\.dex',path):assert hashlib.sha256(old.read(path)).digest() in ids
  print(role,current['versionName'],'original native code, launcher, internal staff activity, package, version and debugging checks passed')
