import struct,zipfile,sys
def nodes(data):
 u=lambda o:struct.unpack_from('<I',data,o)[0]; h=lambda o:struct.unpack_from('<H',data,o)[0];o=8
 while o<len(data):
  t=h(o);size=u(o+4)
  if t==1:
   pool=[]
   for i in range(u(o+8)):
    k=o+u(o+20)+u(o+h(o+2)+4*i)
    if u(o+16)&256:
     k+=2 if data[k]&128 else 1
     k+=2 if data[k]&128 else 1
     pool.append(data[k:data.index(0,k)].decode())
    else: pool.append(data[k+2:k+2+2*h(k)].decode('utf-16le'))
  if t==258:
   attrs={}
   for i in range(h(o+28)):
    k=o+16+h(o+24)+i*h(o+26);val=u(k+16);attrs[pool[u(k+4)]]=pool[val] if data[k+15]==3 else val
   yield pool[u(o+20)],attrs
  o+=size
if __name__=='__main__':
 for f in sys.argv[1:]:print(f,list(nodes(zipfile.ZipFile(f).read('AndroidManifest.xml'))))
