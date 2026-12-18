import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Original launcher artwork. Coordinates are in the 1024 px output frame.
 * No input artwork or platform graphics needed. Runs with JDK 17.
 */
public final class StudioIcon {
    static final int N=1024, AA=3, W=N*AA;
    static final int[] samples=new int[W*W];

    static double sat(double t) {return min(1,max(0,t));}
    static double sq(double v) {return v*v;}
    static double smooth(double t) {t=sat(t);return t*t*(3-2*t);}
    static double smooth(double a,double b,double x) {return smooth((x-a)/(b-a));}
    static double bump(double x, double w) {return exp(-sq(x/w));}
    static int clamp(double v){return (int)min(255,max(0,v+.5));}
    static int rgb(double r,double g,double b){return 0xff000000|(clamp(r)<<16)|(clamp(g)<<8)|clamp(b);}
    static int red(int c){return c>>16&255;}
    static int green(int c){return c>>8&255;}
    static int blue(int c){return c&255;}
    static int mix(int a,int b,double t){
        t=sat(t);
        return rgb(red(a)*(1-t)+red(b)*t,green(a)*(1-t)+green(b)*t,blue(a)*(1-t)+blue(b)*t);
    }
    static int scale(int c,double k){return rgb(red(c)*k,green(c)*k,blue(c)*k);}
    static int ramp(double t, double[] stops, int[] colors){
        for(int i=1;i<stops.length;i++)
            if(t<=stops[i])return mix(colors[i-1],colors[i],(t-stops[i-1])/(stops[i]-stops[i-1]));
        return colors[colors.length-1]|0xff000000;
    }

    // Profile of a shallow ceramic dish. The light comes from above and to the left.
    // A softly filleted three-way joint describes an open room behind the paint.
    static int room(int variant,double x,double y,double r) {
        double light=(-.45*x-.89*y)/512;
        double xCorner=x+(variant==1?40:0);
        double horizon=(variant==2?62:45);
        double wall=y-horizon-(sqrt(sq(xCorner)+sq(29))-29)*.43;
        double side=smooth(-13,14,xCorner);
        double shadow=exp(-abs(xCorner)/85);
        int a=mix(0xc9dcf0,0x8ca8c8,(y+332)/600);
        int b=mix(0xfffdf5,0xdfe7f2,(y+410)/650);
        if(variant==1){
            a=mix(0xe0edf8,0x91a6c5,(y+430)/750);
            b=mix(0xfffbf4,0xe6e8eb,(y+340)/650);
        }
        int c=mix(a,b,side);
        c=mix(c,0xe3f1fc,.25*bump(wall+208,128)*bump(xCorner+239,185));
        c=scale(c,1-.065*shadow-.175*exp(-abs(wall)/28));
        c=mix(c,0xffffff,.25*bump(xCorner+17,32)*smooth(100,-250,y));
        int floor=mix(0xd3dce7,0xfffdf7,smooth(-40,175,wall));
        floor=mix(floor,0xecf1f7,.75*smooth(300,505,y));
        c=mix(c,floor,smooth(-6,9,wall));
        c=mix(c,0xffffff,.38*bump(wall-25,20)*sat(abs(x)/320));
        double e=512-r;
        double lip=variant==1?20:31;
        if(e<lip+155){
            int rim=mix(0xa2b1c7,0xfffef8,.54+light*.52);
            rim=mix(rim,0xffffff,.62*bump(e-10,9));
            rim=scale(rim,.87+.13*smooth(0,7,e));
            c=mix(c,0x5e7494,(.12+.085*light)*bump(e-lip,63));
            c=mix(c,0x596e87,(.23+.14*light)*bump(e-lip,11));
            c=mix(rim,c,smooth(lip-8,lip+2,e));
            c=mix(c,0xffffff,(.56+.24*light)*bump(e-lip+9,4));
        }
        return c;
    }

