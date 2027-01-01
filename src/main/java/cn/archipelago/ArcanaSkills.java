package cn.archipelago;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

final class ArcanaSkills {
    private static final Map<ServerLevel, List<Pulse>> PULSES = new WeakHashMap<>();
    private static final Map<ServerLevel, List<Expiry>> EXPIRIES = new WeakHashMap<>();
    private static final ResourceLocation ARMOR_BREAK = id("arcana_armor_break");
    private static final ResourceLocation OBSCURED = id("arcana_obscured");
    private static final ResourceLocation SWIFT = id("arcana_swift");
    private static final ResourceLocation WIND_SWIFT = id("arcana_wind_swift");
    private static final ResourceLocation WIND_BLADE = id("arcana_wind_blade");
    private static final ResourceLocation BLADE_SPEED = id("arcana_blade_speed");
    private static final ResourceLocation ALCHEMIST_SPEED = id("arcana_alchemist_speed");
    private static final ResourceLocation ROOT = id("arcana_root");
    private static final ResourceLocation SOUTHERN_HP = id("arcana_southern_hp");
    private static final ResourceLocation FOUNDRY_HP = id("arcana_foundry_hp");
    private static final ResourceLocation FOUNDRY_TOUGH = id("arcana_foundry_tough");
    private static final ResourceLocation FOUNDRY_KB = id("arcana_foundry_kb");
    private static final ResourceLocation IRON_STANCE = id("arcana_iron_stance");

    private record Pulse(UUID caster, Vec3 center, long at, double range, float power,
                         boolean binding, boolean last, int color) {}
    private record Expiry(UUID target, long at, Holder<Attribute> attribute, ResourceLocation id) {}

    private static ResourceLocation id(String name) {
        return ResourceLocation.fromNamespaceAndPath(Archipelago.ID, name);
    }

    static void effect(LivingEntity target, Holder<MobEffect> type, int duration, int amp) {
        target.addEffect(new MobEffectInstance(type, duration, amp, false, false));
    }

    static void cleanse(LivingEntity target) {
        for (var active : List.copyOf(target.getActiveEffects())) {
            if (active.getEffect().value().getCategory() == MobEffectCategory.HARMFUL) {
                target.removeEffect(active.getEffect());
            }
        }
    }

    static void cleanseMovementDebuffs(LivingEntity target) {
        target.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        target.removeEffect(MobEffects.WEAKNESS);
        target.removeEffect(MobEffects.BLINDNESS);
        target.removeEffect(MobEffects.DARKNESS);
    }

    static void shield(LivingEntity e, int ticks, float hearts) {
        float before = e.getAbsorptionAmount();
        effect(e, MobEffects.ABSORPTION, ticks, Math.max(0, (int) Math.ceil(hearts / 4) - 1));
        e.setAbsorptionAmount(Math.max(before, hearts));
    }

    private static List<LivingEntity> foes(ServerLevel l, ServerPlayer p, Vec3 center, double range, int cap) {
        return foes(l, p, center, range, cap, e -> true);
    }

