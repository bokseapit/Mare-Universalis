package cn.archipelago;

import net.minecraft.server.level.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ThrownExperienceBottle;
import net.minecraft.world.item.ItemStack;
import static cn.archipelago.OccultItems.*;
import static cn.archipelago.Firearms.*;
import static cn.archipelago.MaritimeItems.*;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.*;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;
import net.neoforged.neoforge.event.entity.living.*;

public final class IslandCombat {
    static void install(){
        var bus=NeoForge.EVENT_BUS;
        bus.addListener(EventPriority.LOWEST,IslandCombat::trackPlayerHit);
        bus.addListener(EventPriority.LOWEST,IslandCombat::death);
        bus.addListener(EventPriority.LOWEST,IslandCombat::bottle);
        bus.addListener(IslandCombat::orb);
        bus.addListener(IslandCombat::discardSavedSpell);
        bus.addListener(IslandCombat::drop);
        bus.addListener(IslandCombat::points);
        bus.addListener(IslandCombat::levels);
    }
    static boolean islands(Entity e){
        return e.level() instanceof ServerLevel l && restricted(l);
    }
    public static boolean restricted(ServerLevel l){
        return l.getServer().overworld().getChunkSource().getGenerator() instanceof IslandGenerator;
    }
    private static final String SOURCE="archipelago.combatXp";
    // Construct lifetimes are transient. Never resurrect an orphan on chunk load.
    static void discardSavedSpell(EntityJoinLevelEvent e){
        if(e.loadedFromDisk() && e.getEntity() instanceof Display display && display.getTags().contains(ArcanaVfx.VFX_TAG))
            e.setCanceled(true);
    }
    static void orb(EntityJoinLevelEvent e){
        if(e.getEntity() instanceof ExperienceOrb orb && islands(orb)
            && !orb.getPersistentData().getBoolean(SOURCE))e.setCanceled(true);
    }
    static void drop(LivingExperienceDropEvent e){
        if(islands(e.getEntity()))e.setDroppedExperience(0);
    }
    private static final ThreadLocal<ServerPlayer> recipient=new ThreadLocal<>();
    static void points(PlayerXpEvent.XpChange e){
        if(e.getAmount()>0 && islands(e.getEntity()) && recipient.get()!=e.getEntity())e.setCanceled(true);
    }
    static void levels(PlayerXpEvent.LevelChange e){
        if(e.getLevels()>0 && islands(e.getEntity()) && recipient.get()!=e.getEntity())e.setCanceled(true);
    }
    // Vanilla spends XP on Mending first. Only its remaining balance may reach the player.
    public static void pickup(ServerPlayer p,Runnable touch){
        var previous=recipient.get();
        recipient.set(p);
        try{touch.run();}finally{
            if(previous==null)recipient.remove();else recipient.set(previous);
        }
    }
    static void scatter(ServerLevel l,net.minecraft.world.phys.Vec3 pos,int xp){
        while(xp>0){
            int value=ExperienceOrb.getExperienceValue(xp);
            var orb=new ExperienceOrb(l,pos.x,pos.y,pos.z,value);
            orb.getPersistentData().putBoolean(SOURCE,true);
            l.addFreshEntity(orb);
            xp-=value;
        }
    }
    static void bottle(ProjectileImpactEvent e){
        if(e.getProjectile() instanceof ThrownExperienceBottle b && islands(b)
            && b.getOwner() instanceof ServerPlayer p && p.level()==b.level() && p.isAlive()
            && !b.getPersistentData().getBoolean("archXpPaid")){
            b.getPersistentData().putBoolean("archXpPaid",true);
            scatter(p.serverLevel(),e.getRayTraceResult().getLocation(),3+p.getRandom().nextInt(5)+p.getRandom().nextInt(5));
        }
    }
    private static ServerPlayer lookupPlayer(ServerLevel l, java.util.UUID uid) {
        if (uid == null) return null;
        if (l.getPlayerByUUID(uid) instanceof ServerPlayer sp) return sp;
        return l.getServer().getPlayerList().getPlayer(uid);
    }

    private static ServerPlayer playerForEntity(ServerLevel l, Entity e) {
        if (e instanceof ServerPlayer direct) return direct;
        if (e instanceof Folk soldier) {
            if (soldier.captain != null) return lookupPlayer(l, soldier.captain);
            if (soldier.getPersistentData().hasUUID(Contracts.SWEEP_OWNER))
                return lookupPlayer(l, soldier.getPersistentData().getUUID(Contracts.SWEEP_OWNER));
        }
        if (e instanceof Projectile proj && proj.getOwner() != null && proj.getOwner() != e) {
            return playerForEntity(l, proj.getOwner());
        }
        return null;
    }

