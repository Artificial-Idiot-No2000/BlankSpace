from garden import *
def sculpture():
    item("stand","海浪雕塑底座","TABLE")
    with frame((2.724,0,-1.724),-.86):
        lathe([(.008,.35),(.049,.36),(.098,.342),(.121,.305)],stone,28,(1,3))
        part()
        with finish(4):
            lathe([(.121,.285),(.35,.275),(.72,.269),(.87,.264)],wash,32,(0,3),False,False)
            for i in range(20):
                with frame(angle=i*tau/20):
                    cyl((0,.13,.278),(0,.86,.262),.017,stone,5,caps=False)
        part()
        lathe([(.868,.294),(.914,.311),(.956,.323)],deep,32,(0,2))
        with finish(2):
            for y,w in [(.129,.306),(.858,.294),(.941,.325)]:cyl(Y*y,Y*(y+.022),w,brass,28,caps=False)
            box((0,.728,.282),(.117,.067,.013),brass)
        item("sculpture","潮生 · 白瓷雕塑","OTHER")
        with frame((0,1.499,0),-.337,Z):
            # A continuously bent porcelain ribbon around a gold sphere.
            angle=np.linspace(0,tau,99)
            t=angle[:,None]
            center=(.316+.128*np.cos(3*t))*(X*np.cos(t)+Y*np.sin(t))+.126*np.sin(3*t)*Z
            tangent=unit(np.gradient(center,axis=0))
            tangent[0]=tangent[-1]=unit(center[1]-center[-2])
            radial=unit(np.cross(tangent,Z))
            depth=unit(np.cross(radial,tangent))
            aa=np.arange(15)[None,:]*tau/15
            twist=1.54*np.sin(3*t)+t
            u=radial*np.cos(twist)+depth*np.sin(twist)
            d=-radial*np.sin(twist)+depth*np.cos(twist)
            shape=center[:,None,:]+np.cos(aa)[:,:,None]*u[:,None,:]*.109+np.sin(aa)[:,:,None]*d[:,None,:]*.062
            with finish(3):
                grid(shape,ivory,wrap=True,cols=(0,),flip=False)
            part()
            with finish(2):
                tube(shape[:-1,0],.0064,brass,6,True)
                tube(shape[:-1,8],.0064,brass,6,True)
            part()
            with finish(2):
                ball(O,.142,.142,.142,brass,18,10)
        part()
        with finish(2):
            cyl(Y*.96,Y*1.41,.016,brass,11)
            lathe([(.954,.143),(.982,.151),(.999,.109),(1.063,.084)],brass,18)
def lampshade(p,sz,c):
    with frame(p,scale=sz):
        with finish(5):
            ball(O,.074,.084,.074,"fff4bf",12,6)
        # Pleated conical shade with a rolled top and bottom edge.
        count=40
        t=np.arange(count)*(-tau/count)
        v=(np.cos(t)[:,None]*X+np.sin(t)[:,None]*Z)*(1+.034*(-1.)**np.arange(count))[:,None]
        tint=np.tile(rgb(c),(count,1))
        tint[1::2]*=.74
        grid([v*.29-Y*.063,v*.219+Y*.092,v*.154+Y*.269],np.stack([tint,tint*1.16,tint*1.01]),wrap=True,rows=(0,-1))
        with finish(2):
            ring((0,-.064,0),.29,.011,brass,24,5)
            ring((0,.269,0),.153,.009,brass,20,5)
def lamp():
    item("lamp","折臂落地灯","LAMP")
    with frame((-3.291,0,-.875),1.37):
        lathe([(.008,.264),(.024,.268),(.067,.23),(.108,.134),(.148,.059)],deep,20,(1,3))
        part()
        with finish(2):
            lathe([(.14,.042),(.198,.031),(.234,.019),(1.614,.019),(1.69,.036)],brass,12)
            for y in [.215,.294,1.07,1.54]:
                lathe([(y,.028),(y+.054,.028)],copper,12)
            tube([(0,1.636,-.107),(0,1.68,0),(0,1.98,.498),(0,1.956,.641),(0,1.79,.641)],.019,brass,8)
            for p in [(0,1.68,0),(0,1.98,.498)]:ball(p,.053,.055,.055,brass,10,5)
        part()
        lampshade((0,1.576,.641),1.09,yellow)
def throwpillow(p,c,theta):
    with frame(p,-.209,X):
        with frame(angle=theta,axis=Z):
            with finish(0):
                ball(O,.219,.219,.112,c,14,10,.61)
                ball(Z*.112,.019,.018,.009,brass,7,4)
                ringpts=[]
                for t in np.linspace(0,tau,25)[:-1]:
                    x=cos(t);y=sin(t)
                    ringpts.append(v(np.sign(x)*abs(x)**.64*.217,np.sign(y)*abs(y)**.64*.219,0))
                tube(ringpts,.006,ivory,5,True)
