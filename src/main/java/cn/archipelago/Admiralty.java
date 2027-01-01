package cn.archipelago;
import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.util.Mth;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.Campaign.*;

final class Admiralty {
    static int ownedShipCount(ServerLevel l,UUID owner){
        var ships=Keel.register(Campaign.get(l));
        int count=0;
        for(var key:ships.getAllKeys()){
            var tag=ships.getCompound(key);
            if(!tag.getBoolean("wreck") && tag.hasUUID("owner") && owner.equals(tag.getUUID("owner")))count++;
        }
        return count;
    }
    static boolean hasFleetRoom(ServerLevel l,ServerPlayer p){
        int owned=ownedShipCount(l,p.getUUID());
        int cap=Arcana.fleetCap(Campaign.get(l).hero(p.getUUID()));
        if(owned<cap)return true;
        msg(p,"舰队已达上限（"+owned+"/"+cap+"，最高5艘，提升统御属性可扩容）");
        return false;
    }
    static void interact(PlayerInteractEvent.RightClickBlock e){
        if(e.getHand()!=net.minecraft.world.InteractionHand.MAIN_HAND)return;
        var block=e.getLevel().getBlockState(e.getPos());
        if(!block.is(Rig.HELM.get())&&!block.is(Rig.GUN.get())&&!block.is(Rig.LOCKER.get())&&
            !block.is(Rig.PATCH.get())&&!block.is(Rig.CAPSTAN.get())&&!block.is(Rig.BERTH.get()))return;
        if(!e.getEntity().isShiftKeyDown() && block.is(Rig.GUN.get())
            && e.getEntity() instanceof ServerPlayer raider && Sieges.trySpikeBatteryAt(raider,e.getPos())){
            e.setCanceled(true);e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
            return;
        }
        // On an assembled Keel vessel, right-clicking the steering wheel (or ship fittings) works IMMEDIATELY
        // even while holding a weapon/item in hand! Normal right-click on HELM enters direct autonomous steering;
        // Shift + right-click on HELM opens the ship detail management menu.
        if(e.getLevel() instanceof ServerLevel l && l.getChunkSource().getGenerator() instanceof IslandGenerator){
            for(var s:Keel.all(l)){
                var pos=e.getPos().subtract(s.center);
                if(Math.abs(pos.getX())>96 || Math.abs(pos.getZ())>96 || Math.abs(pos.getY())>48)continue;
                e.setCanceled(true);e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
                if(!(e.getEntity() instanceof ServerPlayer p) || p.isSpectator())return;
                if(!s.own(p)){msg(p,"这艘船不受你指挥。");return;}
                if(block.is(Rig.HELM.get())){
                    if(e.getEntity().isShiftKeyDown())detail(p,s);
                    else console(p,s,-1);
                    return;
                }
                if(e.getEntity().isShiftKeyDown())return;
                if(block.is(Rig.GUN.get())){
                    var guns=s.tag.getLongArray("guns");
                    for(int i=0;i<guns.length;i++)if(guns[i]==pos.asLong()){console(p,s,i);return;}
                }
                if(block.is(Rig.CAPSTAN.get()))Navigation.dropAnchor(s);
                if(block.is(Rig.BERTH.get()))Watch.rosterMenu(p,s);else detail(p,s);
                return;
            }
        }
        if(e.getEntity().isShiftKeyDown() || !e.getEntity().getMainHandItem().isEmpty())return;
        e.setCanceled(true);e.setCancellationResult(net.minecraft.world.InteractionResult.SUCCESS);
        if(!(e.getEntity() instanceof ServerPlayer p)||p.isSpectator()||
            !(p.serverLevel().getChunkSource().getGenerator() instanceof IslandGenerator))return;
        if(block.is(Rig.HELM.get()))Shipyard.survey(p,e.getPos());
    }
    static void overview(ServerPlayer p,List<Keel> all){
        var l=p.serverLevel();var data=Campaign.get(l);
        var b=new Bulletin("舰队总览 · 编制 "+ownedShipCount(l,p.getUUID())+"/"
            +Arcana.fleetCap(data.hero(p.getUUID()))+"（最高5艘）","直接右键船舵掌舵（潜行右键管理） · W/S调帆 A/D舵 空格锚");
        Campaign.attachHub(b,p,1);
        b.addRow("舰队调度","航线、护航与返航","nav map",0xff70e2cc,-1,"",true)
            .addRow("船坞造船","","nav yard",0xfff5ca7b,-1,"",true);
        if(ShipBlueprints.hasStarcrest(data.hero(p.getUUID())))
            b.addRow("★ 北辰号专坞","双桅快船 · 14门舰炮","nav starcrest",0xfff5ca7b,-1,"名舰",false);
        int activeShips=0;
        for(var s:all)if(s.own(p)){
            activeShips++;
            boolean wreck=s.tag.getBoolean("wreck");
            int alive=Watch.aliveCrew(Watch.crew(s)),rated=Watch.ratedCrew(s);
            int pct=s.percent();
            int accent=wreck?0xffff6f6f:(s.tag.getBoolean("legendaryShip")?0xfff5ca7b:(pct<50?0xffffbd63:0xff5ce09b));
            String badge=wreck?"沉船":(alive>=rated?("满员 "+alive+"/"+rated):("缺员 "+alive+"/"+rated));
            b.addRow((s.tag.getBoolean("legendaryShip")?"★ ":"⛵ ")+s.name()+" · "+(wreck?"沉船":Navigation.mode(s.tag)),
                "耐久 "+pct+"% · 距 "+(int)s.position().distanceTo(p.position())+" 格",
                wreck?"":"nav open "+s.id,accent,pct,badge,false);
        }
        var ships=Keel.register(data);
        for(var key:ships.getAllKeys()){
            var t=ships.getCompound(key);
            if(!p.getUUID().equals(t.hasUUID("owner")?t.getUUID("owner"):null)||Keel.byId(all,t.getInt("id"))!=null)continue;
            activeShips++;
            boolean wreck=t.getBoolean("wreck");
            b.addRow(t.getString("name")+(wreck?" · 沉船":" · 远洋停泊"),
                "坐标 "+(int)t.getDouble("px")+" / "+(int)t.getDouble("pz"),
                wreck?"":"nav renameui "+t.getInt("id"),0xff5a7a85,-1,"远洋",false);
        }
        if(activeShips==0){
            b.addRow("暂无己方舰船","在上方「海上船坞造船」下水","",0xff5a7a85,-1,"",false);
            b.addRow("🆘 海难应急救援","免费返港领应急盘缠","rescue",0xffff9e5e,-1,"救急",false);
        }
        if(p.isCreative()){
            b.addRow("🧭 岛屿快捷传送（创造）","一键传送至任意城邦/主城/资源岛/无人岛","nav tpui",0xffc69cff,-1,"传送",false);
            for(int i=1;i<=3;i++)b.addRow("演练 · "+new String[]{"","呼叫海盗","呼叫商船","呼叫巡防舰"}[i],"附近深水","nav encounter "+i,0xffc69cff,-1,"创造",true);
        }
        b.open(p);
    }
    private static void orderStarcrest(ServerPlayer p,boolean confirm){
        var l=p.serverLevel();
        var plan=new Slipway(ShipBlueprints.STARCREST_TYPE,0,0,0,0,0);
        if(!confirm){
            var b=new Bulletin(plan.name,"双桅中型快船 · 十四门舰炮");
            Campaign.attachPage(b,p,1,"nav fleet");
            b.add("建造并下水","原木 "+plan.wood+" · 铁锭 "+plan.iron+" · 羊毛 "+plan.cloth,"nav starcrest build").open(p);
            return;
        }
        var chart=WorldChart.of(l.getSeed());
        var realms=Realms.get(l);
        for(var port:chart.ports()){
            var yard=port.yard();
            var owner=realms.owner(chart,port);
            if(!yard.contains(p.getX(),p.getZ(),96-yard.radius()) ||
                owner!=null && realms.playerAtWar(p.getUUID(),owner.flag()))continue;
            var origin=new BlockPos(yard.x(),IslandLayout.SEA_LEVEL+2,yard.z());
            for(int dx:new int[]{0,-16,16})for(int dz:new int[]{0,-16,16}){
                var berth=origin.offset(dx,0,dz);
                if(!berth.closerToCenterThan(p.position(),96) || !plan.issue(l,berth).isEmpty())continue;
                if(!plan.berthConflict(l,berth,true).isEmpty())continue;
                var ship=plan.build(l,p,berth,0,true);
                if(ship!=null)msg(p,ship.name()+" 已下水，靠近后按 V 操作。");
                return;
            }
        }
        msg(p,"请驶近非敌对港口的深水船坞，并留出下水空间。");
    }

