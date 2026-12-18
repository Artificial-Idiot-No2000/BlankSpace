"""Render isolated, measured Kotlin frames using the same projection as the static studio."""
from pipeline import *

data = pickle.load(open("vis.dat","rb"))
near,far=data
p,indices,colors,flag=far
assert len(p)==24920 and len(indices)==27373
try:
    for seconds in [0,3,9,18,27,36]:
        b=np.fromfile(f'breeze{seconds}.bin',dtype='<f4').reshape(-1,4)[:,:3]
        assert len(b)==1078
        frame=p.copy()
        frame[4972:5560]=b[:588]
        frame[24430:]=b[588:]
        if seconds==0:assert np.array_equal(p,frame)
        pickle.dump([near,(frame,indices,colors,flag)],open("vis.dat","wb"))
        preview(f'breeze{seconds}',(0,1.56,-1.336),(.0,2.2,-8),52,w=888,h=578)
finally:
    pickle.dump(data,open('vis.dat','wb'))

