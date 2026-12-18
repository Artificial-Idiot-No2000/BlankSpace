from arch import *
paper,red,yellow,turq,forest,pink,cobalt,umber2=palette("fffaf0 e84939 ffd43f 00b3af 277556 ee7181 234f99 4f2823")
pigments=palette("3a3144 b55739 f0a42a fbd242 e94d41 b12255 6e447e 2757b7 0c9ab3 3e9743")
def nail(p,w=.012):
    with finish(2):
        a=arr(p)
        cyl(a-Z*w*.22,a+Z*w*.25,w,brass,8)
def easel():
    with frame((1.125,0,-1.83),-.416):
        item("easel","榉木三脚画架","OTHER")
        with finish(1):
            # Tapered A-frame rails and the hinged kickstand.
            for sign in [-1,1]:
                beam((sign*.373,.019,.129),(sign*.087,1.944,-.127),.073,.063,oak,True,.099)
                beam((sign*.372,.017,.13),(sign*.364,.079,.12),.079,.071,umber,True)
            beam((0,.023,-.531),(0,1.687,-.144),.068,.079,wood,True,.143)
            beam((-.32,.438,.063),(.32,.438,.063),.096,.059,wood,True)
            # Draw pin and lower brace.
            beam((0,.443,.076),(0,.441,-.431),.048,.047,oak,True)
            for sign in [-1,1]:
                nail((sign*.312,.44,.097),.018)
            with frame((0,0,.132),-.132,X):
                part()
                box((0,1.276,.038),(.076,1.763,.062),oak,True,.111)
                box((0,1.277,.071),(.021,1.625,.011),wood)
                for y in [.492,.587,.682,1.954,2.036,2.113]:
                    nail((0,y,.078),.009)
                part()
                box((0,.834,.112),(1.014,.069,.217),oak,True,.085)
                box((0,.797,.111),(.824,.041,.139),wood,True,.118)
                box((0,.879,.216),(1.022,.045,.027),wood,True,.098)
                box((0,.84,.228),(.967,.012,.008),brass)
                for sign in [-1,1]:
                    box((.329*sign,.777,.112),(.049,.072,.169),oak,True)
                    nail((.329*sign,.777,.195),.014)
                part()
                box((0,1.965,.101),(.137,.106,.105),wood,True)
                box((0,1.919,.151),(.189,.054,.072),oak,True)
                with finish(2):
                    cyl((0,1.978,.126),(0,1.978,.198),.018,brass,8)
                    cyl((0,1.978,.178),(0,1.978,.215),.039,brass,12,.032)
                    for sign in (-1,1):
                        cyl((sign*.054,1.97,.123),(sign*.105,1.97,.123),.014,brass,9)
        item("canvas","亚麻画布","WALL_ART")
        with frame((0,0,.132),-.132,X):
            # Dedicated front chart has no ornaments interrupting the brush.
            plane((0,1.385,.158),.866*X,1.03*Y,paper,28,34,True)
            part()
            box((0,1.385,.125),(.866,1.03,.064),wash,False,.124,skip=(0,))
            for sign in (-1,1):
                box((.397*sign,1.385,.092),(.055,.996,.027),stone,True)
                box((0,1.385+.463*sign,.092),(.742,.053,.027),stone,True)
            part()
            for sign in [-1,1]:
                for x in [-1,1]:
                    box((x*.405,1.385+sign*.501,.161),(.057,.021,.005),brass)
                    nail((x*.395,1.385+sign*.501,.165),.005)
            item("easel_chalk","色粉笔","OTHER")
            for i,(x,c) in enumerate([(-.364,peach),(-.201,blue),(-.074,ruby),(.242,leaf)]):
                part()
                cyl((x,.883,.181),(x+.09,.883,.181),.013,c,8)
