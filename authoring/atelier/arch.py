from geometry import *
lime,stone,wash,trav,clay,ivory,blue,sea,deep,oak,wood,umber,brass,copper,black=palette("fff4de e8c9a6 fbedd5 f0d7ba d48862 fff9e6 176587 37899d 104664 d39555 955733 573832 f0bf67 b67040 253949")
ink,sky,terra,sage,olive,leaf,peach,ruby=palette("183953 50bfce c96543 7da54e 416043 55904b f5a35d d83d53")
H=4.58
W=3.84
FRONT=-3.42
BACK=3.42
def floor():
    item('paving','奶油石灰岩地面','FLOOR')
    # Inlaid terracotta squares with hand-cut alternating stone tiles.
    plane(O,X*7.68,-Z*6.84,"c39d79",13,11)
    with finish(4):
        for j in range(9):
            part()
            for i in range(10):
                x=(i-4.5)*.768;z=(j-4)*.76
                c=lerp(trav,lime,r.uniform(.12,.67))
                plane((x,.003,z),X*.764,-Z*.756,c,10,10)
    item('carpet','青花嵌石地毯','FLOOR')
    # A brass-and-ceramic compass rose inlaid at the studio entrance.
    with frame((0,.005,0)):
        ringbands=[(.80,.815,brass),(.815,.855,blue),(.855,.866,brass),(.866,.901,ivory),(.901,.916,blue)]
        def ann(a,b,col):
            phi=(-tau/80)*np.arange(81)
            p=np.cos(phi)[:,None]*X+np.sin(phi)[:,None]*Z
            grid([p*b,p*a],col,n=Y)
        for a,b,c in ringbands:ann(a,b,c)
        part()
        for i in range(16):
            with frame(angle=tau*i/16):
                height=.716 if i%2==0 else .495
                a=v(0,0,.14);b=v(.052,0,.275);c=v(0,0,height);d=v(-.052,0,.275)
                tri(a,c,b,sea if i%2 else blue)
                tri(a,d,c,stone if i%2 else brass)
                tri(v(-.034,0,.73),v(0,0,.784),v(.035,0,.73),brass)
        ann(.04,.10,sea)
        disc(O,.04,.04,brass,24)
    item('terrace','观云露台','FLOOR')
    with finish(4):
        plane((0,-.012,-4.84),X*9.2,-Z*2.84,"c29e84",16,5)
        for j in range(4):
            part()
            for i in range(12):
                x=(i-5.5)*.76666;z=-3.775-j*.71
                c=lerp(trav,lime,r.uniform(.03,.6))
                plane((x,.002,z),X*.7606,-Z*.704,c,5,5)
def rectangular_wall(x0,x1,y0,y1,z,c,d=.23,gridstep=.184,front=True):
    if x1-x0<.0001 or y1-y0<.0001:return
    plane(((x0+x1)/2,(y0+y1)/2,z),(x1-x0)*X,(y1-y0)*Y,c,ceil((x1-x0)/gridstep),ceil((y1-y0)/gridstep))
    if d>0:plane(((x0+x1)/2,(y0+y1)/2,z-d),(x0-x1)*X,(y1-y0)*Y,c,3,3)
def arc(w,h,s,d,z=0,num=32):
    return arr([v((w+d)*cos(t),s+(h+d)*sin(t),z) for t in np.linspace(0,pi,num+1)])
def archivolt(w,h,s,t0,t1,col,segments=32,ink=False):
    a=arc(w,h,s,*t0,segments);b=arc(w,h,s,*t1,segments)
    grid([b,a],col,ink=ink)
def arch(w,h,s,cap=H,sill=0,d=.26,frontTrim=True,backTrim=False,num=24):
    a=arc(w,h,s,0,0,num);b=a-Z*d
    for sign in (-1,1):
        plane(v(sign*w,(s+sill)*.5,-d/2),Z*d*sign,Y*(s-sill),wash,2,ceil((s-sill)/.16),True)
    grid([a,b],lerp(stone,lime,.55),ink=True)
    for p,n in ((a,Z),(b,-Z)):
        tip=p.copy();tip[:,1]=cap
        grid([lerp(p,tip,t) for t in np.linspace(0,1,7 if n[2]>0 else 3)],lime,n=n,flip=n[2]>0)
    if sill>0:
        rectangular_wall(-w,w,0,sill,0,lime,d)
        box((0,sill,-d*.5),(2*w+.12,.09,d+.22),stone,True,.19)
        part()
    if not frontTrim:return
    part()
    for sign in (-1,1):
        x=sign*(w+.041)
        box((x,(s+sill)*.5,.016),(.076,s-sill,.033),wash,skip=(4,5))
        box((x+sign*.049,(s+sill)*.5,.014),(.018,s-sill,.04),brass,skip=(4,5))
    samples=[(0,.002),(.017,.044),(.050,.047),(.083,.023),(.094,.026),(.113,.008)]
    for k,(a,b) in enumerate(zip(samples,samples[1:])):
        archivolt(w,h,s,a,b,[stone,lime,wash,brass,stone][k],num,k==2)
    if backTrim:
        with frame(-Z*d,pi):
            archivolt(w,h,s,(0,.02),(.15,.02),wash,num)