    static void detail(ServerPlayer p,Keel s){
        var t=s.tag;int id=s.id;var crew=Watch.crew(s);boolean near=Watch.near(s,p);
        int alive=Watch.aliveCrew(crew),rated=Watch.ratedCrew(s);
        double efficiency=Watch.crewEfficiency(s,crew);
        var officers=Watch.officerBonuses(s,crew);
        String readiness="在舰 "+alive+"/额定"+rated+"（"+(alive>=rated?"满员100%":"缺员效率"+Math.round(efficiency*100)+"%")+"）";
        String bonuses=String.format(Locale.ROOT,"军官加成  航速 %+.1f%%  转向 %+.1f%%  装填时间 %+.1f%%  维修 %+.1f%%",
            (officers.speedMult()-1)*100,(officers.turnMult()-1)*100,(officers.reloadMult()-1)*100,(officers.repairMult()-1)*100);
        var b=new Bulletin(s.name()+"   "+Navigation.mode(t)+"   "+s.percent()+"%",
            "弹药 "+t.getInt("ammo")+"   维修料 "+t.getInt("patches")+"   进水 "+t.getInt("flood")+"%   着火 "+t.getInt("fire"));
        Campaign.attachPage(b,p,1,"nav fleet");
        var all=Keel.all(s.level);
        b.add("船员与岗位",readiness+" · "+bonuses,"nav crew "+id);
        if(near)b.addRow("登船","","nav embark "+id,0xff70e2cc,-1,"",true);
        b.addRow("掌舵","","nav helm "+id,0xff70e2cc,-1,"",true)
            .addRow("收帆落锚","","nav stop "+id,0xff70e2cc,-1,"",true)
            .addRow("港口货运","靠港交易现货","mkt open spot ship "+id,0xfff5ca7b,-1,"",true);
        int dockCost=Gunnery.portRepairCost(s.level,p.getUUID(),s);
        boolean inRepairPort=Gunnery.repairPortNear(s.level,p,s)!=null;
        if(dockCost>0 && inRepairPort)
            b.add("船坞大修 · "+dockCost+"银","恢复船体并清除损伤","nav dockrepair "+id);
        if(s.percent()<70 || t.getBoolean("fieldRepairing"))
            b.add(t.getBoolean("fieldRepairing")?"暂停物资抢修":"启动物资抢修",
                "脱战时可修至 70% · 当前 "+s.percent()+"%","nav repair "+id);
        if(near){
            b.addRow("补弹 ×12","","nav ammo "+id,0xfff5ca7b,-1,"",true)
                .addRow("补维修料 ×6","","nav patch "+id,0xff5ce09b,-1,"",true);
        }
        b.addRow("左舷齐射","","nav left "+id,0xffffbd63,-1,"",true)
            .addRow("右舷齐射","","nav right "+id,0xffffbd63,-1,"",true)
            .addRow("发起接舷","","nav boardship "+id,0xffffbd63,-1,"",true)
            .addRow("自动开火 · "+(t.getBoolean("auto")?"开":"关"),"","nav autoaim "+id,0xffffbd63,-1,"",true)
            .add("弹种 · "+Gunnery.SHELL[t.getInt("shell")],"","nav shell "+id)
            .add("舰队调度","移动、护航、追击和返航","nav map")
            .add("重命名舰船","","nav renameui "+id);
        if(inRepairPort && !Gunnery.isInCombat(s,all) && t.getInt("boarding")==0)
            b.add("拆解舰船","安全遣回船员 · 需确认","nav scrapconfirm "+id);
        b.open(p);
    }
    static void console(ServerPlayer p,Keel s,int gun){
        if(gun<0 && s.helm.distanceTo(p.position())>10){msg(p,"请走到船舵旁。");return;}
        if(gun<0 && s.tag.getString("mode").equals("anchor") && !s.tag.getBoolean("anchored"))
            Navigation.lockAnchor(s);
        var b=new Bulletin(s.name(),"");var t=b.data();
        t.putBoolean("astralDiscovered",Campaign.astralDiscovered(p));
        Wind.writeAstralShip(t,s);
        t.putBoolean("console",true);t.putInt("id",s.id);t.putInt("gun",gun);
        t.putLong("worldSeed",p.serverLevel().getSeed());
        t.putDouble("shipX",s.position().x);t.putDouble("shipZ",s.position().z);
        t.putDouble("shipYaw",s.yaw());
        t.putInt("gear",s.tag.getInt("sailGear"));t.putInt("rudder",s.tag.getInt("rudderAngle"));
        t.putInt("shell",s.tag.getInt("shell"));t.putBoolean("anchored",s.tag.getBoolean("anchored"));
        if(gun<0){
            s.tag.remove("tactic");
            s.tag.remove("wantBoardNow");
            s.tag.remove("boardingApproachId");
            s.tag.putString("mode","helm");
            s.tag.putLong("pulse",s.level.getGameTime());
            Campaign.get(s.level).setDirty();
        }
        b.open(p);
    }
    static void chart(ServerPlayer p,List<Keel> ships,String mode){
        var l=p.serverLevel();
        var d=Campaign.get(l);var realms=Realms.get(l);
        var b=new Bulletin("战略视角","海域");var t=b.data();
        t.putBoolean("plan",true);t.putString("nav",mode);
        var port=WorldChart.of(l.getSeed()).portNear(p.getBlockX(),p.getBlockZ());
        var nearPort=port!=null?port:WorldChart.of(l.getSeed()).nearestPort(p.getX(),p.getZ(),260.0);
        if(port!=null){
            var yard=port.yard();var berth=port.anchorage();
            t.putInt("yardX",yard.x());t.putInt("yardZ",yard.z());t.putInt("yardR",yard.radius());
            t.putInt("berthX",berth.x());t.putInt("berthZ",berth.z());t.putInt("berthR",berth.radius());
        }
        var dockNation=HarborStyle.NEUTRAL;
        if(nearPort!=null){
            var owner=realms.owner(WorldChart.of(l.getSeed()),nearPort);
            dockNation=owner==null?nearPort.style():owner.flag();
            t.putString("dockPort",nearPort.name());
        }else t.putString("dockPort","公海临时船坞");
        var cg=CorpGuilds.get(l);
        var dk=cg.dock(dockNation);
        t.putInt("dockWood",dk.getInt("timber"));
        t.putInt("dockIron",dk.getInt("iron"));
        t.putInt("dockCloth",dk.getInt("canvas"));
        t.putDouble("dockMult",cg.priceMult(dockNation));
        t.putInt("playerSilver",d.hero(p.getUUID()).getInt("silver"));
        var list=new ListTag();t.put("boats",list);
        t.putIntArray("blueprints",ShipBlueprints.unlockedTypes(d.hero(p.getUUID())));
        t.putBoolean("pattern",p.isCreative()&&d.hero(p.getUUID()).contains("pattern"));
        for(var s:ships){
            if(s.tag.getBoolean("wreck")||s.position().distanceTo(p.position())>210)continue;
            var state=new CompoundTag();state.putString("name",s.name());
            state.putDouble("x",s.position().x);state.putDouble("z",s.position().z);
            state.putInt("id",s.id);state.putBoolean("own",s.own(p));state.putBoolean("pirate",s.pirate());
            state.putInt("hp",s.percent());state.putInt("length",s.tag.getInt("length"));
            state.putString("mode",Navigation.mode(s.tag));
            String dip=s.own(p)?"own":s.pirate()?"pirate"
                :(s.nation()!=null && realms.playerAtWar(p.getUUID(),s.nation()))?"war":"peace";
            state.putString("dip",dip);
            state.putBoolean("hostile",s.pirate() || dip.equals("war"));
            if(s.own(p)){
                state.putInt("hands",Watch.crew(s).size());state.putInt("ammo",s.tag.getInt("ammo"));
                state.putInt("shell",s.tag.getInt("shell"));state.putBoolean("auto",s.tag.getBoolean("auto"));
                state.putDouble("toX",s.tag.getDouble("x"));state.putDouble("toZ",s.tag.getDouble("z"));
            }
            list.add(state);
        }
        b.open(p);
    }