def rounded(center,size,c,n=4,ink=False,step=.2):
    # Upholstery has seam loops and rounded horizontal corners.
    x,y,z=arr(size)/2
    radius=min(x*.58,z*.64,.097)
    ring=[]
    for i in range(4):
        angle=-i*pi/2
        a=angle+pi*.25
        p=v(np.sign(cos(a))*(x-radius),0,np.sign(sin(a))*(z-radius))
        for b in np.linspace(angle+pi/2,angle,n):
            ring.append(p+v(cos(b)*radius,0,sin(b)*radius))
    p=arr(ring)
    pp=arr(center)+arr([p*.847-Y*y,p*.964-Y*y*.826,p-Y*y*.33,p+Y*y*.225,p*.95+Y*y*.799,p*.802+Y*y*.947])
    grid(pp,c,wrap=True,rows=(2,) if ink else ())
    loopfill(pp[-1],arr(center)+Y*y,c)
    loopfill(pp[0,::-1],arr(center)-Y*y,c)
def chair():
    item("chair","弯木画椅","CHAIR")
    with frame((1.611,0,-.831),-.963):
        with finish(1):
            for sign in [-1,1]:
                beam((sign*.212,.02,.202),(sign*.151,.423,.15),.046,.051,wood,True)
                beam((sign*.212,.02,-.193),(sign*.164,.433,-.116),.053,.052,wood,True)
                beam((sign*.187,.202,-.151),(sign*.181,.202,.172),.024,.027,oak)
                beam((sign*.163,.408,-.116),(sign*.169,.817,-.209),.047,.045,oak,True)
            cyl((-.185,.184,.17),(.185,.184,.17),.014,brass,9)
            cyl((-.185,.184,-.167),(.185,.184,-.167),.014,brass,9)
            rounded((0,.426,0),(.462,.074,.445),oak,ink=True)
            part()
            rounded((0,.49,0),(.453,.107,.427),turq,ink=True)
            for side in [-1,1]:
                for x in [-.092,.092]:
                    ball((x,.54,side*.082),.013,.005,.013,blue,7,4)
            part()
            p=arr([v(.255*i, .796+.042*(1-i*i),-.151-.057*(1-i*i)) for i in np.linspace(-1,1,12)])
            grid([p-Y*.089,p-Y*.05,p+Y*.069],oak,ink=True)
            grid([p+Y*.069-Z*.028,p-Y*.089-Z*.028],wood)
            grid([p+Y*.069,p+Y*.069-Z*.028],oak)
            grid([p-Y*.089-Z*.028,p-Y*.089],wood)
            for k in [0,-1]:
                a=p[k]-Y*.089;b=p[k]+Y*.069
                face(a,b,b-Z*.028,a-Z*.028,oak)
            part()
            with frame((0,.807,-.171),-.146,X):
                rounded(O,(.349,.109,.082),sea,3)
def vessel(pos,w,h,c,shape=0,pattern=False,base=True,n=14,ink=True):
    with frame(pos,scale=v(w,h,w)):
        profile=[
            [(.0,.76),(.067,.84),(.84,.95),(.934,1),(.991,.985),(1,.877),(.932,.859),(.69,.833)],
            [(.0,.51),(.072,.55),(.186,.831),(.376,1),(.529,.965),(.71,.76),(.836,.42),(.94,.38),(.971,.46),(1,.419),(.994,.307),(.914,.302)],
            [(.0,.71),(.076,.79),(.342,.83),(.73,.936),(.808,1.),(.961,1.),(1,.94),(.979,.841),(.845,.838)],
        ][shape]
        with finish(3 if shape!=2 else 4):
            lathe(profile,c,n,(1,4) if ink else (),base,False)
        if pattern:
            part()
            style=[[(.17,.86),(.227,.877),(.65,.935),(.717,.949)],[(.286,.94),(.329,.99),(.505,.995),(.566,.942)],[(.16,.814),(.219,.821),(.67,.935),(.735,.952)]][shape]
            for j in [0,2]:lathe(style[j:j+2],ivory,n,(),False,False)
            k=.409 if shape==1 else .43;r0=1.006 if shape==1 else .888 if shape==2 else .908
            for j in range(12):
                with frame(angle=j*tau/12):
                    face(v(-.158,k,r0-.006),v(0,k-.094,r0-.014),v(.158,k,r0-.006),v(0,k+.094,r0+.012),ivory)
        y,rs=profile[-1]
        disc(Y*y,rs,rs,umber2 if shape!=2 else umber,n)