def column(x,z,width=.46,s=1.94,h=4.58,cat='COLUMN',name=None):
    item(name or f'column_{x}','鸢尾石柱',cat)
    with frame((x,0,z)):
        for y,a,b,c in [(0,.146,.122,stone),(.146,.087,.073,lime),(.233,.052,.049,stone),(s-.145,.046,.045,stone),(s-.099,.061,.078,lime),(s-.038,.073,.114,stone)]:
            box((0,y+a*.5,0),(width+b,a,.49+b),c,True,skip=(5,))
        part()
        with finish(4):
            # Fluted half-piers and brass neck bands.
            box((0,(s+.14)*.5,-.066),(width+.012,s-.15,.29),lime,False,.19)
            profile=[(.282,.198),(.301,.203),(.33,.189),(.367,.172),(.54,.169),(.82,.164),(1.17,.160),(s-.218,.153),(s-.186,.185),(s-.144,.193)]
            with frame((0,0,.062)):
                lathe(profile,wash,20,(1,3,7),False,False)
                part()
                with finish(2):
                    lathe([(.33,.191),(.345,.188)],brass,20,(),False,False)
                    lathe([(s-.237,.156),(s-.213,.157)],brass,20,(),False,False)
        if h>s:
            part()
            box((0,(s+h)*.5,0),(width+.012,h-s,.35),lime,False,.19)
def front():
    item('arcade','海天拱廊','WALL')
    with frame((0,0,FRONT+.15)):
        arch(2.276,2.15,1.96,d=.30,backTrim=True,num=42)
        for sign in [-1,1]:
            part()
            with frame((sign*3.295,0,0)):
                arch(.551,.775,1.96,sill=.36,d=.3,num=15)
        part()
        for y,d,h,c in [(4.27,.33,.08,wash),(4.325,.39,.052,stone),(4.43,.4,.158,lime),(4.54,.49,.11,stone)]:
            box((0,y,-.15),(7.704,h,d),c,True,skip=(2,3,4))

    for sign in (-1,1):
        column(round(sign*2.515,4),FRONT,.47,1.96)
    item('threshold','海蓝门槛','FLOOR')
    for z,w,c in [(0,.142,blue),(.085,.018,brass),(-.085,.018,brass)]:
        plane((0,.006,FRONT+z),X*4.56,-Z*w,c,36,1)
    for i in range(-9,10):
        with frame((.233*i,.0075,FRONT),pi/4):
            plane(O,.069*X,-.069*Z,ivory)
