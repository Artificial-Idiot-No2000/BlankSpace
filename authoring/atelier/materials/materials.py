"""Generate original, toroidal micro-albedo maps for the coastal atelier. No source images."""
import os
for var in ("OMP_NUM_THREADS", "OPENBLAS_NUM_THREADS", "MKL_NUM_THREADS", "NUMEXPR_NUM_THREADS"):
    os.environ[var] = "1"

from pathlib import Path
import math
import numpy as np
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parent
N = 512
P = 4
TAU = np.float32(2 * math.pi)
axis = np.arange(-P, N + P, dtype=np.float32) / N
U, V = np.meshgrid(axis, axis)
crop = np.s_[P:-P, P:-P]
rng = None


def unit(a):
    m = a[crop]
    return (a - m.mean()) / max(m.std(), 1e-6)


def sat(a):
    return np.clip(a, 0., 1.)


def ease(a):
    a = sat(a)
    return a * a * (3. - 2. * a)


def field(nx, ny=None, u=U, v=V):
    """Periodic cubic interpolation of a random rectangular lattice."""
    ny = nx if ny is None else ny
    q = rng.standard_normal((ny, nx), dtype=np.float32)
    x = u * nx
    y = v * ny
    x0 = np.floor(x)
    y0 = np.floor(y)
    a, b = ease(x - x0), ease(y - y0)
    x0 = x0.astype(np.int32) % nx
    y0 = y0.astype(np.int32) % ny
    x1 = (x0 + 1) % nx
    y1 = (y0 + 1) % ny
    low = q[y0, x0] * (1. - a) + q[y0, x1] * a
    high = q[y1, x0] * (1. - a) + q[y1, x1] * a
    return unit(low * (1. - b) + high * b)


def fbm(start, count=4, decay=.55, u=U, v=V):
    out = np.zeros_like(U)
    for i in range(count):
        out += (decay ** i) * field(start * 2**i, u=u, v=v)
    return unit(out)


def periodic(x):
    return x - np.floor(x + .5)


def relief(height):
    # Gradient of the differentiable height field. The overscan is discarded.
    return (np.roll(height, 1, 0) - np.roll(height, -1, 0)) * .57 + \
           (np.roll(height, 1, 1) - np.roll(height, -1, 1)) * .35


def vein(q, width):
    return np.exp(-np.square(q / width))


def oak():
    """Quarter-sawn oak. Straight fibres run left to right, U along the board."""
    slow = field(3, 8)
    broad = field(4, 21)
    path = V + .0057 * slow + .0019 * broad + .0014 * np.sin(TAU * (2*U+V))
    strength = np.zeros_like(U)
    for x, y, length, width in [(.287,.32,.127,.045),(.822,.792,.092,.028)]:
        along = periodic(U-x)
        across = periodic(V-y)
        radius = np.sqrt((along/length)**2 + (across/width)**2)
        path -= across * np.exp(-radius**2 * .75) * .77
        strength += (vein(radius,.245) * 1.6 + vein(radius-.61,.135) * .61 +
                     vein(radius-1.04,.10) * .39)
    # Annual bands alternate dense latewood and softer earlywood. Grain follows
    # the growth lines even as they flow around the two pin knots.
    year = 23 * path + .203 * field(2, 9, U, path)
    growth = vein(periodic(year), .111) + .31 * vein(periodic(year-.17), .057)
    fibre = field(7, 146, U, path)
    lines = field(18, 223, U, path)
    pores = ease((field(34, 174, U, path)-1.24) / 1.13) * (.44 + .85*growth)
    rays = ease((field(16, 70, U, path)-1.35) / .76)
    depth = (10.4*growth + 3.3 * fibre + 1.68 * lines + 2.85 * broad + 2.28*slow +
             14.2 * strength + 22. * pores - 6.7 * rays)
    return depth, np.array([1.3,.1,-1.42]), 241.7


def linen():
    """Warp/weft crossing, gently irregular spacing and occasional thick slubs."""
    u = U + .00119*field(5, 4) + .00041*field(24, 15)
    v = V + .00123*field(5, 6) + .00052*field(12, 27)
    warp_phase = TAU * (68 * u + .082 * field(24, 3))
    fill_phase = TAU * (64 * v + .078 * field(3, 25))
    warp = .5 + .5*np.cos(warp_phase)
    fill = .5 + .5*np.cos(fill_phase)
    over = .5 + .5*np.cos(warp_phase*.5)*np.cos(fill_phase*.5)
    vertical = field(137, 7, u, v)
    horizontal = field(7, 129, u, v)
    light = (over * (warp+.14*vertical) + (1.-over)*(fill+.14*horizontal))
    gap = (1.-warp)*(1.-fill)
    slub = ease((field(92, 11, u, v)-1.4)/1.12) + ease((field(9, 107, u, v)-1.61)/.92)
    depth = -11.8*light + 9.4*gap + 3.75*relief(light) - 5.65*slub + \
            2.32*field(31,5) + 2.07*field(4,28) + 1.65*fbm(12) + 1.25*field(182)
    return depth, np.array([.71,.13,-.94]), 244.


