package cn.archipelago;

import java.util.*;
import net.minecraft.ChatFormatting;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.enchantment.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingShieldBlockEvent;
import net.neoforged.neoforge.event.entity.player.CriticalHitEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import cn.archipelago.IslandLayout.HarborStyle;
import static net.minecraft.world.item.ArmorItem.Type.*;

final class FactionGear {
    private static final DeferredRegister.Items ITEMS=DeferredRegister.createItems(Archipelago.ID);
    private static final DeferredRegister<ArmorMaterial> MATERIALS=
        DeferredRegister.create(Registries.ARMOR_MATERIAL,Archipelago.ID);
    private static final ResourceLocation NORTHERN_KB=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"set_northern_kb");
    private static final ResourceLocation SAKURA_SWIM=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"set_sakura_swim");
    private static final ResourceLocation SAKURA_ASPD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"set_sakura_aspd");
    private static final ResourceLocation LAGOON_SWIM=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"set_lagoon_swim");
    private static final ResourceLocation WINDMILL_ASPD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"set_windmill_aspd");

    record Trait(String id,String title,String perk,int dmg,float speed,boolean heavy,int extraDef,float extraTough,float extraKb,int enchantVal){}
    static final Map<String,Trait> TRAITS=new LinkedHashMap<>();
    static {
        add("southern", "莱万特", "均衡攻防 · 格挡减伤 +10%",       3, -2.20f, false, 1, 0.4f, 0.02f, 14);
        add("northern", "诺斯",   "北境重甲 · 抗击退与破盾重击",    6, -3.10f, true,  2, 1.0f, 0.08f, 10);
        add("neutral",  "自由港", "行会精钢 · 高耐久、幸运与商路折让",2, -1.85f, false, 0, 0.3f, 0.00f, 18);
        add("sakura",   "大宁",   "水师锦甲 · 轻灵移速与破浪机动",  4, -2.35f, false, 1, 0.5f, 0.04f, 15);
        add("saffron",  "萨法尔", "沙海鳞甲 · 疾步闪避与弯刀灼伤",  4, -2.25f, false, 0, 0.2f, 0.00f, 16);
        add("lagoon",   "南洋",   "藤骨轻甲 · 水下呼吸与海战泳速",  3, -2.10f, false, 0, 0.2f, 0.00f, 14);
        add("corsair",  "黑湾", "私掠皮甲 · 夜战暴击与额外战利银",4, -2.30f, false, 0, 0.1f, 0.00f, 13);
        add("foundry",  "莱茵",   "蒸汽重甲 · 抗火防爆、火器速装25%",7, -3.20f, true,  2, 1.4f, 0.10f, 11);
        add("astral",   "天驱",   "星纹法甲 · 灵能回充加速与法抗",  3, -2.00f, false, 0, 0.5f, 0.02f, 22);
        add("windmill", "泽兰",   "海事胸甲 · 接舷机动与长兵连击",  5, -2.65f, false, 1, 0.6f, 0.03f, 14);
    }
    private static void add(String id,String title,String perk,int dmg,float speed,boolean heavy,int ed,float et,float ek,int ev){
        TRAITS.put(id,new Trait(id,title,perk,dmg,speed,heavy,ed,et,ek,ev));
    }

    static void install(IEventBus bus) {
        for(var tr:TRAITS.values()) register(tr);
        MATERIALS.register(bus);
        ITEMS.register(bus);
        bus.addListener(FactionGear::addToCombat);
        NeoForge.EVENT_BUS.addListener(FactionGear::tickArmorPerks);
        NeoForge.EVENT_BUS.addListener(FactionGear::onPreCombatDamage);
        NeoForge.EVENT_BUS.addListener(FactionGear::onCombatDamage);
        NeoForge.EVENT_BUS.addListener(FactionGear::onShieldBlock);
        NeoForge.EVENT_BUS.addListener(FactionGear::onCriticalHit);
    }

    private static void register(Trait tr) {
        for(int rank=1;rank<=4;rank++)registerTier(prefix(tr.id,rank),rank,tr);
    }

    static String prefix(String name,int rank){
        return switch(rank) {
            case 1->name+"_levy";case 2->name;case 3->name+"_veteran";case 4->name+"_marshal";
            default->throw new IllegalArgumentException("Invalid rank "+rank);
        };
    }

    private static void registerTier(String name,int rank,Trait tr) {
        int b=rank>=3?tr.extraDef:Math.min(1,tr.extraDef);
        int[] defense=switch(rank) {
            case 1 -> new int[]{1,3+b/2,2,1};
            case 2 -> new int[]{2,6+(tr.heavy?1:0)+b/2,5+(tr.heavy?1:0),2};
            case 3 -> new int[]{3,7+(tr.heavy?1:0)+b/2,6+(tr.heavy?1:0),3};
            default -> new int[]{3+(b>1?1:0),8+b/2,6+(b>0?1:0),3};
        };
        int life=new int[]{0,9,18,28,39}[rank]+(tr.heavy?4:tr.id.equals("neutral")?5:0);
        var tier=switch(rank){case 1->Tiers.STONE;case 2->Tiers.IRON;case 3->Tiers.DIAMOND;default->Tiers.NETHERITE;};
        var material=MATERIALS.register(name,()->new ArmorMaterial(
            Map.of(HELMET,defense[0],CHESTPLATE,defense[1],LEGGINGS,defense[2],BOOTS,defense[3]),
            tr.enchantVal+rank*2,rank==1?SoundEvents.ARMOR_EQUIP_LEATHER:SoundEvents.ARMOR_EQUIP_CHAIN,
            ()->Ingredient.of(rank==1?Items.LEATHER:Items.IRON_INGOT),
            List.of(new ArmorMaterial.Layer(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,name))),
            Math.max(0,rank-2)+tr.extraTough*(rank>=2?1f:0.4f),
            Math.min(0.20f,(rank==4?.08f:0f)+tr.extraKb*(rank>=2?1f:0.3f))));
        for(var slot:List.of(HELMET,CHESTPLATE,LEGGINGS,BOOTS)) {
            ITEMS.register(name+"_"+slot.getName(),()->new CulturalArmor(material,slot,
                new Item.Properties().durability(slot.getDurability(life)),tr,rank));
        }
        int bonus=rank==1?Math.max(1,tr.dmg-2):tr.dmg;
        var wMods=SwordItem.createAttributes(tier,bonus,tr.speed);
        if((tr.id.equals("northern") && rank>=2) || (tr.id.equals("lagoon") && rank>=4)){
            double reach=rank>=4?0.85:(rank==3?0.65:0.45);
            wMods=wMods.withModifierAdded(net.minecraft.world.entity.ai.attributes.Attributes.ENTITY_INTERACTION_RANGE,
                new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"cultural_reach_"+name),
                    reach,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE),
                net.minecraft.world.entity.EquipmentSlotGroup.MAINHAND);
            wMods=wMods.withModifierAdded(net.minecraft.world.entity.ai.attributes.Attributes.SWEEPING_DAMAGE_RATIO,
                new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                    ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"cultural_sweep_"+name),
                    0.30,net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADD_VALUE),
                net.minecraft.world.entity.EquipmentSlotGroup.MAINHAND);
        }
        final var finalWMods=wMods;
        ITEMS.register(name+"_weapon",()->new CulturalSword(tier,new Item.Properties()
            .durability(new int[]{0,150,430,1080,2020}[rank]+(tr.heavy?110:tr.id.equals("neutral")?140:0))
            .attributes(finalWMods),tr,rank));
    }

    static String activeSet(LivingEntity entity){
        var counts=new HashMap<String,Integer>();
        for(var stack:entity.getArmorSlots()){
            if(stack.getItem() instanceof CulturalArmor ca){
                int c=counts.merge(ca.trait.id,1,Integer::sum);
                if(c>=2)return ca.trait.id;
            }
        }
        return null;
    }

    static boolean wears(LivingEntity entity,String nationId){
        int n=0;
        for(var stack:entity.getArmorSlots()){
            if(stack.getItem() instanceof CulturalArmor ca && ca.trait.id.equals(nationId))n++;
        }
        return n>=2;
    }

    /** Forges an authentic nation-styled weapon or armor with cultural bonus enchantments. */
    static ItemStack forgeEnchanted(ServerLevel l,HarborStyle style,int rank,String suffix){
        String id=prefix(style.getSerializedName(),Math.clamp(rank,1,4))+"_"+suffix;
        var item=net.minecraft.core.registries.BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(Archipelago.ID,id));
        var stack=new ItemStack(item);
        if(rank<2)return stack;
        var reg=l.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
        boolean weapon=suffix.equals("weapon");
        int lvl=Math.min(3,rank-1);
        if(weapon){
            switch(style){
                case SOUTHERN,NORTHERN -> enchant(stack,reg,Enchantments.SHARPNESS,lvl);
                case SAKURA,WINDMILL -> enchant(stack,reg,Enchantments.SWEEPING_EDGE,Math.min(2,lvl));
                case SAFFRON -> enchant(stack,reg,Enchantments.FIRE_ASPECT,1);
                case CORSAIR,NEUTRAL -> enchant(stack,reg,Enchantments.LOOTING,Math.min(2,lvl));
                case FOUNDRY -> enchant(stack,reg,Enchantments.KNOCKBACK,1);
                case ASTRAL -> enchant(stack,reg,Enchantments.SMITE,lvl);
                case LAGOON -> enchant(stack,reg,Enchantments.UNBREAKING,lvl);
                default -> {}
            }
        }else{
            switch(style){
                case FOUNDRY -> enchant(stack,reg,Enchantments.BLAST_PROTECTION,lvl);
                case LAGOON -> {
                    if(suffix.equals("helmet"))enchant(stack,reg,Enchantments.RESPIRATION,lvl);
                    else if(suffix.equals("boots"))enchant(stack,reg,Enchantments.DEPTH_STRIDER,Math.min(2,lvl));
                    else enchant(stack,reg,Enchantments.PROTECTION,1);
                }
                case NORTHERN -> enchant(stack,reg,Enchantments.PROTECTION,lvl);
                case ASTRAL -> enchant(stack,reg,Enchantments.PROJECTILE_PROTECTION,lvl);
                default -> enchant(stack,reg,Enchantments.UNBREAKING,lvl);
            }
        }
        return stack;
    }

    private static void enchant(ItemStack stack,net.minecraft.core.HolderLookup.RegistryLookup<Enchantment> reg,
                                net.minecraft.resources.ResourceKey<Enchantment> key,int lvl){
        reg.get(key).ifPresent(holder->stack.enchant(holder,lvl));
    }

    static int astralSpiritBonus(LivingEntity entity,int baseRegen){
        if(!wears(entity,"astral"))return 0;
        return Math.max(2,Math.round(baseRegen*0.40f));
    }

    static double neutralTradeBonus(LivingEntity entity){
        return entity!=null && wears(entity,"neutral")?0.08:0.0;
    }

    private static boolean isNightTime(net.minecraft.world.level.Level level){
        long day=Math.floorMod(level.getDayTime(),24000L);
        return level.isNight() || (day>=13000L && day<23000L);
    }

    static void tickEntityArmorPerks(LivingEntity e){
        boolean northern=wears(e,"northern");
        boolean sakura=wears(e,"sakura");
        boolean saffron=wears(e,"saffron");
        boolean lagoon=wears(e,"lagoon");
        boolean foundry=wears(e,"foundry");
        boolean windmill=wears(e,"windmill");
        boolean neutral=wears(e,"neutral");
        boolean corsair=wears(e,"corsair");
        boolean astral=wears(e,"astral");

        if(northern && e.getTicksFrozen()>0)e.setTicksFrozen(0);
        if(sakura || saffron)e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED,65,0,true,false,true));
        if(sakura && e.isInWater())e.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE,65,0,true,false,true));
        if(lagoon){
            e.addEffect(new MobEffectInstance(MobEffects.WATER_BREATHING,65,0,true,false,true));
            if(e.isInWater())e.addEffect(new MobEffectInstance(MobEffects.DOLPHINS_GRACE,65,0,true,false,true));
        }
        if(foundry)e.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE,65,0,true,false,true));
        if(windmill)e.addEffect(new MobEffectInstance(MobEffects.JUMP,65,0,true,false,true));
        if(neutral)e.addEffect(new MobEffectInstance(MobEffects.LUCK,65,0,true,false,true));
        if(corsair && isNightTime(e.level()))e.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED,65,0,true,false,true));
        if(astral && e instanceof Player)e.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION,260,0,true,false,true));

        ArcanaSkills.addModifier(e,Attributes.KNOCKBACK_RESISTANCE,NORTHERN_KB,northern?0.20:0.0);
        ArcanaSkills.addModifier(e,Attributes.WATER_MOVEMENT_EFFICIENCY,SAKURA_SWIM,sakura?0.15:0.0);
        ArcanaSkills.modifier(e,Attributes.ATTACK_SPEED,SAKURA_ASPD,sakura?0.08:0.0);
        ArcanaSkills.addModifier(e,Attributes.WATER_MOVEMENT_EFFICIENCY,LAGOON_SWIM,lagoon?0.22:0.0);
        ArcanaSkills.modifier(e,Attributes.ATTACK_SPEED,WINDMILL_ASPD,windmill?0.12:0.0);
    }

    private static void tickArmorPerks(PlayerTickEvent.Post e){
        var p=e.getEntity();
        if(p.level().isClientSide || p.tickCount%40!=0)return;
        tickEntityArmorPerks(p);
    }

    private static void onPreCombatDamage(LivingDamageEvent.Pre e){
        if(e.getNewDamage()<=0 || !(e.getEntity().level() instanceof ServerLevel sl))return;
        var def=e.getEntity();
        var src=e.getSource();
        long now=sl.getGameTime();
        float dmg=e.getNewDamage();

        // 1. Defender set bonuses
        if(wears(def,"saffron") && src.getEntity() instanceof LivingEntity
            && !src.is(DamageTypeTags.BYPASSES_INVULNERABILITY) && !src.is(DamageTypeTags.WITCH_RESISTANT_TO)
            && !src.is(DamageTypes.INDIRECT_MAGIC) && !src.is(DamageTypes.MAGIC) && !src.is(DamageTypes.FALL)){
            var pd=def.getPersistentData();
            if(now>=pd.getLong("saffronDodgeCd")){
                float chance=def.isSprinting()?0.18f:0.15f;
                if(sl.random.nextFloat()<chance){
                    pd.putLong("saffronDodgeCd",now+30L);
                    e.setNewDamage(0f);
                    sl.sendParticles(ParticleTypes.CLOUD,def.getX(),def.getY()+0.9,def.getZ(),8,0.35,0.4,0.35,0.06);
                    sl.playSound(null,def.blockPosition(),SoundEvents.BREEZE_SLIDE,SoundSource.PLAYERS,0.75f,1.35f);
                    return;
                }
            }
        }
        if(wears(def,"southern") && !src.is(DamageTypeTags.BYPASSES_INVULNERABILITY)){
            dmg*=0.90f;
        }
        if(wears(def,"foundry") && src.is(DamageTypeTags.IS_EXPLOSION)){
            dmg*=0.70f;
        }
        if(wears(def,"astral") && (src.is(DamageTypeTags.WITCH_RESISTANT_TO) || src.is(DamageTypes.MAGIC)
            || src.is(DamageTypes.INDIRECT_MAGIC) || src.is(DamageTypes.WITHER) || src.is(DamageTypes.DRAGON_BREATH))){
            dmg*=0.75f;
        }
        if(wears(def,"windmill") && src.is(DamageTypes.FALL)){
            dmg*=0.70f;
        }

        // 2. Attacker set bonuses
        if(src.getEntity() instanceof LivingEntity atk){
            boolean melee=(src.is(DamageTypes.PLAYER_ATTACK) && !(atk instanceof ServerPlayer sp && Firearms.firing(sp)))
                || src.is(DamageTypes.MOB_ATTACK);
            if(melee){
                if(wears(atk,"southern"))dmg*=1.06f;
                if(wears(atk,"northern")){
                    if(def.isBlocking()){
                        if(def instanceof ServerPlayer dp)dp.disableShield();
                        else def.stopUsingItem();
                        dmg*=1.15f;
                        sl.playSound(null,def.blockPosition(),SoundEvents.SHIELD_BREAK,SoundSource.PLAYERS,0.9f,0.95f);
                    }else if(def.getArmorValue()>=8){
                        dmg*=1.10f;
                    }
                }
                if(wears(atk,"lagoon") && (atk.isInWater() || def.isInWater())){
                    dmg*=1.12f;
                }
                if(wears(atk,"windmill")){
                    var pd=atk.getPersistentData();
                    int combo=now<=pd.getLong("windmillComboUntil")?Math.min(3,pd.getInt("windmillCombo")+1):1;
                    pd.putInt("windmillCombo",combo);
                    pd.putLong("windmillComboUntil",now+70L);
                    dmg*=(1.0f+combo*0.06f);
                }
            }
            if(wears(atk,"corsair") && isNightTime(sl) && !src.is(DamageTypes.INDIRECT_MAGIC)){
                dmg*=1.18f;
                sl.sendParticles(ParticleTypes.CRIT,def.getX(),def.getY()+1.0,def.getZ(),5,0.28,0.3,0.28,0.08);
            }
        }
        e.setNewDamage(dmg);
    }

    private static void onShieldBlock(LivingShieldBlockEvent e){
        if(!e.getBlocked() || e.getBlockedDamage()<=0 || !(e.getEntity().level() instanceof ServerLevel sl))return;
        var def=e.getEntity();
        if(!wears(def,"southern"))return;
        var pd=def.getPersistentData();
        long now=sl.getGameTime();
        if(now>=pd.getLong("southernGuardCd")){
            pd.putLong("southernGuardCd",now+60L);
            ArcanaSkills.shield(def,60,2.0f);
        }
    }

    private static void onCriticalHit(CriticalHitEvent e){
        if(!e.isCriticalHit() || !(e.getEntity() instanceof ServerPlayer p))return;
        if(isNightTime(p.level()) && wears(p,"corsair")){
            e.setDamageMultiplier(e.getDamageMultiplier()+0.20f);
        }
    }

    private static void onCombatDamage(LivingDamageEvent.Post e){
        if(!(e.getSource().getEntity() instanceof LivingEntity atk) || !(atk.level() instanceof ServerLevel sl))return;
        var victim=e.getEntity();
        var main=atk.getMainHandItem();
        boolean isSword=main.getItem() instanceof CulturalSword;
        String swordId=isSword?((CulturalSword)main.getItem()).trait.id:"";
        if(isSword && atk instanceof ServerPlayer sp && Arsenal.isHeavyPolearmOrAxe(main)){
            Arsenal.playHeavyCleaveVfx(sl,sp,victim,main);
        }
        if(swordId.equals("saffron") || wears(atk,"saffron")){
            if(atk.getRandom().nextInt(4)==0)victim.igniteForSeconds(2);
        }
        if(swordId.equals("northern") || wears(atk,"northern")){
            if(atk.getRandom().nextInt(3)==0)victim.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,40,0));
        }
        if(atk instanceof ServerPlayer sp && !victim.isAlive()){
            int bonus=(swordId.equals("corsair")?4:0)+(wears(sp,"corsair")?6:0);
            if(bonus>0)Campaign.inc(Campaign.get(sl).hero(sp.getUUID()),"silver",bonus);
        }
    }

    private static void addToCombat(BuildCreativeModeTabContentsEvent event) {
        if(event.getTabKey()==CreativeModeTabs.COMBAT) {
            for(var item:ITEMS.getEntries()) event.accept(item.get());
        }
    }

    static final class CulturalArmor extends ArmorItem {
        final Trait trait; final int rank;
        CulturalArmor(net.minecraft.core.Holder<ArmorMaterial> mat,Type slot,Properties props,Trait trait,int rank){
            super(mat,slot,props);this.trait=trait;this.rank=rank;
        }
        @Override public boolean isValidRepairItem(ItemStack toRepair,ItemStack repair){
            return repair.is(OccultItems.FOUNDRY_TEMPER_INGOT.get()) || super.isValidRepairItem(toRepair,repair);
        }
        @Override public void appendHoverText(ItemStack st,TooltipContext ctx,List<Component> tip,TooltipFlag flag){
            tip.add(Component.literal(trait.title+" "+rank+"阶套装 · 2件触发: "+trait.perk).withStyle(ChatFormatting.GOLD));
            Arsenal.appendQualityTooltip(st, tip);
        }
    }

    static final class CulturalSword extends SwordItem {
        final Trait trait; final int rank;
        CulturalSword(Tier tier,Properties props,Trait trait,int rank){
            super(tier,props);this.trait=trait;this.rank=rank;
        }
        @Override public boolean isValidRepairItem(ItemStack toRepair,ItemStack repair){
            return repair.is(OccultItems.FOUNDRY_TEMPER_INGOT.get()) || super.isValidRepairItem(toRepair,repair);
        }
        @Override public void appendHoverText(ItemStack st,TooltipContext ctx,List<Component> tip,TooltipFlag flag){
            tip.add(Component.literal(trait.title+" 制式兵刃 · "+trait.perk).withStyle(ChatFormatting.AQUA));
            Arsenal.appendQualityTooltip(st, tip);
        }
    }
}
