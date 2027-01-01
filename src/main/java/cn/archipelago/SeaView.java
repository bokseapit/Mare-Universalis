package cn.archipelago;
import com.mojang.math.Axis;
import java.util.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import static org.lwjgl.glfw.GLFW.*;

final class SeaView extends SurveyScreen {
    ListTag ships;
    final Set<Integer> blueprints=new HashSet<>();
    WorldChart.WaterZone yardZone,berthZone;
    boolean focusedYard;
    final Set<Integer> chosen=new LinkedHashSet<>();
    final Map<Integer,List<Integer>> groups=new HashMap<>();
    final int[] parts={1,0,0,0,0,0};
    final boolean yard,pattern;
    boolean launch=true,lock,copy,factionTab=false,paySilver=false;
    int dockWood,dockIron,dockCloth,playerSilver;
    double dockMult=1.0;
    String dockPort="港口船坞";
    int form,time,scroll,shipTurn=0;
    int ax=-1,ay=-1;
    double mx,mz;
    boolean marked;
    String status="";
    BlockPos at;
    Slipway design;
    List<BlockPos> preview=List.of();
    static final int PANEL=128;
    static final int INK=0xec102631,BRASS=0xfff8cb7a,WHITE=0xffe7f2ee,TEAL=0xff79e3ce;
    SeaView(CompoundTag t){
        super(t);yard=t.getString("nav").equals("yard");pattern=t.getBoolean("pattern");
        update(t);rebuild();zoom=yard?46:52;pitch=72;
    }
    void update(CompoundTag t){
        ships=t.getList("boats",10);
        blueprints.clear();
        for(int type:t.getIntArray("blueprints"))blueprints.add(type);
        yardZone=zone(t,"yard");berthZone=zone(t,"berth");
        dockWood=t.getInt("dockWood");dockIron=t.getInt("dockIron");dockCloth=t.getInt("dockCloth");
        dockMult=t.contains("dockMult")?t.getDouble("dockMult"):1.0;
        dockPort=t.contains("dockPort")?t.getString("dockPort"):"港口船坞";
        playerSilver=t.getInt("playerSilver");
    }
    private boolean blueprintReady(){
        return minecraft.player.isCreative() || !ShipBlueprints.requiresBlueprint(parts[0]) || blueprints.contains(parts[0]);
    }
    private static WorldChart.WaterZone zone(CompoundTag t,String key){
        int r=t.getInt(key+"R");
        return r>0?new WorldChart.WaterZone(t.getInt(key+"X"),t.getInt(key+"Z"),r):null;
    }
    @Override double panRadius(){
        if(!focusedYard || yardZone==null)return super.panRadius();
        var p=minecraft.player;
        return Math.max(super.panRadius(),Math.max(Math.abs(yardZone.x()-p.getX()),Math.abs(yardZone.z()-p.getZ()))+yardZone.radius());
    }
    void rebuild(){
        design=new Slipway(parts[0],parts[1],parts[2],parts[3],parts[4],parts[5],shipTurn);at=null;lock=false;status="";
        if(design.cells.size()<=1800)preview=List.copyOf(design.cells.keySet());
        else{
            var shell=new ArrayList<BlockPos>();
            for(var e:design.cells.entrySet()){
                var p=e.getKey();var st=e.getValue();
                if(st.is(Rig.HELM.get())||st.is(Rig.GUN.get())||st.is(Rig.KEEL.get())){shell.add(p);continue;}
                if(((p.getX()+p.getY()+p.getZ())&1)!=0)continue;
                for(var d:Direction.values())if(!design.cells.containsKey(p.relative(d))){shell.add(p);break;}
            }
            preview=List.copyOf(shell);
        }
    }
    void switchTab(boolean faction){
        factionTab=faction;
        if(faction && parts[0]<6)parts[0]=6;
        else if(!faction && parts[0]>=6){parts[0]=1;parts[3]=0;}
        copy=false;rebuild();
    }
    void cycle(int k,int step){
        if(!factionTab){
            int[] lim={6,3,5,3,3,3};
            if(k==0){
                parts[0]=Math.floorMod(parts[0]+step,6);
                parts[3]=parts[0]==3?1:parts[0]>3?2:0;
            }else parts[k]=Math.floorMod(parts[k]+step,lim[k]);
        }else{
            int idx=Math.max(0,parts[0]-6);
            var plan=Armada.plans()[idx];
            var classes=Armada.ShipClass.values();
            var nations=Polity.NATIONS;
            if(k==0)parts[0]=6+Math.floorMod(idx+step,Armada.plans().length);
            else if(k==1){
                var nation=nations.get(Math.floorMod(nations.indexOf(plan.style())+step,nations.size()));
                parts[0]=Armada.type(nation,plan.shipClass());
            }else if(k==2){
                parts[0]=Armada.type(plan.style(),classes[Math.floorMod(plan.shipClass().ordinal()+step,classes.length)]);
            }
            else if(k==3)shipTurn=Math.floorMod(shipTurn+step,4);
            else if(k==4)parts[4]=Math.floorMod(parts[4]+step,3);
        }
        copy=false;rebuild();
    }
    @Override public void tick(){
        super.tick();
        if(++time%32==0&&!yard)Controls.send("nav refresh");
        if(yard&&time%12==0&&!lock)at=null;
    }
    @Override public boolean keyPressed(int key,int scan,int mod){
        if(Controls.PLAN.matches(key,scan) || Controls.FLEET.matches(key,scan)){onClose();return true;}
        if(key==GLFW_KEY_TAB){Controls.send(yard?"nav map":"nav yard");return true;}
        if(yard && key==GLFW_KEY_R){shipTurn=(shipTurn+1)%4;rebuild();return true;}
        if(key>=GLFW_KEY_1&&key<=GLFW_KEY_9&&!yard){
            if(hasControlDown())groups.put(key,List.copyOf(chosen));
            else{chosen.clear();chosen.addAll(groups.getOrDefault(key,List.of()));}
            return true;
        }
        return super.keyPressed(key,scan,mod);
    }
    private int visibleShips(){return Math.max(1,(height-168)/24);}
    private List<CompoundTag> mine(){
        var b=new ArrayList<CompoundTag>();
        for(int i=0;i<ships.size();i++)if(ships.getCompound(i).getBoolean("own"))b.add(ships.getCompound(i));
        return b;
    }
    @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
        if(x<PANEL&&yard){
            int k=(int)(y-50)/19;
            if(y>=50&&k<6)cycle(k,dy>0?-1:1);
        }else if(x<PANEL)scroll=Math.clamp(scroll-(int)Math.signum(dy),0,Math.max(0,mine().size()-visibleShips()));
        else{zoom=Math.clamp(zoom-dy*5,16,168);locate();}
        return true;
    }
    Vec3 water(double x,double y){
        var cam=minecraft.gameRenderer.getMainCamera();
        var v=cam.getNearPlane().getPointOnPlane((float)(2*x/width-1),(float)(1-2*y/height));
        if(v.y>=-.0001)return null;
        return cam.getPosition().add(v.scale((64-cam.getPosition().y)/v.y));
    }
    int[] project(double x,double z){
        var cam=minecraft.gameRenderer.getMainCamera();var plane=cam.getNearPlane();
        var v=new Vec3(x,64,z).subtract(cam.getPosition());var f=plane.getPointOnPlane(0,0);
        if(v.dot(f)<=.0001)return new int[]{-900,-900};
        var r=plane.getPointOnPlane(1,0).subtract(f);var u=plane.getPointOnPlane(0,1).subtract(f);
        v=v.scale(f.lengthSqr()/v.dot(f));
        return new int[]{(int)(width*.5*(1+v.dot(r)/r.lengthSqr())),(int)(height*.5*(1-v.dot(u)/u.lengthSqr()))};
    }
    int[] project(CompoundTag t){return project(t.getDouble("x"),t.getDouble("z"));}
    void pick(int x,int y){
        if(lock||x<PANEL||y<23||y>height-32)return;
        var q=water(x,y);if(q==null){at=null;return;}
        var o=BlockPos.containing(q.x,65,q.z);
        if(o.equals(at))return;at=o;
        status=!o.closerToCenterThan(minecraft.player.position(),96)?"超出 96 格范围":copy?"":design.issue(minecraft.level,o);
    }
    void sendOrder(String action,int x,int z,int id){
        if(chosen.isEmpty()){status="先选中自己的舰船";return;}
        Controls.send("nav orders "+action+" "+form+" "+x+" "+z+" "+id+" "+
            String.join(",",chosen.stream().limit(12).map(String::valueOf).toList()));
        status=action.equals("shell")?"已切换选中舰队弹种":action.equals("auto")?"已切换自动开火":"已下令   "+x+" / "+z;
        marked=action.equals("go")||action.equals("add");mx=x;mz=z;
    }
    private int focusButtonRight(){
        int left=156,right=Math.min(250,width-66);
        return right-left>=52?right:0;
    }
    @Override public boolean mouseClicked(double x,double y,int b){
        if(b==2)return false;
        if(y<23){
            int focusRight=focusButtonRight();
            if(x<50)Controls.send("plan");
            else if(x<100)Controls.send("nav yard");
            else if(x<152)Controls.send("nav map");
            else if(b==0 && yard && yardZone!=null && focusRight>0 && x>=156 && x<focusRight){
                focusedYard=true;lock=false;at=null;status="";
                cx=yardZone.x();cz=yardZone.z();locate();
            }
            else if(x>width-65)Controls.send("nav fleet");
            return true;
        }
        if(yard){
            if(x<PANEL){
                if(y>=28 && y<46){
                    switchTab(x>=PANEL/2);
                    return true;
                }
                int k=(int)(y-50)/19;
                if(y>=50 && k<6)cycle(k,b==1?-1:1);
                else if(k==6)launch=!launch;
                else if(k==7)paySilver=!paySilver;
                else if(k==8&&pattern){copy=!copy;rebuild();}
                return true;
            }
            if(b==1){lock=false;at=null;return true;}
            if(y>height-32)return true;
            pick((int)x,(int)y);
            if(at==null||!status.isEmpty()||!copy&&!blueprintReady())return true;
            if(!lock){lock=true;return true;}
            String pos=at.getX()+" "+at.getZ();
            Controls.send(copy?"nav paste "+pos:"nav make "+pos+" "+(launch?1:0)+" "+
                String.join(" ",Arrays.stream(parts).mapToObj(String::valueOf).toList())+" "+shipTurn+" "+(paySilver?1:0));
            onClose();return true;
        }
        if(x<PANEL){
            var owned=mine();int k=(int)(y-78)/24+scroll;
            if(y<47)form=(form+1)%Navigation.FORM.length;
            else if(y<74){chosen.clear();for(var t:owned)chosen.add(t.getInt("id"));}
            else if(y>=78&&k<owned.size()&&k<scroll+visibleShips()){
                var t=owned.get(k);int id=t.getInt("id");
                if(b==1)Controls.send("nav open "+id);
                else{
                    if(!hasShiftDown())chosen.clear();chosen.add(id);cx=t.getDouble("x");cz=t.getDouble("z");locate();
                }
            }else if(y>=height-78 && y<height-58){
                var p=minecraft.player;
                if(x<44)sendOrder("shell",p.getBlockX(),p.getBlockZ(),0);
                else if(x<86)sendOrder("auto",p.getBlockX(),p.getBlockZ(),0);
                else if(!chosen.isEmpty())Controls.send("nav boardship "+chosen.iterator().next());
            }else if(y>=height-58){
                var p=minecraft.player;sendOrder(x<44?"stop":x<86?"home":"retreat",p.getBlockX(),p.getBlockZ(),0);
            }
        }else if(b==0){ax=(int)x;ay=(int)y;}
        else{
            var pos=water(x,y);if(pos==null)return true;
            String act=hasShiftDown()?"add":"go";int id=0;
            for(int i=0;i<ships.size();i++){
                var t=ships.getCompound(i);var q=project(t);
                if(Math.hypot(x-q[0],y-q[1])<15){
                    act=t.getBoolean("hostile")?"attack":"follow";id=t.getInt("id");break;
                }
            }
            sendOrder(act,(int)Math.floor(pos.x),(int)Math.floor(pos.z),id);
        }
        return true;
    }
    private void drawCircle(GuiGraphics g,double cxw,double czw,double rad,int color,String label){
        int[] from=project(cxw+rad,czw);
        for(int i=1;i<=48;i++){
            double angle=i*(2*Math.PI/48);
            int[] to=project(cxw+Math.cos(angle)*rad,czw+Math.sin(angle)*rad);
            if(from[0]!=-900 && to[0]!=-900){
                double dx=to[0]-from[0],dy=to[1]-from[1];
                var pose=g.pose();
                pose.pushPose();pose.translate(from[0],from[1],0);
                pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
                g.fill(0,-1,(int)Math.ceil(Math.hypot(dx,dy))+1,1,color);
                pose.popPose();
            }
            from=to;
        }
        if(label!=null && !label.isEmpty()){
            int[] center=project(cxw,czw);
            g.drawCenteredString(font,label,center[0],center[1]-4,color);
        }
    }
    private void drawZone(GuiGraphics g,WorldChart.WaterZone zone,int color,String label){
        if(zone!=null)drawCircle(g,zone.x(),zone.z(),zone.radius(),color,label);
    }
    private int countInv(java.util.function.Predicate<net.minecraft.world.item.ItemStack> test){
        int sum=0;
        for(var st:minecraft.player.getInventory().items)if(test.test(st))sum+=st.getCount();
        return sum;
    }
    @Override public boolean mouseReleased(double x,double y,int b){
        if(ax>=0&&b==0){
            if(!hasShiftDown())chosen.clear();
            for(var t:mine()){
                var q=project(t);
                if(q[0]>=Math.min(ax,x)-10&&q[0]<=Math.max(ax,x)+10&&q[1]>=Math.min(ay,y)-12&&q[1]<=Math.max(ay,y)+12)chosen.add(t.getInt("id"));
            }
            ax=-1;status="";
        }
        return true;
    }

    @Override public void render(GuiGraphics g,int x,int y,float dt){
        g.fill(0,0,width,22,INK);g.fill(yard?50:100,20,yard?100:150,22,BRASS);
        g.drawString(font,"  城镇       船坞       舰队",6,7,WHITE,false);
        g.drawString(font,"V 舰船簿",width-56,7,BRASS,false);
        g.fill(0,height-32,width,height,INK);
        if(yard){
            int focusRight=focusButtonRight();
            if(yardZone!=null && focusRight>0){
                g.fill(156,3,focusRight,19,x>=156&&x<focusRight&&y<22?0xff366175:0xff1c3945);
                g.drawCenteredString(font,font.plainSubstrByWidth("聚焦船坞水域",focusRight-162),(156+focusRight)/2,7,TEAL);
            }
            g.enableScissor(PANEL,23,width,height-32);
            drawZone(g,yardZone,TEAL,"船坞建造水域");
            drawZone(g,berthZone,0xffecd49a,"城邦锚泊区");
            g.disableScissor();
            pick(x,y);
            int panelH=pattern?223:204;
            g.fill(4,26,PANEL-2,panelH,INK);
            // Dual-tab header: Generic vs Faction Warships
            g.fill(7,28,PANEL/2-1,45,!factionTab?BRASS:0xff1c3945);
            g.fill(PANEL/2+1,28,PANEL-5,45,factionTab?BRASS:0xff1c3945);
            g.drawCenteredString(font,"通用船",(7+PANEL/2-1)/2,33,!factionTab?0xff102229:WHITE);
            g.drawCenteredString(font,"势力专舰",(PANEL/2+1+PANEL-5)/2,33,factionTab?0xff102229:WHITE);

            String[] dirs={"北","东","南","西"};
            int guns=design.plan==null?(parts[4]==1?0:(Slipway.PAIRS[parts[0]]+(parts[4]==2?1:0))*2)
                :(parts[4]==1?0:design.plan.pairs()*2+(parts[4]==2?4:0));
            String payMode=paySilver?"银币现造 · 耗港库":"自带材料 · 省银币";
            String[] rows=!factionTab
                ?new String[]{"船型  "+design.name,"船首  "+Slipway.BOW[parts[1]],"帆组  "+Slipway.RIG[parts[2]],
                    "船尾  "+Slipway.CABIN[parts[3]],"舰炮  "+Slipway.BATTERY[parts[4]],"中段  +"+4*parts[5]+" 格",
                    launch?"直接下水":"静态船体 · 可改建",payMode,copy?"返回预设":"使用个人蓝图"}
                :new String[]{"专舰  "+design.name,"势力  "+design.plan.nation(),"级别  "+design.plan.shipClass().title,
                    "朝向  船首朝"+dirs[shipTurn]+" (R)","舰炮  "+Slipway.BATTERY[parts[4]]+" · "+guns+"门","吃水  需水深 "+design.depth+" 格",
                    launch?"直接下水":"静态船体 · 可改建",payMode,copy?"返回预设":"使用个人蓝图"};
            for(int i=0;i<(pattern?9:8);i++){
                int y0=50+19*i;
                g.fill(7,y0,PANEL-5,y0+17,x<PANEL&&y>=y0&&y<y0+19?0xff366175:0xff1c3945);
                g.drawString(font,font.plainSubstrByWidth(rows[i],PANEL-18),11,y0+4,i==0||i>5?BRASS:WHITE,false);
            }
            boolean ready=blueprintReady();
            String blueprint=copy?"个人蓝图":!ShipBlueprints.requiresBlueprint(parts[0])?"【基础船 · 无需图纸】"
                :ready?"【图纸已解锁】":"【需图纸 · 击沉/领主/黑市】";
            int blueprintColor=copy||ready?TEAL:0xffff8a7a;
            // Top-right Ship Spec & Live Material / Dockyard Silver Stock Check card
            int cw=Math.min(182,width-PANEL-14);
            if(cw>=110){
                int cx0=width-cw-6,cy0=26;
                g.fill(cx0,cy0,cx0+cw,cy0+97,INK);
                g.drawString(font,font.plainSubstrByWidth(design.name+" · 朝"+dirs[shipTurn],cw-10),cx0+5,cy0+4,BRASS,false);
                g.drawString(font,font.plainSubstrByWidth("尺 "+design.length+"×"+design.width+" 炮 "+guns+" 深 "+design.depth,cw-10),cx0+5,cy0+16,TEAL,false);
                boolean cre=minecraft.player.isCreative();
                int wHave=countInv(s->s.is(ItemTags.LOGS)),iHave=countInv(s->s.is(Items.IRON_INGOT)),cHave=countInv(s->s.is(ItemTags.WOOL));
                g.drawString(font,font.plainSubstrByWidth("原木 "+(cre?"∞":wHave)+"/"+design.wood+"  铁 "+(cre?"∞":iHave)+"/"+design.iron,cw-10),
                    cx0+5,cy0+29,(cre||wHave>=design.wood&&iHave>=design.iron)?0xff72e6a5:0xffff8a7a,false);
                g.drawString(font,font.plainSubstrByWidth("羊毛 "+(cre?"∞":cHave)+"/"+design.cloth+"  动态风帆",cw-10),
                    cx0+5,cy0+42,(cre||cHave>=design.cloth)?0xff72e6a5:0xffff8a7a,false);
                boolean stockOk=dockWood>=design.wood && dockIron>=design.iron && dockCloth>=design.cloth;
                int estSilver=Math.max(40,(int)Math.round((design.wood*2+design.iron*8+design.cloth*4)*dockMult));
                String dockLine=stockOk
                    ? String.format(Locale.ROOT,"银造 %d银 (%.2fx · %s)",estSilver,dockMult,dockPort)
                    : ("码头断料! 木"+dockWood+" 铁"+dockIron+" 帆"+dockCloth);
                g.drawString(font,font.plainSubstrByWidth(dockLine,cw-10),
                    cx0+5,cy0+55,stockOk?(playerSilver>=estSilver||cre?0xff72e6a5:BRASS):0xffff8a7a,false);
                g.drawString(font,font.plainSubstrByWidth("港库 木"+dockWood+" 铁"+dockIron+" 帆"+dockCloth,cw-10),
                    cx0+5,cy0+68,0xffa6c7ce,false);
                g.drawString(font,font.plainSubstrByWidth(blueprint,cw-10),cx0+5,cy0+81,blueprintColor,false);
            }
            String text=copy?"复建个人设计，船舵为中心":design.length+" × "+design.width+"  朝"+dirs[shipTurn]+"  原木 "+design.wood+"  铁锭 "+design.iron+"  羊毛 "+design.cloth;
            g.drawString(font,font.plainSubstrByWidth(blueprint+"  "+text,width-16),8,height-27,blueprintColor,false);
            String note=!status.isEmpty()?status:lock?"再次左键确认 · 右键取消":"左栏切换通用/专舰 · R 键旋转90° · 深水左键锁定 · Q/E 转镜头";
            g.drawString(font,font.plainSubstrByWidth(note,width-16),8,height-14,status.isEmpty()?TEAL:0xffff977a,false);
        }else{
            g.enableScissor(PANEL,23,width,height-32);
            if(marked){var a=project(mx,mz);g.renderOutline(a[0]-5,a[1]-5,11,11,BRASS);}
            for(int i=0;i<ships.size();i++){
                var t=ships.getCompound(i);var a=project(t);
                String dip=t.getString("dip");
                int col=dip.equals("own")?TEAL:dip.equals("war")?0xffff4b4b:dip.equals("pirate")?0xffff8552:0xffe0c784;
                if(a[0]<PANEL||a[0]>width||a[1]<36||a[1]>height-36)continue;
                boolean on=chosen.contains(t.getInt("id"));
                if(on){
                    g.renderOutline(a[0]-11,a[1]-11,23,23,BRASS);
                    drawCircle(g,t.getDouble("x"),t.getDouble("z"),105,0x6679e3ce,null);
                    if(t.getString("mode").equals("航行")||t.getString("mode").equals("返航")){
                        var to=project(t.getDouble("toX"),t.getDouble("toZ"));
                        for(int j=1;j<=22;j++){
                            int xx=a[0]+(to[0]-a[0])*j/22,yy=a[1]+(to[1]-a[1])*j/22;
                            g.fill(xx,yy,xx+2,yy+2,BRASS);
                        }
                    }
                }
                g.fill(a[0]-3,a[1]-3,a[0]+4,a[1]+4,col);
                g.fill(a[0]-13,a[1]+6,a[0]+13,a[1]+8,INK);
                g.fill(a[0]-13,a[1]+6,a[0]-13+26*t.getInt("hp")/100,a[1]+8,col);
                g.drawCenteredString(font,t.getString("name"),a[0],a[1]-21,col);
            }
            if(ax>=0)g.renderOutline(Math.min(x,ax),Math.min(y,ay),Math.abs(ax-x)+1,Math.abs(ay-y)+1,TEAL);
            g.disableScissor();
            g.fill(4,26,PANEL-2,height-36,INK);
            g.drawString(font,font.plainSubstrByWidth("阵型  "+Navigation.FORM[form],PANEL-16),10,34,BRASS,false);
            g.drawString(font,font.plainSubstrByWidth("全选  ·  "+chosen.size()+" 已选",PANEL-16),10,56,WHITE,false);
            var owned=mine();
            for(int i=0;i<visibleShips()&&i+scroll<owned.size();i++){
                var t=owned.get(i+scroll);int yy=78+i*24;
                g.fill(7,yy,PANEL-5,yy+23,chosen.contains(t.getInt("id"))?0xff326071:0xff1c3841);
                g.drawString(font,font.plainSubstrByWidth(t.getString("name"),PANEL-18),10,yy+2,WHITE,false);
                g.drawString(font,font.plainSubstrByWidth(t.getString("mode")+" "+t.getInt("hands")+"人 "+t.getInt("ammo")+"弹",PANEL-18),10,yy+13,TEAL,false);
            }
            g.drawString(font,font.plainSubstrByWidth("弹种   自动   接舷",PANEL-16),10,height-70,TEAL,false);
            g.drawString(font,font.plainSubstrByWidth("停泊   返航   撤退",PANEL-16),10,height-51,BRASS,false);
            g.drawString(font,font.plainSubstrByWidth(status.isEmpty()?"左键框选 · 右键航行/攻击 · 青己方/金中立/红交战/橙海盗":status,width-16),8,height-27,TEAL,false);
            g.drawString(font,font.plainSubstrByWidth("WASD 平移  滚轮缩放  Ctrl+数字编组  "+Controls.keyTag(Controls.PLAN)+"/Esc 退出",width-16),8,height-14,WHITE,false);
        }
    }
    void previewShip(RenderLevelStageEvent e){
        if(!yard||at==null)return;
        var stack=e.getPoseStack();var camera=e.getCamera().getPosition();
        var source=minecraft.renderBuffers().bufferSource();var type=RenderType.debugFilledBox();
        var buffer=source.getBuffer(type);
        stack.pushPose();stack.translate(at.getX()-camera.x,65-camera.y,at.getZ()-camera.z);
        boolean ok=status.isEmpty() && (copy || blueprintReady());
        for(var b:copy?List.of(BlockPos.ZERO):preview){
            int x=b.getX(),y=b.getY(),z=b.getZ();
            var st=design.cells.get(b);
            float red=ok?0.18f:1f,green=ok?0.93f:0.32f,blue=0.68f;
            if(ok && st!=null){
                if(st.is(Rig.GUN.get())){red=1f;green=0.35f;blue=0.25f;}
                else if(st.is(Rig.KEEL.get())||st.is(Rig.HELM.get())){red=0.98f;green=0.82f;blue=0.28f;}
            }
            LevelRenderer.addChainedFilledBoxVertices(stack,buffer,x+.03,y+.03,z+.03,x+.97,y+.97,z+.97,red,green,blue,lock?.6f:.36f);
        }
        stack.popPose();source.endBatch(type);
    }
}