def limestone():
    """Sedimentary clouds, interrupted calcite seams and tiny travertine voids."""
    drift = fbm(3,5,.52)
    s = U + .025*drift
    t = V - U + .067*drift + .013*fbm(8,4)
    beds = field(4, 13, s, t)
    mineral = fbm(7,5,.67,s,t)
    line = fbm(5,5,.50,s,t)
    cracks = (vein(line,.103)*ease(.52+.4*beds) + .4*vein(line+.18,.108))
    pores = ease((field(113, 155, s, V)-1.35) / .89) * (.41 + .63*sat(.7*mineral))
    shell = ease((fbm(44,3,.59)-1.46) / .66)
    sediment = .47*field(22, 85, U, V-.18*drift*.05) + .53*field(81)
    d = 3.11*drift + 2.81*mineral + 1.76*beds + 1.88*sediment
    d += 9.21*cracks + 23.8*pores + 8.31*shell - 7.2*relief(shell + pores)
    return d, np.array([1.38,.26,-1.49]), 243.8


def plaster():
    """Lime wash with overlapping hand-trowel edges and small raised grains."""
    broad = fbm(3,5,.58)
    s = U + .031*broad
    t = V + .015*fbm(4)
    sweep = field(6, 23, s+t, t + .024*field(3, 5))
    ridge = ease(.693*sweep + .38)
    edge = relief(ridge)
    fleck = fbm(43,3,.68)
    aggregate = ease((fleck-.81)*1.34)
    pinholes = ease((field(162)-1.57)*1.4)
    h = .63 * aggregate + .31*fleck + 1.05*ridge
    d = (2.07*broad + 2.31 * fbm(13,4,.59) + .91*sweep + 1.3*fleck +
         3.16*relief(h) + 6.7*edge + 13.5*pinholes + 1.52*field(179))
    return d, np.array([.48,.1,-.65]), 245.6


def glaze():
    """Kiln blooms and faint, discontinuous networks formed in cooling enamel."""
    drift = fbm(4,4,.6)
    s = U + .013 * drift
    t = V + .008 * fbm(6)
    size = 15
    px, py = s*size, t*size
    ix, iy = np.floor(px).astype(np.int32), np.floor(py).astype(np.int32)
    cx, cy = rng.uniform(.09,.91,(2,size,size)).astype(np.float32)
    near = np.full_like(U, 100.)
    next_near = near.copy()
    for j in (-1,0,1):
        for i in (-1,0,1):
            xx, yy = (ix+i)%size, (iy+j)%size
            dx = px - (ix.astype(np.float32)+i + cx[yy,xx])
            dy = py - (iy.astype(np.float32)+j + cy[yy,xx])
            d = dx*dx+dy*dy
            next_near = np.minimum(next_near,np.maximum(near,d))
            near = np.minimum(near,d)
    gap = np.sqrt(next_near)-np.sqrt(near)
    bloom = fbm(8,4,.52,s,t)
    visible = ease(.5 + .57*bloom)
    craze = vein(gap,.051)*visible
    iron = ease((field(102)-1.86)/.77)*(.32+.68*visible)
    pooling = 3.13*drift + 3.42*bloom + 1.53*field(41, 16,s,t)
    depth = pooling + 9.92*craze - 2.26*vein(gap-.081,.048)*visible + 23.2*iron + .84*field(149)
    return depth, np.array([-.93,.18,.84]), 244.1


def tone(depth, tint, mean):
    # Shoulder compression leaves room for pale highlights on a multiply-only material.
    depth -= depth[crop].mean()
    value = mean - depth
    value = np.where(value > mean, mean+(254.-mean)*np.tanh((value-mean)/(254.-mean)), value)
    value += mean-value[crop].mean()
    weight = .79 + .34*np.tanh((mean-value)/12.)
    return np.clip(value[:,:,None]+weight[:,:,None]*tint.astype(np.float32),0,255)