    static void direct(ServerPlayer p,List<Keel> all,String[] a){
        String action=a[2];int form=Integer.parseInt(a[3]);int x=Integer.parseInt(a[4]),z=Integer.parseInt(a[5]),target=Integer.parseInt(a[6]);
        if(form<0||form>=Navigation.FORM.length||Math.hypot(x-p.getX(),z-p.getZ())>220)return;
        var take=new ArrayList<Keel>();int space=20;
        for(var tok:a[7].split(",")){
            var s=Keel.byId(all,Integer.parseInt(tok));
            if(s==null||!s.own(p)||s.tag.getBoolean("wreck")||take.contains(s)||s.position().distanceTo(p.position())>220)continue;
            take.add(s);space=Math.max(space,s.tag.getInt("length")+6);
            if(take.size()==12)break;
        }
        int i=0;
        for(var s:take){
            var t=s.tag;var dest=Navigation.offset(form,i++,take.size(),space);
            var towards=Keel.byId(all,target);
            if(action.equals("shell")){t.putInt("shell",(t.getInt("shell")+1)%5);continue;}
            if(action.equals("auto")){t.putBoolean("auto",!t.getBoolean("auto"));continue;}
            if(!action.equals("stop") && Watch.crew(s).stream().noneMatch(u->u.getInt("role")<2&&u.getInt("hp")>0)){
                msg(p,s.name()+" 需要舰长或舵手。");continue;
            }
            switch(action){
                case "stop"->Navigation.dropAnchor(s);
                case "home"->Navigation.order(s,"home",t.getDouble("homeX"),t.getDouble("homeZ"),0);
                case "retreat"->Navigation.order(s,"go",s.helm.x-42*s.forward.x,s.helm.z-42*s.forward.z,0);
                case "attack"->{
                    if(towards!=null && (Gunnery.enemy(s,towards) || !towards.own(p))){
                        Navigation.order(s,"attack",x,z,target);t.putBoolean("auto",true);
                    }
                }
                case "follow"->{
                    if(towards!=null && towards!=s && !towards.pirate()){
                        Navigation.order(s,"follow",x,z,target);
                        t.putDouble("ox",dest.x);t.putDouble("oz",dest.z+space);
                    }
                }
                case "go","add"->{
                    if(action.equals("add")&&t.getString("mode").equals("go")){
                        if(!t.contains("waypoints"))t.put("waypoints",new ListTag());
                        var w=t.getList("waypoints",10);
                        if(w.size()<16){
                            var v=new CompoundTag();v.putDouble("x",x+dest.x);v.putDouble("z",z+dest.z);w.add(v);
                        }
                    }else Navigation.order(s,"go",x+dest.x,z+dest.z,0);
                }
            }
        }
        Campaign.get(p.serverLevel()).setDirty();
    }
    private static int renameShip(ServerPlayer p,Campaign data,List<Keel> all,String[] a){
        if(a.length<3){
            msg(p,"请提供舰船编号。");
            return 0;
        }
        int id;
        try{
            id=Integer.parseInt(a[2]);
        }catch(NumberFormatException e){
            msg(p,"舰船编号无效。");
            return 0;
        }
        var ship=Keel.byId(all,id);
        var tag=ship!=null?ship.tag:Keel.register(data).getCompound("s"+id);
        if(!tag.hasUUID("owner") || !tag.getUUID("owner").equals(p.getUUID()) || tag.getBoolean("wreck")){
            msg(p,"只有船主可以为尚未沉没的舰船改名。");
            return 0;
        }
        if(a[1].equals("renameui")){
            var bulletin=new Bulletin("重命名舰船","");
            bulletin.data().putBoolean("renameShip",true);
            bulletin.data().putInt("shipId",id);
            bulletin.data().putString("currentName",tag.getString("name"));
            bulletin.open(p);
            return 1;
        }
        var raw=new StringJoiner(" ");
        for(int i=3;i<a.length;i++)raw.add(a[i]);
        String name=cleanShipName(raw.toString());
        if(name.isEmpty() || name.length()>20){
            msg(p,"舰名长度需在 1–20 字之间。");
            return 0;
        }
        tag.putString("name",name);
        if(ship!=null)ship.body.setName(name);
        data.setDirty();
        msg(p,"舰船已更名为「"+name+"」。");
        if(ship!=null)detail(p,ship);
        return 1;
    }

    private static String cleanShipName(String raw){
        var clean=new StringBuilder();
        for(int i=0;i<raw.length();i++){
            char ch=raw.charAt(i);
            if(ch=='§'){
                i++;
                continue;
            }
            if(ch>=0x20 && ch!=0x7F)clean.append(ch);
        }
        return clean.toString().trim();
    }

