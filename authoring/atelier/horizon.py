from arch import *
import geometry as g
sun=unit([-.241,.298,-1.0])
def polar(d,e=0):
    a=d*pi/180;return v(sin(a)*cos(e),sin(e),-cos(a)*cos(e))
def tintbody(begin,fn):
    for b in g.obj.verts[begin:]:
        b[:,6:9]=fn(b[:,:3],b[:,3:6],b[:,6:9])
def sat(x):return np.clip(x,0,1)
def skyVault():
    item("horizon",far=True)
    radius=58.0
    ph=np.linspace(-pi,pi,89)
    el=np.array([-88,-36,-13,-4,0,2,4,7,10,13,16,19,22,25,28,33,40,49,64,77,89.999])*pi/180
    a,b=np.meshgrid(ph,el)
    p=np.stack([np.sin(a)*np.cos(b),np.sin(b),-np.cos(a)*np.cos(b)],2)
    light=np.maximum(0,p@sun)
    h=sat(p[:,:,1]/.68)[:,:,None]
    col=lerp(rgb("ffebc9"),rgb("91d8f0"),sat(h*3+.04))
    col=lerp(col,rgb("2375b3"),h**.87)
    col=lerp(col,rgb("3b91ba"),sat(-p[:,:,1,None]*3))
    col=lerp(col,rgb("fff5c7"),(.7*light**15+.3*light**90)[:,:,None])
    grid(p*radius+Y*1.2,col)
    with frame(sun*44+Y*1.2,m=axes(-sun)):
        disc(O,2.62,2.62,"fffce9",52)
    water()
def waterlevel(r):return -1.08+.065*r
def wave(x,z,sz,color):
    y=waterlevel(hypot(x,z))+.014
    d=unit(v(-z,0,x));front=unit(v(x,0,z))
    p=v(x,y,z)
    face(p-d*sz,p-front*sz*.085,p+d*sz,p+front*sz*.061,color)
def water():
    angles=np.linspace(-pi,pi,81)
    heights=np.array([1,4,7,9,11,15,19,23,28,33,40,46,49])
    a,t=np.meshgrid(angles,heights)
    p=np.stack([np.sin(a)*t,waterlevel(t),-np.cos(a)*t],2)
    r0=np.sin(a*3+np.sin(t*.3))*.5+np.cos(a*5+t*.12)*.5
    col=lerp(rgb("11a5a1"),rgb("156ba5"),sat(t[:,:,None]/29+r0[:,:,None]*.31))
    col=lerp(col,rgb("9ed8d3"),sat((t[:,:,None]-17)/38))
    col=lerp(col,rgb("ffe1af"),(np.maximum(np.cos(a+.236),0)**32*.82)[:,:,None])
    col=lerp(col,rgb("cfe6e4"),sat((t[:,:,None]-36)/14))
    grid(p,col)
    disc(-1.12*Y,1.05,1.05,"208da0")
    for i in range(503):
        angle=r.uniform(-pi,pi) if i%4==0 else r.uniform(-1.42,1.42)
        dist=r.uniform(8,34)
        size=r.uniform(.09,.61)
        wave(sin(angle)*dist,-cos(angle)*dist,size,r.choice(["a1e1de","7acbd1","87cbd3","56b7c1"]) if abs(angle+.236)>.31 else "ffedc9")
    for i in range(147):
        dist=r.uniform(9,37);a=r.gauss(-.236,.069)
        wave(sin(a)*dist,-cos(a)*dist,r.uniform(.065,.33),"fff6db")
def cloud(angle,degree,dist,s,seed=1,squish=1):
    here=Y*1.2+polar(angle,degree*pi/180)*dist
    begin=len(g.obj.verts)
    rng=random.Random(seed*49+33)
    with frame(here,-angle*pi/180,scale=s*dist*.03):
        # One sculpted mass with a scalloped crown, airy wisp ends and a skirt of billows.
        n=27 if abs(angle)<60 and s>1 else 18
        m=9 if n>20 else 7
        angle0=seed*.381
        xp=np.linspace(-1,1,n)
        cap=np.maximum(.001,1-xp*xp)**.44
        wave=np.sin(xp*8.5+angle0)*.25+np.cos(13*xp+seed)*.122+np.sin(xp*21-angle0)*.063
        y=squish*cap*(1.42+.77*np.cos(3.89*xp+angle0)+wave)
        yr=squish*cap*(.26+.115*np.sin(5*xp+angle0))
        theta=np.arange(m)*(tau/m)
        q=np.sin(theta)[None,:]
        p=xp[:,None]
        shell=np.stack([5.18*p+.29*q*np.sin(6*p),np.where(q>0,q*y[:,None],q*yr[:,None]),1.27*cap[:,None]*np.cos(theta)[None,:]],axis=2)
        grid(shell,"ffffff",wrap=True,flip=True)
        for k in range(7 if n>20 else 3):
            x=rng.uniform(-4.51,4.49)
            h=rng.uniform(.44,1.02)*squish
            ball((x,h*.38,rng.uniform(.72,1.457)),rng.uniform(1,2.46),h,1.16,"ffffff",8,4)
        if n>20:
            for k in range(3):
                idx=np.argmax(y[max(0,6*k+3):6*k+10])+6*k+3
                ball((xp[idx]*5.09,y[idx]*.744,.55),1.264,.76*squish,1.19,"ffffff",10,5)
    def shade(p,n,c):
        ny=n[:,1]
        view=unit(p-Y*1.2)
        distance=view@sun
        direct=n@unit([-.26,.75,.56])
        highlight=sat(.53+direct*.24+ny*.19+sat((p[:,1]-here[1])/(s*2))*.29)
        base=lerp(rgb("8fafcc"),rgb("fff9e4"),highlight[:,None])
        return lerp(base,rgb("ffe6ce"),(.39*np.maximum(distance,0)**12)[:,None])
    tintbody(begin,shade)
