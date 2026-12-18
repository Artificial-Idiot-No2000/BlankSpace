import numpy as np
import os,struct,ctypes,time,random,pickle,sys
from contextlib import contextmanager
from math import sin,cos,pi,atan2,ceil,sqrt,exp,hypot
tau=pi*2
r=random.Random(34561)
def v(*p):return np.array(p,dtype=float)
def arr(p):return np.asarray(p,dtype=float)
X=v(1,0,0);Y=v(0,1,0);Z=v(0,0,1);O=v(0,0,0)
def unit(a):
    b=arr(a)
    return b/np.maximum(1e-10,np.linalg.norm(b,axis=-1,keepdims=True))
def rgb(c):
    if isinstance(c,str):
        a=bytes.fromhex(c)
        return v(*a)
    if isinstance(c,int):return v(c>>16,(c>>8)&255,c&255)
    return arr(c)
def lerp(a,b,t):return arr(a)*(1-t)+arr(b)*t
def rot(d,axis=Y):
    x,y,z=unit(axis)
    a=arr([[0,-z,y],[z,0,-x],[-y,x,0]])
    return np.eye(3)+sin(d)*a+(1-cos(d))*(a@a)
def axes(d):
    d=unit(d);x=unit(np.cross(d,Z if abs(d[2])<.85 else X));z=unit(np.cross(x,d))
    return arr([x,d,z]).T
origin=O
basis=np.eye(3)
scene=[]
obj=None
material=0
shade=1
def world(a):return arr(a)@basis.T+origin
@contextmanager
def frame(o=O,angle=0,axis=Y,m=None,scale=1):
    global origin,basis
    old=(origin,basis)
    origin=world(o);basis=basis@(rot(angle,axis) if m is None else m)*scale
    yield
    origin,basis=old
@contextmanager
def finish(mat,light=1):
    global material,shade
    old=material,shade
    material,shade=mat,light
    yield
    material,shade=old
def item(key,label="",cat="OTHER",far=False):
    global obj
    obj=Body(key,label,cat,far);scene.append(obj)
def part(name=""):obj.part(name)
class Body:
    def __init__(self,key,label,cat,far):
        self.key=key;self.label=label;self.cat=cat;self.far=far
        self.n=0;self.m=0;self.t=0;self.indices=[];self.verts=[];self.lines=[];self.parts=[]
    def part(self,name):
        if self.m and (not self.parts or self.m!=self.parts[-1]):self.parts.append(self.m)
    def put(self,p,n,c,f,lines=None):
        q=world(p).reshape(-1,3)
        normals=unit(arr(n).reshape(-1,3)@basis.T)
        out=np.zeros((len(q),11))
        out[:,:3]=q;out[:,3:6]=normals
        cc=rgb(c)
        if len(cc.shape)==3:cc=cc.reshape(-1,3)
        out[:,6:9]=cc;out[:,9]=material;out[:,10]=shade
        self.verts.append(out)
        indices=np.asarray(f,dtype=np.int32).reshape(-1,3)
        self.indices.append(indices+self.n)
        if lines is not None and len(lines):
            edge=np.asarray(lines,dtype=np.int32).reshape(-1,2)
            self.lines.append(edge+self.n)
            self.t+=len(edge)
        self.n+=len(q);self.m+=len(indices)
    def close(self):
        self.part("")
        self.verts=np.vstack(self.verts)
        self.indices=np.vstack(self.indices)
        self.lines=np.vstack(self.lines) if len(self.lines) else np.zeros((0,2),dtype=np.int32)
        assert self.parts and self.n<65536,(self.key,self.n,self.m)
        assert self.indices.max()<self.n and self.indices.min()>=0
def edges(line,loop=False):
    return list(zip(line,list(line[1:])+([line[0]] if loop else [])))
def tri(a,b,c,col,ink=False):
    n=unit(np.cross(arr(b)-arr(a),arr(c)-arr(a)))
    obj.put([a,b,c],n,col,[[0,1,2]],[[0,1],[1,2],[2,0]] if ink else None)
def face(a,b,c,d,col,ink=False):
    n=unit(np.cross(arr(b)-arr(a),arr(d)-arr(a)))
    obj.put([a,b,c,d],n,col,[[0,1,2],[0,2,3]],[[0,1],[1,2],[2,3],[3,0]] if ink else None)
