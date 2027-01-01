package cn.archipelago;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import static org.lwjgl.glfw.GLFW.*;
import static cn.archipelago.Blueprint.*;
import cn.archipelago.IslandLayout.HarborStyle;

class SurveyScreen extends Screen {
    private static final String[] CULTURES={"莱万特","诺斯","自由港","大宁","萨法尔","南洋","黑湾","莱茵","天驱","泽兰"};
    private final boolean permit;
    private CameraType oldView;
    private Entity previous;
    private ArmorStand eye;
    double cx,cy,cz,zoom=32;
    float yaw,pitch=61;
    private int selected=0,turn,style,start;
    private BlockPos point;
    private Survey survey;
    private Blueprint plan;
    private long next;
    private boolean armed;
    SurveyScreen(CompoundTag t){
        super(Component.literal(t.getString("summary")));permit=t.getBoolean("permit");style=t.getInt("style");
    }
    @Override protected void init(){
        if(eye!=null)return;
        var p=minecraft.player;
        cx=p.getX();cy=p.getY();cz=p.getZ();yaw=p.getYRot();
        previous=minecraft.getCameraEntity();oldView=minecraft.options.getCameraType();
        eye=new ArmorStand(EntityType.ARMOR_STAND,minecraft.level);
        eye.setInvisible(true);eye.setNoGravity(true);
        minecraft.options.setCameraType(CameraType.FIRST_PERSON);
        locate();minecraft.setCameraEntity(eye);
    }
    void locate(){
        double angle=Math.toRadians(yaw),back=zoom/Math.tan(Math.toRadians(pitch));
        eye.moveTo(cx+Math.sin(angle)*back,cy+zoom,cz-Math.cos(angle)*back,yaw,pitch);
        eye.yHeadRot=eye.yHeadRotO=eye.yBodyRot=eye.yBodyRotO=yaw;
    }
    @Override public void removed(){
        if(eye!=null){
            if(minecraft.getCameraEntity()==eye)minecraft.setCameraEntity(previous!=null && previous.isAlive()?previous:minecraft.player);
            minecraft.options.setCameraType(oldView);eye=null;
        }
    }
    @Override public boolean isPauseScreen(){return false;}
    private boolean key(int k){return InputConstants.isKeyDown(minecraft.getWindow().getWindow(),k);}
    double panRadius(){return this instanceof SeaView?148:50;}
    @Override public void tick(){
        var p=minecraft.player;
        if(p==null || !p.isAlive() || p.level()!=eye.level() || minecraft.getCameraEntity()!=eye){onClose();return;}
        double front=(key(GLFW_KEY_W)?1:0)-(key(GLFW_KEY_S)?1:0),side=(key(GLFW_KEY_D)?1:0)-(key(GLFW_KEY_A)?1:0);
        double a=Math.toRadians(yaw),speed=key(GLFW_KEY_LEFT_SHIFT)?1.25:.55;
        cx+=(-front*Math.sin(a)-side*Math.cos(a))*speed;
        cz+=(front*Math.cos(a)-side*Math.sin(a))*speed;
        double radius=panRadius();
        cx=Math.clamp(cx,p.getX()-radius,p.getX()+radius);cz=Math.clamp(cz,p.getZ()-radius,p.getZ()+radius);
        if(key(GLFW_KEY_Q))yaw-=3;if(key(GLFW_KEY_E))yaw+=3;
        // 2.2.0 Stream player position to server ChunkMap during SeaView/SurveyScreen so waypoint ship sailing always loads chunks!
        if(minecraft.getConnection()!=null && (p.tickCount%5==0)){
            minecraft.getConnection().send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.Pos(
                p.getX(),p.getY(),p.getZ(),p.onGround()));
        }
        locate();
    }
    @Override public boolean keyPressed(int key,int scan,int mods){
        if(key==GLFW_KEY_TAB){Controls.send("nav map");return true;}
        if(Controls.PLAN.matches(key,scan)){onClose();return true;}
        if(key==GLFW_KEY_R){turn=(turn+1)%4;armed=false;point=null;return true;}
        if(key==GLFW_KEY_C && minecraft.player.isCreative()){style=(style+1)%10;point=null;armed=false;return true;}
        return super.keyPressed(key,scan,mods);
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=2)return false;
        yaw+=dx*.7f;pitch=Math.clamp(pitch+(float)dy*.45f,45f,78f);locate();return true;
    }
    int visible(){return Math.min(Kind.values().length,Math.max(1,(height-84)/15));}
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(x<95)start=Math.clamp(start-(int)Math.signum(dy),0,Kind.values().length-visible());
        else {zoom=Math.clamp(zoom-dy*3,13,65);locate();}return true;
    }
    private void aim(int x,int y){
        if(armed || x<95 || y<23 || y>height-34)return;
        var cam=minecraft.gameRenderer.getMainCamera();
        Vec3 origin=cam.getPosition();
        Vec3 ray=cam.getNearPlane().getPointOnPlane(2f*x/width-1,1-2f*y/height).normalize();
        var hit=minecraft.level.clip(new ClipContext(origin,origin.add(ray.scale(145)),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,eye));
        if(hit.getType()==HitResult.Type.MISS){point=null;return;}
        var block=hit.getBlockPos();
        long now=minecraft.level.getGameTime();
        if(!block.equals(point) || now>=next){
            next=now+10;point=block;
            plan=Blueprint.of(Kind.values()[selected],HarborStyle.values()[style],turn);
            survey=plan.survey(minecraft.level,point);
        }
    }
    String problem(){
        if(!permit)return "需要建设许可";
        if(point==null)return "移动鼠标选择地块";
        if(point.distSqr(minecraft.player.blockPosition())>78*78)return "超出施工范围";
        return survey.issue();
    }
    @Override public boolean mouseClicked(double x,double y,int button){
        if(y<22 && x>=width-92){Controls.send(x<width-46?"nav yard":"nav map");return true;}
        if(button==1){armed=false;point=null;return true;}
        if(button!=0)return false;
        if(x<95){
            int i=(int)((y-49)/15);
            if(y>=49 && i<visible()){selected=start+i;point=null;armed=false;}
            return true;
        }
        if(y<23 || y>height-34)return true;
        aim((int)x,(int)y);
        if(!problem().isEmpty())return true;
        if(!armed){armed=true;return true;}
        Controls.send("build "+selected+" "+style+" "+turn+" "+point.getX()+" "+point.getY()+" "+point.getZ());
        armed=false;point=null;return true;
    }
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        if(eye==null)return;
        aim(x,y);start=Math.clamp(start,0,Kind.values().length-visible());
        g.fill(0,0,width,22,0xf0152b37);
        String heading="建设  /  "+title.getString()+"    ·    "+CULTURES[style]+"建筑";
        g.drawString(font,font.plainSubstrByWidth(heading,width-106),9,7,0xffffdc91,false);
        g.fill(width-93,2,width-2,21,0xff31545c);
        g.drawCenteredString(font,font.plainSubstrByWidth("船坞",40),width-69,7,0xffffdd95);
        g.drawCenteredString(font,font.plainSubstrByWidth("舰队",38),width-24,7,0xffffdd95);
        g.fill(5,28,92,51+15*visible(),0xeb112937);
        g.drawString(font,font.plainSubstrByWidth("建筑  ·  滚轮翻页",75),11,34,0xff9ed8cd,false);
        for(int i=0;i<visible();i++){
            var k=Kind.values()[start+i];int v=49+15*i;
            if(start+i==selected)g.fill(7,v,90,v+14,0xff376272);
            g.drawString(font,font.plainSubstrByWidth(k.title,39),12,v+3,0xfff2eddd,false);
            g.drawString(font,font.plainSubstrByWidth(k.timber+"/"+k.stone,32),54,v+3,0xffe9bf80,false);
        }
        String issue=problem();
        String status=!issue.isEmpty()?issue:armed?"再次左键确认施工，右键取消":survey.extra()>0?"需垫高地基，额外圆石 "+survey.extra()*2:"地块可用，左键锁定";
        g.fill(0,height-34,width,height,0xf0152b37);
        g.drawString(font,font.plainSubstrByWidth(Kind.values()[selected].title+"  ·  "+status,width-18),
            9,height-29,issue.isEmpty()?0xffabe0b0:0xffffa785,false);
        String keys="原木/圆石   WASD 平移   Q/E 转向   R 旋转"+(minecraft.player.isCreative()?"   C 换风格":"")+"   "+Controls.keyTag(Controls.PLAN)+" 退出";
        g.drawString(font,font.plainSubstrByWidth(keys,width-18),9,height-14,0xffcee0e1,false);
    }
    static void preview(RenderLevelStageEvent e){
        var mc=Minecraft.getInstance();
        if(e.getStage()==RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS && mc.screen instanceof SeaView sea){sea.previewShip(e);return;}
        if(e.getStage()!=RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS ||
            !(mc.screen instanceof SurveyScreen v) || v.point==null || v.plan==null)return;
        var stack=e.getPoseStack();var camera=e.getCamera().getPosition();
        var source=mc.renderBuffers().bufferSource();var type=RenderType.debugFilledBox();
        var buffer=source.getBuffer(type);
        stack.pushPose();
        stack.translate(v.point.getX()-camera.x,(v.survey.valid()?v.survey.y():v.point.getY()+1)-camera.y,v.point.getZ()-camera.z);
        boolean bad=!v.problem().isEmpty();
        float red=bad||v.survey.extra()>0?1f:.19f,green=bad?.22f:.92f;
        for(var c:v.plan.blocks){
            var b=c.delta();int x=b.getX(),y=b.getY(),z=b.getZ();
            LevelRenderer.addChainedFilledBoxVertices(stack,buffer,x+.025,y+.025,z+.025,x+.975,y+.975,z+.975,
                red,green,.45f,v.armed?.5f:.29f);
        }
        stack.popPose();source.endBatch(type);
    }
}