    static BufferedImage ceramic(int variant,BufferedImage mark){
        BufferedImage image=new BufferedImage(N,N,BufferedImage.TYPE_INT_ARGB);
        float[] near=blurred(mark,8),far=blurred(mark,31);
        for(int y=0;y<N;y++)for(int x=0;x<N;x++){
            double u=x+.5-512,v=y+.5-512,r=sqrt(u*u+v*v);
            if(r>=513)continue;
            int alpha=255;
            if(r>511){
                int count=0;
                for(int j=0;j<4;j++)for(int i=0;i<4;i++)
                    if(sq(x-512+(i+.5)*.25)+sq(y-512+(j+.5)*.25)<=512*512)count++;
                if(count==0)continue;
                alpha=(count*255+8)/16;
            }
            int c=room(variant,u,v,r);
            if(x>=14 && y>=43){
                double a=near[(y-15)*N+x-5], b=far[(y-43)*N+x-14];
                c=mix(c,0x153253,.115*a+.19*b);
                c=mix(c,mix(0x0878ff,0xff9120,smooth(311,702,x+.65*(y-512))),.13*b);
            }
            image.setRGB(x,y,alpha<<24|(c&0xffffff));
        }
        return image;
    }

    static float[] blurred(BufferedImage mark,int radius){
        float[] p=new float[N*N], q=new float[p.length];
        for(int i=0;i<p.length;i++)p[i]=(mark.getRGB(i%N,i/N)>>>24)/255f;
        for(int pass=0;pass<3;pass++)for(int axis=0;axis<2;axis++){
            int step=axis==0?1:N;
            for(int row=0;row<N;row++){
                int j=axis==0?row*N:row;
                double sum=0;
                for(int i=-radius;i<N;i++){
                    if(i+radius<N)sum+=p[j+(i+radius)*step];
                    if(i>radius)sum-=p[j+(i-radius-1)*step];
                    if(i>=0)q[j+i*step]=(float)(sum/(radius*2+1));
                }
            }
            float[] swap=p;p=q;q=swap;
        }
        return p;
    }

    // A ribbon is a succession of paired cubic rails. Sampling across the two
    // rails gives a controllable twist, changing width and a continuous paint flow.
    record Rail(double x0,double y0,double x1,double y1,double x2,double y2,double x3,double y3) {
        static double bez(double a,double b,double c,double d,double t){
            double s=1-t;return a*s*s*s+3*b*s*s*t+3*c*s*t*t+d*t*t*t;
        }
        double x(double t){return bez(x0,x1,x2,x3,t);}
        double y(double t){return bez(y0,y1,y2,y3,t);}
    }
    record Patch(double start,double end,Rail top,Rail base){}
    static Patch[] gesture(int v) {
        if(v==0)return new Patch[]{
            new Patch(0,.39,
                new Rail(205,602,223,455,325,309,437,335),
                new Rail(205,602,184,734,313,793,425,595)),
            new Patch(.39,.67,
                new Rail(437,335,548,360,565,502,649,443),
                new Rail(425,595,508,453,531,790,705,544)),
            new Patch(.67,1,
                new Rail(649,443,727,388,754,308,781,286),
                new Rail(705,544,759,468,780,356,781,286))
        };
        if(v==1)return new Patch[]{
            new Patch(0,.36,
                new Rail(202,633,82,540,304,257,512,221),
                new Rail(202,633,295,718,390,478,538,421)),
            new Patch(.36,.61,
                new Rail(512,221,721,185,888,324,782,477),
                new Rail(538,421,622,389,681,341,660,403)),
            new Patch(.61,1,
                new Rail(782,477,669,641,460,813,284,778),
                new Rail(660,403,618,534,332,545,284,778))
        };
        return new Patch[]{
            new Patch(0,.47,
                new Rail(184,559,180,411,355,456,500,435),
                new Rail(184,559,191,780,384,801,585,622)),
            new Patch(.47,1,
                new Rail(500,435,654,413,736,298,781,286),
                new Rail(585,622,704,512,769,399,781,286))
        };
    }

