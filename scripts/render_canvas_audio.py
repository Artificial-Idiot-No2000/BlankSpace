"""Original sounds for Blank Canvas. Offline rendering only. Run with NumPy and SciPy."""
from pathlib import Path
import hashlib, json
import numpy as np
from scipy.signal import butter, sosfilt, fftconvolve
from scipy.io.wavfile import write

RATE = 48000
ROOT = Path(__file__).resolve().parents[1]
DEST = ROOT / 'app/src/main/assets/audio'
OUT = ROOT / 'verification/sound'
DEST.mkdir(exist_ok=True, parents=True)
OUT.mkdir(exist_ok=True, parents=True)
rng = np.random.default_rng(204172)
clips = {}
tau = np.pi * 2


def time(d):
    return np.arange(round(d * RATE)) / RATE


def env(t, attack, decay):
    u = t.clip(min=0)
    return (1-np.exp(-u/attack))*np.exp(-u/decay)


def tap(t, pitch, length, glide=0, attack=.002):
    u = t.clip(min=0)
    return env(u, attack, length)*np.sin(tau*(u*pitch + glide*length*.34*(1-np.exp(-u/(length*.34)))))


def noise(t, lo, hi, order=2):
    y = sosfilt(butter(order, (lo,hi), 'bandpass',fs=RATE,output='sos'), rng.standard_normal(len(t)))
    return y / max(.0001, np.std(y))


def note(t, pitch, decay=.112, attack=.0025):
    # Soft struck glass. Upper partials decay faster than the body.
    return sum(v*tap(t,pitch*k,decay*dt,pitch*.003,attack) for k,v,dt in
               [(1,.72,1),(2.005,.18,.66),(3.012,.068,.4),(4.71,.038,.22)]) + .15*tap(t,pitch*.998,decay*1.4,0,attack*2)


def water(t, pitch):
    u=t.clip(min=0)
    return np.sin(tau*pitch*(u-.007*(1-np.exp(-u/.012))))*env(u,.0016,.022)


def render(name, x, peak=.61, air=0):
    if air:
        u=time(.235)
        ir=noise(u,280,6500)*env(u-.018,.004,.039)
        x=x+air*fftconvolve(x,ir/np.linalg.norm(ir))[:len(x)]
    x=sosfilt(butter(2,55,'highpass',fs=RATE,output='sos'),x)
    x=sosfilt(butter(2,14200,fs=RATE,output='sos'),x)
    x=np.tanh(x*1.32/max(.001,np.max(np.abs(x))))
    t=np.arange(len(x))/RATE
    x*=np.sin(np.minimum(1,t/.002)*np.pi/2)**2*np.sin(np.minimum(1,t[::-1]/min(.067,t[-1]*.28))*np.pi/2)**2
    x*=peak/np.max(np.abs(x))
    pcm=np.rint(x*32767).astype('<i2')
    assert not pcm[0] and not pcm[-1] and max(abs(pcm))<31000
    write(DEST/(name+'.wav'),RATE,pcm)
    clips[name]=pcm.astype(float)/32768


def chord(name, seconds, notes, decay=.16, air=.22, peak=.55):
    t=time(seconds)
    x=np.zeros_like(t)
    for i,(at,f,level) in enumerate(notes):
        x+=level*note(t-at,f,decay,.0027 if i==0 else .006)
    x+=.047*noise(t,900,6000)*env(t,.0015,.011)
    render(name,x,peak,air)


