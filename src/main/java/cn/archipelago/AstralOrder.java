package cn.archipelago;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import static cn.archipelago.IslandLayout.HarborStyle.ASTRAL;
import static cn.archipelago.IslandLayout.HarborStyle.CORSAIR;

final class AstralOrder {
    private static final String BRANCH="astral_branch:";
    private static final String HQ="astral_hq:";
    private static final int CHART_STANDING=30;
    private static final int QUEST_COUNT=3;
    private static final int[] FAVOR={10,12,16};
    private static final int[] QUEST_SILVER={125,180,220};
    private static final String[] QUEST_NAMES={"收集秘仪材料","讨伐群岛与遗迹怪物","护送秘仪典籍"};

    private record Offer(String id,Item item,int price,String stock,int equipmentTier,int formulaPath,int formulaStage,int relicQuality) {
        Offer(String id,Item item,int price){this(id,item,price,"",0,-1,0,-1);}
        Offer(String id,Item item,int price,String stock){this(id,item,price,stock,0,-1,0,-1);}
        Offer(String id,Item item,int price,String stock,int equipmentTier){this(id,item,price,stock,equipmentTier,-1,0,-1);}
        static Offer relic(String id,Item item,int price,String stock,int quality){
            return new Offer(id,item,price,stock,0,-1,0,quality);
        }
        static Offer formula(int path,int stage,int price){
            return new Offer("formula_"+path+"_"+stage,OccultItems.PATHWAY_FORMULA.get(),price,"",0,path,stage,-1);
        }
        ItemStack stack(ServerLevel level){
            if(formulaPath>=0)return OccultItems.formulaStack(formulaPath,formulaStage);
            if(relicQuality>=0)return Relics.withQuality(item,relicQuality);
            return equipmentTier==0?new ItemStack(item):FactionGear.forgeEnchanted(level,ASTRAL,equipmentTier,"weapon");
        }
        String displayName(){
            if(formulaPath>=0)return "秘方 · "+Arcana.PATHS[formulaPath].name()+"（"+Arcana.formulaStageName(formulaStage)+"）";
            if(relicQuality>=0)return "法宝 · ["+Relics.QUALITY_NAMES[relicQuality]+"] "+item.getDescription().getString();
            return item.getDescription().getString();
        }
    }

    private static List<Item> materials(){
        return List.of(
            OccultItems.ANCIENT_IRON_CORE.get(),OccultItems.MIST_RESIDUE.get(),OccultItems.EARTH_CRYSTAL.get(),
            OccultItems.THUNDER_AMBER.get(),OccultItems.ETHER_STEAM_CORE.get(),OccultItems.PHANTOM_INCENSE.get(),
            OccultItems.SUN_GOLD_DUST.get(),OccultItems.FROST_RUNE_STONE.get(),
            OccultItems.ABYSSAL_SALT.get(),OccultItems.MITHRIL_DUST.get(),OccultItems.SOUL_EMBER.get(),
            OccultItems.ASTRAL_SAND.get(),OccultItems.TIDAL_CORAL_CORE.get(),OccultItems.VOID_QUARTZ.get()
        );
    }

    private static boolean branch(WorldChart.Site site){
        return site!=null && site.capital() && site.style()!=ASTRAL && site.style()!=CORSAIR;
    }

    static boolean isSeller(Folk f){
        return f.job==Folk.Job.TRADE && f.style==ASTRAL && f.site!=null
            && (f.key.equals(BRANCH+f.site.key()) && branch(f.site)
                || f.key.equals(HQ+f.site.key()) && Arcana.isSanctum(f.site));
    }

