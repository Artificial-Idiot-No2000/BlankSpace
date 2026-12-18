import java.awt.image.BufferedImage;
import java.io.File;
import java.io.FileInputStream;
import java.util.Locale;
import javax.imageio.ImageIO;
import static java.lang.Math.*;

/** Check files on disk rather than the working buffers used for drawing. */
final class Audit {
    static final int N=1024;
    static void require(boolean valid,String message){
        if(!valid)throw new AssertionError(message);
    }
    static BufferedImage png(String path)throws Exception{
        File file=new File(path+".png");
        try(FileInputStream input=new FileInputStream(file)){
            byte[] head=input.readNBytes(29);
            require(head[24]==8 && head[25]==6,"expected RGBA8 "+file);
        }
        BufferedImage im=ImageIO.read(file);
        require(im.getWidth()==N && im.getHeight()==N,"size "+file);
        return im;
    }
    static void check(String root,boolean template)throws Exception{
        System.out.println(root);
        BufferedImage flat=png(root+"/mipmap-xxxhdpi/ic_spatial_launcher");
        BufferedImage[] layer=new BufferedImage[2];
        for(int k=0;k<2;k++){
            BufferedImage im=layer[k]=png(root+"/drawable/icon_3d_layer_"+k);
            BufferedImage sdf=png(root+"/drawable/icon_3d_sdf_"+k);
            int x0=N,y0=N,x1=0,y1=0,area=0,ramp=0,full=0;
            double maxR=0,err=0;
            double[] d=Distance.field(im,192);
            for(int y=0;y<N;y++)for(int x=0;x<N;x++){
                int a=im.getRGB(x,y)>>>24,s=sdf.getRGB(x,y),v=s&255;
                require(s==v*0x01010101,"mismatched SDF channels");
                require(a>0 || v==0,"distance in clear area");
                if(a>=128){
                    x0=min(x,x0);y0=min(y,y0);x1=max(x,x1);y1=max(y,y1);
                    area++;
                    maxR=max(maxR,hypot(x+.5-512,y+.5-512));
                }
                if(v==255)full++;
                if(v>0 && v<255){
                    ramp++;
                    double estimate=a>=192?8*d[y*N+x]-.35:8*(a/255.-.4);
                    err+=pow(estimate-v,2);
                }
                if(!template){
                    if(d[y*N+x]>32)require(v==255,"not saturated");
                    if(v>0)require(a>=128,"nonzero outside silhouette");
                }
            }
            if(!template && k==1)require(maxR<=355,"foreground exceeds measured template envelope: "+maxR);
            require(ramp>30000 && full>60000,"empty distance field");
            System.out.printf("  layer%d bbox[%d,%d..%d,%d], r=%.2f, area=%d, ramp=%d, full=%d, ramp RMS %.3f%n",k,x0,y0,x1,y1,maxR,area,ramp,full,sqrt(err/ramp));
        }
        int maxDelta=0;
        for(int y=0;y<N;y++)for(int x=0;x<N;x++){
            int b=layer[0].getRGB(x,y),f=layer[1].getRGB(x,y),c=flat.getRGB(x,y);
            require((b>>>24)==(c>>>24),"launcher alpha");
            require((f>>>24)==0 || (b>>>24)==255,"foreground outside circle");
            if((b>>>24)==0)continue;
            for(int j=0;j<24;j+=8){
                int a=f>>>24;
                int expected=(a*((f>>>j)&255)+(255-a)*((b>>>j)&255)+127)/255;
                maxDelta=max(maxDelta,abs(expected-((c>>>j)&255)));
            }
        }
        require(maxDelta<=(template?5:0),"foreground over background");
        System.out.println("  RGBA8, 1024 square, foreground-over-background max channel delta "+maxDelta);
    }
    public static void main(String[] args)throws Exception{
        Locale.setDefault(Locale.ROOT);
        if(args.length>0)check(args[0],true);
        for(char c='A';c<='C';c++)check("candidates/"+c+"/res",false);
    }
}
