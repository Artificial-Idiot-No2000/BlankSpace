from atelier import *
import geometry as g
leaves=palette("348259 417e48 639643 6e9735 498e52 87a64d b2b63b")
bracts=palette("fd5064 e3235e ff4569 e8465d c2234d be0544 fb7087 ff795e")
def randomAxis(ymin=-1,ymax=1):
    d=r.uniform(0,tau);y=r.uniform(ymin,ymax)
    return v(sin(d)*sqrt(1-y*y),y,cos(d)*sqrt(1-y*y))
def petal(a,d,w,c,cupped=.06,k=1):
    d=arr(d)
    n=unit(randomAxis(.26,1));a=arr(a)
    side=unit(np.cross(d,n))*w
    if np.linalg.norm(side)<.00001:return
    normal=unit(np.cross(side,d))
    p=a+d*.47
    tip=a+d
    left=p+side;right=p-side
    shoulder=a+d*.76
    if k==1:
        face(a,left,tip,right,c)
    elif k==2:
        # Folded lanceolate leaves with a pronounced central vein.
        mid=p+normal*cupped
        obj=g.obj
        obj.put([a,left,tip,right,mid],[normal,unit(normal+side*.94/w),normal,unit(normal-side*.94/w),normal],
            [c*.79,c,c*1.21,c*.89,c*1.13],[[0,1,4],[1,2,4],[2,3,4],[3,0,4]])
    else:
        a1=shoulder+side*.69;a2=shoulder-side*.69
        g.obj.put([a,left,a1,tip,a2,right],normal,[c*.69,c,c*1.19,c*1.09,c,c*.85],[[0,1,5],[5,1,4],[1,2,4],[2,3,4]])
def agave(p,d,sz,color):
    path=arr([p+sz*(d*(i**1.45)+Y*(.33*i+.56*sin(i*pi*.79))) for i in np.linspace(0,1,7)])
    width=unit(np.cross(d,Y))*sz
    wr=width[None]*np.array([.036,.081,.094,.08,.054,.03,.0005])[:,None]
    grid(np.stack([path-wr,path+Y*.019,path+wr],axis=1),color,cols=(1,),flip=True)
def plant(spot,sz=1):
    with frame(spot,scale=sz):
        vessel(O,.264,.382,terra,2,True,n=18)
        part()
        with finish(6):
            for i in range(19):
                a=i*2.392;d=v(cos(a),0,sin(a))
                agave(Y*.276,d*(.99-.04*i),r.uniform(.34,.62),r.choice(palette("729855 86ac63 417f60 5d9a69 2d795c")))
def tree(key,location,scale=1,tangerine=True):
    item(key,"金橘树" if tangerine else "露台橄榄树","PLANT")
    with frame(location,scale=scale):
        vessel(O,.351,.497,clay,2,True,n=20)
        part()
        tube([(0,.389,0),(.043,.691,.044),(-.058,1.041,.025),(-.026,1.253,-.045),(.055,1.43,-.09)],[.082,.063,.071,.052,.036],wood,9)
        tips=[];fruits=[]
        for i in range(8):
            d=i*2.37
            x,z=cos(d),sin(d)
            p=v(-.045, .93+.069*i,0)
            length=.22+.334*sin(.43*i)
            if i>5:length=.21
            a=p+v(x*length*.42,.111,z*length*.42)
            b=p+v(x*length,.19+.054*i,z*length)
            tube([p,a,b],[.049,.038,.021],umber,7)
            for j in range(3):
                end=b+randomAxis(.27,1)*r.uniform(.16,.39)
                cyl(b,end,.016,wood,6,.008,caps=False)
                tips.append(end)
        part()
        with finish(6):
            for p in tips:
                for i in range(14):
                    d=randomAxis(-.51,.97)
                    a=p+d*r.uniform(.007,.106)
                    b=d*r.uniform(.119,.297)
                    c=r.choice(leaves if tangerine else palette("749049 8f9b60 44845d 598965 426649 60834e a8b565"))
                    petal(a,b,r.uniform(.038,.069) if tangerine else r.uniform(.026,.045),c,.017,2 if i%3 else 1)
                if tangerine and r.random()<.71:fruits.append(p+randomAxis(-1,-.31)*.167)
        if tangerine:
            part()
            for p in fruits:
                ball(p,.069,.064,.069,r.choice([yellow,peach,rgb("f48321")]),8,5)
def bouquet(base,w=1):
    with frame(base,scale=w):
        for i in range(9):
            d=i*2.41
            a=v(cos(d)*.056,.12,sin(d)*.056)
            b=v(-cos(d)*.23,.486+r.uniform(0,.25),-sin(d)*.193)
            cyl(a,b,.005,forest,5,caps=False)
            for j in range(3):
                petal(lerp(a,b,.6+.11*j),randomAxis(.31,.65)*.14,.039,r.choice(leaves),.013,2)
            with frame(b,m=axes(unit(v(r.uniform(-.55,.69),.5,1)))):
                c=r.choice([yellow,peach,ivory])
                for j in range(11):
                    with frame(angle=j*tau/11):
                        face(v(0,0,.012),v(-.022,.015,.042),v(0,.004,.082),v(.022,.021,.042),c)
                ball(O,.032,.017,.032,umber,7,4)