    private static List<LivingEntity> foes(ServerLevel l, ServerPlayer p, Vec3 center, double range, int cap,
                                          Predicate<LivingEntity> shape) {
        double maxDy = Math.max(6.0, range * 0.75);
        var list = l.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(range, maxDy, range),
            e -> e.distanceToSqr(center) <= range * range && Math.abs(e.getY() - center.y) <= maxDy
                && shape.test(e) && hostile(l, p, e));
        return list.stream().sorted(Comparator.comparingDouble(e -> e.distanceToSqr(center))).limit(cap).toList();
    }

    /** Canonical enemy predicate shared across Arcana skills, Golden Light Curse, Water Mirror, and Relics (Player & NPC parity). */
    static boolean isEnemy(ServerLevel l, LivingEntity caster, LivingEntity other) {
        if (l == null || caster == null || other == null || other == caster || !other.isAlive() || other.isSpectator()) return false;
        if (caster instanceof ServerPlayer p) return hostile(l, p, other);
        if (caster instanceof Folk f) return f.hostile(other);
        return false;
    }

    static boolean hostile(ServerLevel l, ServerPlayer p, LivingEntity other) {
        if (!other.isAlive() || other.isSpectator() || other == p) return false;
        if (Tournaments.isWatchingBet(l, p.getUUID())) return false;
        if (Sparring.busy(p)) return Sparring.isSparPair(p, other);
        if (Sparring.busy(other)) return false;
        if (allied(l, p, other)) return false;
        if (other instanceof ServerPlayer enemy) {
            if (!l.getServer().isPvpAllowed() || !p.canHarmPlayer(enemy)) return false;
            var realms = Realms.get(l);
            var own = realms.faction(p.getUUID());
            var nation = realms.faction(enemy.getUUID());
            return (own != null && nation != null && realms.atWar(own, nation))
                || (nation != null && realms.playerAtWar(p.getUUID(), nation))
                || (own != null && realms.playerAtWar(enemy.getUUID(), own));
        }
        if (other instanceof net.minecraft.world.entity.monster.Enemy || Monsters.isMonster(other)) return true;
        if (other instanceof Folk f) {
            if (p.getUUID().equals(f.captain) || p.getUUID().equals(f.escortOwner())
                || p.getUUID().equals(Contracts.sweepOwner(f))
                || Colonies.isOwnedBy(l, f, p.getUUID())) return false;
            if (Tournaments.isArenaFighter(f)) return Tournaments.isArenaHostile(f, p);
            if (CorsairWay.isDuelFighter(f)) return CorsairWay.isDuelHostile(f, p);
            if (f.key.startsWith("crime:")) return CivicLife.isCrimeHostile(f, p);
            if (f.key.startsWith("pirategang:")) return CivicLife.isGangHostile(f, p) || f.getTarget() == p;
            if (f.job == Folk.Job.BANDIT || f.getTarget() == p) return true;
            if (f.getTarget() instanceof Folk ally
                && (p.getUUID().equals(ally.captain) || p.getUUID().equals(ally.escortOwner()))) return true;
            if (f.hostile(p)) return true;
            // Never drag unarmed peaceful civilians (shopkeepers, farmers, tavern keepers) into war/wanted/aura AoE!
            boolean combatant = f.job.armed() || f.mystic;
            if (!combatant) return false;
            var realms = Realms.get(l);
            var own = realms.faction(p.getUUID());
            var alleg = f.allegiance(l);
            if (f.site != null && RealEstate.isWantedAt(l, p.getUUID(), f.site)) return true;
            if (realms.playerHostileTo(l, p.getUUID(), alleg)) return true;
            if (own != null && realms.atWar(own, alleg)) return true;
            if (f.onDeck && f.deckShip != null && !f.deckShip.own(p)
                && f.deckShip.pirate() && own != IslandLayout.HarborStyle.CORSAIR
                && !p.getUUID().equals(f.deckShip.tag.hasUUID("passengerId") ? f.deckShip.tag.getUUID("passengerId") : null)) {
                return true;
            }
            return false;
        }
        if (other instanceof net.minecraft.world.entity.NeutralMob nm && p.getUUID().equals(nm.getPersistentAngerTarget())) return true;
        return other instanceof Mob m && m.getTarget() == p;
    }

    static boolean allied(ServerLevel l, ServerPlayer p, LivingEntity e) {
        if (e == p || p.isAlliedTo(e)) return true;
        if (e instanceof net.minecraft.world.entity.TamableAnimal pet && p.getUUID().equals(pet.getOwnerUUID())) return true;
        if (e instanceof Folk f) {
            if (p.getUUID().equals(f.captain) || p.getUUID().equals(f.escortOwner())
                || p.getUUID().equals(Contracts.sweepOwner(f))
                || Colonies.isOwnedBy(l, f, p.getUUID())) return true;
        }
        UUID owner = e instanceof ServerPlayer ? e.getUUID() : e instanceof Folk f ? f.captain : null;
        if (owner == null) return false;
        if (owner.equals(p.getUUID())) return true;
        var realms = Realms.get(l);
        var faction = realms.faction(p.getUUID());
        return faction != null && realms.faction(owner) == faction;
    }

    private static List<LivingEntity> allies(ServerLevel l, ServerPlayer p, double range) {
        return l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range),
            e -> e.isAlive() && !e.isSpectator() && e.distanceToSqr(p) <= range * range && allied(l, p, e));
    }

    private static boolean inArc(Vec3 center, Vec3 look, LivingEntity target, double degrees) {
        Vec3 dir = target.position().subtract(center).multiply(1, 0, 1).normalize();
        return dir.lengthSqr() < 1.0e-6 || look.dot(dir) >= Math.cos(Math.toRadians(degrees / 2));
    }

    private static boolean harm(ServerLevel l, ServerPlayer p, LivingEntity e, float damage) {
        int path = Arcana.activePath(l, p.getUUID());
        int color = path >= 0 && path < Arcana.PATHS.length ? Arcana.PATHS[path].color() : 0x7ee8ff;
        return ArcanaVfx.mysticHurt(l, p, e, l.damageSources().indirectMagic(p, p),
            Math.min(9.5f * MysticCombat.potency(Arcana.tier(l, p.getUUID(), path)), damage), color);
    }

    static void shove(LivingEntity e, Vec3 center, double speed, double up) {
        var dir = e.position().subtract(center).multiply(1, 0, 1).normalize();
        double resistance = Math.clamp(e.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 0, 1);
        e.push(dir.x * speed * (1 - resistance), up * (1 - resistance), dir.z * speed * (1 - resistance));
        e.hurtMarked = true;
    }

    private static void move(ServerPlayer p, Vec3 dir, double y) {
        if (p.isPassenger()) return;
        p.setDeltaMovement(dir.x, y, dir.z);
        p.hurtMarked = true;
    }

    static void modifier(LivingEntity e, Holder<Attribute> key, ResourceLocation id, double amount) {
        modifierOp(e, key, id, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL);
    }

    static void addModifier(LivingEntity e, Holder<Attribute> key, ResourceLocation id, double amount) {
        modifierOp(e, key, id, amount, AttributeModifier.Operation.ADD_VALUE);
    }

    private static void modifierOp(LivingEntity e, Holder<Attribute> key, ResourceLocation id,
                                   double amount, AttributeModifier.Operation op) {
        var attribute = e.getAttribute(key);
        if (attribute == null) return;
        var existing = attribute.getModifier(id);
        if (existing != null && existing.amount() == amount && existing.operation() == op) return;
        attribute.removeModifier(id);
        if (amount != 0) attribute.addTransientModifier(new AttributeModifier(id, amount, op));
    }

    static void timedModifier(ServerLevel l, LivingEntity e, Holder<Attribute> attr,
                              ResourceLocation id, double amount, int ticks) {
        modifier(e, attr, id, amount);
        var entries = EXPIRIES.computeIfAbsent(l, k -> new ArrayList<>());
        entries.removeIf(entry -> entry.target.equals(e.getUUID()) && entry.id.equals(id));
        entries.add(new Expiry(e.getUUID(), l.getGameTime() + ticks, attr, id));
    }

    static void timedAddModifier(ServerLevel l, LivingEntity e, Holder<Attribute> attr,
                                 ResourceLocation id, double amount, int ticks) {
        addModifier(e, attr, id, amount);
        var entries = EXPIRIES.computeIfAbsent(l, k -> new ArrayList<>());
        entries.removeIf(entry -> entry.target.equals(e.getUUID()) && entry.id.equals(id));
        entries.add(new Expiry(e.getUUID(), l.getGameTime() + ticks, attr, id));
    }

    static void blind(ServerLevel l, LivingEntity e, int ticks) {
        effect(e, MobEffects.BLINDNESS, ticks, 0);
        if (e instanceof Mob) timedModifier(l, e, Attributes.FOLLOW_RANGE, OBSCURED, -0.65, ticks);
    }

    static void schedule(ServerLevel l, LivingEntity caster, Vec3 center, double range, float power,
                         boolean binding, int color) {
        var entries = PULSES.computeIfAbsent(l, k -> new ArrayList<>());
        long now = l.getGameTime();
        entries.add(new Pulse(caster.getUUID(), center, now + 12, range, power, binding, false, color));
        entries.add(new Pulse(caster.getUUID(), center, now + 24, range, power, binding, true, color));
    }

    static void tick(LevelTickEvent.Post e) {
        if (!(e.getLevel() instanceof ServerLevel l)) return;
        ArcanaVfx.tick(l);
        long now = l.getGameTime();
        var pulses = PULSES.get(l);
        if (pulses != null) {
            var due = pulses.stream().filter(pulse -> now >= pulse.at).toList();
            pulses.removeAll(due);
            if (pulses.isEmpty()) PULSES.remove(l);
            for (var pulse : due) {
                var casterEnt = l.getEntity(pulse.caster);
                if (!(casterEnt instanceof LivingEntity caster) || !caster.isAlive()) continue;
                if (!pulse.binding) {
                    ArcanaVfx.fiveThundersArt(l, caster.getEyePosition(), pulse.center, List.of(), pulse.range, true);
                    l.playSound(null, BlockPos.containing(pulse.center), SoundEvents.LIGHTNING_BOLT_IMPACT, net.minecraft.sounds.SoundSource.PLAYERS, 1.0f, 1.15f);
                } else {
                    ArcanaVfx.runeCircle(l, pulse.center, Math.min(4.2, pulse.range * 0.52), 6, pulse.color);
                }
                if (caster instanceof ServerPlayer p) {
                    for (var target : foes(l, p, pulse.center, pulse.range, 6, target -> clearPulse(l,pulse.center,target))) {
                        float mult = (!pulse.binding && Monsters.isMonster(target)) ? 1.35f : 1.0f;
                        harm(l, p, target, pulse.power * mult);
                        if (pulse.binding) bind(l, target, pulse.center);
                        else {
                            effect(target, MobEffects.MOVEMENT_SLOWDOWN, 55, 1);
                            if (pulse.last) shove(target, pulse.center, 0.60, 0.18);
                        }
                    }
                } else if (caster instanceof Folk f) {
                    for (var target : l.getEntitiesOfClass(LivingEntity.class, new AABB(pulse.center, pulse.center).inflate(pulse.range),
                        t -> t.distanceToSqr(pulse.center) <= pulse.range * pulse.range && f.hostile(t)
                            && clearPulse(l,pulse.center,t))) {
                        float mult = (!pulse.binding && Monsters.isMonster(target)) ? 1.35f : 1.0f;
                        ArcanaVfx.mysticHurt(l, f, target, l.damageSources().indirectMagic(f, f), Math.min(9.5f, pulse.power * mult), pulse.color);
                        if (pulse.binding) bind(l, target, pulse.center);
                        else {
                            effect(target, MobEffects.MOVEMENT_SLOWDOWN, 55, 1);
                            if (pulse.last) shove(target, pulse.center, 0.60, 0.18);
                        }
                    }
                }
            }
        }
        var entries = EXPIRIES.get(l);
        if (entries != null) {
            entries.removeIf(entry -> {
                if (now < entry.at) return false;
                if (l.getEntity(entry.target) instanceof LivingEntity target) modifier(target, entry.attribute, entry.id, 0);
                return true;
            });
            if (entries.isEmpty()) EXPIRIES.remove(l);
        }
    }

    private static boolean clearPulse(ServerLevel level, Vec3 center, LivingEntity target) {
        var ray = new net.minecraft.world.level.ClipContext(center.add(0,.45,0),target.getBoundingBox().getCenter(),
            net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,target);
        return level.clip(ray).getType() == net.minecraft.world.phys.HitResult.Type.MISS;
    }

    private static float goldenStrike(LivingEntity target,int rank) {
        return Monsters.isMonster(target) ? (.8f+.75f*rank)*1.55f : .35f+rank*.38f;
    }

    static float sandForce(int tier,boolean secondary) {
        return secondary ? 5.8f + tier * .85f : 5.2f + tier * .85f;
    }

    static float windForce(int tier,boolean secondary) {
        return secondary ? 6.0f + tier * .80f : 5.0f + tier * .85f;
    }

    static void sandVeil(LivingEntity actor,int rank,boolean secondary) {
        actor.getPersistentData().putLong("arcanaSandVeilUntil",actor.level().getGameTime()+75+rank*25);
        if (!secondary && rank >= 2) shield(actor,105,rank == 3 ? 6 : 4);
    }

    private static void vikingGuard(LivingDamageEvent.Pre event,int rank,long now) {
        var actor=event.getEntity();
        var source=event.getSource();
        if (source.is(DamageTypes.FREEZE)) {
            event.setNewDamage(0);
            return;
        }
        boolean melee = source.is(DamageTypes.PLAYER_ATTACK) || source.is(DamageTypes.MOB_ATTACK);
        if (melee) {
            if (!actor.hasEffect(MobEffects.DAMAGE_RESISTANCE)) {
                event.setNewDamage(event.getNewDamage()*(1f-(.04f+.033f*rank)));
            } else if (source.getEntity() instanceof LivingEntity attacker && attacker.distanceToSqr(actor) <= 20.25) {
                effect(attacker, MobEffects.MOVEMENT_SLOWDOWN, 32, 0);
            }
        }
        frostRush(actor,event.getNewDamage(),now);
    }

    private static void frostRush(LivingEntity actor,float incoming,long now) {
        if (actor.getHealth()-incoming >= actor.getMaxHealth()*.45f) return;
        var data=actor.getPersistentData();
        if (now < data.getLong("arcanaFrostRushAt")) return;
        data.putLong("arcanaFrostRushAt",now+160);
        effect(actor,MobEffects.MOVEMENT_SPEED,80,0);
        effect(actor,MobEffects.DAMAGE_BOOST,80,0);
        actor.heal(3.0f);
    }

    static void vikingArmor(LivingEntity actor,int rank) {
        effect(actor,MobEffects.DAMAGE_RESISTANCE,110+rank*22,0);
        shield(actor,130+rank*20,rank>=3?10:3+rank*2);
    }

    static void vikingRally(LivingEntity actor,int rank) {
        effect(actor,MobEffects.DAMAGE_BOOST,110+rank*25,0);
        shield(actor,100,rank>=3?5:3);
        if (rank>=3) effect(actor,MobEffects.MOVEMENT_SPEED,110,0);
    }

    static void armorBreak(ServerLevel level,LivingEntity target,double penalty,int ticks) {
        var attribute=target.getAttribute(Attributes.ARMOR);
        if (attribute==null) return;
        var current=attribute.getModifier(ARMOR_BREAK);
        if (current==null || current.amount()>=penalty)
            timedModifier(level,target,Attributes.ARMOR,ARMOR_BREAK,penalty,ticks);
    }

    static void vikingStrike(ServerLevel level,LivingEntity actor,LivingEntity target,int rank,
                             boolean rally,int color) {
        if (rally) {
            ArcanaVfx.mysticHurt(level,actor,target,level.damageSources().indirectMagic(actor,actor),
                (rank>=3?5.6f:4.8f)*MysticCombat.potency(rank),color);
            armorBreak(level,target,rank>=3?-.34:-.24,130);
            effect(target,MobEffects.WEAKNESS,70+rank*12,0);
            effect(target,MobEffects.MOVEMENT_SLOWDOWN,80,0);
            shove(target,actor.position(),rank>=3?.62:.46,.15);
        } else {
            ArcanaVfx.mysticHurt(level,actor,target,level.damageSources().source(DamageTypes.FREEZE,actor),
                (rank==3?6.8f:3.8f+rank*.95f)*MysticCombat.potency(rank),color);
            effect(target,MobEffects.MOVEMENT_SLOWDOWN,75+rank*14,Math.min(1,rank-1));
            if (rank>=2) effect(target,MobEffects.WEAKNESS,70,0);
            if (rank>=3) timedModifier(level,target,Attributes.MOVEMENT_SPEED,ROOT,-.50,22);
        }
    }

    static void foundryBrace(ServerLevel level,LivingEntity actor,int rank) {
        actor.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
        modifier(actor,Attributes.MOVEMENT_SPEED,ROOT,0);
        effect(actor,MobEffects.DAMAGE_RESISTANCE,120+rank*15,0);
        shield(actor,155,rank>=3?8:6);
        effect(actor,MobEffects.FIRE_RESISTANCE,200,0);
        timedAddModifier(level,actor,Attributes.KNOCKBACK_RESISTANCE,IRON_STANCE,rank>=3?.32:.22,150);
    }

    static void foundryOverdrive(LivingEntity actor,int ticks) {
        var state=actor.getPersistentData();
        state.putLong("arch_overdrive",Math.max(state.getLong("arch_overdrive"),actor.level().getGameTime()+ticks));
    }

    static void foundryPrepare(LivingEntity actor,int rank,boolean ritual) {
        int duration=120+rank*30;
        foundryOverdrive(actor,ritual?Math.round(duration*1.25f):duration);
        shield(actor,110,2+rank*2);
        if (actor instanceof ServerPlayer player) {
            Firearms.resetCooldowns(player);
            Firearms.refillHeldMag(player);
            effect(player,MobEffects.DIG_SPEED,duration,rank>=2?1:0);
        }
    }

    static void foundryVent(ServerLevel level,LivingEntity actor,LivingEntity target,int rank,
                            boolean brace,int color) {
        if (brace) {
            if (target instanceof ServerPlayer player && player.isBlocking()) player.disableShield();
            if (target.isBlocking()) target.stopUsingItem();
            effect(target,MobEffects.MOVEMENT_SLOWDOWN,80,0);
            if (rank>=3) target.igniteForSeconds(2);
        }
        float damage=brace?(rank>=3?5.6f:4.6f):4.4f;
        ArcanaVfx.mysticHurt(level,actor,target,level.damageSources().indirectMagic(actor,actor),
            damage*MysticCombat.potency(rank),color);
        shove(target,actor.position(),brace?1.06:.76,.20);
    }

    static void windSlip(LivingEntity actor,int rank) {
        actor.getPersistentData().putLong("arcanaWindSlipUntil",actor.level().getGameTime()+75+rank*22);
        shield(actor,75,2+rank*2);
        if (actor.level() instanceof ServerLevel sl) {
            timedModifier(sl,actor,Attributes.ATTACK_SPEED,WIND_BLADE,0.10+0.04*rank,85);
        }
        if (rank < 2) return;
        cleanseMovementDebuffs(actor);
        modifier(actor,Attributes.MOVEMENT_SPEED,ROOT,0);
    }

    static void bind(ServerLevel l, LivingEntity e, Vec3 center) {
        shove(e, center, -0.45, 0.02);
        effect(e, MobEffects.MOVEMENT_SLOWDOWN, 30, 2);
        timedModifier(l, e, Attributes.MOVEMENT_SPEED, ROOT, -0.90, 20);
    }

    private static void revealTreasure(ServerLevel l, ServerPlayer p, double range, int color) {
        var features = Reefs.nearby(l.getSeed(), WorldChart.of(l.getSeed()), p.getBlockX(), p.getBlockZ(),
            (int) Math.ceil(range + 2));
        var claimed = Campaign.get(l).root.getCompound("treasures");
        for (var f : features) {
            if (f.kind() == 0 || claimed.getBoolean(f.key())) continue;
            int x = f.x() + (f.kind() == 1 ? 2 : 0);
            if (!l.hasChunkAt(new BlockPos(x, p.getBlockY(), f.z()))) continue;
            int y = f.kind() == 1 ? 49 : l.getHeight(Heightmap.Types.WORLD_SURFACE, x, f.z()) - 1;
            var pos = new BlockPos(x, y, f.z());
            var center = Vec3.atCenterOf(pos);
            if (p.distanceToSqr(center) > range * range || !l.getBlockState(pos).is(Blocks.CHEST)
                || !l.getBlockState(pos.below()).is(Blocks.GILDED_BLACKSTONE)) continue;
            Campaign.msg(p, "星象显现 · " + f.label() + " (" + x + ", " + y + ", " + f.z() + ")");
            ArcanaVfx.beam(l, p.getEyePosition(), center, color);
            return;
        }
    }

    static void cast(ServerLevel l, ServerPlayer p, int path, int rank, int slot, double baseRange, boolean ritual, int color) {
        var h = Arcana.hero(l, p.getUUID());
        float bonus = MysticCombat.potency(rank) * (ritual ? 1.35f : 1);
        float power = bonus * (1 + Arcana.stat(h, "spirit") * 0.02f);
        double range = baseRange * (1 + (rank - 1) * .09) * (ritual ? 1.15 : 1);
        Vec3 center = p.position();
        Vec3 look = Vec3.directionFromRotation(0, p.getYRot()).normalize();
        boolean second = slot == 2;
        SoundEvent sound;
        ArcanaVfx.signature(l,center,look,path,second,color);
        switch (path) {
            case 0 -> { // 莱万特 · 圣骑士途径（初阶增益 -> 中阶护盾清控 -> 高阶强效强袭与圣炎净化）
                if (second) {
                    shield(p, 180 + (rank >= 3 ? 60 : 0), (rank >= 3 ? 11 : 8) * bonus);
                    if (rank >= 3) effect(p, MobEffects.DAMAGE_RESISTANCE, 100, 0);
                    for (var ally : allies(l, p, range)) if (ally != p) shield(ally, 130, (rank >= 3 ? 6.5f : 4.0f) * bonus);
                    for (var target : foes(l, p, center, range, rank >= 3 ? 8 : 6)) {
                        harm(l, p, target, (rank >= 3 ? 4.0f : 3.2f) * power);
                        target.igniteForSeconds(rank >= 3 ? 5 : 3);
                        if (rank >= 3) effect(target, MobEffects.WEAKNESS, 100, 0);
                        shove(target, center, rank >= 3 ? 0.92 : 0.75, 0.20);
                    }
                    ArcanaVfx.shockRing(l, center, range, color, ParticleTypes.FLAME);
                } else {
                    for (var ally : allies(l, p, range)) {
                        ally.heal((rank == 1 ? 4.5f : rank == 2 ? 6.0f : 8.0f) * (ritual ? 1.35f : 1f));
                        effect(ally, MobEffects.DAMAGE_BOOST, 150 + rank * 20, rank >= 3 ? 1 : 0);
                        effect(ally, MobEffects.MOVEMENT_SPEED, 150 + rank * 20, rank >= 3 ? 1 : 0);
                        if (rank >= 2) {
                            shield(ally, 130, rank >= 3 ? 6.0f : 3.0f);
                            if (rank >= 3) cleanse(ally); else cleanseMovementDebuffs(ally);
                        }
                    }
                    ArcanaVfx.rallyBanner(l, center, range * (rank >= 3 ? 0.72 : 0.55), color, ParticleTypes.FLAME);
                }
                sound = SoundEvents.BEACON_ACTIVATE;
            }
            case 1 -> {
                if (second) {
                    vikingRally(p,rank);
                    for (var ally : allies(l,p,range)) if (ally!=p) vikingRally(ally,rank);
                    ArcanaVfx.rallyBanner(l,center,range*.65,color,ParticleTypes.SNOWFLAKE);
                } else vikingArmor(p,rank);
                for (var target : foes(l,p,center,range,rank>=3?9:7))
                    vikingStrike(l,p,target,rank,second,color);
                ArcanaVfx.shockRing(l,center,range,color,ParticleTypes.SNOWFLAKE);
                sound = second ? SoundEvents.RAVAGER_ROAR : SoundEvents.PLAYER_HURT_FREEZE;
            }
            case 2 -> { // 自由港 · 万国杂学途 (拼凑他国秘术: 莱万特护盾 + 泽兰疾风 / 天驱反印 + 北境寒霜)
                if (second) {
                    h.putLong("arcanaCounterUntil", l.getGameTime() + 130);
                    h.putFloat("arcanaCounterPower", power);
                    h.putDouble("arcanaCounterRange", range);
                    for (var target : foes(l, p, center, range, 8)) {
                        effect(target, MobEffects.WEAKNESS, 120, 0);
                        effect(target, MobEffects.MOVEMENT_SLOWDOWN, 80, 0);
                        harm(l, p, target, 2.5f * power);
                    }
                    ArcanaVfx.shockRing(l, center, range, 0x8ce2ff, ParticleTypes.SNOWFLAKE);
                } else {
                    shield(p, 240, 8 * bonus);
                    effect(p, MobEffects.LUCK, 300, 0);
                    effect(p, MobEffects.MOVEMENT_SPEED, 120, 0);
                    for (var ally : allies(l, p, range)) {
                        cleanseMovementDebuffs(ally);
                        ally.heal(3 * bonus);
                        effect(ally, MobEffects.DAMAGE_RESISTANCE, 160, 0);
                    }
                    for (var target : foes(l, p, center, Math.min(6.5, range * 0.5), 5)) {
                        harm(l, p, target, 3.2f * power);
                        shove(target, center, 0.72, 0.16);
                    }
                    ArcanaVfx.shockRing(l, center, 5.5 * bonus, 0xc8f6ca, ParticleTypes.CLOUD);
                }
                sound = SoundEvents.EXPERIENCE_ORB_PICKUP;
            }
            case 3 -> { // 大宁 · 修真者途径（龙虎山：金光咒 & 五雷正法·阳五雷）
                if (second) {
                    var targets = foes(l, p, center, range, rank >= 3 ? 8 : 5);
                    var hitPts = new ArrayList<Vec3>();
                    for (var target : targets) {
                        float exorcism = Monsters.isMonster(target) ? (rank >= 3 ? 1.70f : 1.50f) : 1f;
                        harm(l, p, target, (rank >= 3 ? 5.2f : 4.5f) * power * exorcism);
                        effect(target, MobEffects.MOVEMENT_SLOWDOWN, Math.round(70 * MysticCombat.potency(rank)), rank >= 3 ? 2 : 1);
                        effect(target, MobEffects.WEAKNESS, Math.round(90 * MysticCombat.potency(rank)), rank >= 3 ? 1 : 0);
                        effect(target, MobEffects.GLOWING, 130, 0);
                        if (rank >= 3) target.igniteForSeconds(2);
                        hitPts.add(target.position());
                    }
                    Vec3 strikeCenter = hitPts.isEmpty() ? center.add(look.scale(3.5)) : hitPts.getFirst();
                    ArcanaVfx.fiveThundersArt(l, p.getEyePosition().add(0, -0.2, 0), center.add(look.scale(3.5)), hitPts, range, false);
                    schedule(l, p, strikeCenter, Math.min(8.5, range * 0.80), (rank >= 3 ? 3.2f : 2.6f) * power, false, color);
                    if (rank >= 3) {
                        // High-tier 3rd resonance thunder wave!
                        PULSES.computeIfAbsent(l, k -> new ArrayList<>())
                            .add(new Pulse(p.getUUID(), strikeCenter, l.getGameTime() + 36, Math.min(9.0, range * 0.85), 3.0f * power, false, true, color));
                    }
                    sound = SoundEvents.LIGHTNING_BOLT_THUNDER;
                } else {
                    throw new IllegalArgumentException("Use MysticCombat for sustained skills");
                }
            }
            case 4 -> { // 萨法尔 · 沙漠风暴途径
                sandVeil(p,rank,second);
                Vec3 dest = center.add(look.scale(second ? (rank >= 3 ? 4.8 : 4.2) : (3.0 + rank * 0.55)));
                for (var target : foes(l, p, center, range, 5 + rank)) {
                    blind(l, target, 70 + rank * 20);
                    harm(l, p, target, sandForce(rank,second) * power);
                    if (rank >= 2 && !second) effect(target,MobEffects.WEAKNESS,55,0);
                    if (second) {
                        target.igniteForSeconds(rank >= 3 ? 5 : 3);
                        if (rank >= 3) {
                            effect(target, MobEffects.MOVEMENT_SLOWDOWN, 90, 1);
                            effect(target, MobEffects.WEAKNESS, 90, 0);
                        }
                    } else {
                        if (rank >= 2) effect(target, MobEffects.MOVEMENT_SLOWDOWN, 75, 0);
                        if (rank >= 3) {
                            target.igniteForSeconds(3);
                            effect(target, MobEffects.WEAKNESS, 80, 0);
                        }
                    }
                }
                move(p, look.scale(second ? 1.25 : (0.95 + rank * 0.14)), 0.24);
                effect(p, MobEffects.INVISIBILITY, second ? (rank >= 3 ? 115 : 95) : (70 + rank * 18), 0);
                effect(p, MobEffects.MOVEMENT_SPEED, 100 + rank * 15, rank >= 2 || second ? 1 : 0);
                if (!second && rank >= 3) effect(p, MobEffects.DAMAGE_BOOST, 100, 0);
                if (second) {
                    effect(p, MobEffects.FIRE_RESISTANCE, 140, 0);
                    if (rank >= 3) shield(p, 120, 6.0f);
                    ArcanaVfx.vortex(l, center, range * (rank >= 3 ? 0.78 : 0.68), 3.4, color, ParticleTypes.FLAME);
                } else {
                    ArcanaVfx.shadowStep(l, center, dest, color, ParticleTypes.FLAME);
                }
                sound = SoundEvents.SAND_BREAK;
            }
            case 5 -> { // 南洋 · 潮汐祭祀途径（回流旋涡：中阶牵引潮压 -> 高阶强缚吸血）
                if (second) {
                    int pulled = 0;
                    for (var target : foes(l, p, center, range, rank >= 3 ? 9 : 6)) {
                        shove(target, center, rank >= 3 ? -1.12 : -0.92, 0.18);
                        effect(target, MobEffects.MOVEMENT_SLOWDOWN, 90 + (rank >= 3 ? 35 : 0), rank >= 3 ? 2 : 1);
                        if (rank >= 3) {
                            effect(target, MobEffects.WEAKNESS, 100, 0);
                            timedModifier(l, target, Attributes.MOVEMENT_SPEED, ROOT, -0.70, 30);
                        }
                        if (harm(l, p, target, (rank >= 3 ? 6.4f : 5.4f) * power)) pulled++;
                    }
                    if (rank >= 2 && pulled > 0) p.heal(Math.min(rank >= 3 ? 7.0f : 4.0f, pulled * (rank >= 3 ? 1.75f : 1.15f)));
                    ArcanaVfx.vortex(l, center, range * (rank >= 3 ? 0.75 : 0.65), 3.6, color, ParticleTypes.SPLASH);
                } else {
                    throw new IllegalArgumentException("Use MysticCombat for sustained skills");
                }
                sound = SoundEvents.GENERIC_SPLASH;
            }
            case 6 -> { // 黑湾 · 黑旗杂糅途 (拼凑萨法尔盲沙 + 南洋涡流 + 黑雾劫掠)
                if (second) {
                    int hits = 0;
                    for (var target : foes(l, p, center, range, 7)) {
                        shove(target, center, -0.72, 0.14);
                        blind(l, target, 100);
                        if (harm(l, p, target, 4.4f * power)) hits++;
                    }
                    p.heal(Math.min(7, hits * 1.6f) * bonus);
                    ArcanaVfx.vortex(l, center, range * 0.72, 3.6, color, ParticleTypes.SQUID_INK);
                } else {
                    effect(p, MobEffects.DAMAGE_BOOST, 145, 0);
                    effect(p, MobEffects.MOVEMENT_SPEED, 110, 0);
                    for (var target : foes(l, p, center, range, 4)) {
                        harm(l, p, target, 4.8f * power);
                        effect(target, MobEffects.WITHER, 100, 0);
                        blind(l, target, 55);
                    }
                    ArcanaVfx.slashArc(l, center, look, Math.min(6.5, range), 0xf0a878);
                }
                sound = SoundEvents.WITHER_SHOOT;
            }
            case 7 -> {
                if (second) {
                    foundryBrace(l,p,rank);
                    for (var ally : allies(l,p,range)) if (ally!=p) foundryBrace(l,ally,rank);
                    double ventRange=rank>=3?7.8:6.5;
                    for (var target : foes(l,p,center,ventRange,rank>=3?10:8))
                        foundryVent(l,p,target,rank,true,color);
                    ArcanaVfx.steamVentRing(l,center,ventRange,color);
                    sound=SoundEvents.PISTON_EXTEND;
                } else {
                    foundryPrepare(p,rank,ritual);
                    if (rank>=2) for (var ally : allies(l,p,range))
                        if (ally!=p) foundryOverdrive(ally,65+rank*15);
                    if (rank>=3) for (var target : foes(l,p,center,5.2,6))
                        foundryVent(l,p,target,rank,false,color);
                    ArcanaVfx.forgeBodyAura(l,center,2.1+rank*.35,color);
                    sound=SoundEvents.ANVIL_USE;
                }
            }
            case 8 -> { // 泽兰 · 领航者途径
                windSlip(p,rank);
                if (second) effect(p, MobEffects.SLOW_FALLING, 42 + rank * 8, 0);
                if (second) {
                    move(p, look.scale(rank >= 3 ? 0.82 : 0.65), rank >= 3 ? 0.96 : 0.85);
                    if (rank >= 3) {
                        shield(p, 130, 7.0f);
                        effect(p, MobEffects.MOVEMENT_SPEED, 140, 1);
                        effect(p, MobEffects.DAMAGE_BOOST, 100, 0);
                    }
                    ArcanaVfx.shadowStep(l, center, center.add(look.scale(4.8)).add(0, 2.4, 0), color, ParticleTypes.CLOUD);
                    ArcanaVfx.lightningFlash(l, center);
                } else {
                    effect(p, MobEffects.MOVEMENT_SPEED, 120 + rank * 25, Math.min(2, rank - 1));
                    int windDur = 200 + rank * 80;
                    for (var ship : Keel.all(l)) {
                        if (ship.own(p) && !ship.tag.getBoolean("wreck") && ship.position().distanceTo(center) <= 65 * bonus) {
                            ship.tag.putLong("arcanaTailwindUntil", l.getGameTime() + windDur);
                        }
                    }
                }
                for (var target : foes(l, p, center, range, 5 + rank)) {
                    harm(l, p, target, windForce(rank,second) * power);
                    shove(target, center, second ? (rank >= 3 ? 0.78 : 0.62) : (0.95 + rank * 0.16), 0.24);
                    if (!second && rank >= 3) {
                        effect(target, MobEffects.LEVITATION, 15, 1);
                        effect(target, MobEffects.MOVEMENT_SLOWDOWN, 80, 1);
                    } else if (second && rank >= 2) {
                        effect(target, MobEffects.WEAKNESS, rank >= 3 ? 90 : 55, 0);
                    }
                }
                ArcanaVfx.shockRing(l, center, range, color, ParticleTypes.CLOUD);
                sound = SoundEvents.BREEZE_WIND_CHARGE_BURST.value();
            }
            case 9 -> { // 天驱·观星者途径（初阶双星束 -> 中阶三星碎甲 -> 高阶五星重破甲与强预演）
                if (second) {
                    effect(p, MobEffects.MOVEMENT_SPEED, 150 + (rank >= 3 ? 40 : 0), 1);
                    h.putLong("arcanaForesightUntil", l.getGameTime() + (rank >= 3 ? 180 : 140));
                    h.putFloat("arcanaForesightDr", rank >= 3 ? 0.34f : 0.24f);
                    for (var target : l.getEntitiesOfClass(LivingEntity.class, p.getBoundingBox().inflate(range),
                        e -> e.distanceToSqr(p) <= range * range && hostile(l, p, e))) {
                        effect(target, MobEffects.GLOWING, 190 + (rank >= 3 ? 60 : 0), 0);
                        if (!p.hasLineOfSight(target)) continue;
                        effect(target, MobEffects.WEAKNESS, 140 + (rank >= 3 ? 40 : 0), rank >= 3 ? 1 : 0);
                        if (rank >= 3) effect(target, MobEffects.MOVEMENT_SLOWDOWN, 90, 0);
                        if (target.distanceToSqr(p) <= (rank >= 3 ? 144.0 : 100.0)) harm(l, p, target, (rank >= 3 ? 4.8f : 4.0f) * power);
                    }
                    ArcanaVfx.rallyBanner(l, center, 4.5 + (rank >= 3 ? 1.5 : 0), color, ParticleTypes.END_ROD);
                    revealTreasure(l, p, range, color);
                } else {
                    int beamCap = rank == 1 ? 2 : rank == 2 ? 3 : 5;
                    var targets = foes(l, p, center, range, beamCap);
                    for (var target : targets) {
                        harm(l, p, target, (rank == 1 ? 6.2f : rank == 2 ? 7.2f : 8.4f) * power);
                        effect(target, MobEffects.GLOWING, 180 + rank * 25, 0);
                        if (rank >= 2) {
                            effect(target, MobEffects.WEAKNESS, 100, rank >= 3 ? 1 : 0);
                            armorBreak(l, target, rank >= 3 ? -.28 : -.15, rank >= 3 ? 130 : 100);
                        }
                    }
                    if (targets.isEmpty()) ArcanaVfx.beam(l, p.getEyePosition(),
                        p.getEyePosition().add(p.getLookAngle().scale(Math.min(10, range))), color);
                    else ArcanaVfx.beams(l, p.getEyePosition(), targets.stream().map(LivingEntity::getEyePosition).toList(), color);
                }
                sound = SoundEvents.AMETHYST_BLOCK_RESONATE;
            }
            case 10 -> { // 天驱·海洋掌控者途径（重潮禁阵：中阶两波禁锢 -> 高阶三波破力重潮）
                if (second) {
                    for (var target : foes(l, p, center, range, rank >= 3 ? 8 : 6)) {
                        bind(l, target, center);
                        if (rank >= 3) effect(target, MobEffects.WEAKNESS, 110, 1);
                        harm(l, p, target, (rank >= 3 ? 4.0f : 3.2f) * power);
                    }
                    schedule(l, p, center, range, (rank >= 3 ? 3.6f : 3.0f) * power, true, color);
                    if (rank >= 3) {
                        PULSES.computeIfAbsent(l, k -> new ArrayList<>())
                            .add(new Pulse(p.getUUID(), center, l.getGameTime() + 36, range, 3.6f * power, true, true, color));
                    }
                    ArcanaVfx.vortex(l, center, range * (rank >= 3 ? 0.72 : 0.60), 3.8, color, ParticleTypes.SPLASH);
                } else {
                    throw new IllegalArgumentException("Use MysticCombat for sustained skills");
                }
                sound = SoundEvents.CONDUIT_ACTIVATE;
            }
            case 11 -> { // 天驱·炼金术士途径（秘银护盾 + 魔刃攻速破甲回灵 + 重置法宝与主技）
                if (second) {
                    for (var relic : Relics.all()) p.getCooldowns().removeCooldown(relic);
                    long cd1 = h.getLong("arcanaCd");
                    if (cd1 > l.getGameTime()) h.putLong("arcanaCd", l.getGameTime() + (long) ((cd1 - l.getGameTime()) * 0.40));
                    shield(p, 140, rank >= 3 ? 8.0f : 5.0f);
                    for (var target : foes(l, p, center, range, rank >= 3 ? 10 : 8)) {
                        harm(l, p, target, (rank >= 3 ? 7.8f : 6.8f) * power);
                        if (rank >= 3) {
                            effect(target, MobEffects.WEAKNESS, 100, 0);
                            effect(target, MobEffects.GLOWING, 120, 0);
                        }
                        shove(target, center, rank >= 3 ? 0.76 : 0.62, 0.16);
                    }
                    ArcanaVfx.shockRing(l, center, range, color, ParticleTypes.ENCHANT);
                } else {
                    int dur = 180 + rank * 40;
                    h.putLong("arcanaBladeUntil", l.getGameTime() + dur);
                    h.putFloat("arcanaBladePower", rank == 1 ? 1.15f : rank == 2 ? 1.75f : 2.40f);
                    h.putInt("arcanaBladeRank", rank);
                    shield(p, 110, 2 + rank * 2);
                    modifier(p, Attributes.ATTACK_SPEED, BLADE_SPEED, 0.10 + 0.08 * rank);
                    if (rank >= 2) effect(p, MobEffects.MOVEMENT_SPEED, dur, rank >= 3 ? 1 : 0);
                    ArcanaVfx.slashArc(l, center, look, 3.2 + rank * 0.55, color);
                }
                sound = SoundEvents.ENCHANTMENT_TABLE_USE;
            }
            default -> throw new IllegalArgumentException("Unknown arcana path " + path);
        }
        ArcanaVfx.castSound(l, p.blockPosition(), sound, second ? 0.88f : 1.08f,
            path == 7 ? SoundEvents.FIRE_EXTINGUISH : SoundEvents.AMETHYST_BLOCK_CHIME, ritual ? 1.55f : 1.25f);
    }

    private static Keel nearestOwnedShip(ServerLevel l, ServerPlayer p, double maxRange) {
        Keel best = null;
        double bestD = maxRange * maxRange;
        for (var s : Keel.all(l)) {
            if (!s.own(p) || s.tag.getBoolean("wreck")) continue;
            double d = s.position().distanceToSqr(p.position());
            if (d < bestD) { bestD = d; best = s; }
        }
        return best;
    }

    private static Keel nearestEnemyShip(ServerLevel l, ServerPlayer p, double maxRange) {
        var realms = Realms.get(l);
        var sworn = realms.faction(p.getUUID());
        Keel best = null;
        double bestD = maxRange * maxRange;
        for (var s : Keel.all(l)) {
            if (s.own(p) || s.tag.getBoolean("wreck")) continue;
            double d = s.position().distanceToSqr(p.position());
            if (d >= bestD) continue;
            boolean enemy = s.pirate() || s.tag.getBoolean("pirate")
                || s.nation() == IslandLayout.HarborStyle.CORSAIR || s.tag.getInt("boarding") > 0;
            if (!enemy && s.tag.contains("style")) {
                var st = IslandLayout.HarborStyle.values()[Math.clamp(s.tag.getInt("style"), 0, IslandLayout.HarborStyle.values().length - 1)];
                enemy = realms.playerAtWar(p.getUUID(), st) || (sworn != null && realms.atWar(sworn, st));
            }
            if (enemy) { bestD = d; best = s; }
        }
        return best;
    }

    /** Executes one of the 4 Marine / Ocean Arcana skills (0=破浪顺风, 1=潮涌修船, 2=渊涡缚舰, 3=怒海天雷). */
    static boolean castSea(ServerLevel l, ServerPlayer p, int seaIdx, int rank) {
        long now = l.getGameTime();
        int r = Math.clamp(rank, 1, 3);
        switch (seaIdx) {
            case 0 -> {
                var ship = nearestOwnedShip(l, p, 80);
                if (ship != null) {
                    int dur = 200 + r * 40;
                    ship.tag.putLong("arcanaTailwindUntil", now + dur);
                    ship.tag.putLong("seaSurgeUntil", now + dur);
                    var pos = ship.position().add(0, 3.0, 0);
                    ArcanaVfx.shockRing(l, pos, 5.5, 0x79f2e6, ParticleTypes.CLOUD);
                    ArcanaVfx.castSound(l, BlockPos.containing(pos), SoundEvents.ELYTRA_FLYING, 1.15f, SoundEvents.AMETHYST_BLOCK_CHIME, 1.3f);
                    Campaign.msg(p, "🌊 施展「破浪顺风」：己方舰船帆势大盛，航速大幅提升 " + (dur / 20) + " 秒！");
                    return true;
                }
                effect(p, MobEffects.DOLPHINS_GRACE, 180 + r * 40, 1);
                effect(p, MobEffects.MOVEMENT_SPEED, 160 + r * 40, 0);
                ArcanaVfx.shockRing(l, p.position().add(0, 0.5, 0), 3.2, 0x79f2e6, ParticleTypes.CLOUD);
                ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.DOLPHIN_SPLASH, 1.1f, SoundEvents.AMETHYST_BLOCK_CHIME, 1.2f);
                Campaign.msg(p, "🌊 施展「破浪顺风」：附近无己舰，海风转而加持己身疾行！");
                return true;
            }
            case 1 -> {
                var ship = nearestOwnedShip(l, p, 80);
                if (ship != null) {
                    // 2.1.0 Spirit-based sea art ONLY extinguishes fire & pumps flood water; hull HP repair (up to 70%) uses player supplies in the Fleet Panel!
                    ship.tag.putInt("flood", Math.max(0, ship.tag.getInt("flood") - 40));
                    ship.tag.putInt("fire", 0);
                    ship.tag.putInt("leaks", Math.max(0, ship.tag.getInt("leaks") - 2));
                    var pos = ship.position().add(0, 2.0, 0);
                    ArcanaVfx.tideHealWave(l, pos, 5.5, 0x52c8ff);
                    ArcanaVfx.castSound(l, BlockPos.containing(pos), SoundEvents.CONDUIT_ACTIVATE, 1.1f, SoundEvents.BUCKET_EMPTY, 1.0f);
                    Campaign.msg(p, "🌊 施展「净火排漏」：已扑灭舰火并排出舱内积水！（船体修复请通过舰队面板消耗物资进行）");
                    return true;
                }
                p.heal(3.5f + r * 1.5f);
                effect(p, MobEffects.WATER_BREATHING, 240, 0);
                ArcanaVfx.tideHealWave(l, p.position(), 3.2, 0x52c8ff);
                ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.CONDUIT_ACTIVATE, 1.1f, SoundEvents.AMETHYST_BLOCK_CHIME, 1.1f);
                Campaign.msg(p, "🌊 施展「净火排漏」：附近无己舰，潮汐灵力转而治愈己身！");
                return true;
            }
            case 2 -> {
                var enemyShip = nearestEnemyShip(l, p, 92);
                if (enemyShip != null) {
                    int dur = 160 + r * 40;
                    enemyShip.tag.putLong("maelstromUntil", now + dur);
                    enemyShip.tag.putInt("rigDamage", Math.min(85, enemyShip.tag.getInt("rigDamage") + 10 + r * 4));
                    var pos = enemyShip.position().add(0, 1.2, 0);
                    ArcanaVfx.vortex(l, pos, 6.2, 4.0, 0x3b7bff, ParticleTypes.SPLASH);
                    ArcanaVfx.castSound(l, BlockPos.containing(pos), SoundEvents.ELDER_GUARDIAN_CURSE, 0.85f, SoundEvents.PLAYER_SPLASH_HIGH_SPEED, 0.9f);
                    Campaign.msg(p, "🌊 施展「渊涡缚舰」：深海漩涡死死拖拽敌舰「" + enemyShip.name() + "」，航速骤降 55%！");
                    return true;
                }
                var targets = foes(l, p, p.position(), 28, 4);
                if (targets.isEmpty()) {
                    Campaign.msg(p, "92 格内未锁定敌舰或海怪目标。");
                    return false;
                }
                for (var foe : targets) {
                    effect(foe, MobEffects.MOVEMENT_SLOWDOWN, 140 + r * 20, 2);
                    harm(l, p, foe, 5.0f + r * 1.8f);
                }
                ArcanaVfx.vortex(l, p.position().add(0, 0.4, 0), 6.5, 3.6, 0x1E90FF, ParticleTypes.SPLASH);
                ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.PLAYER_SPLASH_HIGH_SPEED, 0.9f, SoundEvents.AMETHYST_BLOCK_CHIME, 1.0f);
                Campaign.msg(p, "🌊 施展「渊涡缚舰」：水涡迟滞并重创 " + targets.size() + " 名敌方目标！");
                return true;
            }
            case 3 -> {
                var enemyShip = nearestEnemyShip(l, p, 100);
                if (enemyShip != null) {
                    var pos = enemyShip.position().add(0, 2.5, 0);
                    LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(l);
                    if (bolt != null) {
                        bolt.moveTo(pos.x, pos.y, pos.z);
                        bolt.setVisualOnly(true);
                        l.addFreshEntity(bolt);
                    }
                    int dmg = 28 + r * 10;
                    enemyShip.tag.putInt("hp", Math.max(1, enemyShip.tag.getInt("hp") - dmg));
                    enemyShip.tag.putInt("fire", Math.min(20, enemyShip.tag.getInt("fire") + 3));
                    enemyShip.tag.putInt("rigDamage", Math.min(85, enemyShip.tag.getInt("rigDamage") + 8 + r * 3));
                    ArcanaVfx.shockRing(l, pos, 6.0, 0xc8a2ff, ParticleTypes.END_ROD);
                    ArcanaVfx.castSound(l, BlockPos.containing(pos), SoundEvents.LIGHTNING_BOLT_THUNDER, 0.9f, SoundEvents.LIGHTNING_BOLT_IMPACT, 1.0f);
                    Campaign.msg(p, "⚡ 施展「怒海天雷」：雷霆劈中敌舰「" + enemyShip.name() + "」，造成 " + dmg + " 点船体损伤并引燃甲板！");
                    return true;
                }
                var targets = foes(l, p, p.position(), 44, 3);
                if (targets.isEmpty()) {
                    Campaign.msg(p, "100 格内未锁定敌舰或海怪目标。");
                    return false;
                }
                for (var foe : targets) {
                    LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(l);
                    if (bolt != null) {
                        bolt.moveTo(foe.getX(), foe.getY(), foe.getZ());
                        bolt.setVisualOnly(true);
                        l.addFreshEntity(bolt);
                    }
                    harm(l, p, foe, 7.5f + r * 2.0f);
                    effect(foe, MobEffects.WEAKNESS, 120, 1);
                }
                ArcanaVfx.castSound(l, p.blockPosition(), SoundEvents.LIGHTNING_BOLT_THUNDER, 0.95f, SoundEvents.LIGHTNING_BOLT_IMPACT, 1.0f);
                Campaign.msg(p, "⚡ 施展「怒海天雷」：天雷轰击 " + targets.size() + " 名敌方目标！");
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    static void applyAttributePassives(ServerPlayer p, CompoundTag h, int path, int tier, long now) {
        // Sakura movement swiftness
        if (path == 3 || p.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(SWIFT)) {
            modifier(p, Attributes.MOVEMENT_SPEED, SWIFT, path == 3 ? Arcana.pathwaySpeed(path,tier) : 0);
        }
        // Windmill gale stride
        if (path == 8 || p.getAttribute(Attributes.MOVEMENT_SPEED).hasModifier(WIND_SWIFT)) {
            modifier(p, Attributes.MOVEMENT_SPEED, WIND_SWIFT, path == 8 ? Arcana.pathwaySpeed(path,tier) : 0);
        }
        // Southern chivalric vitality (+2 / +4 Max HP)
        if (path==0 || path==3 || p.getAttribute(Attributes.MAX_HEALTH).hasModifier(SOUTHERN_HP)) {
            addModifier(p,Attributes.MAX_HEALTH,SOUTHERN_HP,path==0 || path==3?Arcana.pathwayHealth(path,tier):0);
        }
        // Foundry industrial body tempering: permanent Max Health (+4/+6/+8), Armor Toughness (+2/+3/+4), Knockback Resistance (+0.15/+0.25/+0.35)!
        boolean foundry = path == 7 && tier > 0;
        if (foundry || p.getAttribute(Attributes.MAX_HEALTH).hasModifier(FOUNDRY_HP)) {
            addModifier(p, Attributes.MAX_HEALTH, FOUNDRY_HP, foundry ? Arcana.pathwayHealth(path,tier) : 0);
        }
        if (foundry || p.getAttribute(Attributes.ARMOR_TOUGHNESS).hasModifier(FOUNDRY_TOUGH)) {
            addModifier(p, Attributes.ARMOR_TOUGHNESS, FOUNDRY_TOUGH, foundry ? Arcana.industrialToughness(tier) : 0);
        }
        if (foundry || p.getAttribute(Attributes.KNOCKBACK_RESISTANCE).hasModifier(FOUNDRY_KB)) {
            addModifier(p, Attributes.KNOCKBACK_RESISTANCE, FOUNDRY_KB, foundry ? Arcana.industrialStability(tier) : 0);
        }
        if (path == 11 || p.getAttribute(Attributes.ATTACK_SPEED).hasModifier(ALCHEMIST_SPEED)) {
            modifier(p, Attributes.ATTACK_SPEED, ALCHEMIST_SPEED, path == 11 ? Arcana.alchemistSpeed(tier) : 0);
        }
        if (now >= h.getLong("arcanaBladeUntil") && p.getAttribute(Attributes.ATTACK_SPEED).hasModifier(BLADE_SPEED)) {
            modifier(p, Attributes.ATTACK_SPEED, BLADE_SPEED, 0);
        }
    }

    static void passiveTick(LivingEntity p, int path, int tier) {
        boolean advanced = tier >= 2;
        switch (path) {
            case 2 -> { // 万国杂学途：战时借印周期微盾
                if (p.tickCount % (advanced ? 140 : 180) == 0 && p.getAbsorptionAmount() < 2) shield(p, 90, 2);
            }
            case 1 -> { if (p.getTicksFrozen() > 0) p.setTicksFrozen(0); }
            case 3 -> { // 修真者的下落轻身
                if (!p.onGround() && p.fallDistance >= (advanced ? 3 : 4))
                    effect(p, MobEffects.SLOW_FALLING, 36, 0);
            }
            case 5 -> { // 珊瑚潮祭途：水下呼吸、游速与周期微幅自愈
                effect(p, MobEffects.WATER_BREATHING, 55, 0);
                if (p.isInWater()) effect(p, MobEffects.DOLPHINS_GRACE, 28, advanced ? 1 : 0);
                if (p.tickCount % 100 == 0) tideRestoration(p, tier);
            }
            case 6, 9 -> effect(p, MobEffects.NIGHT_VISION, 230, 0);
            case 7 -> effect(p, MobEffects.FIRE_RESISTANCE, advanced ? 120 : 60, 0);
            case 10 -> effect(p, MobEffects.WATER_BREATHING, 55, 0);
        }
    }

    static void tideRestoration(LivingEntity actor, int rank) {
        if (actor.getHealth() < actor.getMaxHealth()) actor.heal(1f + .5f * rank);
    }

    static boolean mantlePulse(ServerLevel level, LivingEntity actor, int path, int rank, int pulse) {
        if (path == 5 && pulse % 2 != 0) return true;
        float power = MysticCombat.potency(rank);
        double range = MysticCombat.mantleRange(path, rank);
        double squared = range * range;
        boolean work = false;
        if (path != 5) {
            var targets = level.getEntitiesOfClass(LivingEntity.class, actor.getBoundingBox().inflate(range, 2.5, range),
                target -> actor.distanceToSqr(target) <= squared && actor.hasLineOfSight(target)
                    && isEnemy(level, actor, target));
            for (var target : targets.stream().sorted(Comparator.comparingDouble(actor::distanceToSqr)).limit(rank >= 3 ? 7 : 5).toList()) {
                if (path == 3) {
                    boolean monster = Monsters.isMonster(target);
                    int slow = monster ? rank - 1 : 0;
                    effect(target, MobEffects.MOVEMENT_SLOWDOWN, monster ? 28 + rank * 6 : 24, slow);
                    if (rank >= 2 && (monster || pulse % 2 == 0)) {
                        float base = monster ? (rank == 3 ? 4.4f : 3.0f) : (rank == 3 ? 1.8f : 1.1f);
                        target.hurt(level.damageSources().indirectMagic(actor, actor), base * power);
                        if (rank >= 3 && monster) target.igniteForSeconds(2);
                    }
                } else {
                    boolean immersed = actor.isInWater();
                    effect(target, MobEffects.MOVEMENT_SLOWDOWN, 24 + rank * 4, rank >= 3 && immersed ? 2 : Math.min(1,rank-1));
                    if (rank >= 3 && pulse % 3 == 0) effect(target, MobEffects.WEAKNESS, 26, 0);
                }
                work = true;
            }
        }
        if (path == 3 || pulse % 2 != 0 || Sparring.busy(actor)) return work;
        var friends = level.getEntitiesOfClass(LivingEntity.class, actor.getBoundingBox().inflate(range), ally ->
            ally != actor && ally.isAlive() && !ally.isSpectator() && !Sparring.busy(ally) && actor.distanceToSqr(ally) <= squared
                && actor.hasLineOfSight(ally) && (actor instanceof ServerPlayer player ? allied(level, player, ally) : ((Folk) actor).astralAlly(ally)));
        work |= mantleSupport(actor, path, rank, pulse);
        if (path == 5) {
            friends.removeIf(ally -> ally.getHealth() >= ally.getMaxHealth() && !tideDebuffed(ally,rank)
                && (rank < 3 || !recentlyHurt(ally)));
            friends.sort(Comparator.<LivingEntity>comparingDouble(ally -> ally.getHealth()/ally.getMaxHealth())
                .thenComparingDouble(actor::distanceToSqr));
        } else friends.sort(Comparator.comparingDouble(actor::distanceToSqr));
        for (int i=0;i<Math.min(4,friends.size());i++) work |= mantleSupport(friends.get(i),path,rank,pulse);
        return work;
    }

    private static boolean tideDebuffed(LivingEntity target,int rank) {
        if (rank>=3) return target.getActiveEffects().stream()
            .anyMatch(effect -> effect.getEffect().value().getCategory()==MobEffectCategory.HARMFUL);
        return target.hasEffect(MobEffects.POISON) || target.hasEffect(MobEffects.MOVEMENT_SLOWDOWN)
            || rank>=2 && (target.hasEffect(MobEffects.WITHER) || target.hasEffect(MobEffects.WEAKNESS));
    }

    static boolean needsTidalAid(LivingEntity target,int rank) {
        return target.getHealth()<target.getMaxHealth()*.85f || tideDebuffed(target,rank);
    }

    private static boolean recentlyHurt(LivingEntity target) {
        return target.getLastHurtByMob()!=null && target.getLastHurtByMobTimestamp()+100>=target.tickCount;
    }

    private static boolean mantleSupport(LivingEntity target, int path, int rank, int pulse) {
        if (path == 5) {
            boolean wounded = target.getHealth() < target.getMaxHealth();
            if (wounded) target.heal(rank == 1 ? 1.5f : rank == 2 ? 2.4f : 3.4f);
            boolean cleansed = false;
            int cleansePeriod = rank>=3 ? 1 : 2;
            if ((pulse/2-1) % cleansePeriod == 0) {
                if (rank >= 3) {
                    int before = target.getActiveEffects().size();
                    cleanse(target);
                    cleansed = target.getActiveEffects().size() < before;
                } else {
                    cleansed = target.removeEffect(MobEffects.POISON);
                    cleansed |= target.removeEffect(MobEffects.MOVEMENT_SLOWDOWN);
                    if (rank >= 2) {
                        cleansed |= target.removeEffect(MobEffects.WITHER);
                        cleansed |= target.removeEffect(MobEffects.WEAKNESS);
                    }
                }
            }
            if (rank >= 2 && wounded && pulse % 4 == 0) effect(target, MobEffects.REGENERATION, 50, 0);
            boolean protecting = rank>=3 && recentlyHurt(target);
            if (protecting && pulse%4==0) {
                shield(target,60,4);
                effect(target,MobEffects.DAMAGE_RESISTANCE,50,0);
            }
            return wounded || cleansed || protecting;
        }
        if (!recentlyHurt(target)
            || target.getAbsorptionAmount() >= rank * 2) return false;
        shield(target, 45, rank + 1.0f);
        return true;
    }

    private static void trickleHeal(ServerLevel l, ServerPlayer p, CompoundTag h, int tier) {
        if (l.getGameTime() < h.getLong("arcanaTrickleUntil") || p.getHealth() >= p.getMaxHealth()) return;
        p.heal(.6f+.45f*tier);
        h.putLong("arcanaTrickleUntil", l.getGameTime() + 28);
        Campaign.get(l).setDirty();
        ArcanaVfx.passivePulse(l, p.position(), 0xffbb45, ParticleTypes.FLAME);
    }

    static void shieldBlock(LivingShieldBlockEvent e) {
        if (!(e.getEntity().level() instanceof ServerLevel l)
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)
            || !e.getBlocked() || e.getBlockedDamage() <= 0) return;
        if (e.getEntity() instanceof ServerPlayer p) {
            int tier = Arcana.passiveTier(l, p.getUUID(), 0);
            if (tier > 0) trickleHeal(l, p, Arcana.hero(l, p.getUUID()), tier);
        } else if (e.getEntity() instanceof Folk f && f.effectiveMysticPath() == 0) {
            f.triggerSouthernHeal(l);
        }
    }

    static void critical(CriticalHitEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p) || !e.isCriticalHit()
            || !(p.serverLevel().getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        int tier = Arcana.passiveTier(p.serverLevel(), p.getUUID(), 9);
        if (tier > 0) e.setDamageMultiplier(e.getDamageMultiplier() + (0.08f * tier));
    }

    static void onDamage(LivingDamageEvent.Pre e, ServerLevel l) {
        if (e.getNewDamage() <= 0) return;
        var source = e.getSource();
        long now = l.getGameTime();

        // 1. Player attacker passives & active weapon enchantments
        if (source.getEntity() instanceof ServerPlayer p && source.is(DamageTypes.PLAYER_ATTACK)
            && !Firearms.firing(p)) {
            var h = Arcana.hero(l, p.getUUID());
            int path = Arcana.activePath(l, p.getUUID());
            int tier = Arcana.tier(l, p.getUUID(), path);
            var target = e.getEntity();
            if (hostile(l, p, target)) {
                if (path == 0) trickleHeal(l, p, h, tier);
                if (path == 3 && tier > 0) {
                    e.setNewDamage(e.getNewDamage()+goldenStrike(target,tier));
                    l.sendParticles(ParticleTypes.ELECTRIC_SPARK, target.getX(), target.getY() + 1.0, target.getZ(), 5, 0.25, 0.3, 0.25, 0.12);
                }
                if(path==4 && tier>0 && (target.hasEffect(MobEffects.BLINDNESS) || target.hasEffect(MobEffects.DARKNESS) || target.isOnFire()))
                    e.setNewDamage(e.getNewDamage()*(1.08f+.06f*tier));
                if (path == 11 && tier > 0) e.setNewDamage(e.getNewDamage() + (tier >= 2 ? 1.4f : 0.8f));
                if (path == 6 && target.getLookAngle().dot(p.position().subtract(target.position()).normalize()) < -0.35) {
                    e.setNewDamage(e.getNewDamage() * (tier >= 2 ? 1.16f : 1.10f));
                    p.heal(tier >= 2 ? 1.5f : 1.0f);
                    ArcanaVfx.passivePulse(l, target.position(), 0xc88dff, ParticleTypes.CRIT);
                }
                if (h.getLong("arcanaBladeUntil") > now) {
                    e.setNewDamage(e.getNewDamage() + 1.9f * h.getFloat("arcanaBladePower"));
                    int bRank = h.getInt("arcanaBladeRank");
                    if (bRank >= 2) armorBreak(l, target, bRank >= 3 ? -.20 : -.12, 90);
                    if (bRank >= 3) {
                        int maxSp = Arcana.maxSpirit(h);
                        int curSp = Arcana.spirit(h);
                        if (curSp < maxSp) {
                            h.putInt("spiritCur", Math.min(maxSp, curSp + 2));
                            Arcana.syncHud(p);
                        }
                    }
                }
            }
        }

        // 2. NPC / Companion Mystic Folk attacker passives
        if (source.getEntity() instanceof Folk attacker && attacker.effectiveMysticPath() >= 0) {
            int path = attacker.effectiveMysticPath();
            int mTier = attacker.effectiveMysticTier();
            var target = e.getEntity();
            switch (path) {
                case 0 -> attacker.triggerSouthernHeal(l);
                case 3 -> {
                    if(!source.is(DamageTypes.MOB_ATTACK))break;
                    e.setNewDamage(e.getNewDamage()+goldenStrike(target,mTier));
                    l.sendParticles(ParticleTypes.ELECTRIC_SPARK, target.getX(), target.getY() + 1.0, target.getZ(), 4, 0.25, 0.3, 0.25, 0.12);
                }
                case 4 -> {
                    if(target.hasEffect(MobEffects.BLINDNESS) || target.hasEffect(MobEffects.DARKNESS) || target.isOnFire())
                        e.setNewDamage(e.getNewDamage()*(1.08f+.06f*mTier));
                }
                case 6 -> {
                    if (target.getLookAngle().dot(attacker.position().subtract(target.position()).normalize()) < -0.25) {
                        e.setNewDamage(e.getNewDamage() * (mTier >= 2 ? 1.28f : 1.18f));
                        attacker.heal(1.5f);
                        ArcanaVfx.passivePulse(l, target.position(), 0xc88dff, ParticleTypes.CRIT);
                    }
                }
                case 9 -> {
                    target.addEffect(new MobEffectInstance(MobEffects.GLOWING, 80, 0, false, false));
                    if (l.random.nextFloat() < 0.25f) {
                        e.setNewDamage(e.getNewDamage() * (1f + 0.08f * mTier));
                        ArcanaVfx.passivePulse(l, target.position(), 0xffbfff, ParticleTypes.END_ROD);
                    }
                }
                case 11 -> {
                    e.setNewDamage(e.getNewDamage() + (mTier >= 2 ? 1.4f : 0.8f) + (attacker.bladeUntil > now ? (mTier == 1 ? 2.2f : mTier == 2 ? 3.3f : 4.6f) : 0f));
                    if (attacker.bladeUntil > now && mTier >= 2) {
                        armorBreak(l, target, mTier >= 3 ? -.20 : -.12, 90);
                        if (mTier >= 3) {
                            var fData = MysticCombat.folkData(attacker);
                            int fMax = MysticCombat.spiritCapacity(path, mTier);
                            int fCur = MysticCombat.folkSpirit(fData, path, mTier);
                            if (fCur < fMax) fData.putInt("spiritCur", Math.min(fMax, fCur + 2));
                        }
                    }
                }
            }
        }

        // 3. Player defender passives & reactive buffs
        if (e.getEntity() instanceof ServerPlayer p) {
            var h = Arcana.hero(l, p.getUUID());
            int path = Arcana.activePath(l, p.getUUID());
            int tier = Arcana.tier(l, p.getUUID(), path);
            if (path == 1) {
                vikingGuard(e,tier,now);
            }
            if (path == 3 && tier > 0 && source.getEntity() instanceof LivingEntity mob && Monsters.isMonster(mob)) {
                e.setNewDamage(e.getNewDamage()*Arcana.goldenGuard(tier));
            }
            if(path==4 && source.is(DamageTypeTags.IS_FIRE))e.setNewDamage(e.getNewDamage()*Arcana.sandFireGuard(tier));
            if (path == 8 && source.is(DamageTypes.FALL)) e.setNewDamage(e.getNewDamage() * Arcana.windFallGuard(tier));
            if ((path == 4 || path == 6) && source.getEntity() instanceof LivingEntity) {
                effect(p, MobEffects.MOVEMENT_SPEED, tier >= 2 ? 85 : 55, path == 4 ? 1 : 0);
            }
            if (source.getEntity() instanceof LivingEntity attacker && hostile(l, p, attacker)) {
                if (h.getLong("arcanaForesightUntil") > now) {
                    float fDr = h.contains("arcanaForesightDr") ? h.getFloat("arcanaForesightDr") : 0.22f;
                    e.setNewDamage(e.getNewDamage() * (1f - fDr));
                }
                if (h.getLong("arcanaCounterUntil") > now
                    && !source.is(DamageTypes.INDIRECT_MAGIC)
                    && attacker.distanceTo(p) <= h.getDouble("arcanaCounterRange")) {
                    harm(l, p, attacker, Math.min(4.8f, e.getNewDamage() * 0.35f) * h.getFloat("arcanaCounterPower"));
                }
            }
            return;
        }

        // 4. NPC / Companion Mystic Folk defender passives & reactive buffs
        if (e.getEntity() instanceof Folk defender && defender.effectiveMysticPath() >= 0) {
            int path = defender.effectiveMysticPath();
            int mTier = defender.effectiveMysticTier();
            if (path == 1) {
                vikingGuard(e,mTier,now);
            } else if (path == 2 && defender.getAbsorptionAmount() > 0) {
                e.setNewDamage(e.getNewDamage() * 0.88f);
            } else if (path == 3 && source.getEntity() instanceof LivingEntity mob && Monsters.isMonster(mob)) {
                e.setNewDamage(e.getNewDamage()*Arcana.goldenGuard(mTier));
            } else if (path == 4 && source.is(DamageTypeTags.IS_FIRE)) {
                e.setNewDamage(e.getNewDamage()*Arcana.sandFireGuard(mTier));
            } else if (path == 8 && source.is(DamageTypes.FALL)) {
                e.setNewDamage(e.getNewDamage()*Arcana.windFallGuard(mTier));
            }
            if ((path == 4 || path == 6) && source.getEntity() instanceof LivingEntity && now >= defender.nextPassiveCue) {
                defender.nextPassiveCue = now + 60;
                effect(defender, MobEffects.MOVEMENT_SPEED, 65, path == 4 ? 1 : 0);
                ArcanaVfx.passivePulse(l, defender.position(), Arcana.PATHS[path].color(),
                    path == 4 ? ParticleTypes.FLAME : ParticleTypes.SQUID_INK);
            }
            if (defender.foresightUntil > now) {
                float fDr = mTier >= 3 ? 0.34f : 0.24f;
                e.setNewDamage(e.getNewDamage() * (1f - fDr));
            }
            if (defender.counterUntil > now && !source.is(DamageTypes.INDIRECT_MAGIC)
                && source.getEntity() instanceof LivingEntity attacker && defender.hostile(attacker)
                && attacker.distanceToSqr(defender) <= 100) {
                ArcanaVfx.mysticHurt(l, defender, attacker, l.damageSources().indirectMagic(defender, defender),
                    Math.min(4.5f, e.getNewDamage() * 0.35f), 0xffdc70);
                ArcanaVfx.passivePulse(l, attacker.position(), 0xffdc70, ParticleTypes.CRIT);
            }
        }
    }
}
