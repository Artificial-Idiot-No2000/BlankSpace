import java.io.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.util.*;

class Inspect {
 static String hx(int c){return String.format("%08x",c);}
 static BufferedImage read(String dir,String name) throws Exception {
   return ImageIO.read(new File(dir+"/"+name+".png"));
 }
 static void inspect(String id,BufferedImage img) {
    int w=img.getWidth(),h=img.getHeight(),minX=w,minY=h,maxX=-1,maxY=-1;
    int[] lo={255,255,255,255},hi=new int[4]; int gray=0,partial=0,opaque=0;
    for(int y=0;y<h;y++)for(int x=0;x<w;x++){
       int c=img.getRGB(x,y),a=c>>>24;
       for(int i=0;i<4;i++){
          int p=(c>>>(8*i))&255;
          lo[i]=Math.min(lo[i],p);hi[i]=Math.max(hi[i],p);
       }
       if((c&65535)==((c>>8)&65535))gray++;
       if(a>0 && a<255)partial++;
       if(a>127){minX=Math.min(minX,x);minY=Math.min(minY,y);maxX=Math.max(maxX,x);maxY=Math.max(maxY,y);}
       if(a==255)opaque++;
    }
    System.out.printf("%s %dx%d bbox=%d,%d..%d,%d gray=%d partial=%d opaque=%d BGRA[min,max]=%s %s corners %s %s center %s%n",id,w,h,minX,minY,maxX,maxY,gray,partial,opaque,Arrays.toString(lo),Arrays.toString(hi),hx(img.getRGB(0,0)),hx(img.getRGB(w-1,0)),hx(img.getRGB(w/2,h/2)));
 }
 public static void main(String[] a)throws Exception{
    String root=a.length>0?a[0]:"../studio/app/src/main/res";
    var flat=read(root,"mipmap-xxxhdpi/ic_spatial_launcher");
    inspect("flat",flat);
    BufferedImage[] layers=new BufferedImage[2];
    for(int i=0;i<2;i++){
       var l=layers[i]=read(root,"drawable/icon_3d_layer_"+i);
       var s=read(root,"drawable/icon_3d_sdf_"+i);
       inspect("layer"+i,l);inspect("sdf"+i,s);
       for(int y:new int[]{255,512,775}){
          System.out.print(y+" ");
          int lim=0;
          for(int x=0;x<1024;x++)if((l.getRGB(x,y)>>>24)>127){
            System.out.print("first "+x+" ");
            for(int k:new int[]{-128,-64,-32,-20,-10,-4,-2,-1,0,1,2,4,10,20,32,64,128}){
              if(x+k>=0 && x+k<1024)System.out.print(k+"("+ (l.getRGB(x+k,y)>>>24)+")"+hx(s.getRGB(x+k,y))+" ");
            }break;
          }
          System.out.println();
       }
    }
    for(int swap=0;swap<2;swap++){
       double mae=0;int bad=0;
       for(int y=0;y<1024;y++)for(int x=0;x<1024;x++){
         int v=flat.getRGB(x,y),f=layers[swap].getRGB(x,y),b=layers[1-swap].getRGB(x,y);
         if((v>>>24)<128)continue;
         double alpha=(f>>>24)/255.;
         for(int k=0;k<24;k+=8){
             double err=Math.abs(((v>>k)&255)-alpha*((f>>k)&255)-(1-alpha)*((b>>k)&255));
             mae+=err;if(err>5)bad++;
         }
       }
       System.out.println("front "+swap+" sum absolute error "+(long)mae+" channels>5="+bad);
    }
 }
}