def check(name, texture):
    # Compare overscan computed from independent coordinates one full period apart.
    dx = np.abs(texture[:,:2*P]-texture[:,N:N+2*P])
    dy = np.abs(texture[:2*P]-texture[N:N+2*P])
    # Relief uses neighbours. Discard the outermost undefined derivative.
    delta = max(dx[1:-1,1:-1].max(), dy[1:-1,1:-1].max())
    assert delta < .05, (name,delta)
    tile = np.rint(texture[crop]).astype(np.uint8)
    a = tile.mean(2)
    assert 238 <= a.mean() <= 248
    seams = []
    for direction in (0,1):
        diff = np.abs(a-np.roll(a,1,direction))
        seams.append(np.take(diff,0,axis=direction).mean()/diff.mean())
    assert max(seams) < 1.6
    levels = []
    b = (tile.astype(np.float32)/255.+.055)/1.055
    linear = np.power(b, 2.4)
    for lod in range(6):
        view = np.clip(255.*(1.055 * np.power(linear, 1./2.4)-.055),0,255)
        levels.append(view.mean(axis=2).std())
        h = len(linear)//2
        linear = linear.reshape(h,2,h,2,3).mean((1,3))
    return tile, (f'{name:8s} mean {a.mean():.2f}  p1 {np.percentile(a,1):.1f}  '
                  f'overscan {delta:.4f}  across/inside {seams[1]:.2f} {seams[0]:.2f}  '
                  f'mip SD ' + ' '.join(f'{s:.2f}' for s in levels))


def examples(pixels, color):
    # Linear pigment multiplication for the evaluation board only.
    texture = (pixels.astype(np.float32)/255. + .055)/1.055
    shade = np.array(list(bytes.fromhex(color)), dtype=np.float32)
    result = 255.*(1.055*texture*((shade/255. + .055)/1.055)-.055)
    return Image.fromarray(np.rint(np.clip(result,0,255)).astype(np.uint8))


def main():
    global rng
    rows = [
        ('oak', oak, .8, 'b6723e'),
        ('linen', linen, .65, '368b97'),
        ('lime', limestone, 1.47, 'edd3ab'),
        ('plaster', plaster, 1.60, 'eee5d6'),
        ('glaze', glaze, .60, '337791'),
    ]
    board = Image.new('RGB', (1204,1390), '#f1ede4')
    draw = ImageDraw.Draw(board)
    try:
        title = ImageFont.truetype('segoeuib.ttf', 22)
        small = ImageFont.truetype('segoeui.ttf', 16)
    except OSError:
        title,small=ImageFont.load_default(size=22),ImageFont.load_default(size=16)
    for x,name in [(24,'Coastal atelier'),(184,'Albedo  ·  1:1'),(450,'On pigment  ·  1:1'),(716,'Tiling  ·  2 x 2'),(980,'Mip 1 / 2 / 3')]:
        draw.text((x,17),name,fill='#193645',font=small)
    report=[]
    for j, (key,func,period,base) in enumerate(rows):
        rng=np.random.default_rng(35209+j*337)
        pixels,line=check(key,tone(*func()))
        report.append(line)
        image=Image.fromarray(pixels)
        image.save(ROOT/(key+'.png'), compress_level=7)
        y=55+j*264
        draw.text((24,y+9),key.capitalize(),font=title,fill='#173341')
        draw.text((24,y+43),f'{period:.2f} m',font=small,fill='#556367')
        draw.text((24,y+67),'512 x 512',font=small,fill='#556367')
        pigment=examples(pixels,base)
        board.paste(image.crop((67,42,311,286)),(184,y))
        board.paste(pigment.crop((67,42,311,286)),(450,y))
        patch=pigment.resize((122,122),Image.Resampling.LANCZOS)
        for dx in (0,122):
            for dy in (0,122): board.paste(patch,(716+dx,y+dy))
        # A rolled crop puts both wrapped borders through the centre.
        for i,size in enumerate([256,128,64]):
            mip=Image.fromarray(np.roll(pixels,(256,256),axis=(0,1))).resize((size,size),Image.Resampling.BOX)
            w=min(184,size)
            board.paste(mip.crop(((size-w)//2,max(0,(size-68)//2),(size+w)//2,min(size,(size+68)//2))),(980,y+i*84))
    board.save(ROOT/'preview.png',compress_level=4)
    print('\n'.join(report))
    (ROOT/'verification.txt').write_text('\n'.join(report)+'\n',encoding='utf8')


if __name__=='__main__':
    main()