    static void populate(ServerLevel l,ServerPlayer p,WorldChart.Site site,Map<String,Folk> live,Set<String> active,Campaign data){
        boolean hq=Arcana.isSanctum(site);
        if(!hq && !branch(site))return;
        String key=(hq?HQ:BRANCH)+site.key();
        // All capitals share the waterfront plaza, with the shop next to the market stalls.
        int x=7,z=17;
        var anchor=new BlockPos(site.x()+site.rotateX(x,z),IslandLayout.PLAZA_Y+1,site.z()+site.rotateZ(x,z));
        if(anchor.distSqr(p.blockPosition())>104*104 || active.contains(key))return;
        if(live.containsKey(key)){
            active.add(key);
            return;
        }
        if(l.getGameTime()%40!=0 || data.cooling(key,l.getGameTime()))return;
        var pos=Settlements.nearby(l,anchor,5);
        if(pos==null)return;
        long id=SeaTerrain.mix(l.getSeed(),site.x(),site.z());
        var clerk=new Folk(Folk.TYPE.get(),l);
        clerk.site=site;clerk.key=key;clerk.home=pos;
        clerk.customTitle=hq?"天驱总行大执事":"天驱分店执事";
        clerk.dress(Folk.Job.TRADE,ASTRAL,Folk.identity(ASTRAL,id),hq?4:2+Math.floorMod(id,2),0,id);
        clerk.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,90*site.turn(),0);
        if(l.addFreshEntity(clerk)){
            live.put(key,clerk);
            active.add(key);
        }
    }

    private static long month(ServerLevel l){return Campaign.day(l)/30;}

    static CompoundTag stock(ServerLevel l){
        var data=Campaign.get(l);
        long month=month(l);
        var stock=data.root.getCompound("astralShop");
        if(!stock.contains("month") || stock.getLong("month")!=month){
            stock=new CompoundTag();
            stock.putLong("month",month);
            for(int i=0;i<materials().size();i++){
                stock.putInt("material"+i,6);
            }
            for(int i=0;i<4;i++){
                stock.putInt("relic"+i,1);
            }
            stock.putInt("abyss",2);stock.putInt("star",2);stock.putInt("dragon",2);stock.putInt("gear",2);
            stock.putInt("repair_crystal",3);
            data.root.put("astralShop",stock);
            data.setDirty();
        }
        return stock;
    }

    private static List<Offer> offers(long worldSeed,long month,boolean hq,WorldChart.Site site){
        var offers=new ArrayList<Offer>();
        var region=site!=null?site.style():ASTRAL;
        // 2.15.1 Astral HQ stocks EVERYTHING at a premium (+25%..+35% higher than branch local prices — pricey but complete!).
        // Astral Branch shops focus on local native materials at fair local prices + 1 rare out-of-region import at +45%..+75%!
        offers.add(new Offer("essence",OccultItems.ESSENCE_SHARD.get(),hq?42:30));
        offers.add(new Offer("elixir",OccultItems.CALMING_ELIXIR.get(),hq?74:56));
        offers.add(new Offer("wb_occult_altar",Rig.OCCULT_ALTAR.asItem(),hq?4600:3800));
        offers.add(new Offer("wb_astral_forge",Rig.ASTRAL_FORGE.asItem(),hq?9200:7800));
        var materials=materials();
        var relics=Relics.all();
        if(hq){
            // HQ carries ALL 18 materials, ALL high-tier relics & formulas, priced higher than local branches!
            for(int i=0;i<materials.size();i++){
                Item mat=materials.get(i);
                int baseHq=i>=12?245:155;
                int price=OccultItems.isNativeRegion(worldSeed,mat,ASTRAL)?baseHq:(int)Math.round(baseHq*1.18);
                offers.add(new Offer("material"+i,mat,price,"material"+i));
            }
            offers.add(new Offer("abyss",OccultItems.ABYSS_PEARL.get(),780,"abyss"));
            offers.add(new Offer("star",OccultItems.STAR_MARROW.get(),1020,"star"));
            offers.add(new Offer("dragon",OccultItems.DRAGON_MARROW.get(),980,"dragon"));
            offers.add(new Offer("repair_crystal",OccultItems.ASTRAL_REPAIR_CRYSTAL.get(),460,"repair_crystal"));
            offers.add(new Offer("gear3",Campaign.weapon(ASTRAL,3),680,"gear",3));
            offers.add(new Offer("gear4",Campaign.weapon(ASTRAL,4),1120,"gear",4));
            for(int i=0;i<4;i++){
                int relic=Math.floorMod(month*4+i*3,relics.length);
                int q=i==3?3:2;
                int price=q==3?3650:(relic>=10?2680:2250);
                offers.add(Offer.relic("relic"+relic,relics[relic],price,"relic"+i,q));
            }
            for(int p=Arcana.STAR_DIVINATION;p<Arcana.PATHS.length;p++){
                offers.add(Offer.formula(p,1,240));
                offers.add(Offer.formula(p,2,520));
                offers.add(Offer.formula(p,3,940));
            }
            for(int k=0;k<3;k++){
                int op=Arcana.ORTHODOX_PATHS[Math.floorMod(month*3+k,7)];
                offers.add(Offer.formula(op,1,260));
                offers.add(Offer.formula(op,2,560));
                offers.add(Offer.formula(op,3,980));
            }
        }else{
            // Branch shop: predominantly LOCAL native materials (up to 3 at fair local prices) + only 1 scarce out-of-region import at +45%..+75%!
            var localNative=OccultItems.regionalMaterialsFor(worldSeed,region,false);
            var addedMats=new java.util.LinkedHashSet<Item>();
            int localPath=site==null?-1:Arcana.pathForStyle(site.style());
            if(localPath>=0){
                Item sig=Arcana.PATHS[localPath].material().get();
                if(materials.contains(sig))addedMats.add(sig);
            }
            for(int k=0;k<localNative.size() && addedMats.size()<3;k++){
                Item cand=localNative.get(Math.floorMod(month+k,localNative.size()));
                if(materials.contains(cand))addedMats.add(cand);
            }
            for(Item m:addedMats){
                int idx=materials.indexOf(m);
                int baseLocal=idx>=12?160:105;
                offers.add(new Offer("material"+idx,m,baseLocal));
            }
            var foreignPool=OccultItems.nonNativeMaterialsFor(worldSeed,region,false);
            if(!foreignPool.isEmpty()){
                Item imp=foreignPool.get(Math.floorMod(month*3+(site!=null?site.style().ordinal():0),foreignPool.size()));
                int idx=materials.indexOf(imp);
                if(idx>=0){
                    int baseImp=idx>=12?175:118;
                    offers.add(new Offer("material"+idx,imp,OccultItems.regionalPrice(worldSeed,imp,region,baseImp)));
                }
            }
            offers.add(new Offer("gear2",Campaign.weapon(ASTRAL,2),290));
            long branchRoll=Math.floorMod(SeaTerrain.mix(month*31+17,site!=null?site.x():1,site!=null?site.z():1),100);
            if(branchRoll<32){
                int relic=Math.floorMod(month*3+(site!=null?site.style().ordinal():0),relics.length);
                int q=branchRoll<10?1:0;
                int price=q==1?1480:1150;
                offers.add(Offer.relic("relic"+relic,relics[relic],price,"",q));
            }
            if(branchRoll<45){
                offers.add(new Offer("repair_crystal",OccultItems.ASTRAL_REPAIR_CRYSTAL.get(),390));
            }
            offers.add(new Offer("chart",OccultItems.ASTRAL_CHART.get(),520));
            if(Arcana.isOrthodox(localPath)){
                offers.add(Offer.formula(localPath,1,220));
                offers.add(Offer.formula(localPath,2,460));
            }
            int rot1=Arcana.ORTHODOX_PATHS[Math.floorMod(month,Arcana.ORTHODOX_PATHS.length)];
            int rot2=Arcana.ORTHODOX_PATHS[Math.floorMod(month+4,Arcana.ORTHODOX_PATHS.length)];
            if(rot1!=localPath)offers.add(Offer.formula(rot1,1,230));
            if(rot2!=localPath && rot2!=rot1)offers.add(Offer.formula(rot2,2,480));
        }
        return offers;
    }

    /**
     * 2.15.0 Astral Order buyback valuation for occult materials, mystic consumables, pathway formulas & Relics.
     * Always strictly below retail (45%-55%), with regional scarcity bonus for non-native occult materials & +10% HQ bonus!
     */
    static int mysticSellPrice(ServerLevel l, WorldChart.Site site, boolean hq, ItemStack stack){
        if(stack==null || stack.isEmpty() || stack.getCount()<=0 || Tournaments.isArenaLoan(stack))return 0;
        Item item=stack.getItem();
        int count=stack.getCount();
        var region=site!=null?site.style():ASTRAL;
        long seed=l.getSeed();
        if(Relics.isRelic(stack)){
            int q=Math.clamp(Relics.qualityOf(stack),0,3);
            int base=switch(q){case 3->1420;case 2->900;case 1->620;default->440;};
            if(hq)base=(int)Math.round(base*1.10);
            return base*count;
        }
        if(OccultItems.isOccultMaterial(item)){
            int base;
            if(item==OccultItems.ESSENCE_SHARD.get())base=10;
            else if(item==OccultItems.ABYSS_PEARL.get())base=275;
            else if(item==OccultItems.DRAGON_MARROW.get())base=350;
            else if(item==OccultItems.STAR_MARROW.get())base=365;
            else if(item==OccultItems.TIDAL_CORAL_CORE.get() || item==OccultItems.VOID_QUARTZ.get())base=82;
            else base=44;
            int markup=OccultItems.regionalMarkupPct(seed,item,region);
            double mult=1.0+(markup>0?markup*0.0045:0.0)+(hq?0.08:0.0);
            return Math.max(4,(int)Math.round(base*mult))*count;
        }
        if(item==OccultItems.ASTRAL_REPAIR_CRYSTAL.get())return (hq?205:185)*count;
        if(item==OccultItems.FOUNDRY_TEMPER_INGOT.get())return 28*count;
        if(item==OccultItems.CALMING_ELIXIR.get())return (hq?22:20)*count;
        if(item==OccultItems.ASTRAL_CHART.get())return 210*count;
        if(item==OccultItems.PATHWAY_FORMULA.get()){
            int st=OccultItems.formulaStage(stack);
            int base=st>=3?320:st==2?175:82;
            return base*count;
        }
        if(OccultItems.isCombatConsumable(stack)){
            int base=item==OccultItems.SPIRIT_NEEDLE.get()?42
                :item==OccultItems.AEGIS_TALISMAN.get()?36
                :item==OccultItems.MITHRIL_OIL.get()?32
                :item==OccultItems.STAR_BOMB.get()?30:26;
            return base*count;
        }
        return 0;
    }

    static boolean sellMysticSlot(ServerPlayer p, WorldChart.Site site, boolean hq, int invSlot){
        if(invSlot<0 || invSlot>=p.getInventory().items.size())return false;
        var l=p.serverLevel();
        ItemStack st=p.getInventory().items.get(invSlot);
        int price=mysticSellPrice(l,site,hq,st);
        if(price<=0)return false;
        boolean prestige=Relics.isRelic(st) || st.is(OccultItems.ABYSS_PEARL.get())
            || st.is(OccultItems.STAR_MARROW.get()) || st.is(OccultItems.DRAGON_MARROW.get());
        String label=st.getHoverName().getString()+" ×"+st.getCount();
        p.getInventory().items.set(invSlot,ItemStack.EMPTY);
        p.inventoryMenu.sendAllDataToRemote();
        var data=Campaign.get(l);
        Campaign.inc(data.hero(p.getUUID()),"silver",price);
        if(prestige)Realms.get(l).adjustPlayerStanding(l,p.getUUID(),ASTRAL,1);
        data.setDirty();
        MainQuest.onTrade(l,p.getUUID());
        Campaign.msg(p,"✦ 天驱商铺收购了「"+label+"」，支付 "+price+" 银币"+(prestige?"（天驱好感 +1）":"")+"。");
        return true;
    }

    static void openShop(ServerPlayer p,Folk seller,boolean hq){
        var l=p.serverLevel();
        var hero=Campaign.get(l).hero(p.getUUID());
        long month=month(l);
        var stock=hq?stock(l):null;
        int favor=Realms.get(l).standing(p.getUUID(),ASTRAL);
        var region=seller.site!=null?seller.site.style():ASTRAL;
        var board=new Bulletin(hq?"天驱总行 · 当月货架":"天驱分店 · "+seller.site.name(),
            "银币 "+hero.getInt("silver")+" · 天驱好感 "+Realms.signedStanding(favor)+(hq?" · 第 "+(month+1)+" 月":""));
        String clerk=seller.getId()+" ";
        for(var offer:offers(l.getSeed(),month,hq,seller.site)){
            String action="astral buy "+clerk+offer.id;
            String name=offer.displayName();
            String detail=offer.price+" 银币";
            if(OccultItems.isOccultMaterial(offer.item)){
                if(hq){
                    detail+=" · 总行全品溢价";
                }else{
                    int pct=OccultItems.regionalMarkupPct(l.getSeed(),offer.item,region);
                    detail+=pct>0?(" · 外地稀缺 +"+pct+"%"):" · 本地产区";
                }
            }
            if(offer.formulaPath>=0 && Arcana.knowsFormula(hero,offer.formulaPath,offer.formulaStage)){
                detail+=" · 已参悟";
            }
            if(offer.id.equals("chart")){
                if(Campaign.astralDiscovered(p) || hero.getBoolean("astralChartBought"))continue;
                name="《天驱总坛海图》";
                if(favor<CHART_STANDING){
                    board.add("§7"+name,"需天驱好感 ≥ 30 解锁","");
                    continue;
                }
                detail+=" · 限购 1 份 · 使用后标注主岛";
            }
            if(!offer.stock.isEmpty()){
                int left=stock.getInt(offer.stock);
                detail+=" · 本月余 "+left+(offer.equipmentTier>0?"（T3／T4 共用）":"");
                if(left==0)action="";
            }
            board.add(name,detail,action);
        }
        OccultItems.addShopRows(board,seller);
        // 2.15.16 Astral Order Relic Repair: restores 50% Relic durability per rare Astral Repair Crystal!
        int crystals=p.getInventory().countItem(OccultItems.ASTRAL_REPAIR_CRYSTAL.get());
        int repShown=0;
        for(int slot=0;slot<p.getInventory().items.size() && repShown<6;slot++){
            ItemStack st=p.getInventory().items.get(slot);
            if(!Relics.isRelic(st) || !st.isDamaged())continue;
            int curDur=st.getMaxDamage()-st.getDamageValue();
            board.add("✦ 天驱星锻修补 · "+st.getHoverName().getString(),
                "灵性耐久 "+curDur+"/"+st.getMaxDamage()+" · 耗 1 星髓缀灵晶（背包 "+crystals+"）","astral repair "+clerk+slot);
            repShown++;
        }
        // 2.15.0 Astral shop buyback: players may sell occult materials, mystic consumables & Relics!
        int sellShown=0;
        for(int slot=0;slot<p.getInventory().items.size() && sellShown<10;slot++){
            ItemStack st=p.getInventory().items.get(slot);
            int sPrice=mysticSellPrice(l,seller.site,hq,st);
            if(sPrice<=0)continue;
            String kindTag=Relics.isRelic(st)?"法宝收购":OccultItems.isOccultMaterial(st.getItem())?"秘材收购":"秘仪收购";
            board.add("✦ "+kindTag+" · 出售 "+st.getHoverName().getString()+" ×"+st.getCount(),
                "+"+sPrice+" 银币","astral sell "+clerk+slot);
            sellShown++;
        }
        Campaign.addMysticRecruitRows(board,p,seller);
        if(hq){
            for(int i=0;i<QUEST_COUNT;i++){
                int path=Arcana.STAR_DIVINATION+i;
                int tier=Arcana.tier(l,p.getUUID(),path);
                board.add(Arcana.PATHS[path].name(),tier==0?"研习 · "+Arcana.nextCost(l,p,path,0):"切换为当前密派",
                    "astral study "+clerk+i);
                if(tier>0 && tier<3)board.add("晋升 · "+Arcana.PATHS[path].name(),Arcana.nextCost(l,p,path,tier),
                    "astral advance "+clerk+i);
            }
        }
        addQuestRows(board,p,seller,hero,month);
        board.open(p);
    }

    private static void addQuestRows(Bulletin board,ServerPlayer p,Folk seller,CompoundTag hero,long month){
        for(int i=0;i<QUEST_COUNT;i++){
            var quest=hero.getCompound("astralQuests").getCompound(Integer.toString(i));
            String title="天驱密令 · "+QUEST_NAMES[i];
            String suffix=seller.getId()+" "+i;
            if(quest.getBoolean("active")){
                boolean deliver=i!=2 || quest.getString("destination").equals(seller.site.key());
                int progress=i==0?Math.min(3,p.getInventory().countItem(OccultItems.ESSENCE_SHARD.get())):quest.getInt("kills");
                String status=i==2?"携封存典籍前往 "+quest.getString("destinationName"):"进度 "+progress+"/3";
                if(deliver && (i==2 || progress>=3))board.add(title,status+" · 领取奖励","astral claim "+suffix);
                else board.add(title,status,"");
            }else if(quest.contains("claimedMonth") && quest.getLong("claimedMonth")==month){
                board.add(title,"本月已结算","");
            }else{
                String instruction=switch(i){
                    case 0->"交付 3 份灵性微尘";
                    case 1->"讨伐 3 只群岛或遗迹怪物";
                    default->"领取封存典籍并交给指定城邦分店";
                };
                String path=Arcana.PATHS[Arcana.STAR_DIVINATION+i].name();
                board.add(title,instruction+" · 好感 +"+FAVOR[i]+" · 声望 +4 · "+QUEST_SILVER[i]
                    +" 银币 · "+materials().get(i).getDescription().getString()+" · "+path+" 授业","astral quest "+suffix);
            }
        }
    }

    static int route(ServerPlayer p,String[] args){
        if(args.length!=4)return 0;
        var l=p.serverLevel();
        if(!(l.getEntity(Integer.parseInt(args[2])) instanceof Folk seller) || !seller.isAlive()
            || !isSeller(seller) || seller.distanceToSqr(p)>49 || !p.hasLineOfSight(seller))return 0;
        boolean hq=Arcana.isSanctum(seller.site);
        var hero=Campaign.get(l).hero(p.getUUID());
        long month=month(l);
        boolean success;
        if(args[1].equals("buy")){
            success=buy(p,hero,month,hq,seller.site,args[3]);
        }else if(args[1].equals("sell")){
            int invSlot=Integer.parseInt(args[3]);
            success=sellMysticSlot(p,seller.site,hq,invSlot);
        }else if(args[1].equals("repair")){
            int invSlot=Integer.parseInt(args[3]);
            success=repairRelicSlot(p,invSlot);
        }else{
            int slot=Integer.parseInt(args[3]);
            if(slot<0 || slot>=QUEST_COUNT)return 0;
            int path=Arcana.STAR_DIVINATION+slot;
            success=switch(args[1]){
                case "quest"->accept(l,p,seller,hero,month,slot);
                case "claim"->claim(l,p,seller,hero,month,slot);
                case "study"->hq && Arcana.selectOrLearnPath(l,p,path);
                case "advance"->hq && Arcana.advance(l,p,path);
                default->false;
            };
        }
        openShop(p,seller,hq);
        return success?1:0;
    }

    static boolean repairRelicSlot(ServerPlayer p, int invSlot){
        if(invSlot<0 || invSlot>=p.getInventory().items.size())return false;
        var l=p.serverLevel();
        ItemStack st=p.getInventory().items.get(invSlot);
        if(!Relics.isRelic(st) || !st.isDamaged()){
            Campaign.msg(p,"该法宝灵性完好，无需修补。");
            return false;
        }
        if(!p.isCreative() && !Campaign.take(p,OccultItems.ASTRAL_REPAIR_CRYSTAL.get(),1)){
            Campaign.msg(p,"缺少稀有的「星髓缀灵晶」（可于天驱商铺购得、击杀高阶首领获取，或由炼金术士在天驱星锻炉炼制）。");
            return false;
        }
        Relics.repairRelicStack(st);
        p.inventoryMenu.sendAllDataToRemote();
        ArcanaVfx.runeCircle(l,p.position(),2.0,8,0xbab0ff);
        l.playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.AMETHYST_BLOCK_CHIME,net.minecraft.sounds.SoundSource.BLOCKS,1.1f,1.3f);
        Campaign.msg(p,"✦ 已耗 1 颗「星髓缀灵晶」修补法宝「"+st.getHoverName().getString()+"」（当前耐久 "
            +(st.getMaxDamage()-st.getDamageValue())+"/"+st.getMaxDamage()+"）！");
        return true;
    }

    private static boolean buy(ServerPlayer p,CompoundTag hero,long month,boolean hq,WorldChart.Site site,String id){
        var l=p.serverLevel();
        for(var offer:offers(l.getSeed(),month,hq,site)){
            if(!offer.id.equals(id))continue;
            if(id.equals("chart") && (Campaign.astralDiscovered(p) || hero.getBoolean("astralChartBought")
                || Realms.get(l).standing(p.getUUID(),ASTRAL)<CHART_STANDING))return false;
            var stock=hq?stock(l):null;
            if(!offer.stock.isEmpty() && stock.getInt(offer.stock)<=0)return false;
            ItemStack stack=offer.stack(l);
            if(stack.isEmpty())return false;
            if(!Campaign.pay(p,hero,offer.price))return false;
            if(!p.getInventory().add(stack)){
                if(!p.isCreative())Campaign.inc(hero,"silver",offer.price);
                Campaign.msg(p,"背包已满，请腾出一格后购买。");
                return false;
            }
            if(!offer.stock.isEmpty())Campaign.inc(stock,offer.stock,-1);
            if(id.equals("chart"))hero.putBoolean("astralChartBought",true);
            Campaign.get(l).setDirty();
            return true;
        }
        return false;
    }

    private static boolean accept(ServerLevel l,ServerPlayer p,Folk seller,CompoundTag hero,long month,int slot){
        if(Contracts.totalActiveQuests(l,p)>=Contracts.MAX_ACTIVE){
            Campaign.msg(p,"📜 每次最多只能同时领取 "+Contracts.MAX_ACTIVE+" 项委托任务！请先完成或放弃当前任务。");
            return false;
        }
        var quest=Campaign.section(Campaign.section(hero,"astralQuests"),Integer.toString(slot));
        if(quest.getBoolean("active") || quest.contains("claimedMonth") && quest.getLong("claimedMonth")==month)return false;
        if(slot==2){
            var destinations=WorldChart.of(l.getSeed()).capitals.stream().filter(AstralOrder::branch)
                .filter(s->!s.key().equals(seller.site.key())).toList();
            if(destinations.isEmpty())return false;
            var site=destinations.get(Math.floorMod(month+p.getUUID().hashCode(),destinations.size()));
            quest.putString("destination",site.key());
            quest.putString("destinationName",site.name());
            Campaign.msg(p,"已接收封存典籍。请在 "+site.name()+" 的天驱分店交割。");
            Contracts.giveQuestCompass(l,p,9000L+slot,"天驱典籍交割 · "+site.name(),site.dockX(),IslandLayout.PLAZA_Y+1,site.landing());
        }
        quest.putInt("kills",0);
        quest.putBoolean("active",true);
        Campaign.get(l).setDirty();
        return true;
    }

    /** 2.4.0 Entering jail fails any active Astral Order missions. */
    static int failActiveOnJail(ServerLevel l,ServerPlayer p){
        var data=Campaign.get(l);
        var quests=data.hero(p.getUUID()).getCompound("astralQuests");
        int failed=0;
        for(int i=0;i<QUEST_COUNT;i++){
            var q=quests.getCompound(Integer.toString(i));
            if(q.getBoolean("active")){
                q.putBoolean("active",false);
                q.putInt("kills",0);
                failed++;
            }
        }
        if(failed>0)data.setDirty();
        return failed;
    }

    static int activeQuestCount(CompoundTag hero){
        int n=0;
        var quests=hero.getCompound("astralQuests");
        for(int i=0;i<QUEST_COUNT;i++){
            if(quests.getCompound(Integer.toString(i)).getBoolean("active"))n++;
        }
        return n;
    }

    static void appendActiveQuests(Bulletin board,ServerPlayer p,CompoundTag hero){
        var quests=hero.getCompound("astralQuests");
        for(int i=0;i<QUEST_COUNT;i++){
            var quest=quests.getCompound(Integer.toString(i));
            if(!quest.getBoolean("active"))continue;
            String title="✦ 天驱密令 · "+QUEST_NAMES[i];
            if(i==2){
                String dest=quest.getString("destinationName");
                board.addRow(title,"携封存典籍前往「"+dest+"」天驱分店交割 · 赏银 "+QUEST_SILVER[i]+" · 好感 +"+FAVOR[i],
                    "",0xffc69cff,50,"护送",false);
            }else{
                int progress=i==0?Math.min(3,p.getInventory().countItem(OccultItems.ESSENCE_SHARD.get())):quest.getInt("kills");
                boolean ready=progress>=3;
                board.addRow(title,(ready?"已达成目标，前往任意天驱分店/总坛执事处领赏":"当前进度 "+progress+"/3")
                        +" · 赏银 "+QUEST_SILVER[i]+" · 好感 +"+FAVOR[i],
                    "",ready?0xff5ce09b:0xffc69cff,Math.clamp(progress*100/3,0,100),ready?"可交割":(progress+"/3"),false);
            }
        }
    }

    static void recordHunt(ServerLevel l,UUID hunter){
        var data=Campaign.get(l);
        var quest=data.hero(hunter).getCompound("astralQuests").getCompound("1");
        if(quest.getBoolean("active") && quest.getInt("kills")<3){
            Campaign.inc(quest,"kills",1);
            data.setDirty();
        }
    }

    private static boolean claim(ServerLevel l,ServerPlayer p,Folk seller,CompoundTag hero,long month,int slot){
        var quest=hero.getCompound("astralQuests").getCompound(Integer.toString(slot));
        if(!quest.getBoolean("active"))return false;
        if(slot==0 && !Campaign.take(p,OccultItems.ESSENCE_SHARD.get(),3))return false;
        if(slot==1 && quest.getInt("kills")<3)return false;
        if(slot==2 && !seller.site.key().equals(quest.getString("destination")))return false;
        quest.putBoolean("active",false);
        quest.putLong("claimedMonth",month);
        Campaign.inc(hero,"silver",QUEST_SILVER[slot]);
        Campaign.inc(hero,"rep",4);
        Realms.get(l).adjustPlayerStanding(l,p.getUUID(),ASTRAL,FAVOR[slot]);
        var reward=new ItemStack(materials().get(slot));
        if(!p.getInventory().add(reward))p.drop(reward,false);
        Arcana.rewardAstralQuest(l,p,Arcana.STAR_DIVINATION+slot);
        Contracts.clearQuestCompasses(p);
        Campaign.get(l).setDirty();
        Campaign.msg(p,"密令达成 · 天驱好感 +"+FAVOR[slot]+" · 声望 +4 · "+QUEST_SILVER[slot]+" 银币");
        return true;
    }
}