def make():
    # Bristle swishes with a granular paper texture and a moist edge.
    for name,col,top,f in [('paint_spray',580,8100,0),('ink_neon',550,5300,440),
                           ('ink_prism',820,6800,659.25),('ink_stardust',940,9100,1174.66),
                           ('ink_erase',360,3550,-1)]:
        t=time(.305 if f>0 else .236)
        broad=noise(t,col,top)
        grit=noise(t,1830,6700)*np.abs(noise(t,16,55))
        x=(.64*broad+.14*grit+.4*noise(t,180,1300))*env(t,.014,.087)
        if f==0:
            x+=.39*water(t,742)
        elif f==440:
            x+=.49*tap(t,440,.096,-83,.016)+.23*tap(t,882,.083,-90,.018)
        elif f>440:
            for k in range(3 if f<900 else 7):
                j=[1,1.25,1.5,2,2.5,3,4][k]
                x+=.34*note(t-rng.uniform(.005,.132),f*j,.064,.004)
        render(name,x,.50,.08)
    t=time(.183)
    render('paint_pop',water(t,751)+.2*water(t-.037,1175)+.34*tap(t,248,.021,196)+.19*noise(t,900,4400)*env(t,.002,.011))
    t=time(.59)
    x=tap(t,68,.122,127)+.28*noise(t,124,2750)*env(t,.002,.092)
    for _ in range(24):
        x+=.12*water(t-rng.uniform(.024,.215),rng.uniform(415,1390))
    render('paint_bomb',x,.76,.19)
    t=time(.68)
    x=.35*noise(t,230,3300)*env(t,.029,.097)+.6*tap(t,293,.118,-190,.014)
    for a,f in [(.004,440),(.042,659.25),(.094,880),(.154,1318.51)]:
        x+=.45*note(t-a,f,.139,.009)+.36*water(t-a,f)
    render('semantic_fill',x,.63,.28)
    chord('ui_hover',.066,[(0,880,.9)],.016,.038,.30)
    chord('ui_click',.105,[(0,440,.9),(.006,1320,.24)],.021,.085,.48)
    chord('ui_undo',.247,[(0,740,.9),(.056,494,1)],.053,.10)
    chord('ui_redo',.247,[(0,494,.9),(.056,740,1)],.053,.10)
    chord('ui_save',.538,[(0,659,.75),(.062,880,.9),(.116,1318,.51)],.105)
    chord('lock',.835,[(0,293.66,1),(.045,440,.72),(.13,659,.77),(.17,880,.41)],.176,.28)
    chord('ready',.134,[(0,587,.75),(.002,293,.7)],.028,.06)
    chord('go',.475,[(0,440,1),(.033,880,.61),(.065,1318,.57)],.11)
    chord('spirit_hit',.232,[(0,880,.88),(.026,1318,.80)],.057,.073,.66)
    chord('spirit_burst',.552,[(0,440,1),(.043,554,.78),(.088,659,.67),(.137,988,.68)],.102,.238,.72)
    chord('round_end',.825,[(0,554,.67),(.078,440,.75),(.23,329.63,.72)],.185,.21)
    chord('victory_chime',1.39,[(0,440,1),(.101,554,.81),(.2,659,.83),(.36,880,.84),(.367,440,.55),(.52,1318,.37)],.239,.32,.66)
    t=time(1.69)
    x=.12*noise(t,155,2780)*env(t,.15,.28)
    for a,f,g in [(0,146.83,.78),(.04,293.66,.61),(.165,440,.51),(.327,659,.58),(.45,880,.44),(.633,1174.66,.3)]:
        x+=g*note(t-a,f,.30,.018)
    render('first_light',x,.50,.39)


if __name__=='__main__':
    make()
    rows={}
    for name,x in clips.items():
        rows[name]={'frames':len(x),'peakDb':round(20*np.log10(np.max(np.abs(x))),2),
                    'rmsDb':round(10*np.log10(np.mean(x*x)),2),
                    'sha256':hashlib.sha256((DEST/(name+'.wav')).read_bytes()).hexdigest()}
    (OUT/'assets.json').write_text(json.dumps(rows,indent=2)+'\n','utf8')
    order=['first_light','ui_hover','ui_click','ui_undo','ui_redo','paint_spray','ink_neon',
           'ink_prism','ink_stardust','ink_erase','semantic_fill','ui_save','ready','go','spirit_hit','spirit_burst','victory_chime']
    demo=np.concatenate([np.concatenate((clips[n],time(.115)*0)) for n in order])
    write(OUT/'audition.wav',RATE,np.rint(demo*32767).astype('<i2'))
    print(len(rows),sum(len(c)*2 for c in clips.values()))
