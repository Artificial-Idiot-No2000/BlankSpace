from gallery import *
def podium():
    item("base","悬岛石座","FLOOR")
    outline=arr([(-4.137,0,3.842),(4.137,0,3.842),(4.26,0,3.723),(4.26,0,-3.12),(4.649,0,-3.506),(4.649,0,-6.235),(4.543,0,-6.342),(-4.543,0,-6.342),(-4.649,0,-6.235),(-4.649,0,-3.506),(-4.26,0,-3.12),(-4.26,0,3.723)])
    def trace(y,k):
        return outline*k+Y*y+Z*(1-k)*(-.82)
    sections=[(-.021,1),(-.083,1.008),(-.155,1.008),(-.179,1),(-.234,1),(-.268,.984),(-.325,.984),(-.432,.939)]
    for j,(a,b) in enumerate(zip(sections,sections[1:])):
        if j in [2,5]:part()
        grid([trace(*b),trace(*a)],[wash,lime,stone,brass,deep,blue,deep][j],wrap=True,rows=(0,) if j in [2,6] else ())
    loopfill(trace(*sections[0]),-Y*.021-Z*1.3,stone)
    loopfill(trace(*sections[-1])[::-1],-Y*.432-Z*1.3,deep)
def shell():
    item("pilasters","外廊壁柱","COLUMN")
    for side in [-1,1]:
        for z in [-3.413,3.497]:
            part()
            with frame((3.995*side,0,z)):
                box((0,2.219,0),(.284,4.484,.374),lime,False,.342,skip=(4,5))
                box((0,.244,0),(.341,.526,.439),stone,False,skip=(5,))
                box((0,4.284,0),(.349,.223,.433),stone,False)
                box((0,4.417,0),(.386,.076,.466),wash,False)
                box((0,.513,0),(.362,.052,.461),brass,False)
    item("eaves","琉璃飞檐","BEAM")
    # Strong cornice silhouette around the skylight, visible from outside in miniature.
    for j,(x,z,y,h,d,c) in enumerate([
      (4.148,3.739,4.481,.09,.154,stone),(4.224,3.772,4.572,.145,.211,wash),
      (4.235,3.783,4.639,.036,.199,brass),(4.25,3.797,4.718,.113,.189,blue),
      (4.207,3.756,4.793,.056,.171,deep)]):
        part()
        for sign in [-1,1]:
            box((0,y,sign*(z-d*.5)),(2*x,h,d),c,skip=(1 if sign==1 else 0,))
            box((sign*(x-d*.5),y,0),(d,h,2*(z-d)),c,skip=(0,1))
    item("roof_tiles","陶瓦屋面","CEILING")
    for side in [-1,1]:
        plane((side*3.143,4.691,0),X*2.124,-Z*7.229,stone,10,21)
        plane((0,4.691,side*2.633),X*4.154,-Z*1.944,stone,13,9)
        box((side*2.081,4.681,0),(.136,.272,3.515),blue,True)
        box((0,4.681,side*1.693),(4.015,.272,.11),deep,True)
    part()
    for x in np.arange(-3.99,4.015,.233):
        if abs(x)>2.105:
            box((x,4.712,0),(.047,.061,7.22),wash,skip=(0,1,5))
        else:
            for side in [-1,1]:
                box((x,4.712,side*2.664),(.047,.061,1.823),wash,skip=(0,1,5))
    for side in [-1,1]:
        item("facing"+str(side),"迎海嵌饰","WALL")
        with frame((4.073*side,0,0),side*pi/2):
            box((0,.226,.014),(6.789,.446,.076),stone,skip=(1,2,3,5))
            box((0,.47,.032),(6.785,.053,.112),blue,skip=(1,2,3))
            box((0,4.16,.034),(6.8,.075,.096),blue,skip=(1,2,3))
            box((0,4.02,.038),(6.8,.047,.066),brass,skip=(1,2,3))
            windows=[(1.915,1.145,.91,2.28,1.33),(-1.24,1.52,.95,2.28,1.42)] if side==-1 else [(1.64,1.14,.87,2.28,1.35)]
            for x,w,sill,s,h in windows:
                part()
                with frame((x,0,.043)):
                    archivolt(w,h,s,(.014,.009),(.15,.009),wash,18)
                    archivolt(w,h,s,(.143,.015),(.173,.009),blue,18)
                    for t in [-1,1]:
                        box((t*(w+.074),(s+sill)/2,-.027),(.132,s-sill,.082),wash)
            if side==1:
                with frame((-1.381,2.293,.029)):crest(.91)
def crest(scale):
    part()
    with frame(scale=scale):
        with frame(angle=pi/2,axis=X):
            disc(O,.843,.843,deep,36,True)
            ring(Y*.019,.834,.027,brass,31,5)
            ring(Y*.025,.734,.018,wash,30,5)
            disc(-.141*Z+.036*Y,.221,.221,peach,20)
        part()
        for i in range(9):
            d=pi*i/8
            a=v(cos(d),sin(d),0)
            b=v(-sin(d),cos(d),0)
            p=v(0,.141,.045)
            tri(p+a*.274+b*.043,p+a*.466,p+a*.274-b*.043,brass)
        for k in range(3):
            x=np.linspace(-.52+.039*k,.52-.039*k,18)
            p=np.stack([x,-.182-.137*k+.049*np.cos(14*x+k),x*0+.044],axis=1)
            grid([p-Y*.068,p],ivory if k!=1 else sky,n=Z)
def outside():
    item("rear_face","向阳山墙","WALL")
    with frame((0,0,3.662)):
        for x,w in [(-1.109,5.324),(3.564,.513)]:
            box((x,.216,.009),(w,.463,.065),stone,skip=(1,5))
            box((x,.463,.019),(w,.056,.091),blue,skip=(1,))
        box((.003,3.776,.014),(7.689,.166,.127),wash,skip=(1,))
        box((.003,3.907,.014),(7.689,.075,.153),blue,skip=(1,))
        with frame((-.99,2.074,.031)):crest(1.201)
        part()
        with frame((2.405,0,.019)):
            archivolt(.825,.865,2.02,(.004,.006),(.166,.018),stone,20)
            archivolt(.825,.865,2.02,(.172,.022),(.207,.016),brass,20)
            for side in [-1,1]:
                box((side*.893,1.011,0),(.174,2.024,.141),stone)
                box((side*.407,1.02,-.085),(.761,1.939,.082),blue)
                for j in range(5):
                    box((side*.407, .214+j*.361,-.048),(.69,.329,.033),sea,False)
                with finish(2):
                    ball((side*.069,1.104,-.031),.041,.042,.049,brass)
        for t in [-1,1]:
            part()
            x=-.994+t*1.785
            box((x,2.069,.063),(.19,3.104,.158),wash)
            box((x,2.069,.156),(.064,2.892,.05),stone)
            for y in [.615,3.58]:
                box((x,y,.082),(.282,.148,.184),stone)
def exterior():
    podium();shell();outside()