def wings():
    for side in [-1,1]:
        item(("west" if side==-1 else "east"),"西侧窗廊" if side==-1 else "东侧采光墙","WALL")
        with frame((W*side,0,0),-side*pi/2):
            # Twin windows on one long wall, a plaster mural field on the other.
            intervals=[(-3.42,-2.89)]
            if side==-1:
                intervals=[(-3.42,-3.06),(-.77,-.28),(2.76,3.42)]
                windows=[(-1.915,1.145,.91,2.28,1.33),(1.24,1.52,.95,2.28,1.42)]
            else:
                intervals=[(-3.42,-2.78),(-.5,3.42)]
                windows=[(-1.64,1.14,.87,2.28,1.35)]
            for a,b in intervals:rectangular_wall(a,b,0,H,0,lime)
            for x,w,sill,s,h in windows:
                part()
                with frame((x,0,0)):
                    arch(w,h,s,sill=sill,num=25)
            part()
            box((0,.14,.016),(6.86,.24,.044),stone,True,.18,skip=(2,3,1))
            box((0,.268,.027),(6.86,.025,.071),brass,skip=(2,3,1))
            box((0,4.193,.013),(6.86,.138,.084),wash,True,skip=(2,3,1))
            box((0,4.286,.045),(6.86,.057,.132),stone,skip=(2,3,1))
    item("rear","背光长墙","WALL")
    with frame((0,0,BACK),pi):
        rectangular_wall(-3.84,-3.23,0,H,0,wash,gridstep=.13)
        rectangular_wall(-1.58,3.84,0,H,0,lime,gridstep=.124)
        for a,b in [(-3.84,-3.23),(-1.58,3.84)]:
            box(((a+b)*.5,.136,.011),(b-a,.24,.048),stone,True,.18,skip=(2,3,1))
            box(((a+b)*.5,.26,.031),(b-a,.026,.077),brass,skip=(2,3,1))
        part()
        with frame((-2.405,0,0)):
            arch(.825,.865,2.02)
            item("door","靛青双开门","DOOR")
            box((0,1.025,-.149),(1.648,2.05,.098),deep,True,.15,skip=(5,))
            for sign in [-1,1]:
                part()
                for x in [.056,.765]:
                    box((x*sign,1.025,-.06),(.105,2.05,.064),blue,True,.21,skip=(5,))
                for y in [.116,.72,1.89,2.024]:
                    box((.408*sign,y,-.058),(.616,.114,.064),blue)
                for x in np.linspace(.183,.63,5):
                    box((x*sign,1.026,-.08),(.104,1.774,.035),sea if x>.51 else blue,False,.22)
                part()
                with finish(2):
                    box((.098*sign,1.043,-.025),(.077,.21,.03),brass)
                    cyl((.098*sign,1.043,-.016),(.098*sign,1.043,.061),.025,brass)
                    cyl((.098*sign,1.043,.061),(.285*sign,1.043,.061),.026,brass)
            part()
            # Glazed fanlight, radial muntins.
            with frame((0,2.05,-.124)):
                for i in range(9):
                    d=i*pi/8
                    cyl(O,(.818*cos(d),.846*sin(d),0),.021,deep,7,caps=False)
                tube(arc(.36,.39,0,0,0,18),.029,brass)
def roof():
    item('roof','露天采光顶','CEILING')
    y=4.578
    for side in [-1,1]:
        plane((side*3,y,0),X*1.68,Z*6.84,lime,7,28)
        plane((0,y,side*2.61),X*4.32,Z*1.62,wash,20,6)
    item('rafters','雪松屋架','BEAM')
    with finish(1):
        for x in [-2.20,2.20]:
            box((x,4.47,0),(.21,.26,6.86),oak,True,.32)
        for z in [-2.86,-1.84,0,1.84,2.86]:
            part()
            box((0,4.322,z),(7.71,.192,.15),wood,True,.29,skip=(2,3))
            for sign in [-1,1]:
                beam((sign*3.87,3.79,z),(sign*3.19,4.254,z),.13,.117,oak,True)
        part()
        for x in np.linspace(-1.96,1.96,7):
            box((x,4.51,0),(.076,.121,3.7),ivory,True)
def balustrade():
    item('parapet','观云平台矮墙','WALL')
    for p,angle,w in [((0,0,-6.095),0,9.2),((-4.45,0,-4.78),pi*.5,2.76),((4.45,0,-4.78),-pi*.5,2.76)]:
        part()
        with frame(p,angle):
            box((0,.145,.006 if w>8 else -.005),(w,.29,.279),lime,True,.23,skip=(5,4,2,3))
            box((0,.303,0),(w,.06,.315),stone,True,.22,skip=(4,5,2,3))
            box((0,.344 if w>8 else .342,0),(w,.044,.344),wash,True,.26,skip=(5,2,3))
    item("railing","黄铜缆索护栏","OTHER")
    for p,angle,w in [((0,0,-6.095),0,8.9),((-4.45,0,-4.75),pi*.5,2.69),((4.45,0,-4.75),-pi*.5,2.69)]:
        part()
        with frame(p,angle):
            with finish(2):
                for x in (np.linspace(-w/2,w/2,7) if w>8 else [0,w/2] if angle<0 else [-w/2,0]):
                    cyl((x,.36,0),(x,.844,0),.027,copper,8,.019,caps=False)
                    cyl((x,.354,0),(x,.425,0),.048,brass,10,.036)
                    ball((x,.868,0),.04,.047,.04,brass,8,4)
                for y,sz in [(.564,.007),(.714,.007),(.846,.015)]:
                    cyl((-w*.5,y,0),(w*.5,y,0),sz,brass if sz>.01 else umber,7)
def architecture():
    floor();front();wings();roof();balustrade()

