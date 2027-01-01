package cn.archipelago;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.sounds.*;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import static cn.archipelago.Folk.Job.*;
import static cn.archipelago.WorldChart.*;

final class Settlements {
    private static final int[] GUARD_BRANCH={2,0,2,1,2};
    static boolean safe(Level l,BlockPos p){
        if(!l.hasChunkAt(p)||!l.getWorldBorder().isWithinBounds(p))return false;
        return safeLoaded(l,p);
    }
    private static boolean safeLoaded(Level l,BlockPos p){
        var feet=l.getBlockState(p);
        if(feet.is(net.minecraft.world.level.block.Blocks.FIRE) || feet.is(net.minecraft.world.level.block.Blocks.SOUL_FIRE)
            || feet.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW) || feet.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH))return false;
        if(!passable(l,p) || !passable(l,p.above()))return false;
        var floor=l.getBlockState(p.below());
        if(floor.isAir()||floor.is(net.minecraft.world.level.block.Blocks.MAGMA_BLOCK)||floor.is(net.minecraft.world.level.block.Blocks.CACTUS)
           ||floor.is(net.minecraft.tags.BlockTags.LEAVES)||floor.is(net.minecraft.tags.BlockTags.CAMPFIRES))return false;
        return floor.isFaceSturdy(l,p.below(),net.minecraft.core.Direction.UP);
    }
    static boolean passable(Level l,BlockPos p){
        var state=l.getBlockState(p);
        return state.isAir()||state.is(net.minecraft.world.level.block.Blocks.SHORT_GRASS)||
            state.is(net.minecraft.world.level.block.Blocks.FERN)||state.is(net.minecraft.tags.BlockTags.SMALL_FLOWERS);
    }
    static BlockPos nearby(Level l,BlockPos point,int r){
        return nearby(l,point,r,Set.of());
    }
    static BlockPos nearby(Level l,BlockPos point,int r,Set<BlockPos> reserved){
        var border=l.getWorldBorder();
        int lastCx=Integer.MIN_VALUE,lastCz=Integer.MIN_VALUE;
        boolean chunkLoaded=false;
        for(int i=0;i<=r;i++)for(int dx=-i;dx<=i;dx++)for(int dz=-i;dz<=i;dz++)if(Math.max(Math.abs(dx),Math.abs(dz))==i){
            int px=point.getX()+dx,pz=point.getZ()+dz;
            int cx=px>>4,cz=pz>>4;
            if(cx!=lastCx || cz!=lastCz){
                lastCx=cx;lastCz=cz;
                chunkLoaded=l.hasChunk(cx,cz);
            }
            if(!chunkLoaded)continue;
            for(int dy:new int[]{0,1,-1,2,-2}){
                var p=new BlockPos(px,point.getY()+dy,pz);
                if(!reserved.contains(p)&&border.isWithinBounds(p)&&safeLoaded(l,p))return p;
            }
        }
        return null;
    }
    static void tick(LevelTickEvent.Post e){
        if(!(e.getLevel() instanceof ServerLevel level) || !(level.getChunkSource().getGenerator() instanceof IslandGenerator))return;
        WorldTime.tick(level);
        SaveMigration.checkAutoMigrate(level);
        WorldDirector.tick(level);
        Navigation.tick(level);
        Watch.syncPositions(level);
        Sieges.tick(level);
        Salvage.tick(level);
        AbyssalCult.tick(level);
        Tournaments.tickPreparations(level);
        if(level.getGameTime()%10!=0)return;
        boolean scanMonsters=Monsters.needsTick(level);
        List<Mob> monsters=scanMonsters?new ArrayList<>():List.of();
        Map<String,Folk> live=new HashMap<>();
        var folkIt=Folk.ALL_LIVE.iterator();
        while(folkIt.hasNext()){
            Folk f=folkIt.next();
            if(f==null || !f.isAddedToLevel() || f.isRemoved() || !f.isAlive()){folkIt.remove();continue;}
            if(f.level()==level && live.putIfAbsent(f.key,f)!=null)f.discard();
        }
        if(scanMonsters){
            var mobIt=Monsters.LIVE.iterator();
            while(mobIt.hasNext()){
                Mob mob=mobIt.next();
                if(mob==null || !mob.isAddedToLevel() || mob.isRemoved() || !mob.isAlive()){mobIt.remove();continue;}
                if(mob.level()==level && Monsters.isMonster(mob))monsters.add(mob);
            }
            Monsters.tick(level,monsters);
        }
        var active=new HashSet<String>();
        var chart=WorldChart.of(level.getSeed());
        var data=Campaign.get(level);
        var allShips=Keel.all(level);
        Site sanctum=null;
        for(var cap:chart.capitals)if(Arcana.isSanctum(cap)){sanctum=cap;break;}
        boolean checkDiscovery=level.getGameTime()%20==0;
        if(checkDiscovery)AstralOrder.stock(level);
        for(ServerPlayer player:level.players()){
            if(player.isSpectator() || !player.isAlive())continue;
            if(checkDiscovery && sanctum!=null)discoverAstral(level,player,sanctum,data);
            var site=chart.at(player.getBlockX(),player.getBlockZ());
            if(site!=null && level.getGameTime()%20==0){
                data.town(site,level);
                QuayAccess.restoreNearby(level,site,player.blockPosition());
                if(level.getGameTime()%100==0)syncFlags(level,site);
                populate(level,player,chart,site,live,active,data);
                staff(level,player,site,live,active,data);
            }else if(site!=null){
                // Keep existing town NPCs alive on the off-beat 10-tick cycle without re-scanning all plots
                boolean siteSiege=Sieges.get(level).siegeAt(site)!=null;
                for(var f:live.values())if(f.site!=null && f.site.key().equals(site.key())){
                    int keepR=(siteSiege || f.getTarget()!=null)?156:104;
                    if(f.officerId.isEmpty() || f.distanceToSqr(player)<=keepR*keepR)active.add(f.key);
                }
            }
            FollowerTravel.update(player,allShips);
            data.party(level,player,live,active);
            Contracts.maintainSquad(level,player,live,active,data,chart);
            if(level.getGameTime()%40==0)Contracts.tickTrackingCompasses(level,player);
            if(checkDiscovery)HarborMusic.syncPlayer(level,player,allShips);
            for(var f:live.values())if((f.key.startsWith("sortie:") || f.key.startsWith("landing:")) && f.site!=null
                && Sieges.get(level).siegeAt(f.site)!=null && f.distanceToSqr(player)<=175*175)active.add(f.key);
        }
        // Keep active siege sortie & amphibious landing squads alive when observed via playerActive siege state
        var observedBattles=new HashMap<String,Boolean>();
        for(var f:live.values()){
            if(f.key.startsWith("nearfish:") && f.isPassenger()){active.add(f.key);continue;}
            if((f.key.startsWith("sortie:") || f.key.startsWith("landing:")) && f.site!=null
                && observedBattles.computeIfAbsent(f.site.key(),k->Sieges.get(level).siegeAt(f.site)!=null && Sieges.hasLiveObserver(level,f.site)))active.add(f.key);
        }
        CivicLife.tick(level,live,active);
        Tournaments.tick(level,live,active);
        WanderingMystics.tick(level,live,active);
        Colonies.tick(level,live,active);
        RealEstate.tick(level,live,active);
        CorsairWay.tick(level,live,active);
        for(var ship:allShips)if(!ship.tag.getBoolean("wreck"))
            Watch.project(ship,allShips,Watch.crew(ship),live,active);
        Watch.tickCastaways(level,allShips,live,active);
        for(var f:live.values())if(!active.contains(f.key))f.discard();
    }
    // Track the last colour per cloth block so partially loaded flags converge
    // without loading chunks or restoring destroyed blocks and player edits.
    static void syncFlags(ServerLevel l,Site site){
        if(site.frontier() || site.resource())return;
        var ctrl=WorldDirector.controlOf(l,WorldChart.of(l.getSeed()),site);
        if(ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED)return;
        var bannerStyle=ctrl.dressStyle();
        var data=Campaign.get(l);
        var town=data.town(site,l);
        if(bannerStyle==site.style() && !town.contains("flagCloth"))return;
        var plan=HarborPiece.plan(site,l.getSeed());
        var next=HarborPlan.flagColor(bannerStyle);
        var painted=Campaign.section(town,"flagCloth");
        for(var q:plan.flagCloth){
            if(!l.hasChunkAt(q))continue;
            var current=l.getBlockState(q);
            String key=Long.toString(q.asLong());
            if(current.is(next))continue;
            var previous=IslandLayout.HarborStyle.CODEC.byName(painted.getString(key),site.style());
            if(!current.is(plan.accent) && (previous==IslandLayout.HarborStyle.WILD || !current.is(HarborPlan.flagColor(previous))))continue;
            if(l.setBlock(q,next.defaultBlockState(),2)){
                if(next==plan.accent)painted.remove(key);else painted.putString(key,bannerStyle.getSerializedName());
                data.setDirty();
            }
        }
        if(painted.isEmpty())town.remove("flagCloth");
    }

    static void discoverAstral(ServerLevel l,ServerPlayer p,Site sanctum,Campaign data){
        if(Math.hypot(p.getX()-sanctum.x(),p.getZ()-sanctum.z())>260)return;
        var hero=data.hero(p.getUUID());
        if(hero.getBoolean("astralDiscovered"))return;
        hero.putBoolean("astralDiscovered",true);
        data.setDirty();
        l.playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,1,1);
        ArcanaVfx.runeCircle(l,p.position(),2.5,6,0xc1a2ff);
        Campaign.msg(p,"迷雾散开！你亲手发现了隐世的「天驱隐修会 · 天驱总坛」（"+sanctum.x()+", "+sanctum.z()+"），已永久标注在航海图上！");
    }
    static IslandLayout.HarborStyle staffStyle(ServerLevel l,Site site,Folk.Job role,IslandLayout.HarborStyle original){
        if(!role.armed())return original;
        var ctrl=WorldDirector.controlOf(l,WorldChart.of(l.getSeed()),site);
        return ctrl.kind()==WorldDirector.ControlKind.UNCLAIMED?original:ctrl.dressStyle();
    }
    static void staff(ServerLevel level,ServerPlayer player,Site s,Map<String,Folk> live,Set<String> active,Campaign data) {
        var works=Works.projects(data);
        for(int i=0;i<works.size();i++){
            var j=works.getCompound(i);
            if(!j.getBoolean("done") || !j.getString("site").equals(s.key()))continue;
            var b=Works.blueprint(j);var base=BlockPos.of(j.getLong("base"));
            if(base.distSqr(player.blockPosition())>72*72)continue;
            var role=switch(b.kind){
                case HOUSE,CLINIC->CITIZEN;case FARM->FARM;case MARKET,STORE,EXCHANGE->TRADE;
                case BARRACKS->OFFICER;case SMITH->SMITH;case INN->INN;case HALL->LORD;
                case WALL->null;default->GUARD;
            };
            if(role==null || role==GUARD && RealEstate.isLawlessSite(level,s))continue;
            String key="b:"+i;
            if(!active.add(key))continue;
            var style=staffStyle(level,s,role,b.style);
            var existing=live.get(key);
            if(existing!=null){
                if(existing.style==style && existing.job==role)continue;
                existing.discard();
            }
            if(data.cooling(key,level.getGameTime()) || level.getGameTime()%40!=0)continue;
            int dx=b.turn==1?-b.w:b.turn==3?b.w:0,dz=b.turn==0?b.d:b.turn==2?-b.d:0;
            BlockPos pos=nearby(level,base.offset(dx,1,dz),3);
            if(pos==null)continue;
            var f=new Folk(Folk.TYPE.get(),level);f.key=key;f.site=s;f.home=pos;
            long id=SeaTerrain.mix(level.getSeed(),base.getX(),base.getZ());
            f.dress(role,style,Folk.identity(style,id),role==LORD?5:role==OFFICER?4:3,0,id);
            f.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,90*b.turn,0);level.addFreshEntity(f);
        }
    }
    static void populate(ServerLevel l,ServerPlayer u,WorldChart chart,Site s,Map<String,Folk> live,Set<String> active,Campaign data){
        // 2.15.0 Uninhabited frontier islands & unclaimed resource islands MUST NEVER spawn town/port NPCs!
        if(s.frontier())return;
        var siteCtrl=WorldDirector.controlOf(l,chart,s);
        if(s.resource() && siteCtrl.kind()==WorldDirector.ControlKind.UNCLAIMED)return;
        projectOfficers(l,u,s,live,active);
        AstralOrder.populate(l,u,s,live,active,data);
        Tournaments.populateDockMaster(l,u,s,live,active,data);
        Folk.Job[] port={OFFICER,TRADE,GUARD,CITIZEN,FISH,INN,SMITH,GUARD,CITIZEN,FARM,WOOD,MINE,GUARD,CITIZEN,TRADE,
            s.capital()?GUARD:LORD};
        var town=data.town(s,l);
        int available=town.getInt("guard");
        for(int i=0;i<(s.capital()?64:s.resource()?5:16);i++){
            if(i==15 && s.capital())continue;
            int x,z;
            Folk.Job role=port[i%port.length];
            if(s.resource()){
                x=i%2==0?-4:4;z=79+i;
                role=i==0?TRADE:i==1?GUARD:switch(s.kind()){
                    case 0,12->MINE;case 1->OFFICER;case 3,13->FARM;case 4->WOOD;case 5,9->SMITH;case 6,10->FISH;
                    case 11->BANDIT;default->CITIZEN;};
            }else if(i<8){x=i%2==0?-1:1;z=25-i/2*2;}
            else if(i==15 && !s.capital()){
                // 1.9.5 Subordinate town Lord sits indoors on 1st floor of West Grand Hall!
                x=-(s.style()==IslandLayout.HarborStyle.NORTHERN?22:21);
                z=5;
            }else if(i<16){x=(i%4-2)*4;z=i<12?15:11;}
            else {
                int k=i-16;
                if(k<28){x=(k%2==0?-1:1)*(k%4<2?100:102);z=-150+k/4*28;}
                else {x=-135+(k-28)%10*30;z=k<38?-140:-100;}
                if(k==0 || k==1)role=LORD;
            }
            // Pirate ports have officers and militia during sieges, but no civic watch.
            if(role==GUARD && !s.resource() && RealEstate.isLawlessSite(l,s))role=CITIZEN;
            if(role.armed() && role!=BANDIT && available--<=0)continue;
            var pos=new BlockPos(s.x()+s.rotateX(x,z),66,s.z()+s.rotateZ(x,z));
            // 2.4.1 Keep functional/combat NPCs at full 104b range, tighten pure ambient background citizens to 68b (zero gameplay loss!)
            boolean ambientRole=!role.armed() && role!=TRADE && role!=INN && role!=SMITH;
            int activeR=ambientRole?68:104;
            if(pos.distSqr(u.blockPosition())>activeR*activeR)continue;
            String key="c:"+s.key()+":"+i;
            if(!active.add(key))continue;
            var ctrl=WorldDirector.controlOf(l,chart,s);
            var polity=ctrl.nation();
            var style=role.armed() && ctrl.kind()!=WorldDirector.ControlKind.UNCLAIMED?ctrl.dressStyle()
                :s.resource()?Outpost.palette(s.kind()):s.style();
            int generation=role==LORD?town.getInt("localMysticSuccessor_"+i):0;
            long id=SeaTerrain.mix(l.getSeed()+i+65537L*generation,s.x(),s.z());
            String name=Folk.identity(style,id);
            int branch=role==GUARD?GUARD_BRANCH[Math.floorMod(i,GUARD_BRANCH.length)]:0;
            Folk old=live.get(key);
            if(old!=null){
                if(old.job!=role || old.style!=style || old.branch!=branch || !old.person.equals(name))old.discard();
                else continue;
            }
            if(l.getGameTime()%40!=0 || data.cooling(key,l.getGameTime()))continue;
            var valid=nearby(l,pos,4);
            if(valid==null)continue;
            var f=new Folk(Folk.TYPE.get(),l);
            f.site=s;f.key=key;f.home=valid;f.index=i;
            if(ctrl.kind()==WorldDirector.ControlKind.PLAYER_FIEF && role.armed() && role!=BANDIT){
                f.customTitle=role==LORD?"直辖城主代政":role==OFFICER?"直辖守备官":"直辖城防卫";
            }
            if(role==LORD){
                f.mystic=true;
                f.mysticPath=Arcana.orthodoxPathFor(style,id);
                f.mysticTier=2;
            }
            f.dress(role,style,name,role==LORD?5:role==OFFICER?4:role==BANDIT?2:3,branch,id);
            if(role==GUARD && ctrl.kind()!=WorldDirector.ControlKind.UNCLAIMED){
                var health=f.getAttribute(Attributes.MAX_HEALTH);
                double base=health.getBaseValue();
                double fortified=Polity.garrisonPower(ctrl.dressStyle(),base);
                if(fortified>base){
                    health.setBaseValue(fortified);
                    f.setHealth(f.getMaxHealth());
                }
            }
            f.moveTo(valid.getX()+.5,valid.getY(),valid.getZ()+.5,0,0);l.addFreshEntity(f);
        }
    }

    private static void projectOfficers(ServerLevel l,ServerPlayer u,Site site,Map<String,Folk> live,
                                        Set<String> active){
        if(site.frontier())return;
        var chart=WorldChart.of(l.getSeed());
        if(site.resource() && WorldDirector.controlOf(l,chart,site).kind()==WorldDirector.ControlKind.UNCLAIMED)return;
        var state=Polity.get(l);
        var realm=Realms.get(l).owner(chart,site);
        boolean siteSiege=Sieges.get(l).siegeAt(site)!=null;
        var occupied=new HashSet<BlockPos>();
        for(var o:state.stationedAt(site)){
            boolean firstSeat=o.office==Polity.Office.RULER;
            if(firstSeat && state.isLeaderless(o.nation,WorldTime.now(l)))continue; // 2.0.0 Throne stands vacant during interregnum!
            Folk.Job role=firstSeat?(Polity.hasRuler(o.nation)?RULER:LORD):OFFICER;
            int slot=o.office.ordinal();
            // 1.9.5 Position Rulers & Cabinet Officers indoors on 1st floor of StateHall (y=69) or Town West Grand Hall (y=66)!
            int x, z, y;
            if(site.resource()){
                x=(slot%3-1)*2;z=78+slot/3;y=IslandLayout.PLAZA_Y+1;
            }else if(site.capital()){
                int palaceX=CapitalMap.of(site.style()).palaceX;
                y=IslandLayout.PLAZA_Y+4; // StateHall 1st-floor walkable deck is y=69!
                int[] off=switch(o.office){
                    case RULER -> new int[]{0,-81};       // Directly before the raised throne dais
                    case ADMIRAL -> new int[]{-2,-79};
                    case MARSHAL -> new int[]{2,-79};
                    case TREASURER -> new int[]{-2,-77};
                    case COMMODORE -> new int[]{2,-77};
                    case CHANCELLOR -> new int[]{-2,-75};
                    case GUILDMASTER -> new int[]{2,-75};
                    case INQUISITOR -> new int[]{-2,-73};
                    case WARLORD_1 -> new int[]{-2,-79};
                    case WARLORD_2 -> new int[]{2,-79};
                    case WARLORD_3 -> new int[]{-2,-76};
                    case WARLORD_4 -> new int[]{2,-76};
                    case WARLORD_5 -> new int[]{0,-73};
                };
                x=palaceX+off[0];
                z=off[1];
                if(realm!=null && realm.flag()!=o.nation)z=Math.min(-70,z+4);
            }else{
                int hallX=-(site.style()==IslandLayout.HarborStyle.NORTHERN?22:21);
                y=IslandLayout.PLAZA_Y+1;
                x=hallX+(firstSeat?0:(slot%2==0?-2:2));
                z=firstSeat?5:(6+(slot%3));
            }
            var pos=new BlockPos(site.x()+site.rotateX(x,z),y,site.z()+site.rotateZ(x,z));
            String key="off:"+o.id;
            var old=live.get(key);
            boolean current=old!=null && !old.isRemoved() && old.site!=null && old.site.key().equals(site.key())
                && old.person.equals(o.name) && old.job==role && old.customTitle.equals(o.title);
            if(current){
                occupied.add(old.home);
                int keepR=(siteSiege || old.getTarget()!=null)?156:104;
                if(old.distanceToSqr(u)<=keepR*keepR)active.add(key);
                continue;
            }
            int spawnR=siteSiege?150:109;
            if(pos.distSqr(u.blockPosition())>spawnR*spawnR || active.contains(key) || l.getGameTime()%40!=0)continue;
            var valid=nearby(l,pos,3,occupied);
            if(valid==null || u.distanceToSqr(valid.getX()+.5,valid.getY(),valid.getZ()+.5)>spawnR*spawnR)continue;
            if(old!=null && !old.isRemoved())old.discard();
            var f=new Folk(Folk.TYPE.get(),l);
            f.site=site;f.key=key;f.home=valid;f.index=firstSeat?15:64+slot;
            f.officerId=o.id;f.customTitle=o.title;
            long officerSeed=SeaTerrain.mix(l.getSeed(),o.nation.ordinal(),slot);
            // 1.9.5 Every Ruler & Cabinet Officer is an empowered Mystic who joins defense during port wars/landings!
            f.mystic=true;
            f.mysticPath=(o.mysticPath>=0 && Arcana.isOrthodox(o.mysticPath))
                ? o.mysticPath : Arcana.orthodoxPathFor(o.nation,officerSeed);
            f.mysticTier=Math.max(firstSeat?3:2,o.mysticTier);
            f.dress(role,o.nation,o.name,role==RULER?6:5,0,officerSeed);
            var hpAttr=f.getAttribute(Attributes.MAX_HEALTH);
            if(hpAttr!=null){
                hpAttr.setBaseValue(hpAttr.getBaseValue()+(firstSeat?24:12));
                f.setHealth(f.getMaxHealth());
            }
            var color=o.nation==IslandLayout.HarborStyle.CORSAIR
                ? (firstSeat?net.minecraft.ChatFormatting.DARK_RED:net.minecraft.ChatFormatting.LIGHT_PURPLE)
                : (firstSeat?net.minecraft.ChatFormatting.GOLD:net.minecraft.ChatFormatting.AQUA);
            // 1.9.5 Clean overhead nameplate without pathway parentheses
            f.setCustomName(net.minecraft.network.chat.Component.literal("★ "+o.title+" · "+o.name).withStyle(color));
            f.setCustomNameVisible(true);
            f.moveTo(valid.getX()+.5,valid.getY(),valid.getZ()+.5,site.yaw(),0);
            if(l.addFreshEntity(f)){
                occupied.add(valid);
                active.add(key);
                live.put(key,f);
            }
        }
    }
}
