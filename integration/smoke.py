from pathlib import Path
import zipfile,re
for apk in Path('output').glob('*.apk'):
 role=apk.name.split('_')[1];out=Path('smoke')/role;out.mkdir(exist_ok=True,parents=True)
 with zipfile.ZipFile(apk) as z:
  html=z.read('assets/www/index.html').decode()
  for file in ['index.html']+re.findall(r'(?:src|href)="([^"#]+)"',html):
   name='assets/www/'+file
   if name in z.namelist():
    p=out/file;p.parent.mkdir(exist_ok=True,parents=True);p.write_bytes(z.read(name))
