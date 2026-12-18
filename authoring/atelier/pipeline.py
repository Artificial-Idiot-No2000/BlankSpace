from geometry import *
from names import names
from PIL import Image
dll=ctypes.CDLL("./bake.dll")
def cp(a):return ctypes.c_void_p(a.ctypes.data)
def f32(a):return np.ascontiguousarray(a,dtype=np.float32)
def clamp(a):return np.clip(a,0,1.)
def shader(p,n,m,rgb,shade,f,samples):
    out=np.zeros_like(p)
    if samples>0:dll.bake(len(p),len(f),cp(p),cp(n),cp(f),cp(out),samples)
    x,y,z=p.T
    nx,ny,nz=n.T
    ao,shadow,sky=out.T
    key=unit([-.39,.79,-1])
    incidence=clamp(n@key)
    sun=shadow*incidence
    warm=clamp(n@unit([-.65,.26,-1]))
    occlusion=(1-.66*ao)
    exposed=clamp(y*.4)
    brightness=occlusion*(.699+.213*sky+.114*ny+.058*warm+.057*exposed)
    tint=brightness[:,None]*[.911,.964,1.071]+sun[:,None]*[.455,.337,.153]
    bounce=clamp(1-y*.5)*clamp(.35-ny)
    tint+=bounce[:,None]*[.083,.048,.016]
    # Directional fill from the two arched side windows. Warm local pools from the sconces.
    sunset=clamp((3.5-y)/3.3)
    bounceSky=clamp(n@unit([.72,.47,.78]))*(.16-.16*sun)
    tint+=bounceSky[:,None]*[.36,.39,.53]
    for lamp in [[-1.518,2.23,3.14],[-3.244,2.23,3.14],[-2.663,1.576,-.74],[0,3.007,1.84]]:
        l=lamp-p
        strength=clamp((n*unit(l)).sum(1))*np.exp(-2.5*np.linalg.norm(l,axis=1))
        tint+=strength[:,None]*[.58,.344,.124]
    col=rgb*tint
    # Materials 1 open pore timber, 2 burnished brass, 3 glazed porcelain, 4 rough limestone, 5 lit
    eye=unit([0,1.5,0]-p)
    half=unit(eye+key)
    spec=clamp((n*half).sum(1))
    bevel=(1-clamp(abs((n*eye).sum(1))))**3
    grain=np.cos(48*z+30*x+2*np.sin(12*z+8*y))*.5+np.cos(60*y+14*x+9*z)*.5
    for mat in range(1,7):
        group=m==mat
        if not group.any():continue
        if mat==1: col[group]*=1+grain[group,None]*.059
        if mat==2:
            foil=.51+.55*abs(n@unit([.27,.35,-.94]))+.324*np.cos(8*ny+5*nx-2*nz)**6
            col[group]=col[group]*foil[group,None]+(spec**6*92+bevel*53)[group,None]*[1.,.95,.8]
        if mat==3:
            reflect=bevel*26+spec**28*(61+sun*60)
            col[group]+=reflect[group,None]*[.93,.97,1]
        if mat==4:col[group]*=(1+grain[group,None]* .022)
        if mat==5:col[group]=rgb[group]
        if mat==6:
            leaf=.36*shadow*clamp(-n@key)+.16*bevel
            col[group]+=leaf[group,None]*[77.,110.,48.]
    col*=shade[:,None]
    col+=np.clip((col-232)*-.625,-255,0)
    white=np.minimum(254,181*brightness+74+28*sun)
    return np.clip(col,0,255),np.maximum(69,white)
def borders(f):
    # Ordered edge multiplicity in the authored index domain.
    a=f.ravel().astype(np.int64);b=np.roll(f,-1,axis=1).ravel().astype(np.int64)
    code=np.minimum(a,b)*65536+np.maximum(a,b)
    _,ids,count=np.unique(code,return_counts=True,return_inverse=True)
    mask=count[ids].reshape(-1,3)==1
    return np.sum(mask*[1,2,4],axis=1).astype(np.uint8)
def packstr(s):
    b=s.encode("utf8")
    return bytes([len(b)])+b