    private static final String LAST_PLAYER_UUID="arch_lastPlayer";
    private static final String LAST_PLAYER_TICK="arch_lastPlayerTick";

    /** Records recent player/squad damage on monsters so late DoT/magma/ally finishes still grant combat XP & quest credit. */
    static void trackPlayerHit(LivingDamageEvent.Post e){
        var victim=e.getEntity();
        if(!islands(victim) || victim instanceof ServerPlayer)return;
        if(Monsters.kindOf(victim)<0 && !(victim instanceof CustomMonsters.ArchipelagoMonster)
            && victim.getType()!=EntityType.DROWNED && victim.getType()!=EntityType.PHANTOM)return;
        var l=(ServerLevel)victim.level();
        var src=e.getSource();
        var p=src!=null?playerForEntity(l,src.getEntity()):null;
        if(p==null && src!=null)p=playerForEntity(l,src.getDirectEntity());
        if(p!=null && p.isAlive() && !p.isSpectator()){
            var tag=victim.getPersistentData();
            tag.putUUID(LAST_PLAYER_UUID,p.getUUID());
            tag.putLong(LAST_PLAYER_TICK,l.getGameTime());
        }
    }

    /** 2.11.8 Resolves credited player across direct hits, companions, official sweep squads, projectiles, relics & DoT/magma kills. */
    static ServerPlayer resolveCreditPlayer(ServerLevel l, LivingEntity victim, DamageSource src) {
        if (src != null) {
            var p = playerForEntity(l, src.getEntity());
            if (p != null) return p;
            p = playerForEntity(l, src.getDirectEntity());
            if (p != null) return p;
        }
        var credit = victim.getKillCredit();
        if (credit != null) {
            var p = playerForEntity(l, credit);
            if (p != null) return p;
        }
        var lastMob = victim.getLastHurtByMob();
        if (lastMob != null) {
            var p = playerForEntity(l, lastMob);
            if (p != null) return p;
        }
        var tag = victim.getPersistentData();
        if (tag.hasUUID(LAST_PLAYER_UUID) && l.getGameTime() - tag.getLong(LAST_PLAYER_TICK) <= 400L) {
            var p = l.getServer().getPlayerList().getPlayer(tag.getUUID(LAST_PLAYER_UUID));
            if (p != null && p.level() == l && p.isAlive() && !p.isSpectator()) return p;
        }
        return null;
    }

