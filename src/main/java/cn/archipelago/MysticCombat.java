package cn.archipelago;

import java.util.Comparator;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.joml.Vector3f;

final class MysticCombat {
    private static final Map<LivingEntity, Mantle> MANTLES = new WeakHashMap<>();
    private static final int MANTLE_COOLDOWN = 120;
    private static final String RESERVE = "mysticReserve";
    private static final String RESERVE_CAP = "mysticReserveCap";
    private static final String RESERVE_PATH = "mysticReservePath";
    private static final String RESERVE_HIT = "mysticReserveHit";
    private static final net.minecraft.resources.ResourceLocation GOLD_SWIFT=
        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"golden_ward_swiftness");

    private static final class Mantle {
        final int path;
        final ServerLevel level;
        final long startedAt;
        final CompoundTag data;
        long nextPulse;
        long nextRetaliation;
        int pulses;
        int idleSeconds;

        Mantle(int path, ServerLevel level, CompoundTag data) {
            this.path = path;
            this.level = level;
            this.data = data;
            startedAt=level.getGameTime();
            nextPulse=startedAt+20;
        }
    }

    private MysticCombat() {}

    static float potency(int rank) {
        return 1 + .22f * (Math.max(1, rank) - 1);
    }

    static boolean sustained(int path) {
        return path == 3 || path == 5 || path == 10;
    }

    static double mantleRange(int path, int rank) {
        int r = Math.clamp(rank, 1, 3);
        return switch (path) {
            case 3 -> 3.6 + .70 * (r - 1);
            case 5 -> 5.6 + .85 * (r - 1);
            case 10 -> 4.4 + .75 * (r - 1);
            default -> 0;
        };
    }

    static int upkeep(int rank) {
        return 3 + rank;
    }

    static int openingCost(int rank) {
        return 8 + upkeep(rank);
    }

    static boolean hasChannel(LivingEntity actor) {
        return MANTLES.containsKey(actor);
    }

    static boolean maintained(LivingEntity actor) {
        Mantle mantle = MANTLES.get(actor);
        return mantle != null && mantle.level == actor.level() && actor.isAlive() && !actor.isSpectator();
    }

    static boolean start(ServerLevel level, LivingEntity actor, CompoundTag data, int path, int rank, int spirit) {
        if (!sustained(path) || rank < 1 || maintained(actor) || level.getGameTime() < data.getLong("arcanaCd")) return false;
        int cost = openingCost(rank);
        if (!free(actor) && spirit < cost) return false;
        if (!free(actor)) data.putInt("spiritCur", spirit - cost);
        MANTLES.put(actor, new Mantle(path, level, data));
        if(path==3){
            ArcanaSkills.modifier(actor, Attributes.MOVEMENT_SPEED, GOLD_SWIFT, .08 + .02 * rank);
            ArcanaVfx.goldenWard(level,actor,rank,0);
            ArcanaVfx.castSound(level,actor.blockPosition(),SoundEvents.BEACON_ACTIVATE,1.18f+rank*0.04f,
                SoundEvents.AMETHYST_BLOCK_CHIME,1.06f);
        }else{
            level.playSound(null,actor.blockPosition(),SoundEvents.CONDUIT_ACTIVATE,SoundSource.PLAYERS,.8f,1.1f);
        }
        return true;
    }

    static boolean endChannel(LivingEntity actor) {
        Mantle mantle = MANTLES.remove(actor);
        if (mantle == null) return false;
        if (mantle.path == 3) ArcanaSkills.modifier(actor, Attributes.MOVEMENT_SPEED, GOLD_SWIFT, 0);
        mantle.data.putLong("arcanaCd", mantle.level.getGameTime() + MANTLE_COOLDOWN);
        if (actor instanceof ServerPlayer || actor instanceof Folk folk && (folk.rosterRef != null || folk.atSea != null))
            Campaign.get(mantle.level).setDirty();
        return true;
    }

    static void onLeaveLevel(EntityLeaveLevelEvent event) {
        if (event.getLevel() instanceof ServerLevel && event.getEntity() instanceof LivingEntity actor)
            endChannel(actor);
    }

    private static boolean free(LivingEntity actor) {
        return actor instanceof ServerPlayer player && player.isCreative();
    }

    static boolean tickMantle(ServerLevel level, LivingEntity actor, CompoundTag data, int path, int rank, int spirit) {
        Mantle mantle = MANTLES.get(actor);
        if (mantle == null) return false;
        if (mantle.level != level || mantle.path != path || rank < 1 || !actor.isAlive() || actor.isSpectator()) {
            return endChannel(actor);
        }
        long now = level.getGameTime();
        if(path==3){
            long age=now-mantle.startedAt;
            if(age>0 && age<=12 && age%3==0)ArcanaVfx.goldenWard(level,actor,rank,(int)age);
            else if(age>12 && (actor.tickCount+actor.getId())%8==0)ArcanaVfx.goldenWard(level,actor,rank,-1);
        }else if(actor.tickCount%10==0){
            aura(level,actor,path,rank);
        }
        if (now < mantle.nextPulse) return false;

        mantle.nextPulse = now + 20;
        int cost = upkeep(rank);
        if (!free(actor) && spirit < cost) return endChannel(actor);

        int pulse = ++mantle.pulses;
        boolean work = ArcanaSkills.mantlePulse(level, actor, path, rank, pulse);
        if (path != 5 || pulse % 2 == 0) mantle.idleSeconds = work ? 0 : mantle.idleSeconds + (path == 5 ? 2 : 1);
        if (actor instanceof Folk && mantle.idleSeconds >= 4) return endChannel(actor);
        if (!free(actor)) {
            data.putInt("spiritCur", spirit - cost);
            if (spirit == cost) endChannel(actor);
        }
        return true;
    }

    private static void aura(ServerLevel level, LivingEntity actor, int path, int rank) {
        if (!level.hasNearbyAlivePlayer(actor.getX(), actor.getY(), actor.getZ(), 55)) return;
        int rgb = Arcana.PATHS[path].color();
        var dust = new DustParticleOptions(new Vector3f((rgb >> 16 & 255) / 255f, (rgb >> 8 & 255) / 255f,
            (rgb & 255) / 255f), 1.05f);
        double radius = actor.getBbWidth() + .2 * rank;
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4 + level.getGameTime() * .08;
            double height = actor.getBbHeight() * (.20 + .14 * ((i + actor.tickCount / 10) % 5));
            level.sendParticles(dust, actor.getX() + Math.cos(angle) * radius, actor.getY() + height,
                actor.getZ() + Math.sin(angle) * radius, 1, 0, 0, 0, 0);
        }
    }

    static int capacity(int path, int rank) {
        if (rank < 1) return 0;
        return switch (path) {
            case 0 -> 2 + rank * 2;
            case 3 -> 4 + rank * 4;
            case 10 -> 1 + rank * 2;
            default -> 0;
        };
    }

    static String reserveName(int path) {
        return switch (path) {
            case 0 -> "誓盾";
            case 3 -> "金血";
            case 10 -> "水镜";
            default -> "";
        };
    }

    private static boolean initReserve(CompoundTag data, int path, int cap) {
        if (data.contains(RESERVE) && data.getInt(RESERVE_PATH) == path && data.getInt(RESERVE_CAP) == cap) return false;
        int old = data.getInt(RESERVE_PATH) == path ? data.getInt(RESERVE_CAP) : 0;
        float rest = old > 0 ? data.getFloat(RESERVE) + Math.max(0, cap - old) : cap;
        data.putInt(RESERVE_CAP, cap);
        data.putInt(RESERVE_PATH, path);
        data.putFloat(RESERVE, Math.clamp(rest, 0, cap));
        return true;
    }

    static float reserve(CompoundTag data, int path, int rank) {
        int cap = capacity(path, rank);
        return data.contains(RESERVE) && data.getInt(RESERVE_PATH) == path
            ? Math.clamp(data.getFloat(RESERVE) + Math.max(0, cap - data.getInt(RESERVE_CAP)), 0, cap) : cap;
    }

    static boolean recoverReserve(ServerLevel level, LivingEntity actor, CompoundTag data, int path, int rank) {
        int cap = capacity(path, rank);
        if (cap == 0) return false;
        boolean changed = initReserve(data, path, cap);
        long now = level.getGameTime();
        if (now < data.getLong(RESERVE_HIT) || data.getFloat(RESERVE) >= cap) return changed;
        float amount = (.25f + .25f * rank) * (path == 10 && actor.isInWater() ? 1.5f : 1);
        data.putFloat(RESERVE, Math.min(cap, data.getFloat(RESERVE) + amount));
        return true;
    }

    static CompoundTag folkData(Folk folk) {
        if (folk.rosterRef != null) return folk.rosterRef;
        if (folk.atSea != null) return folk.atSea;
        return folk.getPersistentData();
    }

    static int spiritCapacity(int path, int rank) {
        int tier = Math.clamp(rank, 0, 3);
        if (tier == 0) return 100;
        int base = switch (tier) { case 1 -> 142; case 2 -> 196; default -> 248; };
        int affinity = switch (path) {
            case 0 -> -4;
            case 1, 3 -> -6;
            case 5 -> 8;
            case 7 -> -2;
            case 8 -> 4;
            case 9 -> 6;
            case 10 -> 2;
            case 11 -> 10;
            default -> 0;
        };
        return base + affinity * tier;
    }

    static int spiritRegen(int aptitude, int path, int rank) {
        return 2 + aptitude / 3 + (path == Arcana.MITHRIL_ARTIFICE && rank >= 1 ? (rank >= 3 ? 2 : 1) : 0);
    }

    static int folkSpirit(CompoundTag data, int path, int rank) {
        int limit = spiritCapacity(path, rank);
        return data.contains("spiritCur") ? Math.clamp(data.getInt("spiritCur"), 0, limit) : limit;
    }

    static void tickFolk(ServerLevel level, Folk folk, int path, int rank) {
        boolean channeling = maintained(folk);
        if (!channeling && folk.tickCount % 20 != 0) return;
        CompoundTag data = folkData(folk);
        int spirit = folkSpirit(data, path, rank);
        int maximum = spiritCapacity(path, rank);
        boolean changed = tickMantle(level, folk, data, path, rank, spirit);
        if (folk.tickCount % 20 == 0) {
            changed |= recoverReserve(level, folk, data, path, rank);
            if (!channeling && spirit < maximum) {
                int regen = spiritRegen(rank * 3, path, rank);
                regen += FactionGear.astralSpiritBonus(folk, regen);
                data.putInt("spiritCur", Math.min(maximum, spirit + regen));
                changed = true;
            }
        }
        if (changed && (folk.rosterRef != null || folk.atSea != null)) Campaign.get(level).setDirty();
    }

    static void protect(LivingDamageEvent.Pre event, ServerLevel level) {
        if (event.getNewDamage() <= 0 || event.getSource().is(DamageTypeTags.BYPASSES_INVULNERABILITY)) return;
        LivingEntity actor = event.getEntity();
        int path;
        int rank;
        CompoundTag data;
        if (actor instanceof ServerPlayer player) {
            data = Arcana.hero(level, player.getUUID());
            path = Arcana.chosenPath(data);
            rank = Arcana.tier(level, player.getUUID(), path);
        } else if (actor instanceof Folk folk) {
            data = folkData(folk);
            path = folk.effectiveMysticPath();
            rank = folk.effectiveMysticTier();
        } else return;
        if (rank <= 0) return;

        float damage = event.getNewDamage();
        Mantle mantle = maintained(actor) ? MANTLES.get(actor) : null;
        boolean channeling = mantle != null && mantle.path == path;
        long now = level.getGameTime();
        if (channeling && path == 3) {
            boolean fromMonster = event.getSource().getEntity() instanceof LivingEntity mob && Monsters.isMonster(mob);
            float dr = fromMonster ? .08f + rank * .06f : .05f + rank * .04f;
            damage *= 1 - dr;
            // Tier 3 Golden Light Curse scorch-thorns retaliation: striking a high-rank caster burns & slows the attacker!
            if (rank >= 3 && now >= mantle.nextRetaliation
                && event.getSource().getEntity() instanceof LivingEntity attacker
                && !event.getSource().is(DamageTypeTags.IS_FIRE)
                && !event.getSource().is(net.minecraft.world.damagesource.DamageTypes.INDIRECT_MAGIC)
                && ArcanaSkills.isEnemy(level, actor, attacker)
                && attacker.distanceToSqr(actor) <= 6.5 * 6.5) {
                mantle.nextRetaliation = now + 28;
                boolean monster = Monsters.isMonster(attacker);
                float scorch = monster ? 2.8f + Math.min(3.8f, event.getNewDamage() * .28f)
                    : 2.0f + Math.min(2.0f, event.getNewDamage() * .18f);
                ArcanaVfx.mysticHurt(level, actor, attacker, level.damageSources().indirectMagic(actor, actor), scorch, 0xffb830);
                if (monster) attacker.igniteForSeconds(3);
                ArcanaSkills.effect(attacker, MobEffects.MOVEMENT_SLOWDOWN, 30, 0);
                ArcanaVfx.goldenScorchRetaliation(level, actor.getBoundingBox().getCenter(), attacker.getBoundingBox().getCenter());
            }
        }
        if (channeling && path == 10) {
            // Tier-differentiated active Water-Mirror Ward DR: T1=11%, T2=17%, T3=23% + T2/T3 close-range chill/refraction
            float dr = rank == 1 ? .11f : rank == 2 ? .17f : .23f;
            damage *= 1 - dr;
            if (rank >= 2 && now >= mantle.nextRetaliation
                && event.getSource().getEntity() instanceof LivingEntity attacker
                && !event.getSource().is(net.minecraft.world.damagesource.DamageTypes.INDIRECT_MAGIC)
                && ArcanaSkills.isEnemy(level, actor, attacker)
                && attacker.distanceToSqr(actor) <= 5.5 * 5.5) {
                boolean immersed = actor.isInWater();
                mantle.nextRetaliation = now + (immersed ? 26 : 38);
                float reflect = rank >= 3 ? Math.min(3.4f, 1.6f + event.getNewDamage() * 0.18f) : 1.55f;
                ArcanaVfx.mysticHurt(level, actor, attacker, level.damageSources().indirectMagic(actor, actor), reflect, 0x80dbff);
                ArcanaSkills.effect(attacker, MobEffects.MOVEMENT_SLOWDOWN, rank >= 3 ? 52 : 36, rank >= 3 ? 1 : 0);
            }
        }
        if (event.getSource().getEntity() instanceof LivingEntity) {
            var effects = actor.getPersistentData();
            if (path == 4 && effects.getLong("arcanaSandVeilUntil") > now) damage *= 1 - (.16f + rank * .04f);
            if (path == 8 && effects.getLong("arcanaWindSlipUntil") > now) damage *= 1 - (.15f + rank * .045f);
        }
        if (path == 7 && event.getSource().is(DamageTypeTags.IS_EXPLOSION)) damage *= 1 - rank * .06f;
        if (path == 4 && event.getSource().is(DamageTypeTags.IS_PROJECTILE)) damage *= 1 - rank * .04f;
        if (path == 9 && event.getSource().is(DamageTypeTags.IS_PROJECTILE)) damage *= 1 - rank * .05f;
        if (path == 8 && event.getSource().is(DamageTypeTags.IS_PROJECTILE) && actor.isSprinting()) damage *= 1 - rank * .04f;
        int cap = capacity(path, rank);
        if (cap > 0) {
            initReserve(data, path, cap);
            float blocked = Math.min(damage, data.getFloat(RESERVE));
            data.putFloat(RESERVE, data.getFloat(RESERVE) - blocked);
            data.putLong(RESERVE_HIT, now + 60);
            if (actor instanceof ServerPlayer player) Arcana.syncHud(player);
            if (actor instanceof ServerPlayer || actor instanceof Folk folk && (folk.rosterRef != null || folk.atSea != null))
                Campaign.get(level).setDirty();
            damage -= blocked;
        }
        event.setNewDamage(damage);
    }

    static int cooldown(int ticks, int alchemistRank) {
        return alchemistRank < 1 ? ticks : Math.max(1, Math.round(ticks * (1 - (.10f + .06f * alchemistRank))));
    }
}