    static final double[] TIMES={0,.14,.31,.45,.54,.60,.68,.84,1};
    static final int[] DYES={0x0622a2,0x0551df,0x008ff4,0x0ecbec,0x70dfcd,0xffdf68,0xffb110,0xff6904,0xff4406};
    static int dye(double t,double s,double slope) {
        double travel=t+.06*(.5-s)*sin(t*PI)+.007*sin(29*s+4*t)*sin(t*PI);
        int base=ramp(travel,TIMES,DYES);
        double pigment=s+.018*sin(12*t+3*s);
        double rim=smooth(.6,1,s);
        double light=1.05-.09*s-.245*rim+.035*slope-.135*bump(s,.038);
        light+=.035*cos(33*pigment+2*t)+.018*cos(92*pigment+8*t);
        int c=scale(base,light);
        c=mix(c,mix(0x020f72,0xaa2600,smooth(.42,.70,t)),.4*rim);
        double shine=.245*bump(pigment-.18,.12)+.42*bump(pigment-.09,.026);
        shine+=.22*bump(pigment-.52,.028)*bump(t-.36,.2);
        shine+=.21*bump(pigment-.82,.016)*bump(t-.73,.26);
        shine+=.20*bump(s-.95,.027);
        shine+=.56*bump(pigment-.106,.024)*bump(t-.26,.13);
        shine+=.72*bump(s-.065-.035*cos(21*t),.030)*bump(t-.085,.047);
        shine+=.48*bump(pigment-.82,.024)*bump(t-.065,.033);
        shine+=.72*bump(pigment-.090,.017)*bump(t-.848,.056);
        shine+=.38*bump(pigment-.14,.02)*bump(t-.79,.13);
        c=mix(c,0xfffdf0,shine);
        return c;
    }
    record Point(double x, double y,int rgb){}
    static void paint(Patch[] path,boolean under){
        int across=under?2:84;
        Point[] prev=new Point[across+1],next=new Point[across+1];
        for(Patch p:path){
            for(int i=0;i<=192;i++){
                double u=i/192.,t=p.start+(p.end-p.start)*u;
                double x1=p.top.x(u),x2=p.base.x(u),y1=p.top.y(u),y2=p.base.y(u);
                double thick=under?12*pow(sin(t*PI),.65):0;
                for(int j=0;j<=across;j++){
                    double s=(double)j/across;
                    int color=under?scale(dye(t,.77,0),.8):dye(t,s,(x2-x1)/200);
                    next[j]=new Point((x1+(x2-x1)*s+thick*.22)*AA,(y1+(y2-y1)*s+thick)*AA,color);
                    if(j>0 && i>0){
                        triangle(prev[j-1],prev[j],next[j-1]);
                        triangle(prev[j],next[j],next[j-1]);
                    }
                }
                Point[] tmp=prev;prev=next;next=tmp;
            }
        }
    }
    static void triangle(Point a,Point b,Point c){
        double dx=b.x-a.x,dy=b.y-a.y,ex=c.x-a.x,ey=c.y-a.y,det=dx*ey-dy*ex;
        if(abs(det)<1e-8)return;
        int left=(int)min(a.x,min(b.x,c.x)),right=(int)max(a.x,max(b.x,c.x));
        int top=(int)min(a.y,min(b.y,c.y)),bottom=(int)max(a.y,max(b.y,c.y));
        for(int y=top;y<=bottom;y++)for(int x=left;x<=right;x++){
            double s=(x+.5-a.x)/det,t=(y+.5-a.y)/det;
            double v=s*ey-t*ex,w=t*dx-s*dy,u=1-v-w;
            if(min(u,min(v,w))< -1e-7)continue;
            samples[y*W+x]=rgb(u*red(a.rgb)+v*red(b.rgb)+w*red(c.rgb),
                u*green(a.rgb)+v*green(b.rgb)+w*green(c.rgb),u*blue(a.rgb)+v*blue(b.rgb)+w*blue(c.rgb));
        }
    }