def mist():
    for i,(d,e,radius,s,squish) in enumerate([
      (-29,6,37,1.32,1.11),(-43,9.5,34,1.37,1.12),(-61,1.26,29,1.52,1.36),
      (-76,3,33,1.84,1.04),(-4,2.65,42,1.64,1.29),(21,7,35,1.83,1.58),
      (37,14,36,1.89,1.16),(53,21,42,1.32,.92),(58,4,33,1.62,.98),(80,3,28,2.08,1.12),
      (99,6,29,1.91,1.14),(132,11,41,1.93,1.43),(-107,5,29,2.29,1.),(-123,9,36,1.89,1.38),
      (-20,27,38,.76,.54),(10,24,43,.98,.66),(-67,24,44,1.21,.77),
      (-8,10.3,38,.42,.5),(20,19,32,.77,.55),(171,8,40,1.65,1.11),
      (138,32,42,1.37,1.20),(-133,30,40,1.39,.93),(-26,47,42,1.68,1.12),
      (44,68,39,1.12,1.17),(155,58,36,1.91,1.12),
    ]):cloud(d,e,radius,s,i,squish)
    for i,(d,e,rad,s) in enumerate([(-47,1,18,.82),(-24.9,2.76,17,.49),(-73,-1,13,.52),(66,-3,14,.69),(112,0,18,.47),(-99,0,14,.69),(21,.5,17,.81)]):
        cloud(d,e,rad,s,i+43,.70)
def coast():
    # Layered headlands, all real depth, with haze in the palette.
    for j,(dist,tint,amplitude) in enumerate([(46,"a0c6d2",3.75),(39,"6aa9bb",2.9),(35,"5593a5",1.95)]):
        side=188
        a=np.linspace(-pi,pi,side)
        p=np.stack([np.sin(a),a*0,-np.cos(a)],1)
        low=p*dist+Y*(waterlevel(dist)-.12)
        h=amplitude*np.maximum(0,(.45+.41*np.sin(a*10+1.14*j)+.2*np.cos(a*19+j)+.3*np.sin(a*28-j*.6)))
        h*=np.maximum(0,1-np.maximum(np.cos(a+.21),0)**46)
        high=low+h[:,None]*Y
        grid([low,high],np.array([[rgb(tint)]*side,[lerp(rgb(tint),rgb("d6e3eb"),.32)]*side]))