def brush(a,b,c,w,flat=False):
    with frame(a,m=axes(arr(b)-a)):
        h=np.linalg.norm(arr(b)-a)
        cyl(O,Y*h*.712,w*.53,c,7,w*.87,False,False)
        with finish(2):
            cyl(Y*h*.709,Y*h*.817,w,brass,8,w*.98,False,False)
        if flat:
            box((0,.89*h,0),(w*2.46,.143*h,w*.94),stone)
            box((0,.976*h,0),(w*2.48,.046*h,w*.97),c)
        else:lathe([(h*.812,w*.97),(h*.875,w*1.13),(h,w*.146)],c if r.random()>.42 else umber2,7,(),False,False)
def brushes(pos,sz=1,n=7):
    with frame(pos,scale=sz):
        vessel(O,.095,.184,blue,0,True)
        for i in range(n):
            part()
            d=i*2.4
            brush((-.047*sin(d),.037,-.048*cos(d)),(r.uniform(.071,.171)*sin(d),r.uniform(.325,.512),r.uniform(.062,.148)*cos(d)),pigments[i],r.uniform(.009,.016),i%2==0)
def paintpot(pos,w,h,c):
    with frame(pos):
        lathe([(0,w*.87),(.06*h,w),(.68*h,w),(.76*h,w*.87),(.9*h,w*.89)],c,10,(),False,False)
        lathe([(.176*h,w*1.015),(.519*h,w*1.015)],ivory,10,(),False,False)
        cyl(Y*h*.873,Y*h,w,ink,10,caps=False)
        disc(Y*h,w,w,ink,10)
        disc(Y*(h+.001),w*.71,w*.71,c,10)
def book(center,w,h,d,cover):
    with frame(center):
        box(O,(w*.96,h*.91,d*.96),ivory)
        box((0,0,-d*.483),(w,h,d*.064),cover)
        for s in [-1,1]:
            box((0,s*h*.481,0),(w,h*.087,d),cover)
        for x in [-.29,.311]:
            box((x*w,0,-d*.521),(w*.032,h*.91,d*.022),brass)
def paletteboard():
    # Carved kidney shape with a thumb opening and real paint dabs.
    a=np.linspace(0,tau,33)[:-1]
    b=(1-.189*np.cos(a*3-.052))
    outer=(np.cos(a)*b)[:,None]*X*.261+(np.sin(a)*b)[:,None]*Z*.157
    inner=(np.cos(a))[:,None]*X*.039+(np.sin(a))[:,None]*Z*.023+v(.129,0,.013)
    thick=Y*.016
    grid([inner+thick,outer+thick],oak,wrap=True,ink=True)
    grid([outer+thick,outer],wood,wrap=True)
    grid([inner,inner+thick],umber,wrap=True)
    grid([outer,inner],wood,wrap=True)
    for i,c in enumerate(pigments):
        part()
        p=outer[(4+i*2)%32]*.774+Y*.017
        with finish(3):
            ball(p,.026,.012,.019,c,8,4)
def lemon(p):
    with frame(p,r.uniform(-pi,pi)):
        with frame(angle=r.uniform(.82,1.19),axis=Z):
            ball(O,.047,.064,.047,yellow,10,6)
            ball(Y*.057,.013,.017,.013,peach,6,4)
            face(Y*.058,-X*.018+Y*.079+Z*.032,Y*.093+Z*.079,X*.017+Y*.081+Z*.033,leaf)
