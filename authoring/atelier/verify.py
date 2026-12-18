import sys, pickle
import numpy as np
from pathlib import Path
import hashlib
asset=Path(sys.argv[1] if len(sys.argv)>1 else 'coast.bin').read_bytes()
print("SHA256",hashlib.sha256(asset).hexdigest())
d=memoryview(asset)
i=0
def take(n):
    global i
    i+=n
    return d[i-n:i]
def n16():return int.from_bytes(take(2),'little')
def n32():return int.from_bytes(take(4),'little')
def readstr():return bytes(take(take(1)[0])).decode()
def vec(n,t):return np.frombuffer(take(n*np.dtype(t).itemsize),dtype=t,count=n)
def E(n):return vec(n,'<u2').astype(np.int32)
def P(n):return vec(n*3,'<i2').astype(np.float32).reshape(-1,3)
assert take(4)==b'SEA2'
count=n16()
keys=set()
data=[[],[],[]];lo=0;total=0
for k in range(count):
    key,label,cat=readstr(),readstr(),readstr()
    assert key not in keys and label and cat
    keys.add(key)
    n,f,g,r=n32(),n32(),n32(),n16()
    ends=vec(r,'<u4')
    words=[readstr() for _ in range(r)]
    assert all(words)
    total+=r
    pos=P(n)/5000
    normal=vec(n*3,'i1').astype(np.float32).reshape(-1,3)/127
    col=vec(n*4,'u1').reshape(-1,4)
    idx=E(f*3).reshape(-1,3)
    mask=vec(f,'u1')
    lines=E(g*2).reshape(-1,2)
    assert ends[-1]==f and np.all(np.diff(np.r_[0,ends])>0)
    assert np.max(idx)<n and np.max(lines,initial=0)<n
    assert np.all(mask<=7)
    assert (abs(np.linalg.norm(normal,axis=1)-1)<.01).all()
    areas=np.linalg.norm(np.cross(pos[idx[:,1]]-pos[idx[:,0]],pos[idx[:,2]]-pos[idx[:,0]]),axis=1)
    assert areas.min()>1e-9
    seen=np.zeros(n,dtype=np.bool_)
    for part in np.split(idx,ends[:-1]):
        assert not seen[part].any()
        seen[part]=True
    assert seen.all()
    data[0].append(pos);data[1].append(idx+lo);data[2].append(col)
    lo+=n
near=tuple(np.vstack(x) for x in data)+(False,)
n,f=n32(),n32()
sea=P(n)/500
colors=np.column_stack([vec(n*3,'u1').reshape(-1,3),np.full(n,255,dtype='u1')])
faces=E(f*3).reshape(-1,3)
assert faces.max()<n and i==len(asset)
far=(sea,faces+lo,colors,True)
print('verified',count,'objects',total,'parts',len(near[0]),'verts',len(near[1]),'tris outside',n,f)
print('bounds',np.min(near[0],axis=0),np.max(near[0],axis=0))
print('nearest sampled horizontal distance at 0.13 to 2.09 m height',np.linalg.norm(near[0][(near[0][:,1]>.13)&(near[0][:,1]<2.09)][:,[0,2]],axis=1).min())
if '--no-render' in sys.argv: raise SystemExit(0)
from pipeline import preview
pickle.dump([near,far],open('vis.dat','wb'))
preview('Atelier',(0,1.54,.41),(0,1.408,-2),100,w=1800,h=1160)
preview('AtelierWhite',(0,1.54,.41),(0,1.408,-2),100,w=1800,h=1160,white=True)
preview('Standing',(0,1.56,0),(0,1.434,-2),104,w=1440,h=990)
preview('Seated',(0,1.10,0),(0,1.175,-2),104,w=1440,h=990)
preview('Terrace',(0,1.55,-4.61),(.0,1.39,-7),103,w=1440,h=990)
preview('Back',target=(0,1.43,2),deg=99,w=1440,h=990)
pickle.dump([near],open('vis.dat','wb'))
preview('Diorama',(.41,4.51,-12.83),(0,1.714,-1.09),69,w=1440,h=990)
pickle.dump([near,far],open('vis.dat','wb'))