def islet(angle,dist,sz,tower):
    start=len(g.obj.verts)
    center=polar(angle)*dist+Y*(waterlevel(dist)-.33)
    with frame(center,-angle*pi/180,scale=sz):
        # White wash and a shallow shelf at the island's waterline.
        surf=[]
        for j in range(3):
            row=[]
            for i in range(47):
                angle0=i*tau/46
                q=1+.045*sin(9*angle0)+.03*cos(14*angle0)
                x=4.614*cos(angle0)*q*(1.03+.054*j)
                z=2.04*sin(angle0)*q*(1.012+.157*j)
                level=(waterlevel(np.linalg.norm((center+sz*(rot(-angle*pi/180)@v(x,0,z)))[[0,2]]))-center[1]+.031)/sz
                row.append(v(x,level,z))
            surf.append(row)
        cc=np.array([np.tile(rgb(color),(47,1)) for color in ["2e6c89","48a5a6","a3e5cf"]])
        grid(surf,cc,n=Y)
        for i in range(-6,7):
            x=i*.68
            h=1.75*exp(-x*x*.16)+.41+r.uniform(-.11,.29)
            width=r.uniform(.65,1.11)
            with frame((x,0,r.uniform(-.73,.36)),r.uniform(-.22,.22)):
                lathe([(0,width*1.12),(.23,width),(h*.87,width*.84),(h,width*.61)],r.choice(["ce9460","e6b37b","d8a477"]),6,(),False,True)
                ball((0,h-.06,0),width*.72,.26,width*.65,r.choice(["879f4f","97ac56","678856"]),7,4)
        for i in range(23):
            x=r.uniform(-3.88,4.2);z=r.uniform(.73,1.66)
            h=(1.21 if x<0 else 1.39)*exp(-x*x*.17)+r.uniform(.12,.55)
            with frame((x,0,z),r.random()):
                lathe([(0,.522),(.56*h,.44),(h,.301)],r.choice(["cf9e77","b68f69","ccb96f","dbac76"]),5,(),False,True)
        for x,z,y,s in [(-2.94,.38,.98,.71),(-2.32,.25,1.28,.72),(-1.49,.05,1.78,.91),(.74,.45,1.94,.56),(1.61,.26,1.72,.88),(2.38,.05,1.24,.84),(2.97,.16,.97,.57)]:
            with frame((x,y,z),scale=s):
                lathe([(-.97,.853),(-.08,.635),(-.027,.61)],"90a257",7,(),False)
                box((0,.24,0),(.943,1.31,.81),lime,skip=(5,))
                if x>1.0 or x<-2.8:
                    ball(Y*.881,.43,.44,.43,"2387b4",8,5)
                    box((0,.966,0),(.947,.082,.84),ivory)
                    cyl(Y*1.32,Y*1.45,.042,brass,5,caps=False)
                else:box((0,.911,0),(1.02,.094,.93),ivory)
                for i in [-.23,.23]:
                    plane((i,.534,.414),.151*X,.274*Y,deep)
                if x<1:
                    ball((.53,.72,-.15),.149,.73,.179,"366c4a",6,6)
        if tower:
            with frame((-.14,2.22,.021),scale=1.07):
                lathe([(0,.61),(.17,.62),(.24,.47),(2.25,.325),(2.35,.42)],ivory,16)
                for y in [.48,1.38,2.12]:
                    a=.47-(y-.24)*.072+.012
                    lathe([(y,a),(y+.276,a-.017)],"d85537",16,(),False,False)
                cyl(Y*2.36,Y*2.46,.545,ink,20)
                cyl(Y*2.46,Y*3.03,.301,brass,12)
                for i in range(8):
                    p=polar(i*45)*.303
                    cyl(p+2.46*Y,p+3.03*Y,.026,blue,5,caps=False)
                lathe([(3,.424),(3.09,.421),(3.27,.21),(3.35,.035)],ink,14)
                cyl(Y*3.31,Y*3.77,.031,copper,7)
                tri(Y*3.72,Y*3.456,v(.51,3.555,.018),"eb5b38")
                for y in [1.05,1.92]:
                    box((0,y,.442-y*.06),(.118,.214,.097),deep)
    def shade(p,n,c):
        val=n@unit([-.63,.68,.37])
        tint=(.568+.477*sat(val)+.104*n[:,1])
        result=c*tint[:,None]
        return lerp(result,rgb("9ac7dd"),.148 if tower else .30)
    tintbody(start,shade)
def boat(angle,dist,sz):
    with frame(polar(angle)*dist+Y*(waterlevel(dist)+.02),-angle*pi/180,scale=sz):
        disc((0,-.002,0),.89,.311,"649eae",12)
        for z,c in [(.038,ink),(0,"f1ac60")]:
            face(v(-.56,-.02,z),v(.43,-.02,z),v(.66,.12,z),v(-.73,.15,z),c)
        cyl(Y*.1,Y*1.64,.017,wood,6)
        tri(v(-.616,.24,0),v(-.056,.216,0),v(-.056,1.578,0),"fffbe7")
        tri(v(.045,.3,.04),v(.533,.245,.04),v(.045,1.24,.04),"f4ad64")
        tri(Y*1.62,Y*1.51,v(.267,1.575,0),ruby)
def gull(d,e,dist,sz,ang):
    with frame(Y*1.2+polar(d,e*pi/180)*dist,-d*pi/180,scale=sz):
        with frame(angle=ang,axis=Z):
            for sign in [-1,1]:
                a=v(.49*sign,.115,-.04)
                face(O,v(.097*sign,-.038,0),a,v(.334*sign,.14,0),"38516a")
                tri(v(.334*sign,.14,0),a,v(.832*sign,.027,.01),"4d6279")
def horizon():
    skyVault();mist();coast()
    islet(5.3,23.42,1.05,True)
    islet(-38,24,1.44,False)
    islet(-91,19,1.36,False)
    islet(64,22.85,1.08,False)
    for a,d,s in [(-10.2,13,.87),(-18.5,19,.65),(12,14,.61),(38,16,.86),(-56,14,.9),(80,13,1.),(-114,11,.64)]:boat(a,d,s)
    for a,e,d,s,t in [(-3.1,16,17,.72,.19),(1.1,14.4,16,.47,-.14),(2.1,17.3,18,.48,.28),(-27,14,17,.68,.2),(20,10,20,.51,-.23),(-76,14,15,.76,.14),(84,18,19,.58,-.16)]:gull(a,e,d,s,t)

