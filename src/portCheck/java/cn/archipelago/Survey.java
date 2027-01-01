package cn.archipelago;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;

/** Founding waters and actual exposed land sampled at eight blocks per pixel. */
final class Survey {
    static final int[] colors={0xc25645,0x5077b0,0xb39851,0x27887e,0xc5893e,
        0x499955,0xb39851,0x99553e,0xb39851,0x5a95a1};
    static final int N=968;
    static void text(Graphics2D g,String s,int x,int y,int size,int color){
        g.setFont(new Font("Microsoft YaHei",Font.BOLD,size));g.setColor(new Color(color));g.drawString(s,x,y);
    }
    static void maps()throws IOException{
        var sheet=new BufferedImage(2056,1216,1);
        var g=sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0x0d2433));g.fillRect(0,0,2056,1216);
        text(g,"七国海图    /    两次开局",44,59,36,0xf5deae);
        text(g,"ARCHIPELAGO    0.4.1     ·     北 ↑     每格 800 方块",1415,56,23,0xc5dee1);
        for(int j=0;j<2;j++){
            int seed=j==0?42:712,left=40+j*1008,top=128;
            var chart=WorldChart.of(seed);
            text(g,"种子 "+seed+"     /     "+chart.capitals.getFirst().name()+" 出生     ·     "+chart.towns.size()+" 座附属港",left,105,23,0xf4f1dd);
            var sea=new BufferedImage(N,N,1);
            int[][] domain=new int[N][N];
            for(int i=0;i<N;i++)for(int k=0;k<N;k++) {
                int x=8*(i-N/2),z=8*(k-N/2);
                var nation=chart.territory(x,z);
                int n=nation==null?-1:nation.flag().ordinal();
                domain[i][k]=n;
                int base=n<0?0x163447:colors[n];
                int h=SeaTerrain.surface(x,z,seed);
                boolean edge=i>0&&domain[i-1][k]!=n || k>0&&domain[i][k-1]!=n;
                int rgb=h>=64?0xeacb8d:h>=60?0x86bab1:edge?0x9ebbc4:mix(base,0x0c293c,.47);
                if((k-N/2)%100==0 || (i-N/2)%100==0)rgb=mix(rgb,0xffffff,.90);
                sea.setRGB(i,k,rgb);
            }
            g.drawImage(sea,left,top,null);
            for(var t:chart.towns){
                int x=left+N/2+t.x()/8,y=top+N/2+t.z()/8;
                g.setColor(Color.WHITE);g.fillRect(x-4,y-4,9,9);
                g.setColor(new Color(0x0d2433));g.drawRect(x-4,y-4,9,9);
            }
            for(var t:chart.resources){
                int x=left+N/2+t.x()/8,y=top+N/2+t.z()/8;
                g.setColor(new Color(0xffc95f));g.fillOval(x-6,y-6,13,13);
                g.setColor(new Color(0x102533));g.drawOval(x-6,y-6,13,13);
            }
            for(var c:chart.capitals){
                int x=left+N/2+c.x()/8,y=top+N/2+c.z()/8;
                g.setColor(new Color(0x0d2433));int w=c.name().length()*21+16;
                g.fillRoundRect(x-w/2,y-51,w,32,8,8);
                text(g,c.name(),x-w/2+8,y-27,20,c.founder().free()?0xffd479:0xffffff);
                g.setColor(new Color(0x0b2233));g.fillOval(x-10,y-10,20,20);
                g.setColor(new Color(c.founder().free()?0xffd479:0xffffff));g.fillOval(x-6,y-6,12,12);
            }
        }
        text(g,"色块为建国时的势力范围，深蓝为公海。白字标出七国主城，金字标出三座城邦。",43,1143,22,0xe3eced);
        text(g,"浅沙色为陆地。白方块标出附属港，金色圆点标出航图收录的十五座功能岛。",43,1181,22,0xb5d4d6);
        g.dispose();ImageIO.write(sheet,"png",new File("Charts-0.4.1.png"));
    }
    static int mix(int a,int b,double t){
        int rgb=0;for(int i=0;i<24;i+=8)rgb|=(int)(((a>>i)&255)*t+((b>>i)&255)*(1-t))<<i;
        return rgb;
    }
    static void ports()throws IOException{
        var sheet=new BufferedImage(2650,1230,1);var g=sheet.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xf4f0e6));g.fillRect(0,0,2650,1230);
        text(g,"十港城防图     /     种子 42",38,68,42,0x123249);
        text(g,"实际方块俯视图    ·    北 ↑    ·    各港比例一致    /    0.4.1",1855,63,24,0x135953);
        var chart=WorldChart.of(42);
        int i=0;
        for(int index:new int[]{0,1,3,4,5,7,9,2,6,8}){
            var c=chart.capitals.stream().filter(s->s.style().ordinal()==index).findFirst().get();
            int x=34+519*(i%5),y=104+544*(i/5);
            text(g,c.name(),x,y+32,29,0x123249);
            text(g,c.founder().free()?"混乱中立城邦":c.culture().name+"文化",x+295,y+31,22,0x135953);
            var plan=ImageIO.read(new File("capital-"+c.style().getSerializedName()+".png"));
            var transform=g.getTransform();
            g.translate(x+250,y+268);
            g.rotate(c.turn()*Math.PI/2);
            g.drawImage(plan,-220,-220,440,440,null);
            g.setTransform(transform);
            text(g,"登陆点   "+c.dockX()+"  /  66  /  "+c.landing(),x,y+522,21,0x21475b);i++;
        }
        g.dispose();ImageIO.write(sheet,"png",new File("Ports-0.4.1.png"));
    }
}