def sofa():
    with frame((-3.208,0,1.098),pi/2):
        item("sofa","蓝湾沙发","SOFA")
        for sign in [-1,1]:
            for z in [-.28,.28]:
                cyl((sign*1.089,.008,z*1.16),(sign*1.02,.226,z),.031,wood,9,.047)
        rounded((0,.219,0),(2.461,.213,.873),deep,4,True)
        part()
        for sign in [-1,1]:
            rounded((sign*1.136,.473,-.015),(.232,.496,.834),blue,5,True)
        for i in range(3):
            part()
            x=(i-1)*.679
            rounded((x,.397,.057),(.674,.202,.743),sea,4,True)
            part()
            with frame((x,.669,-.279),-.146,X):
                rounded(O,(.69,.664,.226),sea,4,True)
            for k in [-1,1]:ball((x+k*.149,.747,-.164),.017,.017,.014,deep,7,4)
        part()
        throwpillow((-.778,.741,.016),terra,.191)
        part()
        throwpillow((.769,.736,.051),yellow,-.161)
        part()
        throwpillow((.428,.732,.028),ivory,.094)
        item("rug","平织地毯","FLOOR")
        with frame((0,.007,.838)):
            plane(O,X*2.891,-Z*1.555,"c8523e",24,12)
            for sign in [-1,1]:
                for k,w,c in [(.623,.052,ivory),(.715,.019,brass)]:
                    plane((0,.001,k*sign),X*(2.74+1.455*(k-.623)),-Z*w,c,12,1)
                    plane(((1.362+.517*(k-.623))*sign,.003,0),X*w,-Z*(1.246+.2*(k-.623)),c,1,8)
                for i in range(41):
                    plane((sign*1.488,.0006,(i-20)*.037),X*.081,-Z*.015,ivory)
            part()
            for x in [-1.1,-.71,-.352,0,.352,.71,1.1]:
                for z in [-.351,.351]:
                    with frame((x,.004,z),pi/4):
                        plane(O,X*.194,-Z*.194,ivory)
                        plane(Y*.0017,X*.147,-Z*.147,deep)
                        plane(Y*.0035,X*.089,-Z*.089,peach)
        item("table","圆茶几","TABLE")
        with frame((-.036,.014,1.047)):
            for k in range(3):
                with frame(angle=k*tau/3):
                    cyl((0,0,.326),(0,.446,.214),.022,wood,9,.035,True)
                    cyl((0,0,.326),(0,.053,.313),.023,brass,10,.026)
            part()
            lathe([(.424,.271),(.436,.387),(.449,.407),(.483,.409),(.492,.398)],oak,32,(1,4),False,False)
            lathe([(.482,.401),(.499,.403)],brass,32,(),False,False)
            t=np.arange(32)*(-tau/32)
            grid([(np.cos(t)[:,None]*X+np.sin(t)[:,None]*Z)*k+Y*.494 for k in np.linspace(.398,.019,7)],paper,n=Y,wrap=True)
            disc(Y*.494,.019,.019,paper,32)
            item("tea","陶瓷茶具","OTHER")
            with frame((.082,.496,.131)):
                lathe([(0,.058),(.012,.089),(.018,.094),(.02,.067)],sea,16)
                with frame(Y*.019):
                    vessel(O,.056,.092,paper,n=12)
                    with frame((.047,.053,0),pi*.5,X):
                        ring(O,.024,.007,brass,12,5)
                    disc((0,.083,0),.0511,.0511,umber,14)
            part()
            with frame((-.114,.497,-.119)):
                lathe([(0,.081),(.071,.111),(.137,.079),(.15,.046),(.16,.049),(.168,.029)],sea,16,(1,3))
                ball(Y*.181,.019,.018,.019,brass)
                cyl((.074,.066,0),(.183,.168,0),.036,sea,9,.021)
                with frame((-.096,.093,0),pi/2,X):
                    ring(O,.052,.009,brass,14,6)