def desk():
    item("desk","橡木工作台","TABLE")
    with frame((-1.499,0,-1.886),.481):
        with finish(1):
            # Mortised crossbars, turned legs and a shallow underslung drawer.
            for x in [-.717,.717]:
                for z in [-.307,.307]:
                    with frame((x,0,z)):
                        lathe([(.008,.042),(.07,.041),(.126,.031),(.55,.044),(.598,.057),(.632,.047),(.71,.052)],wood,10,(1,4))
                        with finish(2):cyl(Y*.007,Y*.041,.044,brass,10)
                beam((x,.215,-.309),(x,.215,.309),.044,.045,oak,True)
                beam((x,.651,-.31),(x,.651,.31),.107,.053,wood,True)
            box((0,.209,-.268),(1.433,.048,.064),oak,True)
            box((0,.65,0),(1.357,.103,.581),wood,True,.171)
            part()
            for x in [-.33,.33]:
                box((x,.65,.307),(.622,.104,.051),oak,True,.156)
                with finish(2):
                    for tx in [-.084,.084]:nail((x+tx,.657,.335),.019)
                    tube([(x-.085,.657,.332),(x-.088,.649,.354),(x-.056,.621,.365),(x+.056,.621,.365),(x+.088,.649,.354),(x+.085,.657,.332)],.007,brass,6)
            part()
            box((0,.716,0),(1.628,.036,.763),wood,True)
            box((0,.752,0),(1.668,.054,.832),oak,True,.164,skip=(4,))
            for j in range(5):
                z=(j-2)*.1664
                plane((0,.779,z),X*1.668,-Z* .1664,lerp(wood,oak,r.uniform(.65,1)),26,3)
                plane((0,.78,z+.079),X*1.661,-Z*.0037,wood,11)
                for h in range(3):
                    x=r.uniform(-.69,.357)
                    p=arr([v(x+i*.371, .781,z-.045+.043*h+.004*sin(29*i)) for i in np.linspace(0,1,8)])
                    grid([p,p+Z*.0035],lerp(oak,wood,.53),n=Y)
        with frame((0,.782,0)):
            item("brushes","釉陶笔筒","OTHER")
            brushes((.547,.0,-.218),1.16,9)
            item("pigments","矿物颜料","OTHER")
            for i in range(6):
                part()
                paintpot((.137+.131*(i%3),0,-.233+.144*(i//3)),.053,.132 if i<3 else .107,pigments[8-i])
            item("palette","木调色盘","OTHER")
            with frame((.298,0,.178),-.177):
                paletteboard()
                part()
                brush((.416,.019,-.019),(.049,.039,-.069),blue,.012)
            item("books","写生簿","OTHER")
            for i,cover in enumerate([deep,terra,sea]):
                part()
                with frame((-.348,.028+i*.0554,.156),.18-.111*i):
                    book(O,.561-.039*i,.055,.373,cover)
            item("sketch","素描纸","WALL_ART")
            with frame((-.326,.171,.143),-.1):
                plane(O,.398*X,-.255*Z,paper,11,7,True)
                pencil=Y*.009
                cyl(pencil+X*.09-Z*.082,pencil+X*.14+Z*.074,.006,peach,7)
                cyl(pencil+X*.14+Z*.074,pencil+X*.144+Z*.091,.006,umber,7,.001)
            item("citrus","陶盘与柠檬","OTHER")
            with frame((-.089,0,-.191)):
                lathe([(0,.098),(.016,.142),(.038,.183),(.044,.192),(.045,.161),(.021,.123)],ivory,20,(2,))
                ring((0,.044,0),.183,.007,blue,20,5)
                for p in [(-.064,.068,-.067),(-.061,.069,.061),(.065,.07,.035),(.041,.068,-.067),(-.017,.156,-.017)]:
                    part();lemon(p)
            item("pitcher","海蓝双耳瓶","OTHER")
            with frame((-.574,0,-.212)):
                vessel(O,.164,.437,sea,1,True,n=20)
                for sign in [-1,1]:
                    p=v(sign*.066,.37,0)
                    tube(cubic(p,(sign*.213,.413,0),(sign*.205,.299,0),(sign*.139,.275,0)),.016,blue,7)
def props():
    easel();chair();desk()