    static int route(ServerPlayer p,String[] a){
        var l=p.serverLevel();var d=Campaign.get(l);var h=d.hero(p.getUUID());
        String verb=a.length>1?a[1]:"fleet";
        var all=Keel.all(l);
        try {
        switch(verb){
            case "fleet"->overview(p,all);
            case "tpui"->{
                if(!p.isCreative()){msg(p,"岛屿传送仅在创造模式下可用。");return 0;}
                openCreativeTeleport(p,a.length>2?Integer.parseInt(a[2]):0);
                return 1;
            }
            case "tp"->{
                if(!p.isCreative() || a.length<3){msg(p,"岛屿传送仅在创造模式下可用。");return 0;}
                return creativeTeleportTo(p,a[2])?1:0;
            }
            case "rename","renameui"->{return renameShip(p,d,all,a);}
            case "yard","map","refresh"->{
                if(verb.equals("yard"))MainQuest.visitShipyard(p);
                chart(p,all,verb);
            }
            case "starcrest"->{
                if(p.isSpectator() || !p.isAlive() || !ShipBlueprints.hasStarcrest(h))return 0;
                orderStarcrest(p,a.length>2);
            }
            case "waypoint"->{
                // 2.3.0 Fleet-Wide Point-to-Point Big Map Navigation: orders the ENTIRE player fleet in formation!
                if(a.length>2 && a[2].equals("clear")){
                    h.putBoolean("fleetDestActive",false);
                    int stopped=0;
                    for(var s:all){
                        if(!s.own(p)||s.tag.getBoolean("wreck"))continue;
                        s.tag.remove("fleetVoyage");
                        if("go".equals(s.tag.getString("mode")) || "follow".equals(s.tag.getString("mode"))){
                            Navigation.dropAnchor(s);stopped++;
                        }
                    }
                    d.setDirty();
                    msg(p,"⚓ 已取消全舰队点到点航线，"+stopped+" 艘己方舰船原地落锚待命。");
                    return 1;
                }
                int wx=Integer.parseInt(a[2]),wz=Integer.parseInt(a[3]);
                var fleet=new ArrayList<Keel>();
                for(var s:all){
                    if(s.own(p) && !s.tag.getBoolean("wreck"))fleet.add(s);
                }
                h.putBoolean("fleetDestActive",true);
                h.putInt("fleetDestX",wx);
                h.putInt("fleetDestZ",wz);
                if(fleet.isEmpty()){
                    d.setDirty();
                    msg(p,"🧭 航海图已标定航线终点 ("+wx+", "+wz+")（当前尚未拥有可出航舰船）。");
                    return 1;
                }
                // Pick flagship / closest active owned ship as Fleet Leader
                fleet.sort(Comparator.comparingDouble(s->s.position().distanceToSqr(p.position())));
                Keel leader=fleet.getFirst();
                Navigation.order(leader,"go",wx,wz,0);
                leader.tag.putBoolean("fleetVoyage",true);
                int form=h.getInt("fleetForm");
                int space=Math.max(26,leader.tag.getInt("length")+10);
                int escorts=Math.max(1,fleet.size()-1);
                for(int i=1;i<fleet.size();i++){
                    var s=fleet.get(i);
                    var off=Navigation.offset(form,i,escorts+1,space);
                    s.tag.putDouble("ox",off.x);
                    s.tag.putDouble("oz",off.z);
                    s.tag.putBoolean("fleetVoyage",true);
                    if(s.position().distanceTo(leader.position())<=260.0){
                        Navigation.order(s,"follow",wx,wz,leader.id);
                    }else{
                        Navigation.order(s,"go",wx+off.x,wz+off.z,0);
                    }
                }
                d.setDirty();
                int dist=(int)Math.round(Math.hypot(wx-leader.position().x,wz-leader.position().z));
                msg(p,"🧭 全舰队点到点航线已下达！旗舰「"+leader.name()+"」率全舰队共 "+fleet.size()
                    +" 艘舰船以【"+Navigation.FORM[Math.clamp(form,0,Navigation.FORM.length-1)]+"】启航前往 ("+wx+", "+wz+")（航程 "+dist+"m）！");
            }
            case "encounter"->{
                int i=Integer.parseInt(a[2]);if(!p.isCreative()||i<1||i>3||all.size()>15)return 0;
                var s=Navigation.encounter(p,i,true);msg(p,s==null?"附近水深或空间不足。":"已发现 "+s.name());
            }
            case "orders"->direct(p,all,a);
            case "copy","launch"->{
                var o=new BlockPos(Integer.parseInt(a[2]),Integer.parseInt(a[3]),Integer.parseInt(a[4]));
                if(!o.closerToCenterThan(p.position(),7))return 0;
                if(verb.equals("launch") && !p.isCreative() && !hasFleetRoom(l,p))return 0;
                var set=Shipyard.scan(p,o);if(set==null)return 0;
                if(verb.equals("copy"))Shipyard.save(p,h,o,set);
                else {
                    var s=Keel.launch(l,p,o,set,0,"自造舰",0);
                    if(s==null)return 0;
                    msg(p,"已下水 "+s.name()+"，按 V 调配船员。");
                }
            }
            case "make","paste"->{
                var o=new BlockPos(Integer.parseInt(a[2]),65,Integer.parseInt(a[3]));
                if(!o.closerToCenterThan(p.position(),96))return 0;
                if(verb.equals("paste"))Shipyard.paste(p,h,o);
                else{
                    var plan=Slipway.read(a,5);
                    boolean preferSilver=a.length>12 && a[12].equals("1");
                    var s=plan.buildWithDockOption(l,p,o,0,a[4].equals("1"),preferSilver);
                    if(s!=null)msg(p,s.name()+" 已下水，靠近后按 V 操作。");
                }
            }
            default->{
                var s=Keel.byId(all,Integer.parseInt(a[2]));
                if(s==null||!s.own(p)||s.tag.getBoolean("wreck"))return 0;
                var t=s.tag;
                switch(verb){
                    case "capture"->{return 0;} // Reject buttons retained by older client menus.
                    case "optimize"->{
                        Watch.optimize(p,s);
                        if(a.length>3 && a[3].equals("crew")){
                            Watch.rosterMenu(p,s);
                            return 1;
                        }
                    }
                    case "dockrepair"->{if(!Gunnery.portRepair(p,s))return 0;}
                    case "scrapconfirm"->{
                        if(Gunnery.repairPortNear(l,p,s)==null){msg(p,"请将舰船停泊至非敌对港口或自建领地 150 格内再拆解。");return 0;}
                        int silverBack=scrapSilverValue(s), logsBack=scrapLogValue(s), ironBack=scrapIronValue(s);
                        new Bulletin("确认拆解舰船 · "+s.name(),"拆解后舰体将永久移除，船员自动安全归队")
                            .add("预计回收物资",silverBack+" 银币 · 橡木原木 ×"+logsBack+" · 铁锭 ×"+ironBack,"")
                            .add("⚠ 确认永久拆解","","nav scrap "+s.id)
                            .add("取消并返回舰船","","nav open "+s.id).open(p);
                        return 1;
                    }
                    case "scrap"->{
                        if(!scrapShip(p,s,all))return 0;
                        overview(p,Keel.all(l));return 1;
                    }
                    case "crew","board","auto","unload","role","posts","duty","on","off"->{Watch.assign(p,s,a);return 1;}
                    case "embark"->{
                        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.EMBARK_OR_HELM))return 0;
                        if(!Watch.near(s,p)){msg(p,"请先靠近船体。");return 0;}
                        BlockPos stand=null;double best=Double.POSITIVE_INFINITY;
                        for(long n:t.getLongArray("deck")){
                            var q=BlockPos.of(n);double dist=q.distSqr(BlockPos.ZERO);
                            if(dist>=best || !s.get(q).isAir() || !s.get(q.above()).isAir() || s.get(q.below()).isAir())continue;
                            var v=s.world(q);
                            if(!l.getEntitiesOfClass(Folk.class,new AABB(v,v).inflate(.5,1,.5)).isEmpty())continue;
                            stand=q;best=dist;
                        }
                        if(stand==null){msg(p,"甲板太拥挤，请先腾出船舵旁的空位。");return 0;}
                        WorldDirector.clearMerchantPassenger(l,p.getUUID());
                        var v=s.world(stand);
                        p.teleportTo(l,v.x,v.y-.19,v.z,180-(float)Math.toDegrees(s.yaw()),5);
                        p.fallDistance=0;return 1;
                    }
                    case "helm"->{
                        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.EMBARK_OR_HELM))return 0;
                        WorldDirector.clearMerchantPassenger(l,p.getUUID());
                        console(p,s,-1);return 1;
                    }
                    case "astral"->{
                        if(a.length!=4 || s.helm.distanceTo(p.position())>10 || !t.getString("mode").equals("helm"))return 0;
                        return Navigation.astralSkill(s,all,Integer.parseInt(a[3]),p)?1:0;
                    }
                    case "sail"->{
                        if(s.helm.distanceTo(p.position())>10||!t.getString("mode").equals("helm"))return 0;
                        int gear=Math.clamp(Integer.parseInt(a[3]),-1,3);
                        t.putInt("sailGear",gear);
                        if(gear!=0)Navigation.raiseAnchor(s);
                        t.putLong("pulse",l.getGameTime());d.setDirty();return 1;
                    }
                    case "rudder"->{
                        if(s.helm.distanceTo(p.position())>10||!t.getString("mode").equals("helm"))return 0;
                        t.putInt("rudderAngle",Math.clamp(Integer.parseInt(a[3]),-3,3));
                        t.putLong("pulse",l.getGameTime());d.setDirty();return 1;
                    }
                    case "anchor"->{
                        if(s.helm.distanceTo(p.position())>10)return 0;
                        Navigation.lockAnchor(s);
                        t.putLong("pulse",l.getGameTime());
                        l.playSound(null,BlockPos.containing(s.helm),net.minecraft.sounds.SoundEvents.ANVIL_LAND,net.minecraft.sounds.SoundSource.BLOCKS,0.75f,0.65f);
                        d.setDirty();return 1;
                    }
                    case "steer"->{
                        if(s.helm.distanceTo(p.position())>10||!t.getString("mode").equals("helm"))return 0;
                        int sp=Math.clamp(Integer.parseInt(a[3]),-1,3);
                        int rd=Math.clamp(Integer.parseInt(a[4]),-3,3);
                        t.putInt("sailGear",sp);t.putInt("rudderAngle",rd);
                        if(sp!=0)Navigation.raiseAnchor(s);
                        t.putLong("pulse",l.getGameTime());return 1;
                    }
                    case "setshell"->{
                        t.putInt("shell",Math.floorMod(Integer.parseInt(a[3]),5));
                        d.setDirty();return 1;
                    }
                    case "boardship"->{
                        Keel foe=null;double best=Double.POSITIVE_INFINITY;
                        for(var other:all){
                            if(other==s || other.own(p) || !Navigation.boardable(other,l.getGameTime()))continue;
                            if(!Gunnery.enemy(s,other) && !other.pirate())continue;
                            double gap=Navigation.hullGap(s,other);
                            double dist=s.position().distanceTo(other.position());
                            double lim=(t.getInt("length")+other.tag.getInt("length"))*0.5+14.0;
                            if((gap<=14.0 || dist<=lim) && gap<best){best=gap;foe=other;}
                        }
                        if(foe==null){msg(p,"周围没有可接舷的敌舰（需靠拢至舷边 14 格内）。");return 1;}
                        Navigation.startBoarding(l,s,foe,all);
                        return 1;
                    }
                    case "manual"->{
                        int i=Integer.parseInt(a[3]);var guns=t.getLongArray("guns");
                        if(i<0||i>=guns.length)return 0;var at=s.world(BlockPos.of(guns[i]));
                        if(at.distanceTo(p.position())>7)return 0;
                        Vec3 mark=p.position().add(p.getLookAngle().scale(Math.clamp(Integer.parseInt(a[4]),12,112)));
                        if(Gunnery.volley(s,all,Watch.crew(s),0,i,mark)==0)msg(p,"检查炮口朝向、装填冷却及弹药。");
                        return 1;
                    }
                    case "brake","stop"->{Navigation.dropAnchor(s);if(verb.equals("brake"))return 1;}
                    case "left","right","port","starboard"->{
                        int k=Gunnery.volley(s,all,Watch.crew(s),verb.equals("left")||verb.equals("port")?-1:1,-1,null);
                        msg(p,"齐射 "+k+" 门。"+(k==0?"请检查炮手、弹药与冷却。":""));
                        if(verb.equals("port")||verb.equals("starboard"))return 1;
                    }
                    case "autoaim"->t.putBoolean("auto",!t.getBoolean("auto"));
                    case "shell"->t.putInt("shell",(t.getInt("shell")+1)%5);
                    case "repair"->{if(!Gunnery.startSupplyRepair(p,s,all))return 0;}
                    case "ammo","patch"->{
                        if(!Watch.near(s,p))return 0;
                        if(verb.equals("ammo")&&t.getInt("ammo")<24+t.getInt("locker")*120){
                            if(p.isCreative()||p.getInventory().countItem(Items.GUNPOWDER)>0&&take(p,Items.IRON_INGOT,1)&&take(p,Items.GUNPOWDER,1))
                                inc(t,"ammo",12);
                            else msg(p,"需要铁锭和火药。");
                        }
                        if(verb.equals("patch")&&(p.isCreative()||Slipway.material(p,1,v->v.is(net.minecraft.tags.ItemTags.LOGS),true)))inc(t,"patches",6);
                    }
                }
                detail(p,s);
            }
        }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException ex) { return 0; }
        return 1;
    }

    private static int scrapSilverValue(Keel s){
        int max=Math.max(40,s.tag.getInt("max"));
        return Math.max(80,(int)Math.round(max*0.30*(0.40+0.60*s.percent()/100.0)));
    }
    private static int scrapLogValue(Keel s){
        return Math.clamp(s.tag.getInt("length")/2,4,32);
    }
    private static int scrapIronValue(Keel s){
        return Math.clamp(s.tag.getLongArray("guns").length+s.tag.getInt("length")/6,2,20);
    }
    static boolean scrapShip(ServerPlayer p,Keel s,List<Keel> all){
        if(p==null || s==null || !s.own(p) || s.tag.getBoolean("wreck"))return false;
        if(!WorldDirector.ensureActionAllowed(p,WorldDirector.ActionKind.EMBARK_OR_HELM))return false;
        var l=s.level;
        var port=Gunnery.repairPortNear(l,p,s);
        if(port==null){msg(p,"请将舰船停泊至非敌对港口或自建领地 150 格内再拆解。");return false;}
        if(s.tag.getInt("boarding")>0 || Gunnery.isInCombat(s,all)){msg(p,"交战或接舷期间无法拆解舰船。");return false;}
        if(Exchange.sum(Exchange.shipCargo(s))>0){msg(p,"请先在交易所卸空该舰货舱再执行拆解。");return false;}
        var d=Campaign.get(l);
        var hero=d.hero(p.getUUID());
        var roster=Campaign.roster(hero);
        for(int i=0;i<roster.size();i++){
            var u=roster.getCompound(i);
            if(u.getInt("ship")==s.id){
                u.putInt("ship",0);
                u.putString("order","follow");
            }
        }
        if(dev.ryanhcode.sable.Sable.HELPER.getTrackingOrVehicleSubLevel(p)==s.body){
            double tx=port.frontier()?Colonies.southPort(port).getX()+0.5:port.dockX()+0.5;
            double tz=port.frontier()?Colonies.southPort(port).getZ()+0.5:port.landing()+0.5;
            p.teleportTo(l,tx,IslandLayout.PLAZA_Y+1.5,tz,p.getYRot(),0f);
            p.fallDistance=0f;
        }
        int silver=scrapSilverValue(s), logs=scrapLogValue(s), iron=scrapIronValue(s);
        String name=s.name();
        var subContainer=dev.ryanhcode.sable.api.sublevel.SubLevelContainer.getContainer(l);
        if(subContainer!=null)subContainer.removeSubLevel(s.body,dev.ryanhcode.sable.sublevel.storage.SubLevelRemovalReason.REMOVED);
        Keel.register(d).remove(s.key());
        Keel.invalidate(l);
        inc(hero,"silver",silver);
        var logStack=new ItemStack(Items.OAK_LOG,logs);
        var ironStack=new ItemStack(Items.IRON_INGOT,iron);
        if(!p.addItem(logStack))p.drop(logStack,false);
        if(!p.addItem(ironStack))p.drop(ironStack,false);
        d.setDirty();
        msg(p,"🔨 已在「"+port.name()+"」船坞拆解「"+name+"」，船员已安全归队，回收 "+silver+" 银币、橡木原木 ×"+logs+"、铁锭 ×"+iron+"！");
        return true;
    }

    /** 2.1.0 Creative Mode island fast-teleport menu (capitals, towns, resource islands, frontier islands). */
    static void openCreativeTeleport(ServerPlayer p,int category){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var realms=Realms.get(l);
        int cat=Math.clamp(category,0,3);
        String[] catNames={"主城与总坛","港镇","资源岛","边缘无人岛"};
        var list=switch(cat){
            case 0 -> chart.capitals;
            case 1 -> chart.towns;
            case 2 -> chart.resources;
            default -> chart.frontiers;
        };
        var b=new Bulletin("🧭 创造模式 · 岛屿传送（"+catNames[cat]+" · "+list.size()+" 座）",
            "点击任意岛屿即刻传送至该岛码头安全着陆点");
        Campaign.attachHub(b,p,1);
        for(int i=0;i<catNames.length;i++){
            b.addRow((i==cat?"★ ":"")+catNames[i],"共 "+(switch(i){
                case 0->chart.capitals.size();case 1->chart.towns.size();case 2->chart.resources.size();default->chart.frontiers.size();
            })+" 座","nav tpui "+i,i==cat?0xfff5ca7b:0xff70e2cc,-1,i==cat?"当前":"切换",true);
        }
        for(var site:list){
            var ctrl=WorldDirector.controlOf(l,chart,site);
            String ownerName=ctrl.displayName();
            String repairTag=TownRepair.isUnderRepair(l,site.key())?" · 🔧战后修整中":"";
            b.addRow("🏝 "+site.name()+" · "+ownerName,
                "坐标 ("+site.dockX()+", "+site.landing()+")"+repairTag,
                "nav tp "+site.key(),site.capital()?0xfff5ca7b:0xff70e2cc,-1,"传送",false);
        }
        b.addRow("返回舰队总览","","nav fleet",0xff5a7a85,-1,"返回",false);
        b.open(p);
    }

    static boolean creativeTeleportTo(ServerPlayer p,String siteKey){
        if(!p.isCreative() || siteKey==null || siteKey.isEmpty())return false;
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        WorldChart.Site target=Sieges.siteByKey(chart,siteKey);
        if(target==null){
            for(var f:chart.frontiers)if(f.key().equals(siteKey)){target=f;break;}
        }
        if(target==null){
            msg(p,"未找到目标岛屿："+siteKey);
            return false;
        }
        WorldDirector.clearMerchantPassenger(l,p.getUUID());
        double tx=target.dockX()+0.5, ty=IslandLayout.PLAZA_Y+2.0, tz=target.landing()+0.5;
        p.teleportTo(l,tx,ty,tz,target.yaw(),0f);
        if(p instanceof net.neoforged.neoforge.common.util.FakePlayer)p.moveTo(tx,ty,tz,target.yaw(),0f);
        p.fallDistance=0f;
        l.playSound(null,BlockPos.containing(tx,ty,tz),net.minecraft.sounds.SoundEvents.ENDERMAN_TELEPORT,
            net.minecraft.sounds.SoundSource.PLAYERS,0.9f,1.15f);
        msg(p,"🧭 创造模式已传送至「"+target.name()+"」（"+target.dockX()+", "+target.landing()+"）。");
        return true;
    }

    /** Builds and sends the 2D Interactive Archipelago Sea Chart snapshot (hotkey G). */
    static void openWorldChart(ServerPlayer p){
        new Bulletin(worldMap(p)).open(p);
    }

    private static void writePlayerPort(CompoundTag port,Realms realms,WorldChart.Site site){
        UUID owner=realms.sitePlayerOwner(site);
        if(owner==null)return;
        port.putBoolean("playerOwned",true);
        port.putString("nation",realms.independentName(owner));
    }

    static CompoundTag worldMap(ServerPlayer p){
        var l=p.serverLevel();
        var chart=WorldChart.of(l.getSeed());
        var realms=Realms.get(l);
        var polity=Polity.get(l);
        var b=new Bulletin("势力战略地图与实时海图","");
        var t=b.data();
        t.putBoolean("worldChart",true);
        boolean discovered=Campaign.astralDiscovered(p);
        t.putBoolean("astralDiscovered",discovered);
        t.putLong("worldSeed",l.getSeed());
        t.putDouble("pyaw",Math.toRadians(Mth.wrapDegrees(p.getYRot()+180.0f)));
        t.putDouble("px",p.getX());t.putDouble("pz",p.getZ());
        double wang=Wind.angle(l.getGameTime());
        t.putDouble("windRad",wang);
        t.putString("wind",Wind.compass(wang)+" · "+Wind.forceLabel(Wind.force(l.getGameTime())));
        t.putString("faction",realms.factionName(l,p.getUUID()));

        var portList=new ListTag();
        var sieges=Sieges.get(l);
        var capitals=new EnumMap<HarborStyle,WorldChart.Site>(HarborStyle.class);
        var siteNames=new HashMap<String,String>();
        for(var c:chart.capitals){
            var own=realms.owner(chart,c);
            capitals.put(c.style(),c);
            if(!discovered && Arcana.isSanctum(c))continue;
            siteNames.put(c.key(),c.name());
            var pt=new CompoundTag();
            pt.putInt("x",c.x());pt.putInt("z",c.z());
            pt.putString("name",c.name());
            pt.putString("nation",own==null?"无主":own.name());
            pt.putInt("owner",own==null?-1:own.flag().ordinal());
            pt.putInt("founder",c.style().ordinal());
            if(own!=null)pt.putString("strategy",polity.summary(l,own.flag()));
            writePlayerPort(pt,realms,c);
            pt.putBoolean("cap",true);pt.putBoolean("res",false);
            writePortSiege(pt,sieges,c,chart);
            portList.add(pt);
        }
        for(var tw:chart.towns){
            var own=realms.owner(chart,tw);
            var pt=new CompoundTag();
            pt.putInt("x",tw.x());pt.putInt("z",tw.z());
            pt.putString("name",tw.name().split(" · ")[0]);
            siteNames.put(tw.key(),pt.getString("name"));
            pt.putString("nation",own==null?"无主":own.name());
            pt.putInt("owner",own==null?-1:own.flag().ordinal());
            writePlayerPort(pt,realms,tw);
            pt.putBoolean("cap",false);pt.putBoolean("res",false);
            writePortSiege(pt,sieges,tw,chart);
            portList.add(pt);
        }
        for(var res:chart.resources){
            var own=realms.owner(chart,res);
            var pt=new CompoundTag();
            pt.putInt("x",res.x());pt.putInt("z",res.z());
            pt.putString("name",res.name().split(" · ")[0]);
            siteNames.put(res.key(),pt.getString("name"));
            pt.putString("nation",own==null?"无主资源岛":own.name());
            pt.putInt("owner",own==null?-1:own.flag().ordinal());
            writePlayerPort(pt,realms,res);
            pt.putBoolean("cap",false);pt.putBoolean("res",true);
            writePortSiege(pt,sieges,res,chart);
            portList.add(pt);
        }
        var colonies=Colonies.get(l);
        for(var site:chart.frontiers){
            var colony=colonies.colony(site.key());
            int level=colony.getInt("level");
            var pt=new CompoundTag();
            pt.putInt("x",site.x());pt.putInt("z",site.z());
            pt.putString("name",site.name().split(" · ")[0]);
            pt.putString("nation",level==0?"无主无人岛 · 可购地自立":colony.getString("name")+" · Lv"+level);
            pt.putInt("owner",-1);
            if(colony.hasUUID("owner")){
                UUID owner=colony.getUUID("owner");
                String name=realms.independentName(owner);
                pt.putBoolean("playerOwned",true);
                pt.putString("name",colony.getString("name"));
                if(!name.isEmpty())pt.putString("nation",name+" · Lv"+level);
            }
            pt.putBoolean("frontier",true);pt.putBoolean("cap",false);pt.putBoolean("res",false);
            portList.add(pt);
        }
        t.put("ports",portList);

        var linkList=new ListTag();
        var styles=new ArrayList<>(chart.nations.keySet());
        for(int i=0;i<styles.size();i++)for(int j=i+1;j<styles.size();j++){
            var a=styles.get(i);var c2=styles.get(j);
            if(!discovered && (a==HarborStyle.ASTRAL || c2==HarborStyle.ASTRAL))continue;
            var rel=realms.relation(a,c2);
            if(rel!=Realms.Relation.WAR && rel!=Realms.Relation.ALLY && rel!=Realms.Relation.TRADE)continue;
            var pa=capitals.get(a);var pb=capitals.get(c2);
            var ln=new CompoundTag();
            ln.putInt("ax",pa.x());ln.putInt("az",pa.z());ln.putInt("bx",pb.x());ln.putInt("bz",pb.z());
            ln.putString("rel",rel.name());
            linkList.add(ln);
        }
        t.put("links",linkList);

        var shipList=new ListTag();
        Keel leadShip=null;
        double leadDist=Double.POSITIVE_INFINITY;
        for(var s:Keel.all(l)){
            if(!s.own(p)||s.tag.getBoolean("wreck"))continue;
            var sp=new CompoundTag();
            sp.putString("name",s.name());sp.putDouble("x",s.position().x);sp.putDouble("z",s.position().z);
            sp.putString("mode",Navigation.mode(s.tag));sp.putInt("hp",s.percent());
            shipList.add(sp);
            double d2=s.position().distanceToSqr(p.position());
            if(d2<leadDist){leadDist=d2;leadShip=s;}
        }
        t.put("ships",shipList);
        var hero=Campaign.get(l).hero(p.getUUID());
        t.putBoolean("fleetDestActive",hero.getBoolean("fleetDestActive"));
        t.putInt("fleetDestX",hero.getInt("fleetDestX"));
        t.putInt("fleetDestZ",hero.getInt("fleetDestZ"));
        if(leadShip!=null){
            t.putDouble("fleetLeadX",leadShip.position().x);
            t.putDouble("fleetLeadZ",leadShip.position().z);
            t.putString("fleetLeadName",leadShip.name());
        }
        t.putInt("fleetCount",shipList.size());

        var selected=realms.faction(p.getUUID());
        if(selected==null){
            var nearest=chart.capitals.stream().filter(c->discovered || !Arcana.isSanctum(c))
                .min(Comparator.comparingDouble(c->Math.hypot(p.getX()-c.x(),p.getZ()-c.z()))).orElseThrow();
            var owner=realms.owner(chart,nearest);
            selected=owner==null?nearest.style():owner.flag();
        }
        t.putInt("defaultNation",selected.ordinal());
        writeStrategy(t,p,chart,realms,polity,capitals,siteNames);

        var hazList=new ListTag();
        // 2.3.0 Wider 1800m discovery radius for sparse sea resource points, Ocean Trial Realms & Frontier Trial Realms!
        for(var f:Reefs.nearby(l.getSeed(),chart,p.getBlockX(),p.getBlockZ(),1800)){
            var hz=new CompoundTag();
            hz.putInt("x",f.x());hz.putInt("z",f.z());hz.putInt("kind",f.kind());hz.putString("label",f.label());
            hazList.add(hz);
        }
        var cult=AbyssalCult.get(l);
        long now=l.getGameTime();
        for(var s:AbyssalCult.sanctums(l.getSeed())){
            var hz=new CompoundTag();
            boolean pure=cult.isPurified(s.id(),now);
            hz.putInt("x",s.x());hz.putInt("z",s.z());
            hz.putInt("kind",pure?4:2);
            hz.putString("label",(pure?"[已净化] ":"[渊潮密坛] ")+s.name()+(s.grand()?" ★主坛":"")+" · 仪式"+cult.ritual()+"%");
            hazList.add(hz);
        }
        if(cult.isBossActive()){
            var hz=new CompoundTag();
            hz.putInt("x",cult.root.getInt("bossX"));hz.putInt("z",cult.root.getInt("bossZ"));
            hz.putInt("kind",3);
            hz.putString("label","★ 深渊潮主 · 渊海古神化身（终局Boss）");
            hazList.add(hz);
        }
        t.put("hazards",hazList);
        return t;
    }

    private static void writePortSiege(CompoundTag pt, Sieges sieges, WorldChart.Site site, WorldChart chart){
        var st=sieges.siegeAt(site);
        if(st==null)return;
        var atk=HarborStyle.CODEC.byName(st.getString("attacker"));
        String atkName=atk==null?"攻城军":chart.nations.get(atk).name();
        int pct=(int)Math.round(st.getDouble("progress"));
        String ev=st.getString("lastEvent");
        pt.putInt("siegePct",pct);
        pt.putInt("siegeAttacker",atk==null?-1:atk.ordinal());
        pt.putString("siegeSummary",atkName+"围攻中 · "+Sieges.stageLabel(pct)+" "+pct+"%"+(ev.isEmpty()?"":"（"+ev+"）"));
    }

    private static String shortName(HarborStyle n){
        return switch(n){
            case SOUTHERN -> "莱万特"; case NORTHERN -> "诺斯"; case NEUTRAL -> "自由港";
            case SAKURA -> "大宁"; case SAFFRON -> "萨法尔"; case LAGOON -> "南洋";
            case CORSAIR -> "黑湾"; case FOUNDRY -> "莱茵"; case ASTRAL -> "天驱";
            case WINDMILL -> "泽兰"; case WILD -> "";
        };
    }

    private static void writeStrategy(CompoundTag t, ServerPlayer viewer, WorldChart chart, Realms realms,
                                      Polity polity, Map<HarborStyle,WorldChart.Site> capitals, Map<String,String> siteNames){
        var level=viewer.serverLevel();
        var exchange=Exchange.get(level);
        var quotes=exchange.root.getList("corps",Tag.TAG_COMPOUND);
        var listed=exchange.listedCorps();
        long now=WorldTime.now(level);
        int tier=viewer.isCreative()?4:Exchange.statusTier(level,viewer.getUUID());
        var nations=new ListTag();
        var markers=new ListTag();
        for(var n:Polity.NATIONS){
            var nation=chart.nations.get(n);
            var doctrine=Polity.doctrine(n);
            var seat=Commonwealth.seat(level,n);
            var refuge=seat==null?Sieges.siteByKey(chart,Commonwealth.state(level,n).getString("seat")):seat;
            var capital=refuge==null?capitals.get(n):refuge;
            var force=Commonwealth.forces(level,n);
            var status=Commonwealth.status(level,n,seat);
            var ledger=polity.ledger(n);
            var counts=polity.controlledSites(level,n);
            var info=new CompoundTag();
            info.putInt("id",n.ordinal());
            info.putString("name",nation.name());
            info.putString("shortName",shortName(n));
            int playerStanding=realms.standing(viewer.getUUID(),n);
            info.putInt("playerStanding",playerStanding);
            info.putString("playerStandingLabel",Realms.standingLabel(playerStanding));
            info.putString("port",nation.port());
            info.putBoolean("mainstream",doctrine.mainstream());
            boolean fallen=Commonwealth.extinct(level,n);
            info.putBoolean("noSeat",refuge==null);
            info.putBoolean("hasRuler",!fallen && doctrine.hasRuler());
            info.putString("regime",doctrine.regime());
            info.putString("trait",doctrine.traitSummary()+" · "+force.detail());
            info.putString("government",status+" "+(refuge==null?"无驻地":refuge.name())+" · 厌战 "+Commonwealth.wear(level,n));
            if(!fallen && doctrine.hasRuler())info.putString("ruler",polity.ruler(n).name);
            info.putString("stance",ledger.stance.label);
            info.putInt("treasury",ledger.treasury);
            info.putInt("supplies",ledger.supplies);
            info.putInt("army",force.total());
            info.putInt("ships",polity.totalShips(n));
            info.putInt("reserveShips",ledger.reserveShips);
            info.putInt("capitals",counts[0]);info.putInt("towns",counts[1]);info.putInt("resources",counts[2]);
            boolean hidden=n==HarborStyle.ASTRAL && !t.getBoolean("astralDiscovered");
            info.putBoolean("hidden",hidden);
            info.putInt("capX",hidden?0:capital.x());info.putInt("capZ",hidden?0:capital.z());
            info.putInt("reach",nation.reach());info.putBoolean("free",nation.free());
            var wars=new StringJoiner("、").setEmptyValue("无");
            var allies=new StringJoiner("、").setEmptyValue("无");
            var standings=new ListTag();
            for(var other:Polity.NATIONS){
                var entry=new CompoundTag();
                entry.putInt("id",other.ordinal());
                entry.putString("shortName",shortName(other));
                entry.putInt("value",realms.factionStanding(n,other));
                standings.add(entry);
                if(other==n)continue;
                var rel=realms.relation(n,other);
                if(rel==Realms.Relation.WAR)wars.add(chart.nations.get(other).name());
                if(rel==Realms.Relation.ALLY || rel==Realms.Relation.TRADE)allies.add(chart.nations.get(other).name());
            }
            info.putString("wars",wars.toString());info.putString("allies",allies.toString());
            info.put("standings",standings);

            var corps=new ListTag();
            for(var corp:listed){
                if(corp.nation!=n)continue;
                var quote=quotes.getCompound(corp.id);
                var entry=new CompoundTag();
                entry.putInt("id",corp.id);
                entry.putBoolean("stWarn",quote.getBoolean("stWarn"));
                entry.putString("ticker",corp.ticker);entry.putString("name",corp.name);
                entry.putInt("price",quote.getInt("price"));entry.putInt("open",quote.getInt("open"));
                entry.putInt("prevClose",quote.getInt("prevClose")>0?quote.getInt("prevClose"):quote.getInt("open"));
                entry.putString("lastReport",Exchange.visibleReport(quote,"lastReport",tier,now));
                entry.putString("lastAnnual",Exchange.visibleReport(quote,"lastAnnualReport",tier,now));
                corps.add(entry);
            }
            info.put("corps",corps);

            var fleetNames=new HashMap<String,String>();
            var fleets=new ListTag();
            for(var fleet:polity.fleetsOf(n)){
                if(hidden || fallen)break;
                fleetNames.put(fleet.id,fleet.name);
                var entry=new CompoundTag();
                var commander=polity.officer(fleet.commanderId);
                entry.putString("name",fleet.name);
                entry.putString("commander",commander==null?"分舰长":commander.name);
                entry.putString("mission",fleet.mission.label);
                entry.putInt("ships",fleet.ships);entry.putInt("maxShips",fleet.maxShips);
                entry.putInt("troops",fleet.troops);entry.putInt("strength",fleet.strength);
                entry.putDouble("x",fleet.x);entry.putDouble("z",fleet.z);
                boolean hiddenTarget=!t.getBoolean("astralDiscovered")
                    && capitals.get(HarborStyle.ASTRAL).key().equals(fleet.targetSite);
                if(!hiddenTarget){
                    entry.putDouble("targetX",fleet.targetX);entry.putDouble("targetZ",fleet.targetZ);
                }
                entry.putString("targetName",siteNames.getOrDefault(fleet.targetSite,""));
                entry.putBoolean("flagship",fleet.hasFlagship);
                entry.putBoolean("rebuilding",fleet.status==Polity.FleetStatus.REBUILDING);
                fleets.add(entry);
                var marker=entry.copy();
                marker.putInt("owner",n.ordinal());
                if(commander==null)marker.remove("commander");
                markers.add(marker);
            }
            info.put("fleets",fleets);

            var officers=new ListTag();
            if(!fallen)for(var officer:polity.officersOf(n)){
                var entry=new CompoundTag();
                entry.putString("title",officer.title);entry.putString("name",officer.name);
                entry.putString("personality",officer.personality.label);
                entry.putInt("command",officer.command);entry.putInt("stewardship",officer.stewardship);
                entry.putInt("loyalty",officer.loyalty);
                entry.putString("status",switch(officer.status){
                    case AT_COURT -> refuge==null?"撤离中":refuge.name(); case AT_SEA -> "随舰出海"; case RECOVERING -> refuge==null?"撤离休养":refuge.name()+"休整";
                });
                entry.putString("fleet",fleetNames.getOrDefault(officer.fleetId,""));
                officers.add(entry);
            }
            info.put("officers",officers);
            info.putBoolean("leaderless",!fallen && polity.isLeaderless(n,now));
            info.putInt("mysticCount",fallen?0:polity.mysticsOf(n).size());
            nations.add(info);
        }
        t.put("polities",nations);
        t.put("strategicFleets",markers);

        var news=new ListTag();
        var feed=exchange.visibleNews(viewer.getUUID(),tier,now);
        for(int i=0;i<Math.min(18,feed.size());i++) news.add(feed.get(i));
        t.put("news",news);
    }
}
