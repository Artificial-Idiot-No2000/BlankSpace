import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Locale;

/** Euclidean distance inside the silhouette. Scan the nearest transparent row sample
 * in each column and take the lower envelope of the squared-distance parabolas. */
final class Distance {
    static double[] field(BufferedImage im, int threshold) {
        int w=im.getWidth(), h=im.getHeight();
        double[] field=new double[w*h];
        for(int x=0;x<w;x++) {
            double d=1e6;
            for(int y=0;y<h;y++){
                d=(im.getRGB(x,y)>>>24)<threshold ? 0 : d+1;
                field[y*w+x]=d*d;
            }
            d=1e6;
            for(int y=h-1;y>=0;y--){
                d=(im.getRGB(x,y)>>>24)<threshold ? 0 : d+1;
                field[y*w+x]=Math.min(field[y*w+x],d*d);
            }
        }
        int[] sites=new int[w];
        double[] starts=new double[w+1], costs=new double[w];
        for(int y=0;y<h;y++){
            int off=y*w;
            System.arraycopy(field,off,costs,0,w);
            int k=0;
            starts[0]=-Double.MAX_VALUE;
            starts[1]=Double.MAX_VALUE;
            sites[0]=0;
            for(int q=1;q<w;q++) {
                double s;
                do {
                    int p=sites[k];
                    s=((costs[q]-costs[p])+(q*q-p*p))/(2.0*(q-p));
                    if(s>starts[k])break;
                    k--;
                } while(k>=0);
                sites[++k]=q;
                starts[k]=s;
                starts[k+1]=Double.MAX_VALUE;
            }
            k=0;
            for(int x=0;x<w;x++){
                while(starts[k+1]<x)k++;
                int dx=x-sites[k];
                field[off+x]=Math.sqrt(costs[sites[k]]+dx*dx);
            }
        }
        return field;
    }

    public static void main(String[] args)throws Exception {
        Locale.setDefault(Locale.ROOT);
        String res=args.length>0 ? args[0] : "../studio/app/src/main/res";
        for(int layer=0;layer<2;layer++) {
            BufferedImage im=ImageIO.read(new File(res+"/drawable/icon_3d_layer_"+layer+".png"));
            BufferedImage ref=ImageIO.read(new File(res+"/drawable/icon_3d_sdf_"+layer+".png"));
            if(layer==0) {
                for(int y=475;y<=512;y+=2)System.out.print(y+":"+(im.getRGB(0,y)>>>24)+"/"+(ref.getRGB(0,y)&255)+" ");
                System.out.println();
            }
            for(int threshold:new int[]{1,32,64,96,128,160,192,224,255}){
                double[] d=field(im,threshold);
                double sx=0,sy=0,xx=0,xy=0,yy=0,n=0;
                for(int i=0;i<d.length;i++){
                    double x=d[i],v=ref.getRGB(i%1024,i/1024)&255;
                    if(v==0 || v==255 || x>36)continue;
                    sx+=x;sy+=v;xx+=x*x;xy+=x*v;yy+=v*v;n++;
                }
                double scale=(xy-sx*sy/n)/(xx-sx*sx/n), bias=(sy-scale*sx)/n;
                double err=Math.sqrt((yy-scale*xy-bias*sy)/n);
                System.out.printf("%d threshold %d v=%.4f*d%+.3f RMS=%.3f%n",layer,threshold,scale,bias,err);
            }
        }
    }
}