    static void pearl(int cx,int cy,int radius){
        for(int y=(cy-radius)*AA;y<(cy+radius)*AA;y++)for(int x=(cx-radius)*AA;x<(cx+radius)*AA;x++){
            double u=((x+.5)/AA-cx)/radius,v=((y+.5)/AA-cy)/radius;
            if(u*u+v*v>=1)continue;
            double z=sqrt(1-u*u-v*v);
            int c=mix(0x0029ab,0x24deff,.41-.48*v-.22*u+.13*z);
            c=mix(c,0x030e6b,.46*bump(z-.22,.31));
            c=mix(c,0x96efff,.58*bump(z-.34,.12)*smooth(-.3,1,v));
            c=mix(c,0xffffff,.94*bump(u+.37,.265)*bump(v+.43,.16));
            samples[y*W+x]=c;
        }
    }
    static BufferedImage pigment(int variant) {
        java.util.Arrays.fill(samples,0);
        Patch[] path=gesture(variant);
        paint(path,true);
        paint(path,false);
        if(variant==2)pearl(356,310,75);
        BufferedImage image=new BufferedImage(N,N,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<N;y++)for(int x=0;x<N;x++){
            int n=0,r=0,g=0,b=0;
            for(int i=0;i<AA;i++)for(int j=0;j<AA;j++){
                int c=samples[(y*AA+i)*W+x*AA+j];
                if(c!=0){r+=red(c);g+=green(c);b+=blue(c);n++;}
            }
            if(n>0)image.setRGB(x,y,((255*n+AA*AA/2)/(AA*AA))<<24|(rgb((double)r/n,(double)g/n,(double)b/n)&0xffffff));
        }
        return image;
    }
    static BufferedImage compose(BufferedImage base,BufferedImage mark) {
        BufferedImage result=new BufferedImage(N,N,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<N;y++)for(int x=0;x<N;x++){
            int b=base.getRGB(x,y),f=mark.getRGB(x,y);
            if((f>>>24)>0 && (b>>>24)!=255)throw new AssertionError("mark outside dish");
            result.setRGB(x,y,(f>>>24)==0?b:mix(b,f,(f>>>24)/255.));
        }
        return result;
    }
    // Fitted against both stock icon pairs: alpha < 192 is the nearest-edge
    // seed, the interior grows by about 8 byte values per pixel. A small
    // fractional foot covers partial pixels at the silhouette. RGBA all equal.
    static BufferedImage distance(BufferedImage layer){
        BufferedImage result=new BufferedImage(N,N,BufferedImage.TYPE_INT_ARGB);
        double[] d=Distance.field(layer,192);
        for(int i=0;i<d.length;i++){
            int a=layer.getRGB(i%N,i/N)>>>24;
            int v=a>=192?clamp(8*d[i]-.35):(a>=128?clamp(8*(a/255.-.4)):0);
            result.setRGB(i%N,i/N,v*0x01010101);
        }
        return result;
    }
    static void save(BufferedImage im,String path)throws IOException{
        File out=new File(path+".png");
        out.getParentFile().mkdirs();
        if(!ImageIO.write(im,"png",out))throw new IOException(path);
    }
    public static void main(String[] args)throws Exception{
        String root="candidates";
        for(int i=0;i<3;i++){
            String target=root+"/"+(char)('A'+i)+"/res/";
            BufferedImage mark=pigment(i),base=ceramic(i,mark);
            save(base,target+"drawable/icon_3d_layer_0");
            save(mark,target+"drawable/icon_3d_layer_1");
            save(compose(base,mark),target+"mipmap-xxxhdpi/ic_spatial_launcher");
            save(distance(base),target+"drawable/icon_3d_sdf_0");
            save(distance(mark),target+"drawable/icon_3d_sdf_1");
            System.out.println("Rendered "+target);
        }
    }
}