def grid(p,col,n=None,wrap=False,ink=False,rows=(),cols=(),flip=False,alternate=True):
    p=arr(p)
    v,u,_=p.shape
    i=np.arange(v*u).reshape(v,u)
    a=i[:-1];b=np.roll(a,-1,axis=1)
    if not wrap:a=a[:,:-1];b=b[:,:-1]
    c=b+u;d=a+u
    if alternate:
        mask=((a%u+a//u)%2)==0
        a,b,c,d=[np.where(mask,s,t) for s,t in ((a,b),(b,c),(c,d),(d,a))]
    f=np.stack([a,b,c,c,d,a],axis=2).reshape(-1,3)
    if flip:f=f[:,::-1]
    if n is None:
        t=np.roll(p,-1,axis=1)-np.roll(p,1,axis=1) if wrap else np.gradient(p,axis=1)
        n=np.cross(t,np.gradient(p,axis=0))*(-1 if flip else 1)
    l=[]
    for y in ((0,-1) if ink else rows):l.extend(edges(i[y],wrap))
    for x in ((0,-1) if ink and not wrap else cols):l.extend(edges(i[:,x]))
    obj.put(p,n,col,f,l)
def plane(center,u,v,col,du=1,dv=1,ink=False):
    i,j=np.meshgrid(np.linspace(-.5,.5,du+1),np.linspace(-.5,.5,dv+1))
    p=arr(center)+i[:,:,None]*arr(u)+j[:,:,None]*arr(v)
    grid(p,col,np.cross(u,v),ink=ink)
def box(center,size,col,ink=False,step=0,skip=()):
    p=arr(center)
    x,y,z=arr(size)
    ux=X*x;uy=Y*y;uz=Z*z
    def n(t):return 1 if not step else max(1,round(t/step))
    for k,(a,b,d,w,h) in enumerate(((ux,uy,uz,x,y),(-ux,uy,-uz,x,y),(-uz,uy,ux,z,y),(uz,uy,-ux,z,y),(ux,-uz,uy,x,z),(ux,uz,-uy,x,z))):
        if k in skip:continue
        if step:
            plane(p+d*.5,a,b,col,n(w),n(h),ink and k in (0,1,4))
        else:
            q=p+(d-a-b)*.5
            face(q,q+a,q+a+b,q+b,col,ink and k in (0,1,4))
def beam(a,b,w,d,c,ink=False,step=0):
    a=arr(a);b=arr(b)
    with frame((a+b)*.5,m=axes(b-a)):box(O,(w,np.linalg.norm(b-a),d),c,ink,step)
def disc(center,rx,rz,c,n=20,ink=False,top=True,phase=0):
    a=np.arange(n)*(-tau/n if top else tau/n)+phase
    p=arr(center)+np.cos(a)[:,None]*X*rx+np.sin(a)[:,None]*Z*rz
    i=np.arange(n)
    obj.put(np.vstack([p,arr(center)]),Y if top else -Y,c,np.array([i*0+n,i,np.roll(i,-1)]).T,edges(i,True) if ink else [])
def lathe(profile,c,n=14,ink=(),bottom=True,top=True,rz=1,phase=0,flip=False):
    a=np.arange(n)*(-tau/n)+phase
    xy=arr(profile)
    d=np.cos(a)[:,None]*X+np.sin(a)[:,None]*Z*rz
    p=d[None]*xy[:,1,None,None]+xy[:,0,None,None]*Y
    cc=rgb(c)
    if len(cc.shape)==2:cc=np.repeat(cc[:,None,:],n,axis=1)
    grid(p,cc,wrap=True,rows=ink,flip=flip)
    for k,on in [(0,bottom),(-1,top)]:
        if on:disc(Y*xy[k,0],xy[k,1],xy[k,1]*rz,cc if cc.ndim==1 else cc[k,0],n,False,k==-1,phase)
def cyl(a,b,w,c,n=10,w2=None,ink=False,caps=True):
    a=arr(a);b=arr(b)
    with frame(a,m=axes(b-a)):
        lathe([(0,w),(np.linalg.norm(b-a),w if w2 is None else w2)],c,n,(0,-1) if ink else (),caps,caps)
def ball(p,rx,ry,rz,c,n=10,m=6,power=1):
    a=np.arange(n)*(-tau/n)
    b=np.linspace(-pi*.5,pi*.5,m+1)[1:-1]
    def s(x):return np.sign(x)*abs(x)**power
    d=(s(np.cos(a))[:,None]*X*rx+s(np.sin(a))[:,None]*Z*rz)
    pp=arr(p)+s(np.cos(b))[:,None,None]*d[None]+s(np.sin(b))[:,None,None]*Y*ry
    if power==1:normal=(pp-arr(p))/v(rx**2,ry**2,rz**2)
    else:normal=None
    grid(pp,c,n=normal,wrap=True)
    for i,k in [(0,-1),(-1,1)]:
        j=np.arange(n);b=np.roll(j,-k)
        f=np.array([j*0+n,j,b]).T
        cap=np.vstack([pp[i],arr(p)+Y*k*ry])
        obj.put(cap,(cap-arr(p))/v(rx**2,ry**2,rz**2),c,f)
def tube(path,rad,col,n=8,loop=False,ink=False):
    p=arr(path)
    if loop:p=np.vstack([p,p[:1]])
    tangent=unit(np.gradient(p,axis=0))
    if loop:tangent[0]=tangent[-1]=unit(p[1]-p[-2])
    x=axes(tangent[0])[:,0]
    e=[]
    for d in tangent:
        x=unit(x-d*x.dot(d));e.append(x)
    e=arr(e)
    if loop:e[-1]=e[0]
    f=np.cross(tangent,e)
    phi=np.arange(n)*(tau/n)
    normal=e[:,None,:]*np.cos(phi)[None,:,None]+f[:,None,:]*np.sin(phi)[None,:,None]
    if isinstance(rad,(tuple,list,np.ndarray)):
        rad=arr(rad)
        if loop:rad=np.append(rad,rad[0])
        rad=rad[:,None,None]
    grid(p[:,None,:]+rad*normal,col,normal,True,cols=(0,) if ink else ())
def ring(p,radius,w,col,n=24,m=6,rz=1):
    tube([arr(p)+X*radius*cos(i*tau/n)+Z*radius*sin(i*tau/n)*rz for i in range(n)],w,col,m,True)
def cubic(a,b,c,d,n=10):
    u=np.linspace(0,1,n)[:,None]
    return (1-u)**3*arr(a)+3*(1-u)**2*u*arr(b)+3*(1-u)*u*u*arr(c)+u**3*arr(d)
def loopfill(points,center,col,ink=False):
    p=arr(points)
    j=np.arange(len(p))
    n=unit(np.cross(p[1]-p[0],p[2]-p[0]))
    obj.put(np.vstack([p,arr(center)]),n,col,np.array([j*0+len(p),j,np.roll(j,-1)]).T,edges(j,True) if ink else [])
def palette(colors):return [rgb(x) for x in colors.split()]

