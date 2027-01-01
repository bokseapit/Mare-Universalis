package cn.archipelago;
import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.nbt.*;
import net.neoforged.neoforge.client.event.*;
import net.neoforged.neoforge.common.NeoForge;
import static org.lwjgl.glfw.GLFW.*;

final class Controls {
    // 2.11.12 Default bindings vs Vanilla 1.21.1 (P=Social, X=LoadToolbar, C=SaveToolbar) & Sophisticated Backpacks (B=Backpack, C=Interact)
    static final KeyMapping PARTY=new KeyMapping("key.archipelago.party",GLFW_KEY_U,"key.categories.archipelago");
    static final KeyMapping PLAN=new KeyMapping("key.archipelago.plan",GLFW_KEY_O,"key.categories.archipelago");
    static final KeyMapping CITY=new KeyMapping("key.archipelago.city",GLFW_KEY_J,"key.categories.archipelago");
    static final KeyMapping FLEET=new KeyMapping("key.archipelago.fleet",GLFW_KEY_V,"key.categories.archipelago");
    static final KeyMapping MARKET=new KeyMapping("key.archipelago.market",GLFW_KEY_M,"key.categories.archipelago");
    static final KeyMapping TACTICS=new KeyMapping("key.archipelago.tactics",GLFW_KEY_Z,"key.categories.archipelago");
    // 2.15.1 Rebound ARCANA from K -> H to eliminate Iris Shaders toggle-shader (K) conflict!
    static final KeyMapping ARCANA=new KeyMapping("key.archipelago.arcana",GLFW_KEY_H,"key.categories.archipelago");
    static final KeyMapping CAST=new KeyMapping("key.archipelago.cast",GLFW_KEY_X,"key.categories.archipelago");
    static final KeyMapping CHART=new KeyMapping("key.archipelago.chart",GLFW_KEY_G,"key.categories.archipelago");
    static final Map<KeyMapping,String> binds=new LinkedHashMap<>();