def i16(arr):return np.rint(arr).astype("<i2").tobytes()
def build(samples=32,write=False,stats=False):
    start=time.time()
    assert len(set([x.key for x in scene]))==len(scene)
    data=bytearray()
    for o in scene:
        o.close()
        if stats:print(f'{o.key:21s} {o.n:7d}v {o.m:6d}f {len(o.parts):3d}p')
    vis=[]
    total=0
    for far in [False,True]:
        group=[o for o in scene if o.far==far]
        if not group:continue
        v=np.vstack([o.verts for o in group])
        offsets=np.cumsum([0]+[o.n for o in group])
        f=np.vstack([o.indices+i for o,i in zip(group,offsets)]).astype(np.int32)
        scale=500 if far else 5000
        assert np.abs(v[:,:3]).max()*scale<32767,np.abs(v[:,:3]).max()
        p=f32(np.rint(v[:,:3]*scale)/scale);n=f32(v[:,3:6])
        tris=p[f]
        faces=np.cross(tris[:,1]-tris[:,0],tris[:,2]-tris[:,0])
        areas=np.linalg.norm(faces,axis=1)
        valid=areas>1.e-9
        if not valid.all():
            mask=valid
            i=0
            for o in group:
                ok=mask[i:i+o.m]
                if not ok.all():
                    if stats:print("filter",o.key,(~ok).sum())
                    o.parts=np.cumsum(ok)[np.array(o.parts)-1].tolist()
                    o.indices=o.indices[ok]
                i+=o.m
                o.m=len(o.indices)
            f=f[mask]
        if far:
            # Cull closed backs that face away from every possible viewing point inside the entire room.
            normals=unit(faces[valid])
            center=np.array([0,2.1,-1.3])
            bounds=np.array([5.1,2.81,5.63])
            hidden=((p[f[:,0]]-center)*normals).sum(1)>(np.abs(normals)*bounds).sum(1)
            # Two-sided, hand-cut details (birds and sails) stay visible.
            hidden &= ((n[f].sum(1)*normals).sum(1)>1.45)
            hidden &= (f.max(1)<len(p)-500)
            hidden &= (np.linalg.norm(p[f].mean(1)-center,axis=1)>9.)
            f=f[~hidden]
            visible,remap=np.unique(f.ravel(),return_inverse=True)
            p=p[visible];n=n[visible];v=v[visible]
            f=remap.reshape(-1,3).astype(np.int32)
            # Opaque front-to-back order reduces fragment overdraw in the large opening.
            order=np.argsort(np.square(p[f].mean(1)-center).sum(1),kind='stable')
            f=f[order]
        print(f'{"distance" if far else "interior"} {len(group)} objects, {sum(len(o.parts) for o in group)} parts, {len(p):,} vertices, {len(f):,} tris, {areas.sum()*.5:.2f} m2, {time.time()-start:.2f}s',flush=True)
        if not far:col,white=shader(p,n,v[:,9],v[:,6:9],v[:,10],f,samples)
        else:col=v[:,6:9];white=np.ones(len(col))*255
        colors=np.rint(np.column_stack([col,white])).clip(0,255).astype(np.uint8)
        if write:
            if far:
                assert len(p)<65536
                data+=struct.pack("<II",len(p),len(f))+i16(p*scale)+colors[:,:3].tobytes()+f.astype("<u2").tobytes()
            else:
                data+=b'SEA2'+struct.pack("<H",len(group))
                for o,a,b in zip(group,offsets,offsets[1:]):
                    data+=packstr(o.key)+packstr(o.label)+packstr(o.cat)
                    assert o.parts[-1]==o.m and np.diff([0]+o.parts).min()>0
                    data+=struct.pack("<IIIH",o.n,o.m,len(o.lines),len(o.parts))
                    data+=np.array(o.parts,"<u4").tobytes()+names(o)
                    data+=i16(p[a:b]*scale)
                    data+=np.rint(n[a:b]*127).astype("int8").tobytes()
                    data+=colors[a:b].tobytes()
                    data+=o.indices.astype("<u2").tobytes()+borders(o.indices).tobytes()+o.lines.astype("<u2").tobytes()
        vis.append((p,f+total,colors,far))
        total+=len(p)
    print(f'baked in {time.time()-start:.2f}s',flush=True)
    if write:
        import zlib
        print("bytes",len(data),"compressed",len(zlib.compress(data,6)))
        open("coast.bin","wb").write(data)
    pickle.dump(vis,open("vis.dat","wb"))
def preview(name,xyz=(0,1.55,0),target=(0,1.47,-2),deg=95,w=1450,h=900,ss=2,white=False,gamma=1):
    data=pickle.load(open("vis.dat","rb"))
    width,height=w*ss,h*ss
    depth=np.zeros((height,width),dtype=np.float32)
    image=np.zeros((height,width,3),dtype=np.float32)
    image[:]=[127,205,239]
    d=unit(arr(target)-xyz)
    x=unit(np.cross(d,Y));y=np.cross(x,d)
    points=f32((np.vstack([p for p,f,c,far in data])-xyz)@arr([x,y,d]).T)
    colors=f32(np.vstack([c[:,:3] if far or not white else c[:,3:4]*np.ones((1,3)) for p,f,c,far in data]))
    idx=np.vstack([f for p,f,c,far in data]).astype(np.int32)
    dll.render(width,height,ctypes.c_float(width*.5/np.tan(deg*pi/360)),len(idx),cp(idx),cp(points),cp(colors),cp(depth),cp(image))
    if gamma!=1:image=255*(np.clip(image/255,0,1)**gamma)
    Image.fromarray(np.clip(image,0,255).astype(np.uint8)).resize((w,h),Image.Resampling.LANCZOS).save(name+".png")
if __name__=="__main__":
    import ast
    preview(*ast.literal_eval(sys.argv[1]))