def spray(p,scale):
    with finish(6):
        sz=r.uniform(.117,.162)*scale
        for j in range(9):
            d=randomAxis(-.78,.87)
            a=p+d*sz*.49
            b=d*r.uniform(1.,1.74)*sz
            petal(a,b,sz*r.uniform(.31,.57),r.choice(leaves),sz*.118,1 if j%2 else 2)
    for j in range(6):
        d=randomAxis(-.6,.57)
        a=p+d*(1.14*sz)+Z*.059
        tint=r.choice(bracts)
        for k in range(3):
            t=k*2.094+r.uniform(0,.54)
            e=v(cos(t),sin(t),r.uniform(.128,.74))*sz*.736
            petal(a,e,sz*.287,tint*r.uniform(.96,1.14),sz*.19)
        if j%2==0:
            a+=Z*.014
            tri(a-X*.009,a+X*.012,a+Y*.018,ivory)
def vine(key,main,side,scale=1):
    item(key,"簕杜鹃","PLANT")
    h=[]
    for i,(a,b,c,d) in enumerate([main]+side):
        path=cubic(a,b,c,d,n=13)
        tube(path,np.linspace(.036,.009,13),umber,6)
        h.extend(list(path[3::2]))
    part()
    for i,p in enumerate(h):
        if i%6==0:part()
        spray(p+randomAxis()*.071,r.uniform(.75,1.17)*scale)
def curtain():
    item("curtain","海风纱帘","CURTAIN")
    # Hand-shaped drape and cords. The hem lifts gently in the sea breeze.
    with frame((2.471,0,-2.961)):
        rows=np.linspace(0,1,32)[:,None]
        cols=np.linspace(-1,1,38)[None,:]
        fold=4.81*pi*cols+1.91*rows
        waist=np.exp(-((rows-.42)/.109)**2)
        length=(.47+.21*rows-.444*waist)
        x=.031+(cols*length)+.39*np.sin(rows*3.27)-.421*rows-.009*np.sin(fold)
        y=.072+rows*3.81+.053*np.cos(fold)*(1-rows)+np.maximum(1-rows*4,0)*(.081-.094*cols)
        z=.055+(.089-.063*waist)*np.sin(fold)-.149*cols*cols+.138*np.sin(rows*7+cols*.85)*(.88+waist*.14)
        p=np.stack([x,y,z],2)
        tint=lerp(rgb("187b96"),rgb("53cddd"),(.5+np.sin(fold)*.295+.18*rows)[:,:,None])
        tint=lerp(tint,rgb("acf2e6"),(rows*.42)[:,:,None])
        grid(p,tint,ink=True)
        part()
        for i in [2,34]:
            grid(p[:,i:i+2]+Z*.007,brass,alternate=False)
        for j in [1,2]:
            grid(p[j:j+2]+Z*.008,ivory if j==1 else brass)
        part()
        center=arr([.185,1.683,-.132])
        with finish(2):
            for y in [1.62,1.648,1.674]:
                tube([v(-.099,y,-.024),v(-.046,y-.031,.067),v(.17,y-.036,.084),v(.349,y,.023),v(.51,y,-.138)],.018,brass,6)
            tube([(-.093,1.62,.043),(-.191,1.56,.11),(-.151,1.428,.167),(-.108,1.329,.174)],.009,brass,7)
            with frame((-.108,1.327,.174)):
                ball(O,.036,.041,.036,brass)
                cyl(-Y*.14,-Y*.037,.055,brass,11,.021)
        cyl((-1.279,3.913,.052),(.92,3.913,.052),.028,wood,9)
        for x in [-1.188,.71]:
            with finish(2):
                cyl((x,3.915,-.354),(x,3.915,.06),.017,brass,8)
                cyl((x,3.915,-.314),(x,3.915,-.284),.059,brass,10)
                ball((x,3.915,.052),.042,.042,.042,brass,8,4)
        for i in range(9):
            with frame((-1.064+.163*i,3.896,.051),pi/2,Z):
                ring(O,.056,.011,brass,8,5)
def garden():
    vine("bougainvillea",
        [(-3.02,.76,-3.11),(-3.06,1.992,-3.314),(-2.597,3.23,-3.191),(-1.42,3.816,-3.181)],
        [[(-2.91,1.68,-3.1),(-2.27,1.67,-3.028),(-2.31,2.194,-3.03),(-1.862,2.392,-3.012)],
         [(-2.63,2.2,-3.13),(-1.93,2.63,-3.14),(-2.186,2.68,-3.07),(-1.551,3.081,-3.11)],
         [(-2.39,2.782,-3.09),(-2.048,2.709,-3.0),(-1.626,2.42,-3.089),(-1.83,1.819,-3.076)],
         [(-2.27,2.99,-3.177),(-2.76,2.909,-3.072),(-2.79,2.554,-3.02),(-3.489,2.298,-3.06)],
         [(-2.02,3.311,-3.105),(-1.72,3.563,-3.131),(-1.029,3.577,-3.125),(-.931,3.249,-3.145)]],.991)
    item("jasminpot","赤陶花瓮","OTHER")
    with frame((-3.014,.011,-3.009)):
        vessel(O,.279,.813,terra,1,True)
    tree("olive",(-3.071,.014,-4.887),.95,False)
    tree("oranges",(3.448,.014,-4.837),1.09,True)
    item("agave","蓝叶龙舌兰","PLANT")
    plant((-1.907,.004,-4.457),.79)
    item("agave2","剑叶盆栽","PLANT")
    plant((2.99,.004,-4.334),.86)
    curtain()
    item("daisies","瓶中金盏花","PLANT")
    with frame((-1.499,.782,-1.886),.481):
        bouquet((-.574,.228,-.212),1.09)

