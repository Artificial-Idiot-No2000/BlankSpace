import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public final class Proof {
    static BufferedImage read(String path)throws Exception{return ImageIO.read(new File(path+".png"));}
    static void draw(Graphics2D g, BufferedImage image,int x,int y,int size){
        g.drawImage(image.getScaledInstance(size,size,Image.SCALE_AREA_AVERAGING),x-size/2,y-size/2,null);
    }
    static void label(Graphics2D g,String str,int x,int y,int size,int rgb){
        g.setColor(new Color(rgb));g.setFont(new Font("SansSerif",Font.PLAIN,size));
        g.drawString(str,x-g.getFontMetrics().stringWidth(str)/2,y);
    }
    static BufferedImage intensity(BufferedImage sdf){
        BufferedImage map=new BufferedImage(1024,1024,BufferedImage.TYPE_INT_RGB);
        for(int i=0;i<1024*1024;i++)map.setRGB(i%1024,i/1024,sdf.getRGB(i%1024,i/1024)|0xff000000);
        return map;
    }
    public static void main(String[] args)throws Exception{
        BufferedImage sheet=new BufferedImage(1320,766,BufferedImage.TYPE_INT_RGB);
        Graphics2D g=sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0x202632));g.fillRect(0,0,1320,766);
        g.setColor(new Color(0xf7f7f6));g.fillRect(0,615,1320,151);
        for(int i=0;i<3;i++){
            char ch=(char)('A'+i);
            int cx=i*440+220;
            String root="candidates/"+ch+"/res/";
            BufferedImage im=read(root+"mipmap-xxxhdpi/ic_spatial_launcher");
            label(g,""+ch,cx,42,22,0xdbe3ee);
            draw(g,im,cx,264,380);
            int x=cx-180;
            for(int n:new int[]{96,64,48,32,24}){
                x+=n/2;
                draw(g,im,x,528,n);
                draw(g,im,x,676,n);
                label(g,n+"",x,602,14,0xbed0e1);
                label(g,n+"",x,749,14,0x566074);
                x+=n/2+24;
            }
        }
        g.dispose();
        ImageIO.write(sheet,"png",new File("candidates.png"));
        for(int i=0;i<3;i++){
            char ch=(char)('A'+i);
            String root="candidates/"+ch+"/res/";
            BufferedImage check=new BufferedImage(1152,650,BufferedImage.TYPE_INT_RGB);
            g=check.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(new Color(0x252b34));g.fillRect(0,0,1152,650);
            BufferedImage back=read(root+"drawable/icon_3d_layer_0"), front=read(root+"drawable/icon_3d_layer_1");
            for(int j=0;j<2;j++){
                int x=144+j*288;
                draw(g,j==0?back:front,x,145,264);
                draw(g,intensity(read(root+"drawable/icon_3d_sdf_"+j)),x,463,264);
                label(g,"Layer "+j,x,302,14,0xffffff);
                label(g,"SDF "+j+"  /  channel",x,622,14,0xffffff);
            }
            draw(g,read(root+"mipmap-xxxhdpi/ic_spatial_launcher"),864,298,524);
            label(g,"Launcher "+ch+"  /  composite",864,622,14,0xffffff);
            g.dispose();
            ImageIO.write(check,"png",new File("candidates/"+ch+"/proof.png"));
        }
    }
}