    /** 2.13.1 Returns the player's actual live keybind label so UI never shows stale hardcoded hotkeys. */
    static String keyTag(KeyMapping km){
        if(km==null || km.isUnbound())return "未绑";
        String s=km.getTranslatedKeyMessage().getString().trim();
        if(s.isEmpty())return "未绑";
        return s.length()==1?s.toUpperCase(Locale.ROOT):s;
    }
    static void bind(RegisterKeyMappingsEvent e){
        binds.put(PARTY,"party");binds.put(PLAN,"plan");binds.put(CITY,"city");
        binds.put(FLEET,"nav fleet");binds.put(MARKET,"market");
        binds.put(ARCANA,"arcana");binds.put(CAST,"cast");binds.put(CHART,"chart");
        for(int i=0;i<=8;i++){
            String cmd=i==8?"orders":"order "+Troops.ORDERS[i];
            binds.put(new KeyMapping("key.archipelago.command"+i,GLFW_KEY_UNKNOWN,"key.categories.archipelago"),cmd);
        }
        e.register(TACTICS);
        binds.keySet().forEach(e::register);
        Bulletin.receive=t->{
            var game=Minecraft.getInstance();
            if(game.player==null || game.level==null)return;
            if(t.getBoolean("goldWard")){
                var at=new net.minecraft.world.phys.Vec3(t.getDouble("x"),t.getDouble("y"),t.getDouble("z"));
                ArcanaVfx.goldenWardPoints(at,t.getFloat("heading"),t.getInt("rank"),t.getInt("phase"),t.getLong("clock"),
                    t.getBoolean("moving"),(particle,q)->game.level.addParticle(particle,q.x,q.y,q.z,0,0,0));
                return;
            }
            if(t.contains("signature")){
                var at=new net.minecraft.world.phys.Vec3(t.getDouble("x"),t.getDouble("y"),t.getDouble("z"));
                var look=new net.minecraft.world.phys.Vec3(t.getDouble("dx"),0,t.getDouble("dz"));
                ArcanaVfx.signaturePoints(at,look,t.getInt("signature"),t.getBoolean("second"),t.getInt("color"),
                    (particle,q)->game.level.addParticle(particle,q.x,q.y,q.z,0,0,0));
                return;
            }
            if(t.getBoolean("bgmSync")){
                HarborMusicClient.onServerTrack(t.getString("bgmTrack"));
                return;
            }
            if(t.getBoolean("spiritSync")){
                applySpiritHud(t);
                return;
            }
            if(t.getBoolean("sailSync")){
                if(t.contains("worldSeed")){
                    Wind.clientSeed=t.getLong("worldSeed");
                    Wind.hasClientSeed=true;
                }
                if(t.contains("spMax"))applySpiritHud(t);
                var list=t.getList("ships",10);
                var visible=new HashSet<Integer>();
                for(int i=0;i<list.size();i++){
                    var sc=list.getCompound(i);
                    visible.add(sc.getInt("id"));
                    if(sc.contains("masts",9))Wind.clientMasts.put(sc.getInt("id"),sc.getList("masts",10).copy());
                }
                boolean discovered=t.getBoolean("astralDiscovered");
                if(discovered && !Wind.clientAstralDiscovered && game.screen instanceof ChartScreen)send("chart");
                Wind.clientAstralDiscovered=discovered;
                Wind.clientMasts.keySet().retainAll(visible);
                SailRenderer.retainShips(visible);
                Wind.clientShips=list;
                Wind.clientSyncTick=t.getLong("tick");
                return;
            }
            if(t.getBoolean("shotSync")){
                Gunnery.clientShots=t.getList("shots",10);
                Gunnery.clientShotTick=t.getLong("tick");
                return;
            }
            if(t.getBoolean("forceFirstPerson")){
                if(game.screen instanceof Bridge || game.screen instanceof SeaView || game.screen instanceof SurveyScreen){
                    game.screen.onClose();
                }
                return;
            }
            if(t.getBoolean("renameShip")){
                game.setScreen(new RenameShipScreen(t));return;
            }
            if(t.getBoolean("market")){
                if(t.getBoolean("refresh")){
                    if(game.screen instanceof BourseScreen bs)bs.update(t);
                    return; // A delayed reply must not reopen a closed market during combat.
                }
                game.setScreen(new BourseScreen(t));return;
            }
            if(t.getBoolean("worldChart")){
                game.setScreen(new ChartScreen(t));return;
            }
            if(t.getBoolean("troopTree")){
                if(t.getBoolean("refresh") && game.screen instanceof TreeScreen tree){tree.update(t);return;}
                game.setScreen(new TreeScreen(t));return;
            }
            if(t.getBoolean("logbook")){
                if(game.screen instanceof LogbookScreen lb){lb.update(t);return;}
                game.setScreen(new LogbookScreen(t));return;
            }
            if(t.getString("nav").equals("refresh")){
                if(game.screen instanceof SeaView v)v.update(t);return;
            }
            if(!t.getBoolean("console") && !t.contains("nav") && !t.getBoolean("plan")
                && game.screen instanceof Panel panel && panel.sameContext(t)){
                panel.update(t);return;
            }
            game.setScreen(t.getBoolean("console")?new Bridge(t):t.contains("nav")?new SeaView(t):
                t.getBoolean("plan")?new SurveyScreen(t):new Panel(t));
        };
        NeoForge.EVENT_BUS.addListener(Controls::tick);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.player.PlayerInteractEvent.LeftClickEmpty event)->{
            var p=event.getEntity();
            if(p==null || !p.level().isClientSide)return;
            var stack=p.getMainHandItem();
            if(!Arsenal.isHeavyPolearmOrAxe(stack) || p.getAttackStrengthScale(0.5f)<0.45f)return;
            var lvl=p.level();
            var look=p.getLookAngle().multiply(1,0,1);
            double facing=look.lengthSqr()>1.0e-5?Math.atan2(look.z,look.x):Math.toRadians(p.getYRot()+90.0);
            var dust=new net.minecraft.core.particles.DustColorTransitionOptions(
                new org.joml.Vector3f(1.0f,0.98f,0.92f),new org.joml.Vector3f(0.68f,0.85f,1.0f),1.45f);
            double r=3.15;
            for(int i=0;i<16;i++){
                double frac=i/15.0;
                double ang=facing+Math.toRadians(-76+152*frac);
                double y=p.getY()+0.95+0.42*Math.sin((frac-0.5)*Math.PI);
                lvl.addParticle(dust,p.getX()+Math.cos(ang)*r,y,p.getZ()+Math.sin(ang)*r,0,0,0);
                if(i==4 || i==11){
                    lvl.addParticle(net.minecraft.core.particles.ParticleTypes.SWEEP_ATTACK,
                        p.getX()+Math.cos(ang)*(r*0.78),y,p.getZ()+Math.sin(ang)*(r*0.78),0,0,0);
                }
            }
            lvl.playLocalSound(p.getX(),p.getY(),p.getZ(),net.minecraft.sounds.SoundEvents.PLAYER_ATTACK_SWEEP,
                net.minecraft.sounds.SoundSource.PLAYERS,0.75f,0.72f,false);
        });
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event)->{
            Wind.hasClientSeed=false;
            Wind.clientSeed=0L;
            Wind.clientAstralDiscovered=false;
            Wind.clientShips=new ListTag();
            Wind.clientMasts.clear();
            SailRenderer.retainShips(Set.of());
            Wind.clientSpirit=0;Wind.clientSpiritMax=0;Wind.clientSpiritOverload=0;
            Wind.clientReserve=0;Wind.clientReserveMax=0;Wind.clientMantle=false;
            Wind.clientPath=-1;Wind.clientPathRank=0;Wind.clientCd1=0L;Wind.clientCd2=0L;Wind.clientSpiritTick=0L;
            HarborMusicClient.onLogout();
        });
        NeoForge.EVENT_BUS.addListener((InputEvent.Key event)->{
            var mc=Minecraft.getInstance();
            if(mc.screen==null && mc.player!=null && event.getAction()==GLFW_PRESS &&
                PARTY.matches(event.getKey(),event.getScanCode()) && mc.options.keySocialInteractions.matches(event.getKey(),event.getScanCode())){
                while(mc.options.keySocialInteractions.consumeClick()){}
            }
        });
        NeoForge.EVENT_BUS.addListener(SurveyScreen::preview);
        NeoForge.EVENT_BUS.addListener(SailRenderer::render);
        NeoForge.EVENT_BUS.addListener(SailRenderer::renderWindHud);
        NeoForge.EVENT_BUS.addListener(SailRenderer::keepChatOffHearts);
        NeoForge.EVENT_BUS.addListener(Bridge::onRenderFrame);
        NeoForge.EVENT_BUS.addListener(Bridge::onCameraAngles);
        NeoForge.EVENT_BUS.addListener(TitleSupport::onScreenInit);
        NeoForge.EVENT_BUS.addListener(HarborMusicClient::tick);
        NeoForge.EVENT_BUS.addListener(HarborMusicClient::onPlaySound);
    }
    private static void applySpiritHud(CompoundTag t){
        Wind.clientSpirit=t.getInt("spCur");
        Wind.clientSpiritMax=t.getInt("spMax");
        Wind.clientSpiritOverload=t.getInt("spOvl");
        Wind.clientPath=t.getInt("spPath");
        Wind.clientPathRank=t.getInt("spRank");
        Wind.clientMantle=t.getBoolean("spMantle");
        Wind.clientReserveMax=t.getInt("spReserveMax");
        Wind.clientReserve=t.getFloat("spReserve");
        Wind.clientCd1=t.getLong("spCd1");
        Wind.clientCd2=t.getLong("spCd2");
        Wind.clientSpiritTick=t.getLong("spNow");
    }

    static void send(String cmd){
        var mc=Minecraft.getInstance();
        if(mc.player!=null)mc.player.connection.sendCommand("crew "+cmd);
    }
    static void tick(ClientTickEvent.Post e){
        var mc=Minecraft.getInstance();
        while(TACTICS.consumeClick()){
            if(mc.screen==null && mc.player!=null)mc.setScreen(new TacticBar());
        }
        for(var entry:binds.entrySet())while(entry.getKey().consumeClick()){
            if(mc.screen==null && mc.player!=null)
                send(entry.getKey()==CAST && mc.player.isShiftKeyDown() ? "cast2" : entry.getValue());
        }
    }

    /** Lightweight bottom tactical bar (hotkey Z) for fast 1-click land army orders without nested menus. */
    private static final class TacticBar extends Screen {
        private static final String[][] CMDS={
            {"跟随","order follow"},{"坚守","order hold"},{"冲锋","order charge"},{"定点","order move"},
            {"护卫","order guard"},{"撤退","order retreat"},{"全队归建","rally"},{"间距","interval"},
            {"伤员保护","protect"},{"按兵种编组","sortlines"}
        };
        TacticBar(){super(Component.literal("快捷战术指挥"));}
        @Override public boolean isPauseScreen(){return false;}
        private int barW(){return Math.min(width-16,440);}
        private int bx(){return (width-barW())/2;}
        private int by(){return height-66;}
        @Override public void render(GuiGraphics g,int mx,int my,float dt){
            int x=bx(),y=by(),w=barW();
            g.fill(x,y,x+w,y+56,0xe8102430);
            g.fill(x,y,x+w,y+2,0xffdfb36d);
            g.drawString(font,font.plainSubstrByWidth("陆军指挥 · 1-4编组 · "+keyTag(TACTICS)+"/Esc 关闭",w-14),x+8,y+6,0xffffdc91,false);
            int bw=(w-16-4*4)/5;
            for(int i=0;i<CMDS.length;i++){
                int row=i/5,col=i%5;
                int xx=x+8+col*(bw+4),yy=y+18+row*18;
                boolean hov=mx>=xx&&mx<xx+bw&&my>=yy&&my<yy+16;
                g.fill(xx,yy,xx+bw,yy+16,hov?0xff366073:0xff1b3847);
                g.drawCenteredString(font,font.plainSubstrByWidth(CMDS[i][0],bw-4),xx+bw/2,yy+4,0xfff2f6f4);
            }
        }
        @Override public boolean mouseClicked(double mx,double my,int btn){
            if(btn==1){onClose();return true;}
            int x=bx(),y=by(),w=barW(),bw=(w-16-4*4)/5;
            for(int i=0;i<CMDS.length;i++){
                int row=i/5,col=i%5;
                int xx=x+8+col*(bw+4),yy=y+18+row*18;
                if(mx>=xx&&mx<xx+bw&&my>=yy&&my<yy+16){
                    send(CMDS[i][1]);
                    onClose();return true;
                }
            }
            onClose();return true;
        }
        @Override public boolean keyPressed(int k,int scan,int mods){
            if(TACTICS.matches(k,scan)||k==GLFW_KEY_ESCAPE){onClose();return true;}
            if(k>=GLFW_KEY_1&&k<=GLFW_KEY_4){send("select "+(k-GLFW_KEY_1));onClose();return true;}
            return super.keyPressed(k,scan,mods);
        }
    }

    private static final class RenameShipScreen extends Screen {
        private final int shipId;
        private final String currentName;
        private EditBox box;

        RenameShipScreen(CompoundTag data){
            super(Component.literal(data.getString("title")));
            shipId=data.getInt("shipId");
            currentName=data.getString("currentName");
        }

        @Override public boolean isPauseScreen(){return false;}
        private int panelWidth(){return Math.min(width-18,280);}
        private int left(){return (width-panelWidth())/2;}
        private int top(){return (height-90)/2;}

        @Override protected void init(){
            String name=box==null?currentName:box.getValue();
            int x=left(),y=top(),w=panelWidth();
            box=new EditBox(font,x+12,y+29,w-24,20,Component.literal("舰名"));
            box.setMaxLength(20);
            box.setValue(name);
            addRenderableWidget(box);
            setInitialFocus(box);

            int buttonWidth=(w-30)/2;
            addRenderableWidget(Button.builder(Component.literal("确认改名"),button->confirm())
                .bounds(x+12,y+58,buttonWidth,20).build());
            addRenderableWidget(Button.builder(Component.literal("取消"),button->onClose())
                .bounds(x+w-12-buttonWidth,y+58,buttonWidth,20).build());
        }

        private void confirm(){
            send("nav rename "+shipId+" "+box.getValue().trim());
            onClose();
        }

        @Override public void render(GuiGraphics g,int mx,int my,float delta){
            int x=left(),y=top(),w=panelWidth();
            g.fill(0,0,width,height,0x66051018);
            g.fill(x,y,x+w,y+90,0xf50d2028);
            g.renderOutline(x,y,w,90,0xff3b5f6e);
            g.fill(x,y,x+w,y+2,0xfff5ca7b);
            g.drawString(font,title,x+12,y+10,0xfff5ca7b,false);
            super.render(g,mx,my,delta);
        }

        @Override public boolean keyPressed(int key,int scan,int mods){
            if(key==GLFW_KEY_ESCAPE){onClose();return true;}
            if(key==GLFW_KEY_ENTER || key==GLFW_KEY_KP_ENTER){confirm();return true;}
            return super.keyPressed(key,scan,mods);
        }
    }

    private static final class Panel extends Screen {
        CompoundTag t;ListTag rows;
        int offset;
        Panel(CompoundTag t){
            super(Component.literal(t.getString("title")));this.t=t;rows=t.getList("rows",10);
        }
        boolean sameContext(CompoundTag next){
            return next.getBoolean("keepScroll") || t.getString("title").equals(next.getString("title"));
        }
        void update(CompoundTag next){
            this.t=next;
            this.rows=next.getList("rows",10);
            this.offset=Math.clamp(this.offset,0,Math.max(0,rows.size()-count()));
        }
        boolean mandatory(){return t.getBoolean("mandatory");}
        @Override public boolean isPauseScreen(){return false;}
        @Override public boolean shouldCloseOnEsc(){return !mandatory();}
        int w(){return Math.min(width-18,400);}
        int left(){return (width-w())/2;}
        int count(){return Math.min(rows.size(),Math.max(1,(height-86)/29));}
        int top(){return (height-count()*29-72)/2;}
        int hovered(int x,int y){
            int v=y-top()-46;
            return x>=left()+7 && x<left()+w()-7 && v>=0 && v<count()*29?offset+v/29:-1;
        }
        @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
            int x=left(),y=top(),w=w(),end=y+count()*29+72;
            boolean locked=mandatory();
            offset=Math.clamp(offset,0,Math.max(0,rows.size()-count()));
            g.fill(0,0,width,height,0x66051018);
            g.fill(x,y,x+w,end,0xf50d2028);
            g.fill(x,y,x+w,y+1,0xff3b5f6e);g.fill(x,end-1,x+w,end,0xff3b5f6e);
            g.fill(x,y,x+1,end,0xff3b5f6e);g.fill(x+w-1,y,x+w,end,0xff3b5f6e);
            g.fill(x,y,x+w,y+2,0xfff5ca7b);
            g.fill(x+1,y+2,x+w-1,y+41,0xff112834);
            g.fill(x+1,y+41,x+w-1,y+42,0xffa88240);
            g.drawString(font,font.plainSubstrByWidth(title.getString(),w-48),x+12,y+10,0xfff5ca7b,false);
            if(!locked){
                boolean closeHov=mouseX>=x+w-24 && mouseX<x+w-8 && mouseY>=y+7 && mouseY<y+23;
                g.fill(x+w-24,y+7,x+w-8,y+23,closeHov?0xff6b2c2c:0xff1a3846);
                g.drawCenteredString(font,"×",x+w-16,y+11,0xffedf5f2);
            }
            g.drawString(font,font.plainSubstrByWidth(t.getString("summary"),w-24),x+12,y+27,0xff9ecbd0,false);
            String tip=null;
            for(int i=0;i<count();i++){
                var row=rows.getCompound(offset+i);int yy=y+46+i*29;
                boolean action=!row.getString("cmd").isEmpty();
                boolean hov=hovered(mouseX,mouseY)==offset+i;
                int accent=row.contains("accent")?row.getInt("accent"):(action?0xfff5ca7b:0xff5a7a85);
                g.fill(x+7,yy,x+w-12,yy+27,hov && action?0xff285061:(action?0xff1a3846:0xff152e3a));
                g.fill(x+7,yy,x+9,yy+27,accent);
                String label=row.getString("label");
                String detail=row.getString("detail");
                int labelY=detail.isEmpty()?yy+(27-font.lineHeight)/2:yy+4;
                String dLabel=font.plainSubstrByWidth(label,w-44);
                g.drawString(font,dLabel,x+15,labelY,0xfff7ecd6,false);
                if(!detail.isEmpty()){
                    String dDetail=font.plainSubstrByWidth(detail,action?w-44:w-34);
                    g.drawString(font,dDetail,x+15,yy+16,0xff92b8bf,false);
                    if(hov && (!dDetail.equals(detail) || !dLabel.equals(label)))tip=label+" — "+detail;
                }else if(hov && !dLabel.equals(label))tip=label;
                if(action)g.drawString(font,"›",x+w-22,yy+9,accent,false);
            }
            if(rows.size()>count()){
                int tx=x+w-8,th=count()*29-2;
                g.fill(tx,y+46,tx+3,y+46+th,0xff0b1921);
                int thumbH=Math.max(14,th*count()/rows.size());
                int thumbY=y+46+(th-thumbH)*offset/Math.max(1,rows.size()-count());
                g.fill(tx,thumbY,tx+3,thumbY+thumbH,0xfff5ca7b);
            }
            String footer=locked
                ? "请点击选项完成开局设定（不可退出）"
                : (rows.isEmpty()?0:offset+1)+"–"+(offset+count())+"/"+rows.size()+" · 滚轮 · Esc";
            g.drawString(font,font.plainSubstrByWidth(footer,w-24),x+12,end-16,locked?0xfff5ca7b:0xff8db4be,false);
            if(tip!=null)g.renderTooltip(font,Component.literal(tip),mouseX,mouseY);
        }
        @Override public boolean keyPressed(int key,int scan,int modifiers){
            if(mandatory()){
                if(key==GLFW_KEY_ESCAPE || PARTY.matches(key,scan) || CITY.matches(key,scan) || FLEET.matches(key,scan))return true;
                return super.keyPressed(key,scan,modifiers);
            }
            if(PARTY.matches(key,scan) || CITY.matches(key,scan)||FLEET.matches(key,scan)){onClose();return true;}
            return super.keyPressed(key,scan,modifiers);
        }
        @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
            offset=Math.clamp(offset-(int)Math.signum(dy)*2,0,Math.max(0,rows.size()-count()));return true;
        }
        @Override public boolean mouseClicked(double x,double y,int button){
            if(!mandatory() && (button==1 || (x>=left()+w()-28 && y<top()+26))){onClose();return true;}
            if(button!=0)return true;
            int i=hovered((int)x,(int)y);
            if(i>=0 && i<rows.size()){
                String cmd=rows.getCompound(i).getString("cmd");
                if(!cmd.isEmpty()){
                    if(cmd.startsWith("spar ") || cmd.startsWith("order ") || cmd.startsWith("nav embark ") || cmd.startsWith("nav launch ") || cmd.startsWith("nav copy ") || cmd.startsWith("nav encounter ") || cmd.startsWith("nav boardship "))onClose();
                    send(cmd);
                }
                return true;
            }
            return false;
        }
    }
}