def cabinet():
    item("cabinet","青釉藏书柜","CABINET")
    with frame((3.449,0,1.264),-pi/2):
        # Open shelving, recessed panel doors and projecting hardwood cornice.
        box((0,.109,-.026),(2.696,.183,.448),deep,True,.185)
        box((0,1.298,-.235),(2.752,2.39,.074),blue,True,.185)
        for x in [-1.35,-.475,.475,1.35]:
            part()
            box((x,1.25,0),(.076,2.338,.466),deep,True,.171)
            box((x,1.287,.233),(.031,2.291,.032),sea)
        for y in [.22,.891,1.422,1.965,2.428]:
            part()
            box((0,y,.014),(2.739,.066,.492),wood,True,.182)
            box((0,y+.011,.258),(2.781,.019,.015),brass)
        part()
        box((0,2.507,-.014),(2.904,.106,.601),deep,True,.26)
        box((0,2.568,-.008),(2.964,.039,.626),oak,True)
        for x in [-.913,0,.913]:
            for sign in [-1,1]:
                part()
                with frame((x+sign*.202,.552,.199)):
                    box(O,(.39,.591,.078),blue,True,.142)
                    box((0,0,.039),(.307,.502,.027),sea,True,.159)
                    for j in range(7):
                        box(((j-3)*.041,0,.054),(.007,.474,.009),blue)
                    with finish(2):
                        cyl((-sign*.121,.12,.038),(-sign*.121,.12,.094),.017,brass,8)
                        ball((-sign*.121,.12,.102),.027,.027,.026,brass,8,4)
        item("volumes","艺术书藏","OTHER")
        for x0,y0,count in [(-1.26,.926,8),(-.396,1.457,7),(.54,2.,9),(-1.271,2.,7),(.555,.926,6)]:
            x=x0
            for j in range(count):
                part()
                w=r.uniform(.056,.097)
                h=r.uniform(.268,.382)
                c=r.choice(pigments+[blue,ivory,wood])
                z=.111+r.uniform(-.021,.019)
                with frame((x+w*.5,y0,z)):
                    box((0,h*.5,-.099),(w,h,.224),c,False,skip=(1,5))
                    plane((0,h+.001,-.103),X*w*.815,-Z*.171,wash)
                    for y in [.075,.166,.889]:
                        plane((0,y*h,.014),X*w*.84,Y*.009,brass)
                    plane((0,.617*h,.014),X*w*.34,Y*.077,ivory)
                x+=w+.008
        item("vases","藏柜陶器","OTHER")
        for x,y,w,h,c,shape in [(0,.926,.167,.391,terra,1),(-.278,.926,.071,.258,ivory,0),(.277,.926,.075,.208,brass,1),(.951,1.457,.149,.406,ivory,1),(.64,1.457,.086,.217,peach,1),(-1.043,1.457,.143,.372,sea,2),(-.711,1.457,.096,.333,clay,0)]:
            part()
            vessel((x,y,.004),w,h,c,shape,n=12)
        item("prints","藏柜画册","OTHER")
        for i in range(3):
            part()
            with frame((-.056,2.042+i*.0848,.047),.077*i):book(O,.411+i*.034,.08,.297,[terra,ivory,blue][i])
        # Glazed ceramic with a hanging succulent on top.
        item("ivy","垂枝常春藤","PLANT")
        with frame((1.034,2.589,.055)):
            vessel(O,.187,.266,wash,2,True)
            part()
            for j in range(6):
                a=r.uniform(-.42,.345)
                span=r.uniform(.365,.909)
                path=cubic((0,.234,0),(a*.33,.601,.162),(a,.28,.421),(a,-span,.324),13)
                tube(path,.009,forest,5)
                for i in range(2,13):
                    for sign in [-1,1]:
                        petal(path[i],v(sign*.087,-.078,.048),.043,r.choice(leaves),.01,2)
def gallery():
    sculpture();sofa();lamp();cabinet()


def frameboard(size):
    w,h=size
    with finish(1):
        box((0,0,.047),(w+.041,h+.041,.063),umber,True,.17,skip=(0,))
        for sign in [-1,1]:
            box((0,sign*(h/2+.019),.069),(w+.079,.052,.079),oak,True,.155)
            box((sign*(w/2+.019),0,.069),(.057,h-.033,.079),oak,True,.165)
            box((0,sign*(h/2-.014),.089),(w-.028,.011,.017),brass)
            box((sign*(w/2-.014),0,.089),(.011,h-.044,.017),brass)