    static void death(LivingDeathEvent e){
        var victim=e.getEntity();
        if(!islands(victim))return;
        var l=(ServerLevel)victim.level();
        if(victim instanceof ServerPlayer dead){
            if(dead.isCreative() || dead.isSpectator())return;
            var d=Campaign.get(l.getServer().overworld());
            var h=d.hero(dead.getUUID());
            int loss=h.getInt("silver")/5;
            if(loss>0){
                Campaign.inc(h,"silver",-loss);d.setDirty();
                Campaign.msg(dead,"阵亡损失 "+loss+" 银，银行存款不受影响。");
            }
            return;
        }
        ServerPlayer p=resolveCreditPlayer(l,victim,e.getSource());
        boolean sweepSquadKill=e.getSource().getEntity() instanceof Folk sw && sw.getPersistentData().hasUUID(Contracts.SWEEP_OWNER);
        if(p==null || p.level()!=l || !p.isAlive() || p.isSpectator()){
            if(sweepSquadKill && !(victim instanceof Folk)){
                int kind=Monsters.kindOf(victim);
                var xpPos=victim.position().add(0,0.4,0);
                if(kind>=0)scatter(l,xpPos,Monsters.experience(kind));
                else if(victim instanceof CustomMonsters.ArchipelagoMonster)scatter(l,xpPos,35);
            }
            return;
        }
        if(victim instanceof Folk f){
            if(Tournaments.isArenaFighter(f) || p.getUUID().equals(f.captain) || Colonies.isOwnedBy(l,f,p.getUUID()))return;
            int rank=Math.clamp(f.tier,1,5), mystic=f.effectiveMysticTier();
            int base=switch(f.job){
                case RULER->100;case LORD->62;case TRADE,OFFICER->32;
                case SMITH,INN->17;case BANDIT,TROOP,GUARD->10;default->3;
            };
            var d=Campaign.get(l.getServer().overworld());
            int coins=base+rank*2+mystic*16+l.random.nextInt(base+1);
            Campaign.inc(d.hero(p.getUUID()),"silver",coins);d.setDirty();
            p.displayClientMessage(net.minecraft.network.chat.Component.literal(f.person+" · +"+coins+" 银"),true);
            if(mystic>0)scatter(l,victim.position().add(0,0.4,0),15*mystic+rank*2);
            if(!l.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DOMOBLOOT))return;
            f.spawnAtLocation(supply(f,rank,mystic,l.random));
            if(f.job.armed() && l.random.nextInt(100)<rank*5)
                f.spawnAtLocation(Arsenal.randomArmor(l.random,f.style,Math.min(4,rank),Arsenal.Quality.FINE));
            // 2.7.0 Boosted crystal (amethyst_shard) & common mod crafting material drops from defeated armed/mystic NPCs
            int crystalChance=mystic>0?80:(f.job.armed()?48:18);
            if(l.random.nextInt(100)<crystalChance){
                int qty=mystic>0?(1+l.random.nextInt(3)):(1+l.random.nextInt(2));
                f.spawnAtLocation(new ItemStack(net.minecraft.world.item.Items.AMETHYST_SHARD,qty));
            }
            if(f.job.armed() && l.random.nextInt(100)<32+rank*5){
                f.spawnAtLocation(new ItemStack(net.minecraft.world.item.Items.IRON_INGOT,1+l.random.nextInt(2)));
            }
            int matChance=26+rank*5+mystic*15;
            if(l.random.nextInt(100)<matChance){
                var allMats=OccultItems.allMaterials();
                var pick=l.random.nextBoolean()
                    ? allMats.get(Underground.affinity(f.style)[l.random.nextInt(2)])
                    : allMats.get(l.random.nextInt(allMats.size()));
                f.spawnAtLocation(new ItemStack(pick,1));
            }
            if(mystic>0 && l.random.nextInt(100)<55){
                f.spawnAtLocation(new ItemStack(ESSENCE_SHARD.get(),1+l.random.nextInt(2)));
            }
            if(!f.equippedRelic.isEmpty() && f.officerId.isEmpty() && f.polityMysticId.isEmpty()
                && !WanderingMystics.isWanderer(f) && l.random.nextInt(100)<45){
                f.spawnAtLocation(f.equippedRelic.copy());
                Campaign.msg(p,"✦ 击败非凡者缴获随身法宝："+f.equippedRelic.getHoverName().getString()+"！");
            }
            return;
        }
        int kind=Monsters.kindOf(victim);
        var xpPos=victim.position().add(0,0.4,0);
        if(kind>=0)scatter(l,xpPos,Monsters.experience(kind));
        else if(victim instanceof CustomMonsters.ArchipelagoMonster)scatter(l,xpPos,35);
        else if(victim.getType()==EntityType.DROWNED || victim.getType()==EntityType.PHANTOM)scatter(l,xpPos,5);
    }

    static ItemStack supply(Folk f,int rank,int mystic,net.minecraft.util.RandomSource rng){
        int roll=rng.nextInt(100);
        var drink=portSpecialties(f.style).getFirst().item();
        var ammo=f.style==IslandLayout.HarborStyle.FOUNDRY && rank>=3 && rng.nextBoolean()?STEAM_SLUG:LEAD_SHOT;
        var pick=mystic>0 && rng.nextInt(100)<25+10*mystic
            ? (rng.nextBoolean()?CALMING_ELIXIR:SPIRIT_NEEDLE)
            : switch(f.job){
                case FARM,INN,CITIZEN -> roll<65?drink:roll<90?ESSENCE_SHARD:TIDE_DRAUGHT;
                case FISH -> roll<50?drink:roll<78?TIDE_DRAUGHT:roll<95?MIST_RESIDUE:MARITIME_COMPASS;
                case WOOD -> roll<45?drink:roll<80?ammo:roll<95?MITHRIL_OIL:MIST_SCROLL;
                case MINE,SMITH -> roll<40?ammo:roll<70?ANCIENT_IRON_CORE:roll<90?MITHRIL_OIL:ETHER_STEAM_CORE;
                case TRADE -> roll<30?drink:roll<55?CALMING_ELIXIR:roll<80?TIDE_DRAUGHT:roll<92?MIST_SCROLL:MARITIME_COMPASS;
                case BANDIT -> roll<45?ammo:roll<65?RUM_BOTTLE:roll<85?MIST_SCROLL:STAR_BOMB;
                case GUARD,TROOP -> roll<55?ammo:roll<80?TIDE_DRAUGHT:roll<95?MITHRIL_OIL:AEGIS_TALISMAN;
                case OFFICER -> roll<30?ammo:roll<55?AEGIS_TALISMAN:roll<80?STAR_BOMB:MITHRIL_OIL;
                case LORD,RULER -> roll<25?AEGIS_TALISMAN:roll<50?SPIRIT_NEEDLE:roll<75?STAR_BOMB:CALMING_ELIXIR;
            };
        int count=pick==LEAD_SHOT?3+rank+rng.nextInt(5):pick==STEAM_SLUG?2+rng.nextInt(3):1;
        return new ItemStack(pick.get(),count);
    }
}