def mural(pic):
    item(f"mural{pic}","落日归舟" if pic==0 else "月下芦汀","WALL_ART")
    frameboard((1.12,.823))
    part()
    plane((0,0,.084),1.092*X,.789*Y,paper,12,8)
    with frame((0,0,.091)):
        u=.488
        plane(O,X*2*u,Y*.685,peach if not pic else deep,12,6)
        with frame((.158*(-1 if pic else 1),.128,.003),pi/2,X):
            disc(O,.133,.133,yellow if not pic else ivory,22)
        for i in range(4):
            part()
            x=np.linspace(-u,u,21)
            y=(.058-i*.104)+np.cos(x*9.36+pic+i*2)*.026+np.sin(x*13+i*.6+pic)*.033
            y=np.maximum(y,-.334)
            q=np.stack([x,y,x*0+.006+.003*i],axis=-1)
            b=q.copy();b[:,1]=-.342
            grid([b,q],([stone,terra,umber,ink] if not pic else [sea,sky,blue,deep])[i],n=Z)
        part()
        for k in range(3):
            with frame((.13*(-1 if not pic else 1)+k*.076,.196-.051*(k%2),.025)):
                for sign in [-1,1]:
                    d=v(.027*sign,.013,0)
                    tri(O,d,v(.044*sign,.021,0),ink if not pic else ivory)
                    tri(O,d,d+Y*.006,ink if not pic else ivory)
        with frame((-.105 if pic else .058,-.193,.026)):
            face(-X*.112,-Y*.032-X*.058,-Y*.032+X*.08,X*.102,ivory)
            tri(X*.006,X*.084+Y*.018,Y*.162+X*.006,ivory)
            tri(-X*.011,-X*.091+Y*.013,-X*.011+Y*.203,ivory if not pic else peach)
def walllamp(x):
    with frame((x,2.057,.036)):
        item("sconce"+("left" if x<2 else "right"),"黄铜壁灯","LAMP")
        with finish(2):
            cyl(-Z*.027,Z*.052,.094,brass,14)
            cyl(Z*.051,Z*.209,.017,brass,9)
            cyl(Z*.205-Y*.041,Z*.205+Y*.134,.023,brass,10)
        part()
        lampshade((0,.171,.209),.492,ivory)
def studio_wall():
    with frame((0,0,BACK),pi):
        with frame((.034,1.715,0)):
            item("wall_canvas","横幅画布","WALL_ART")
            plane((0,0,.083),X*2.348,Y*1.516,ivory,39,26,True)
            part()
            frameboard((2.36,1.53))
            part()
            box((0,-.836,.112),(2.644,.086,.227),wood,True,.15)
            box((0,-.809,.218),(2.613,.017,.038),brass)
            for sign in [-1,1]:
                beam((sign*.884,-1.082,.008),(sign*.884,-.874,.196),.044,.047,oak)
                with finish(2):
                    cyl((sign*.608,.774,.037),(sign*.608,.977,.037),.012,brass,7)
                    cyl((sign*.608,.967,.037),(sign*.608,.967,.219),.012,brass,7)
                    cyl((sign*.608-.183,.967,.211),(sign*.608+.183,.967,.211),.037,brass,12)
        for i in [0,1]:
            with frame((2.383,2.112-i*.976,0)):
                mural(i)
        walllamp(1.518)
        walllamp(3.244)
        item("rolls","画纸卷与藤筐","OTHER")
        with frame((3.112,.009,.493)):
            lathe([(0,.187),(.068,.199),(.521,.221),(.544,.223),(.561,.205),(.414,.192)],oak,18,(1,3))
            part()
            for y in [.045,.077,.289,.494,.523]:
                ring(Y*y,.204+.043*y,.009,wood,18,5)
            for k in range(5):
                part()
                with frame((.112*cos(k*tau/5),0,.112*sin(k*tau/5)),k*tau/5):
                    with frame(angle=(.026*k-.03),axis=X):
                        h=.861+.055*((k*7)%5)
                        lathe([(.203,.054),(h,.054),(h,.042),(h-.164,.041)],paper if k%2 else wash,11,(1,),False,False)
                        disc(Y*(h-.12),.041,.041,umber,11)
                        cyl(Y*.619,Y*.675,.055,sea if k%2 else terra,11,caps=False)
        item("fern","画墙绿植","PLANT")
        plant((-1.153,.004,.439),.824)
def pendant():
    item("ceiling_lamp","天光吊灯","LAMP")
    with frame((0,3.007,1.84)):
        with finish(2):
            cyl(Y*1.142,Y*1.233,.118,brass,16)
            cyl(Y*.408,Y*1.177,.012,copper,8)
            cyl(Y*.366,Y*.427,.059,brass,10)
        part()
        # Rattan slats make a shallow basket around an opaline globe.
        for i in range(20):
            with frame(angle=i*tau/20):
                q=cubic((0,.39,.053),(0,.293,.361),(0,.078,.526),(0,-.109,.327),9)
                grid([q+.017*X,q-.017*X],oak)
        ring(-Y*.107,.326,.018,wood,29,6)
        ring(Y*.334,.172,.012,wood,22,5)
        part()
        with finish(5):
            ball(O,.197,.217,.197,"fff4d0",18,10)
def rear():
    studio_wall();pendant()

