package cn.archipelago;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.*;
import net.minecraft.network.chat.Component;
import net.minecraft.network.syncher.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.ai.goal.*;
import net.minecraft.world.entity.monster.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredRegister;
import static cn.archipelago.IslandLayout.HarborStyle;

final class Folk extends PathfinderMob implements RangedAttackMob {
    static final DeferredRegister<EntityType<?>> TYPES=DeferredRegister.create(Registries.ENTITY_TYPE,Archipelago.ID);
    static final java.util.function.Supplier<EntityType<Folk>> TYPE=TYPES.register("islander",()->
        EntityType.Builder.of(Folk::new,MobCategory.MISC).sized(.60f,1.83f).eyeHeight(1.62f)
            .clientTrackingRange(7).updateInterval(2).build("archipelago:islander"));
    static final EntityDataAccessor<Integer> LOOK=SynchedEntityData.defineId(Folk.class,EntityDataSerializers.INT);
    static final EntityDataAccessor<Integer> AURA=SynchedEntityData.defineId(Folk.class,EntityDataSerializers.INT);
    static void install(IEventBus bus) {
        TYPES.register(bus);
        bus.addListener((EntityAttributeCreationEvent e)->e.put(TYPE.get(),Mob.createMobAttributes()
            .add(Attributes.MAX_HEALTH,24).add(Attributes.MOVEMENT_SPEED,.285)
            .add(Attributes.FOLLOW_RANGE,24).add(Attributes.ATTACK_DAMAGE,2).build()));
    }
    enum Job {
        CITIZEN("居民"), FARM("农户"), FISH("渔夫"), MINE("矿工"), WOOD("樵夫"), TRADE("商人"),
        SMITH("铁匠"), INN("酒馆掌柜"), GUARD("卫兵"), OFFICER("募兵官"), LORD("领主"), RULER("统治者"),
        BANDIT("盗匪"), TROOP("队员");
        final String title;
        Job(String title){this.title=title;}
        boolean armed(){return ordinal()>=GUARD.ordinal();}
    }
    private static final String[] SAKURA_SURNAMES="沈 顾 陆 谢 周 陈 裴 萧 林 苏 郑 魏 韩 徐 卢 崔 杜 程 许 范 宋 唐 温 秦".split(" ");
    private static final String[] SAKURA_GIVEN_1="明 清 修 安 景 谦 远 和 渊 庸 文 行 齐 愚 澜 瑾 白 望 礼 简 姝 仪 素 宁 锋 烈".split(" ");
    private static final String[] SAKURA_GIVEN_2="敬之 明远 清和 文渊 伯庸 子谦 仲卿 景行 致远 怀瑾 元白 知行 希声 静姝 清照".split(" ");
    private static final String[] SOUTHERN_SHORT="马库斯 卢修斯 盖乌斯 马泰奥 洛伦佐 费尔南多 罗德里戈 安东尼奥 迭戈 克拉拉 瓦莱丽娅 卡特琳娜 卢卡 马可".split(" ");
    private static final String[] NORTHERN_SHORT="比约恩 哈康 奥拉夫 莱夫 斯文 贡纳尔 西格德 哈尔瓦 埃里克 英格瓦 拉格纳 阿斯特丽 芙蕾雅 希尔达 乌尔夫".split(" ");
    private static final String[] SAFFRON_SHORT="奥马尔 塔里克 哈桑 尤素福 萨拉赫 法里德 卡里姆 纳赛尔 贾法尔 法蒂玛 莱拉 雅斯敏 阿米娜 萨菲亚 哈立德".split(" ");
    private static final String[] FOUNDRY_SHORT="海因茨 奥托 约翰 康拉德 威廉 格哈德 路德维希 卡尔 鲁道夫 克拉拉 安娜 赫尔加 索菲亚 汉斯 弗里茨".split(" ");
    private static final String[] WINDMILL_SHORT="威廉 扬 彼得 科内利斯 米希尔 亨德里克 阿德里安 雅各布 弗兰斯 狄克 安娜 玛丽亚 约翰娜 苏珊娜 鲁伊特".split(" ");
    private static final String[] LAGOON_SHORT="图帕伊 库佩 卡梅哈 马努伊 卡拉尼 莫阿娜 莱拉尼 基利马 马洛 塔内 希娜 瓦伊阿 蒂阿雷 拉尼 凯阿".split(" ");
    private static final String[] NEUTRAL_SHORT="乔瓦尼 皮埃特罗 尼科洛 安德烈 卢卡 托马斯 理查德 爱德华 比安卡 埃莱娜 索菲娅 卡特琳 玛格丽 多利亚".split(" ");
    private static final String[] CORSAIR_SHORT="爱德华 亨利 查尔斯 威廉 托马斯 本杰明 塞缪尔 杰克 摩根 基德 贝拉米 玛丽 安妮 格蕾丝 德雷克 霍金斯".split(" ");
    private static final String[] ASTRAL_SHORT="泰勒斯 菲洛 狄奥 阿波罗 欧几里得 亚历克斯 希帕蒂娅 塞勒涅 卡桑德拉 阿瑞忒 克莱奥 阿基米德 赫尔墨 莱昂".split(" ");

    static String identity(HarborStyle s,long id){
        Random r=new Random(SeaTerrain.mix(id,s.ordinal(),0));
        return switch(s){
            case SAKURA -> {
                String sur=SAKURA_SURNAMES[r.nextInt(SAKURA_SURNAMES.length)];
                yield r.nextInt(10)<7
                    ? sur+SAKURA_GIVEN_1[r.nextInt(SAKURA_GIVEN_1.length)]
                    : sur+SAKURA_GIVEN_2[r.nextInt(SAKURA_GIVEN_2.length)];
            }
            case NORTHERN -> NORTHERN_SHORT[r.nextInt(NORTHERN_SHORT.length)];
            case SAFFRON -> SAFFRON_SHORT[r.nextInt(SAFFRON_SHORT.length)];
            case LAGOON -> LAGOON_SHORT[r.nextInt(LAGOON_SHORT.length)];
            case SOUTHERN -> SOUTHERN_SHORT[r.nextInt(SOUTHERN_SHORT.length)];
            case FOUNDRY -> FOUNDRY_SHORT[r.nextInt(FOUNDRY_SHORT.length)];
            case WINDMILL -> WINDMILL_SHORT[r.nextInt(WINDMILL_SHORT.length)];
            case CORSAIR -> CORSAIR_SHORT[r.nextInt(CORSAIR_SHORT.length)];
            case ASTRAL -> ASTRAL_SHORT[r.nextInt(ASTRAL_SHORT.length)];
            case NEUTRAL, WILD -> NEUTRAL_SHORT[r.nextInt(NEUTRAL_SHORT.length)];
        };
    }
    static ItemStack rangedWeapon(HarborStyle style, int tier, long id){
        int roll=Math.floorMod(Long.hashCode(id*31L+tier*17L),100);
        if(style==HarborStyle.FOUNDRY){
            if(tier>=5&&roll<25)return new ItemStack(Firearms.MORTAR.get());
            return new ItemStack(tier>=4?Firearms.REVOLVER.get():Firearms.MUSKET.get());
        }
        if(roll>=firearmChance(style))return new ItemStack(Items.BOW);
        if(style==HarborStyle.CORSAIR){
            int pistolRoll=Math.floorMod(SeaTerrain.mix(id,tier,1),100);
            return new ItemStack(pistolRoll<55?Firearms.FLINTLOCK.get():Firearms.MUSKET.get());
        }
        int musketTier=style==HarborStyle.LAGOON||style==HarborStyle.ASTRAL?4:3;
        return new ItemStack(tier>=musketTier?Firearms.MUSKET.get():Firearms.FLINTLOCK.get());
    }
    static int firearmChance(HarborStyle style){
        return switch(style){
            case FOUNDRY -> 100;
            case NEUTRAL -> 92;
            case SAKURA -> 85;
            case SOUTHERN,WINDMILL,CORSAIR -> 78;
            case NORTHERN,SAFFRON -> 60;
            case LAGOON,ASTRAL -> 40;
            default -> 0;
        };
    }
    private static final HarborStyle[] CORSAIR_LOOT_STYLES={
        HarborStyle.SOUTHERN,HarborStyle.NORTHERN,HarborStyle.NEUTRAL,HarborStyle.SAKURA,
        HarborStyle.SAFFRON,HarborStyle.LAGOON,HarborStyle.FOUNDRY,HarborStyle.WINDMILL,HarborStyle.CORSAIR
    };
    private static final ResourceLocation MYSTIC_HP_MOD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"folk_mystic_hp");
    private static final ResourceLocation MYSTIC_SPD_MOD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"folk_mystic_spd");
    private static final ResourceLocation MYSTIC_TOUGH_MOD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"folk_mystic_tough");
    private static final ResourceLocation MYSTIC_KB_MOD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"folk_mystic_kb");
    private static final ResourceLocation MYSTIC_ASPD_MOD=ResourceLocation.fromNamespaceAndPath(Archipelago.ID,"folk_mystic_aspd");

    Job job=Job.CITIZEN;
    HarborStyle style=HarborStyle.SOUTHERN;
    BlockPos home=BlockPos.ZERO, order;
    String person="",key="",mode="follow";
    String officerId="", customTitle="", polityMysticId="";
    int tier=1,branch=-1,index,variant;
    int astralPath=-1;
    long nextPassiveCue,nextSouthernHeal;
    long bladeUntil,counterUntil,foresightUntil;
    long mysticSeed;
    boolean mystic;
    int mysticPath=-1,mysticTier=1;
    int wandererSide=0; // 1.9.9: 0=neutral/self-defense only, 1=defend port, 2=attack port
    final BattleDrill drill=new BattleDrill();
    long nextConsumableTick;
    net.minecraft.nbt.CompoundTag rosterRef;
    UUID captain;
    WorldChart.Site site;
    boolean held,onDeck,deckFreeRoam;
    Keel deckShip; // Home ship throughout combat, including while standing on another ship.
    Keel boardTargetShip;
    BlockPos boardStart,boardLanding,homeStation;
    double boardProgress;
    net.minecraft.world.phys.Vec3 boardLocal;
    BlockPos boardGoal;
    final java.util.ArrayDeque<BlockPos> boardRoute=new java.util.ArrayDeque<>();
    BlockPos deckStation,deckWalkGoal;
    net.minecraft.world.phys.Vec3 deckLocal;
    int deckPause;
    BlockPos deckPathGoal;
    final java.util.ArrayDeque<BlockPos> deckSteps=new java.util.ArrayDeque<>();
    long retryDeckPath;
    float deckYawOffset,deckFacing;
    net.minecraft.nbt.CompoundTag atSea;
    boolean castaway;
    long castawayUntil;
    double castawayGoalX,castawayGoalZ;
    static final Set<Folk> ALL_LIVE=Collections.newSetFromMap(new WeakHashMap<>());
    int morale=85,trait=-1;
    ItemStack equippedRelic=ItemStack.EMPTY;
    long nextRelicTick,nextHarpoonTick;
    private int relicRolledTier;
    // 2.13.0 Per-NPC tier-scaled 4-core stats, tactical AI tier & combat personality (0=Steady,1=Aggressive,2=Skirmisher,3=Tactical,4=Sinister)
    int statLead=2,statSea=2,statMar=2,statCom=2;
    int combatStyle=0;
    UUID ambushTarget=null;
    UUID hiredEscortOwner=null;
    long hiredEscortUntil=0L;
    // 2.8.0 Agile aquatic-combat state (strafe direction, underwater surge/dodge cooldowns)
    private int aquaStrafeDir=1,aquaStrafeSwitchTick,aquaDashCooldown;

    CompoundTag appliedLoadout;
    int appliedGearRevision;
    ItemStack companionAlternate = ItemStack.EMPTY;
    boolean companionUsesOffhand;

    static int companionAiTier(CompoundTag unit){
        int training=Arcana.unitStat(unit,"leadership");
        return training>=7?4:training>=4?3:2;
    }

    int aiTier(){
        if(rosterRef!=null && mystic)return companionAiTier(rosterRef);
        int mTier=effectiveMysticTier();
        if(mTier>=2 || job==Job.RULER || (tier>=6 && statLead>=7))return 4;
        if(mTier>=1 || job==Job.OFFICER || job==Job.LORD || tier>=5)return 3;
        if(tier>=3 || statLead>=5)return 2;
        return 1;
    }

    static int rollCombatStyle(Random rng,HarborStyle style,Job role,int branch){
        if(role==Job.BANDIT)return rng.nextInt(100)<45?4:(rng.nextBoolean()?1:2);
        if(branch==0 && rng.nextInt(100)<55)return 0;
        if(branch==1 && rng.nextInt(100)<55)return rng.nextBoolean()?2:1;
        if(branch==2 && rng.nextInt(100)<50)return rng.nextBoolean()?2:3;
        return switch(style){
            case NORTHERN -> rng.nextInt(100)<65?1:0;
            case CORSAIR -> rng.nextInt(100)<40?4:(rng.nextBoolean()?1:2);
            case LAGOON,SAFFRON,WINDMILL -> rng.nextInt(100)<60?2:3;
            case SOUTHERN,SAKURA -> rng.nextInt(100)<55?0:3;
            case FOUNDRY,ASTRAL -> rng.nextInt(100)<60?3:0;
            default -> rng.nextInt(5);
        };
    }
    Folk(EntityType<? extends Folk> type,Level level){
        super(type,level);
        setPersistenceRequired();
    }
    @Override public void onAddedToLevel(){
        super.onAddedToLevel();
        if(!level().isClientSide)ALL_LIVE.add(this);
    }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b){super.defineSynchedData(b);b.define(LOOK,0);b.define(AURA,0);}
    void syncAura(){
        int flags=entityData.get(AURA)&0x0c; // preserve deck bits (4=onDeck, 8=deckMoving)
        boolean astralLook=style==HarborStyle.ASTRAL || AstralOrder.isSeller(this);
        boolean astralMystic=effectiveMysticPath()>=Arcana.STAR_DIVINATION;
        if(job==Job.RULER || job==Job.LORD || job==Job.OFFICER || !officerId.isEmpty() || tier>=5
            || astralLook && (job.armed() || job==Job.TRADE || Math.floorMod(mysticSeed,4)!=0)
            || astralMystic)flags|=1;
        if(mystic || astralPath>=0)flags|=2;
        if(onDeck)flags|=4;
        // 2.0.0 Astral Order keeps its flowing signature cape (bit 0x01) without bulky long robes
        int colIdx=Math.clamp(style.ordinal(),0,9);
        // Bits 8..9 hold combat rank. Path + 1 leaves zero for an unspecified path.
        int rank=(flags&2)==0?0:Math.max(1,effectiveMysticTier());
        entityData.set(AURA,((effectiveMysticPath()+1)<<10)|(rank<<8)|(colIdx<<4)|flags);
    }
    void syncDeckState(boolean moving){
        int prev=entityData.get(AURA);
        int next=(prev&~0x0c)|(onDeck?4:0)|(onDeck&&moving?8:0);
        if(next!=prev)entityData.set(AURA,next);
    }
    @Override public void calculateEntityAnimation(boolean includeHeight){
        int packed=entityData.get(AURA);
        if((packed&4)!=0){
            // On a sailing ship, drive limb swing strictly from ship-local strolling/battle-station movement (never world-space ship motion!)
            walkAnimation.update((packed&8)!=0?0.55f:0.0f,0.4f);
            return;
        }
        super.calculateEntityAnimation(includeHeight);
    }
    @Override protected void registerGoals(){
        goalSelector.addGoal(0,new FloatGoal(this));
        goalSelector.addGoal(6,new LookAtPlayerGoal(this,Player.class,6));
        goalSelector.addGoal(7,new RandomLookAroundGoal(this));
    }
    // Authoritative identities are in Campaign, never in duplicate chunk entities.
    @Override public boolean shouldBeSaved(){return false;}
    private boolean deckBound(){return level().isClientSide?(entityData.get(AURA)&4)!=0:onDeck;}
    // Deck coordinates are owned by Watch. Keep a solid hull-facing body without
    // adding knockback to the ship's movement a second time.
    @Override public boolean isPushable(){return !deckBound() && super.isPushable();}
    @Override public boolean canBeCollidedWith(){return deckBound() && isAlive() && !isSpectator() || super.canBeCollidedWith();}
    @Override public boolean canUsePortal(boolean allow){return false;}
    @Override public boolean removeWhenFarAway(double distance){return false;}
    @Override public boolean isAlliedTo(Entity e){
        if(e instanceof Folk other)return !opponent(other);
        if(e instanceof Player p)return !hostile(p);
        return super.isAlliedTo(e);
    }
    void dress(Job role,HarborStyle nation,String name,int rank,int line,long id){
        appliedLoadout=null;
        companionAlternate=ItemStack.EMPTY;
        companionUsesOffhand=false;
        job=role;style=nation;person=name;tier=rank;branch=line;mysticSeed=id;
        variant=Math.floorMod(id,4);
        astralPath=nation==HarborStyle.ASTRAL && role.armed() && rank>=2?Math.floorMod(id,3):-1;
        // Corsair pirates have diverse renegade/plundered outfits across coastal cultures
        int lookStyle=style.ordinal();
        if(style==HarborStyle.CORSAIR && Math.floorMod(SeaTerrain.mix(id,7,3),100)<55){
            HarborStyle picked=CORSAIR_LOOT_STYLES[Math.floorMod(SeaTerrain.mix(id,13,5),CORSAIR_LOOT_STYLES.length-1)];
            lookStyle=picked.ordinal();
        }
        entityData.set(LOOK,lookStyle*4+variant);
        for(var slot:EquipmentSlot.values())if(slot!=EquipmentSlot.BODY){
            setDropChance(slot,0);setItemSlot(slot,ItemStack.EMPTY);
        }
        String title=job.title;
        if(job.armed()){
            int gearRank=tier<3?1:tier<5?2:tier==5?3:4;
            String prefix=FactionGear.prefix(style.getSerializedName(),gearRank);
            // ~65% of Black Bay Corsair soldiers wear patchwork plundered armor & weapons from other nations!
            boolean piratePatchwork=style==HarborStyle.CORSAIR && Math.floorMod(SeaTerrain.mix(id,29,11),100)<65;
            if(piratePatchwork){
                gear(EquipmentSlot.HEAD,lootedPrefix(id,1,gearRank)+"_helmet");
                gear(EquipmentSlot.CHEST,lootedPrefix(id,2,gearRank)+"_chestplate");
                gear(EquipmentSlot.LEGS,lootedPrefix(id,3,gearRank)+"_leggings");
                gear(EquipmentSlot.FEET,lootedPrefix(id,4,gearRank)+"_boots");
                gear(EquipmentSlot.MAINHAND,lootedPrefix(id,5,gearRank)+"_weapon");
            }else{
                gear(EquipmentSlot.HEAD,prefix+"_helmet");gear(EquipmentSlot.CHEST,prefix+"_chestplate");
                gear(EquipmentSlot.LEGS,prefix+"_leggings");gear(EquipmentSlot.FEET,prefix+"_boots");
                gear(EquipmentSlot.MAINHAND,prefix+"_weapon");
            }
            if(branch==1 && tier>=3 && tier<6 && (style==HarborStyle.SAKURA || style==HarborStyle.WINDMILL))
                setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(Items.TRIDENT));
            if(branch==2){
                if(tier>=3 || Math.floorMod(id,3)==0)setItemSlot(EquipmentSlot.OFFHAND,getMainHandItem().copy());
                setItemSlot(EquipmentSlot.MAINHAND,rangedWeapon(style,tier,id));
            }
            if(branch==0)setItemSlot(EquipmentSlot.OFFHAND,new ItemStack(Items.SHIELD));
            // 2.1.0 Age of Sail hats/bandanas for Corsairs & naval officers
            ItemStack seaHat=MaritimeItems.npcMaritimeHat(style,job,tier,id);
            if(!seaHat.isEmpty())setItemSlot(EquipmentSlot.HEAD,seaHat);
            var statRng=new Random(SeaTerrain.mix(id,rank*31+line*13,style.ordinal()+7));
            int[] rolled=Arcana.rollNpcStats(statRng,style,tier,effectiveMysticTier(),role);
            statLead=rolled[0];statSea=rolled[1];statMar=rolled[2];statCom=rolled[3];
            combatStyle=rollCombatStyle(statRng,style,role,branch);
            getAttribute(Attributes.MAX_HEALTH).setBaseValue(18+tier*4+(branch==0?5:0));
            getAttribute(Attributes.MOVEMENT_SPEED).setBaseValue(.28+(branch==1?.045:0)+(combatStyle==2?.018:0));
            getAttribute(Attributes.ATTACK_DAMAGE).setBaseValue(1+tier*.75+(branch==1?1.5:0));
            if(job==Job.TROOP)title=Troops.title(style,tier,branch);
        }else {
            var statRng=new Random(SeaTerrain.mix(id,rank*17+3,style.ordinal()+11));
            int[] rolled=Arcana.rollNpcStats(statRng,style,Math.max(1,tier),effectiveMysticTier(),role);
            statLead=rolled[0];statSea=rolled[1];statMar=rolled[2];statCom=rolled[3];
            combatStyle=rollCombatStyle(statRng,style,role,branch);
            ItemStack seaProp=MaritimeItems.npcMaritimeProp(style,job,id);
            if(!seaProp.isEmpty()){
                setItemSlot(EquipmentSlot.MAINHAND,seaProp);
            }else{
                var item=switch(job){case FARM->Items.WHEAT;case FISH->Items.FISHING_ROD;case MINE->Items.STONE_PICKAXE;
                    case WOOD->Items.STONE_AXE;case TRADE->Items.EMERALD;case SMITH->Items.IRON_INGOT;
                    case INN->Items.BREAD;default->Items.AIR;};
                setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(item));
            }
            ItemStack seaHat=MaritimeItems.npcMaritimeHat(style,job,tier,id);
            if(!seaHat.isEmpty() && !AstralOrder.isSeller(this))setItemSlot(EquipmentSlot.HEAD,seaHat);
            if(AstralOrder.isSeller(this)){
                String prefix=FactionGear.prefix(style.getSerializedName(),tier);
                gear(EquipmentSlot.HEAD,prefix+"_helmet");gear(EquipmentSlot.CHEST,prefix+"_chestplate");
                gear(EquipmentSlot.LEGS,prefix+"_leggings");gear(EquipmentSlot.FEET,prefix+"_boots");
            }
        }
        Arcana.applyMartialVitality(this,statMar);
        Arcana.applySeamanshipAttributes(this,statSea);
        applyMysticPassives();
        setHealth(getMaxHealth());
        if(!customTitle.isEmpty())title=customTitle;
        setCustomName(Component.literal(title+" · "+person).withStyle(job==Job.BANDIT?net.minecraft.ChatFormatting.RED:
            job==Job.TROOP?net.minecraft.ChatFormatting.GREEN:job.armed()?net.minecraft.ChatFormatting.GOLD:net.minecraft.ChatFormatting.WHITE));
        setCustomNameVisible(!customTitle.isEmpty()||job==Job.OFFICER||job==Job.TRADE||job==Job.RULER||job==Job.LORD);
        syncAura();
    }
    private static String lootedPrefix(long id,int salt,int rank){
        HarborStyle donor=CORSAIR_LOOT_STYLES[Math.floorMod(SeaTerrain.mix(id,salt*19+7,rank),CORSAIR_LOOT_STYLES.length)];
        return FactionGear.prefix(donor.getSerializedName(),rank);
    }
    int effectiveMysticPath(){
        if(mystic && mysticPath>=0 && mysticPath<Arcana.PATHS.length)return mysticPath;
        if(astralPath>=0 && Arcana.STAR_DIVINATION+astralPath<Arcana.PATHS.length)return Arcana.STAR_DIVINATION+astralPath;
        return -1;
    }
    int effectiveMysticTier(){
        if(mystic && mysticPath>=0)return Math.clamp(mysticTier,1,3);
        if(astralPath>=0)return tier>=5?2:1;
        return 0;
    }
    /** Applies permanent cultural body/attribute passives to any Mystic or Astral NPC/companion. */
    void applyMysticPassives(){
        int path=effectiveMysticPath();
        int mTier=effectiveMysticTier();
        ArcanaSkills.addModifier(this,Attributes.MAX_HEALTH,MYSTIC_HP_MOD,
            Arcana.pathwayHealth(path,mTier));
        ArcanaSkills.addModifier(this,Attributes.ARMOR_TOUGHNESS,MYSTIC_TOUGH_MOD,
            path==7?Arcana.industrialToughness(mTier):0);
        ArcanaSkills.addModifier(this,Attributes.KNOCKBACK_RESISTANCE,MYSTIC_KB_MOD,
            path==7?Arcana.industrialStability(mTier):0);
        ArcanaSkills.modifier(this,Attributes.MOVEMENT_SPEED,MYSTIC_SPD_MOD,
            Arcana.pathwaySpeed(path,mTier));
        ArcanaSkills.modifier(this,Attributes.ATTACK_SPEED,MYSTIC_ASPD_MOD,
            path==11?Arcana.alchemistSpeed(mTier):0);
        // Foundry Mystics favor industrial firearms by default when no custom player gear or arena weapon overrides them
        if(path==7 && !BattleDrill.gun(getOffhandItem()) && job.armed() && !Tournaments.isArenaFighter(this)
            && (rosterRef==null || !rosterRef.contains("nativeGear") && !rosterRef.getCompound("gear").contains("main",10))
            && !(getMainHandItem().getItem() instanceof Firearms.GunItem)){
            setItemSlot(EquipmentSlot.MAINHAND,new ItemStack(mTier>=2?Firearms.REVOLVER.get():Firearms.MUSKET.get()));
        }
        equipMysticRelic(path,mTier);
    }

    /** 2.7.0 Astral Order mystics heavily equip Relics (~75%); other factions' mystics have a small chance (~16%). */
    private void equipMysticRelic(int path,int mTier){
        if(path<0 || mTier<=0 || captain!=null || !job.armed() && !WanderingMystics.isWanderer(this))return;
        if(Tournaments.isArenaFighter(this) || !equippedRelic.isEmpty() || relicRolledTier==mTier)return;
        if(!(level() instanceof ServerLevel l))return;
        relicRolledTier=mTier;
        boolean astral=allegiance(l)==HarborStyle.ASTRAL;
        double chance=Relics.carrierChance(astral,mTier,Polity.get(l).relicRankPopulation(astral));
        if(Math.floorMod(SeaTerrain.mix(mysticSeed,91,17),1000000)>=chance*1000000)return;
        var all=Relics.all();
        int idx=Math.floorMod(SeaTerrain.mix(mysticSeed,43,29),all.length);
        int qRoll=Math.floorMod(SeaTerrain.mix(mysticSeed,73,13),100);
        int quality;
        if(astral){
            quality=mTier>=3?(qRoll<60?3:2):mTier==2?(qRoll<58?2:1):(qRoll<28?1:0);
        }else{
            quality=mTier>=3?(qRoll<14?3:2):mTier==2?(qRoll<25?2:1):0;
        }
        equippedRelic=Relics.withQuality(all[idx],quality);
        showCarriedRelic();
        var dmg=getAttribute(Attributes.ATTACK_DAMAGE);
        if(dmg!=null)dmg.setBaseValue(dmg.getBaseValue()+1.5+quality*1.2);
        var hp=getAttribute(Attributes.MAX_HEALTH);
        if(hp!=null)hp.setBaseValue(hp.getBaseValue()+4.0+quality*3.0);
    }

    void showCarriedRelic(){
        if(equippedRelic.isEmpty())return;
        if(Relics.isWeaponRelic(equippedRelic) && branch!=2 && effectiveMysticPath()!=7){
            setItemSlot(EquipmentSlot.MAINHAND,equippedRelic.copy());
        }else if(getOffhandItem().isEmpty()){
            setItemSlot(EquipmentSlot.OFFHAND,equippedRelic.copy());
        }
    }
    void triggerSouthernHeal(ServerLevel l){
        long now=l.getGameTime();
        if(now<nextSouthernHeal || getHealth()>=getMaxHealth())return;
        nextSouthernHeal=now+40;
        heal(1.0f+0.5f*effectiveMysticTier());
        ArcanaVfx.passivePulse(l,position(),0xffbb45,ParticleTypes.FLAME);
    }
    private void gear(EquipmentSlot slot,String id){
        setItemSlot(slot,new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath("archipelago",id))));
    }
    private static boolean holdsRangedOrCombatItem(Player player,InteractionHand hand){
        var stack=player.getItemInHand(hand);
        if(stack.isEmpty() && hand==InteractionHand.MAIN_HAND)stack=player.getOffhandItem();
        var item=stack.getItem();
        return item instanceof BowItem || item instanceof CrossbowItem
            || item instanceof Firearms.GunItem || item instanceof TridentItem
            || OccultItems.isCombatConsumable(stack) || Relics.isRelic(stack);
    }
    @Override protected InteractionResult mobInteract(Player player,InteractionHand hand){
        if(hand==InteractionHand.MAIN_HAND && player.isShiftKeyDown() && player.getMainHandItem().isEmpty() && (level().isClientSide || IslandCombat.islands(player))){
            if(player instanceof ServerPlayer user)Sparring.invite(user,this);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        if(holdsRangedOrCombatItem(player,hand) || hostile(player) || Tournaments.isArenaFighter(this)){
            return InteractionResult.PASS;
        }
        if(hand==InteractionHand.MAIN_HAND && (job!=Job.BANDIT || key.startsWith("crime:pick:"))) {
            if(player instanceof ServerPlayer user)Campaign.talk(user,this);
            return InteractionResult.sidedSuccess(level().isClientSide);
        }
        return super.mobInteract(player,hand);
    }
    HarborStyle allegiance(ServerLevel l){
        if(deckShip!=null)return deckShip.nation();
        return style;
    }
    boolean isCombatCapable(){
        if(job.armed())return true;
        var pd=getPersistentData();
        long now=level().getGameTime();
        boolean civilianVendor=(job==Job.TRADE || job==Job.INN || job==Job.SMITH) && !WanderingMystics.isWanderer(this);
        if(!civilianVendor && pd.hasUUID("lawlessFoe") && now<pd.getLong("lawlessFoeUntil"))return true;
        if(pd.hasUUID("brawlFoe") && now<pd.getLong("brawlUntil"))return true;
        return WanderingMystics.isWanderer(this) && (wandererSide==1 || wandererSide==2 || ambushTarget!=null || escortOwner()!=null || getLastHurtByMob()!=null);
    }
    private HarborStyle portOwnerFlag(ServerLevel l){
        if(site==null)return style;
        return WorldDirector.controlOf(l,WorldChart.of(l.getSeed()),site).dressStyle();
    }
    boolean opponent(Folk f){
        if(Tournaments.isArenaFighter(this) || Tournaments.isArenaFighter(f))return Tournaments.isArenaHostile(this,f);
        if(CorsairWay.isDuelFighter(this) || CorsairWay.isDuelFighter(f))return CorsairWay.isDuelHostile(this,f);
        if(key.startsWith("crime:") || f.key.startsWith("crime:"))return CivicLife.isCrimeHostile(this,f);
        if(key.startsWith("pirategang:") || f.key.startsWith("pirategang:"))return CivicLife.isGangHostile(this,f);
        long nowTick=level().getGameTime();
        if(nowTick<getPersistentData().getLong("brawlUntil") && getPersistentData().hasUUID("brawlFoe")
            && f.getUUID().equals(getPersistentData().getUUID("brawlFoe")))return true;
        if(nowTick<f.getPersistentData().getLong("brawlUntil") && f.getPersistentData().hasUUID("brawlFoe")
            && getUUID().equals(f.getPersistentData().getUUID("brawlFoe")))return true;
        if(Contracts.sweepOwner(this)!=null || Contracts.sweepOwner(f)!=null)return false;
        UUID employer=escortOwner(),otherEmployer=f.escortOwner();
        if(employer!=null && (employer.equals(f.captain) || employer.equals(otherEmployer))
                || otherEmployer!=null && otherEmployer.equals(captain))return false;
        if(deckShip!=null && f.deckShip!=null){
            if(deckShip.id==f.deckShip.id || captain!=null && captain.equals(f.captain))return false;
            return deckShip.tag.getInt("boarding")==f.deckShip.id || Gunnery.enemy(deckShip,f.deckShip);
        }
        if(!(level() instanceof ServerLevel l))return false;
        Boolean fiefOpp=WorldDirector.evaluatePlayerFiefHostility(l,this,f);
        if(fiefOpp!=null)return fiefOpp;
        // 1.9.9 / 2.13.0 Wandering Mystic personality, temporary escort & wild-ambush combat alignment
        if(WanderingMystics.isWanderer(this)){
            if(hiredEscortOwner!=null && level().getGameTime()<hiredEscortUntil){
                if(f.captain!=null && hiredEscortOwner.equals(f.captain))return false;
                if(f.hiredEscortOwner!=null && hiredEscortOwner.equals(f.hiredEscortOwner))return false;
                if(f.ambushTarget!=null && hiredEscortOwner.equals(f.ambushTarget))return true;
                return f.job==Job.BANDIT || f.getTarget() instanceof Player tp && hiredEscortOwner.equals(tp.getUUID());
            }
            if(ambushTarget!=null){
                return f.captain!=null && ambushTarget.equals(f.captain);
            }
            if(wandererSide==0)return getLastHurtByMob()==f;
            if(WanderingMystics.isWanderer(f))return wandererSide!=f.wandererSide && f.wandererSide>0;
            UUID fiefLord=site==null?null:Realms.get(l).sitePlayerOwner(site);
            if(fiefLord!=null){
                if(wandererSide==1){
                    if(f.key.startsWith("landing:") || f.job==Job.BANDIT)return true;
                    if(f.captain!=null)return !fiefLord.equals(f.captain) && RealEstate.isWantedAt(l,f.captain,site);
                    return f.job.armed() && Realms.get(l).playerHostileTo(l,fiefLord,f.allegiance(l));
                }
                return false;
            }
            HarborStyle portFlag=portOwnerFlag(l);
            var r=Realms.get(l);
            if(wandererSide==1){
                if(f.key.startsWith("landing:"))return true;
                if(f.job==Job.BANDIT)return portFlag!=HarborStyle.CORSAIR;
                if(f.captain!=null)return r.playerHostileTo(l,f.captain,portFlag);
                return f.job.armed() && r.hostileAtSea(portFlag,f.allegiance(l));
            }
            if(wandererSide==2){
                if(f.key.startsWith("landing:"))return false;
                if(f.captain!=null)return !r.playerHostileTo(l,f.captain,portFlag);
                return f.job.armed() && (f.allegiance(l)==portFlag || f.key.startsWith("sortie:"));
            }
        }
        if(WanderingMystics.isWanderer(f)){
            if(f.wandererSide==0)return f.getLastHurtByMob()==this;
            return f.opponent(this);
        }
        // 1.9.9 Amphibious dock landing assault troops ALWAYS fight port defenders & hostile squads
        boolean selfLand=key.startsWith("landing:"),otherLand=f.key.startsWith("landing:");
        if(selfLand || otherLand){
            if(selfLand && otherLand)return allegiance(l)!=f.allegiance(l) && Realms.get(l).hostileAtSea(allegiance(l),f.allegiance(l));
            Folk lander=selfLand?this:f;
            Folk other=selfLand?f:this;
            if(!other.isCombatCapable())return false;
            if(other.captain!=null)return Realms.get(l).playerHostileTo(l,other.captain,lander.allegiance(l));
            if(other.site!=null && lander.site!=null && other.site.key().equals(lander.site.key()))
                return other.allegiance(l)!=lander.allegiance(l);
            return Realms.get(l).hostileAtSea(lander.allegiance(l),other.allegiance(l));
        }
        if(job==Job.BANDIT||f.job==Job.BANDIT)return (job==Job.BANDIT)!=(f.job==Job.BANDIT);
        if(!job.armed()||!f.job.armed())return false;
        var r=Realms.get(l);
        if(captain!=null)return f.captain==null&&r.playerHostileTo(l,captain,f.allegiance(l));
        if(f.captain!=null)return r.playerHostileTo(l,f.captain,allegiance(l));
        return r.atWar(allegiance(l),f.allegiance(l)) || (onDeck!=f.onDeck && r.hostileAtSea(allegiance(l),f.allegiance(l)));
    }
    boolean hostile(LivingEntity e){
        if(!e.isAlive()||e==this||e.isSpectator())return false;
        if(Sparring.busy(this))return Sparring.isSparPair(this,e);
        if(Sparring.busy(e))return false;
        if(Tournaments.isArenaFighter(this))return Tournaments.isArenaHostile(this,e);
        if(e instanceof Folk ef && Tournaments.isArenaFighter(ef))return false;
        if(CorsairWay.isDuelFighter(this) || (e instanceof Folk ef && CorsairWay.isDuelFighter(ef)))
            return CorsairWay.isDuelHostile(this,e);
        if(key.startsWith("crime:") || (e instanceof Folk ef && ef.key.startsWith("crime:")))
            return CivicLife.isCrimeHostile(this,e);
        if(key.startsWith("pirategang:") || (e instanceof Folk ef && ef.key.startsWith("pirategang:")))
            return CivicLife.isGangHostile(this,e);
        if(Contracts.sweepOwner(this)!=null)
            return !(e instanceof Player) && !(e instanceof Folk) && (Monsters.isMonster(e)||e instanceof Enemy);
        if(e instanceof Player p && !p.isCreative()){
            var pd=getPersistentData();
            if(pd.hasUUID("lawlessFoe") && p.getUUID().equals(pd.getUUID("lawlessFoe"))
                && level().getGameTime()<pd.getLong("lawlessFoeUntil"))return true;
        }
        if(e instanceof Folk f)return opponent(f);
        if(level() instanceof ServerLevel l){
            Boolean fiefHostile=WorldDirector.evaluatePlayerFiefHostility(l,this,e);
            if(fiefHostile!=null)return fiefHostile;
        }
        if(WanderingMystics.isWanderer(this)){
            if(hiredEscortOwner!=null && level().getGameTime()<hiredEscortUntil){
                if(e instanceof Player p && hiredEscortOwner.equals(p.getUUID()))return false;
                if(Monsters.isMonster(e) || (e instanceof Enemy && !(e instanceof Creeper)))return true;
                if(e instanceof Mob m && m.getTarget() instanceof Player tp && hiredEscortOwner.equals(tp.getUUID()))return true;
                return getLastHurtByMob()==e;
            }
            if(ambushTarget!=null){
                if(e instanceof Player p)return !p.isCreative() && ambushTarget.equals(p.getUUID());
                if(e instanceof Folk f)return f.captain!=null && ambushTarget.equals(f.captain);
                return false;
            }
            if(wandererSide==0)return getLastHurtByMob()==e;
            if(e instanceof Player p && level() instanceof ServerLevel l){
                if(p.isCreative())return false;
                UUID fiefLord=site==null?null:Realms.get(l).sitePlayerOwner(site);
                if(fiefLord!=null){
                    if(fiefLord.equals(p.getUUID()))return false;
                    return wandererSide==1 && RealEstate.isWantedAt(l,p.getUUID(),site);
                }
                HarborStyle portFlag=portOwnerFlag(l);
                boolean pHostile=Realms.get(l).playerHostileTo(l,p.getUUID(),portFlag);
                return wandererSide==1?pHostile:(!pHostile && Realms.get(l).playerHostileTo(l,p.getUUID(),allegiance(l)));
            }
            return wandererSide==1 && (Monsters.isMonster(e) || (e instanceof Enemy && !(e instanceof Creeper)));
        }
        if(deckShip!=null && e instanceof Player p && level() instanceof ServerLevel l
            && Navigation.isAstralDeckHostile(l,deckShip,p))return true;
        if(e instanceof Player p)return !p.isCreative()&&(job==Job.BANDIT||
            job.armed()&&captain==null&&level() instanceof ServerLevel l&&(Realms.get(l).playerHostileTo(l,p.getUUID(),allegiance(l))
                || (RealEstate.regularGuard(this,site) && RealEstate.isWantedAt(l,p.getUUID(),site)
                    && site.equals(WorldChart.of(l.getSeed()).at(p.getBlockX(),p.getBlockZ())))));
        if(Monsters.isMonster(e))return job.armed() || (onDeck && BattleDrill.gun(getMainHandItem()));
        return job!=Job.BANDIT&&e instanceof Enemy&&!(e instanceof Creeper);
    }
    BlockPos lastGoal,lastStep,waypoint;
    int retry,stalled,nextHit,restUntil,nextRoutine;
    boolean conserve;
    UUID escortOwner(){
        return level().getGameTime()<hiredEscortUntil?hiredEscortOwner:null;
    }

    private UUID movementLeader(){
        UUID escort=escortOwner();
        if(escort!=null)return escort;
        UUID sweep=Contracts.sweepOwner(this);
        return sweep!=null?sweep:captain;
    }

    void stopWalking(){
        getNavigation().stop();
        lastGoal=null;
        lastStep=null;
        retry=stalled=0;
    }

    void resetMovement(){
        drill.cancel();
        stopWalking();
        if(isUsingItem())stopUsingItem();
    }

    void catchUpTo(ServerPlayer leader,BlockPos goal,double range){
        if(onDeck || isPassenger() || Sparring.busy(this) || getTarget()!=null
                || distanceToSqr(leader)<=range*range || !BattleDrill.ground(level(),goal))return;
        Vec3 destination=Vec3.atBottomCenterOf(goal);
        if(!level().noCollision(this,getBoundingBox().move(destination.subtract(position()))))return;
        resetMovement();
        teleportTo(destination.x,destination.y,destination.z);
    }

    void walk(BlockPos dest,double speed){
        if(dest==null)return;
        if(dest.getY()==getBlockY() && Vec3.atBottomCenterOf(dest).distanceToSqr(position())<1){
            if(lastGoal!=null || !getNavigation().isDone())stopWalking();
            return;
        }
        if(lastGoal!=null && (tickCount<retry-16 || tickCount<retry && dest.distSqr(lastGoal)<4))return;
        if(!level().hasChunkAt(dest))return;
        if(lastStep!=null&&lastStep.distSqr(blockPosition())<1&&lastGoal!=null&&dest.distSqr(lastGoal)<9)stalled++;
        else stalled=0;
        var nav=getNavigation();
        // Reuse only an advancing, complete path to the same target. Stuck or partial paths still retry.
        if(stalled==0 && dest.equals(lastGoal) && !nav.isDone() && nav.getPath()!=null
            && nav.getPath().canReach() && dest.equals(nav.getTargetPos())){
            nav.setSpeedModifier(speed);
            lastStep=blockPosition();retry=tickCount+24;
            return;
        }
        lastGoal=dest.immutable();lastStep=blockPosition();retry=tickCount+24;
        var path=stalled<3?nav.createPath(dest,0):null;
        if(path!=null && path.canReach() && nav.moveTo(path,speed))return;
        var leaderId=movementLeader();
        if(leaderId!=null && !held && getTarget()==null && level().getPlayerByUUID(leaderId) instanceof ServerPlayer leader){
            nav.stop();
            var trail=FollowerTravel.trailPath(this,leader,dest);
            if(trail!=null && trail.canReach() && nav.moveTo(trail,speed))return;
        }
        if(path!=null && nav.moveTo(path,speed))return;
        BattleDrill.detour(this,dest,speed);
        stalled=0;
    }
    private void evade(LivingEntity threat,int radius){
        BlockPos best=null;
        double score=distanceToSqr(threat);
        for(int i=0;i<8;i++){
            double angle=i*Math.PI/4;
            var p=Settlements.nearby(level(),blockPosition().offset((int)(Math.cos(angle)*radius),0,(int)(Math.sin(angle)*radius)),1);
            if(p==null||held&&order!=null&&p.distSqr(order)>16)continue;
            double value=p.distSqr(threat.blockPosition());
            if(value>score){score=value;best=p;}
        }
        if(best!=null)walk(best,1.22);
    }
    boolean clearShot(LivingEntity target){
        // Deck defenders shooting over the bow/gunwale rail at surfacing/orbiting sea monsters shouldn't be blocked by ship railings or adjacent crew
        if(onDeck && Monsters.isMonster(target))return target.getY()+target.getBbHeight()>=IslandLayout.SEA_LEVEL-2.5;
        if(!(onDeck?hasLineOfSight(target):getSensing().hasLineOfSight(target)))return false;
        var a=getEyePosition();var b=target.getEyePosition();
        var box=new AABB(a,b).inflate(.6);
        for(var f:level().getEntitiesOfClass(LivingEntity.class,box,e->e!=this&&e!=target&&!e.isSpectator()&&!hostile(e)))
            if(f.getBoundingBox().inflate(.32).clip(a,b).isPresent())return false;
        return true;
    }
    private void routine(){
        if(CivicLife.isCivicManaged(this) || Tournaments.isHerald(this) || Tournaments.isArenaFighter(this))return;
        if(tickCount<nextRoutine)return;
        nextRoutine=tickCount+110+random.nextInt(90);
        // 2.4.1 Idle non-combat citizens >40 blocks away skip random A* pathfinding until player draws near
        if(!isCombatCapable() && level() instanceof ServerLevel sl && !sl.players().isEmpty()
            && !sl.hasNearbyAlivePlayer(getX(),getY(),getZ(),40.0))return;
        boolean night=level().getDayTime()%24000>12500&&level().getDayTime()%24000<23200;
        if(night&&!job.armed()||job==Job.INN||job==Job.TRADE||job==Job.OFFICER||job==Job.LORD||job==Job.RULER){
            walk(home,.82);return;
        }
        int span=switch(job){case GUARD,BANDIT->12;case MINE,FARM,WOOD,FISH->8;case SMITH->3;default->6;};
        if(random.nextInt(3)==0){walk(home,.85);return;}
        BlockPos best=null;int value=-1;
        for(int i=0;i<3;i++){
            var dest=Settlements.nearby(level(),home.offset(random.nextInt(span*2+1)-span,0,random.nextInt(span*2+1)-span),1);
            if(dest==null)continue;
            var ground=level().getBlockState(dest.below());
            boolean match=switch(job){
                case FARM->ground.is(net.minecraft.world.level.block.Blocks.FARMLAND)||ground.is(net.minecraft.tags.BlockTags.DIRT);
                case FISH->!level().getFluidState(dest.below().north()).isEmpty()||!level().getFluidState(dest.below().south()).isEmpty();
                case WOOD->ground.is(net.minecraft.tags.BlockTags.DIRT);
                case MINE->ground.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD);
                default->false;};
            int score=(match?30:0)+random.nextInt(12);
            if(score>value){best=dest;value=score;}
        }
        waypoint=best;walk(best,.82);
    }
    /** 2.8.0 Identifies NPCs with agile aquatic-combat instincts (Lagoon mariners, Tide/Ocean/Navigator mystics, veteran Corsairs & high-seamanship elites). */
    boolean isAquaticSpecialist(){
        if(!isCombatCapable())return false;
        if(style==HarborStyle.LAGOON)return true;
        int path=effectiveMysticPath();
        if(path==5 || path==8 || path==10)return true;
        if(style==HarborStyle.CORSAIR && (tier>=3 || branch==1))return true;
        if(style==HarborStyle.WINDMILL && tier>=4)return true;
        if(statSea>=6)return true;
        if(rosterRef!=null && Arcana.unitStat(rosterRef,"seamanship")>=5)return true;
        return false;
    }

    /** 2.8.0 Backup deck harpoon / boarding volley for melee bow crew repelling sea monsters outside melee reach! */
    boolean fireDeckHarpoon(ServerLevel l,LivingEntity target){
        if(l==null || target==null || !target.isAlive())return false;
        long now=l.getGameTime();
        if(now<nextHarpoonTick)return false;
        nextHarpoonTick=now+36;
        Vec3 from=getEyePosition();
        Vec3 to=target.getBoundingBox().getCenter();
        swing(InteractionHand.MAIN_HAND,true);
        ArcanaVfx.beam(l,from,to,0xd8f0ff);
        float dmg=4.5f+tier*0.9f;
        target.hurt(l.damageSources().mobProjectile(this,this),dmg);
        l.playSound(null,blockPosition(),SoundEvents.TRIDENT_THROW.value(),SoundSource.NEUTRAL,0.85f,1.15f);
        return true;
    }

    /** 2.8.0 Long-range Mystic deck counter-bolt against approaching sea monsters (up to 38 blocks). */
    boolean castSeaMonsterSpell(ServerLevel l,LivingEntity monster){
        int path=effectiveMysticPath();
        if(path<0 || monster==null || !monster.isAlive())return false;
        long now=l.getGameTime();
        int mTier=Math.max(1,effectiveMysticTier());
        var data=MysticCombat.folkData(this);
        int spirit=MysticCombat.folkSpirit(data,path,mTier);
        var skill=Arcana.PATHS[path].primary();
        if(now<data.getLong("arcanaCd") || spirit<skill.spiritCost() || MysticCombat.maintained(this))return false;
        data.putInt("spiritCur",spirit-skill.spiritCost());
        if(rosterRef!=null || atSea!=null)Campaign.get(l).setDirty();
        data.putLong("arcanaCd",now+MysticCombat.cooldown(skill.cooldown()*20,path==11?mTier:0));
        int color=Arcana.PATHS[path].color();
        Vec3 from=getEyePosition();
        Vec3 to=monster.getBoundingBox().getCenter();
        swing(InteractionHand.MAIN_HAND,true);
        ArcanaVfx.beam(l,from,to,color);
        ArcanaVfx.shockRing(l,to,3.2,color);
        float dmg=7.2f*MysticCombat.potency(mTier);
        ArcanaVfx.mysticHurt(l,this,monster,l.damageSources().indirectMagic(this,this),dmg,color);
        if(path==1 || path==5 || path==10)monster.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,80,1));
        if(path==3)l.sendParticles(ParticleTypes.ELECTRIC_SPARK,to.x,to.y,to.z,16,0.6,0.6,0.6,0.1);
        l.playSound(null,blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.NEUTRAL,1.0f,1.2f);
        return true;
    }

    /**
     * 2.8.0 Fluid, agile 3D water-combat AI for aquatic specialists:
     * - Zero drowning + sleek horizontal swim posture during dashes
     * - Reactive sideways/underwater dodge burst when struck in water
     * - Melee fighters circle-flank & execute underwater surge-lunges, then slip sideways during swing recovery
     * - Ranged & Mystic fighters kite cleanly at 9-17 blocks, surfacing to shoot and diving between volleys
     * - Low-HP tactical dive-disengage while healing before re-engaging
     */
    private void tickAquaticCombat(LivingEntity leader,boolean ranged){
        setAirSupply(getMaxAirSupply());
        Vec3 cur=getDeltaMovement();
        LivingEntity foe=getTarget();
        boolean hasFoe=foe!=null && foe.isAlive();
        int now=tickCount;

        if(now>=aquaStrafeSwitchTick){
            aquaStrafeDir=(aquaStrafeDir==0?((getId()&1)==0?1:-1):-aquaStrafeDir);
            aquaStrafeSwitchTick=now+34+random.nextInt(30);
        }

        // 1. Reactive Dodge-Burst when just hit in water!
        if(hasFoe && now-getLastHurtByMobTimestamp()<=8 && now>=aquaDashCooldown){
            Vec3 toFoe=foe.position().subtract(position()).multiply(1,0,1);
            if(toFoe.lengthSqr()>0.04){
                Vec3 fwd=toFoe.normalize();
                Vec3 side=new Vec3(-fwd.z,0,fwd.x).scale(aquaStrafeDir);
                Vec3 dodge=side.scale(0.38).add(fwd.scale(-0.16));
                setDeltaMovement(dodge.x,-0.16,dodge.z);
                setSwimming(true);
                aquaDashCooldown=now+48;
                if(level() instanceof ServerLevel sl){
                    sl.sendParticles(ParticleTypes.BUBBLE,getX(),getY()+0.6,getZ(),10,0.35,0.25,0.35,0.08);
                    sl.playSound(null,blockPosition(),SoundEvents.DOLPHIN_SWIM,SoundSource.NEUTRAL,0.65f,1.25f);
                }
                return;
            }
        }

        if(hasFoe){
            Vec3 diff=foe.position().subtract(position());
            double hDist=diff.horizontalDistance();
            Vec3 fwd=hDist>0.1?new Vec3(diff.x/hDist,0,diff.z/hDist):new Vec3(1,0,0);
            Vec3 side=new Vec3(-fwd.z,0,fwd.x).scale(aquaStrafeDir);
            boolean lowHp=getHealth()<getMaxHealth()*0.32f;

            // 2. Low-HP tactical dive-disengage & heal
            if(lowHp){
                double wantY=IslandLayout.SEA_LEVEL-1.55;
                double vy=net.minecraft.util.Mth.clamp((wantY-getY())*0.18,-0.14,0.14);
                Vec3 flee=fwd.scale(-0.24).add(side.scale(0.11));
                setDeltaMovement(net.minecraft.util.Mth.lerp(0.42,cur.x,flee.x),vy,net.minecraft.util.Mth.lerp(0.42,cur.z,flee.z));
                setSwimming(true);
                return;
            }

            // 3. Ranged / Mystic water kiting (surface to fire, dip & strafe between shots!)
            if(ranged || (effectiveMysticPath()>=0 && branch!=1 && hDist>4.5)){
                boolean readyShot=now>=nextHit-5;
                double wantY=readyShot?(IslandLayout.SEA_LEVEL-0.30):(IslandLayout.SEA_LEVEL-1.25);
                double vy=net.minecraft.util.Mth.clamp((wantY-getY())*0.22,-0.14,0.16);
                double radial=hDist<8.5?-0.22:(hDist>17.0?0.23:0.0);
                double lat=readyShot?0.10:0.18;
                Vec3 move=fwd.scale(radial).add(side.scale(lat));
                setDeltaMovement(net.minecraft.util.Mth.lerp(0.42,cur.x,move.x),vy,net.minecraft.util.Mth.lerp(0.42,cur.z,move.z));
                setSwimming(!readyShot);
                float yaw=(float)Math.toDegrees(Math.atan2(-diff.x,diff.z));
                setYRot(yaw);setYHeadRot(yaw);setYBodyRot(yaw);
                return;
            }

            // 4. Melee aquatic warrior: underwater surge-lunge + curved flanking + slip-out during swing cooldown!
            if(hDist>=3.0 && hDist<=11.5 && now>=aquaDashCooldown && now>=nextHit-3){
                double dy=net.minecraft.util.Mth.clamp((foe.getY()-getY())*0.20,-0.18,0.22);
                Vec3 lunge=fwd.scale(0.42).add(side.scale(0.10));
                setDeltaMovement(lunge.x,dy,lunge.z);
                setSwimming(true);
                aquaDashCooldown=now+62;
                if(level() instanceof ServerLevel sl){
                    sl.sendParticles(ParticleTypes.BUBBLE_POP,getX(),getY()+0.5,getZ(),12,0.35,0.25,0.35,0.1);
                    sl.playSound(null,blockPosition(),SoundEvents.DOLPHIN_SWIM,SoundSource.NEUTRAL,0.75f,1.1f);
                }
                return;
            }
            boolean recovering=nextHit-now>6;
            double wantY=Math.min(IslandLayout.SEA_LEVEL-0.35,foe.getY()+(recovering?-0.75:-0.15));
            double vy=net.minecraft.util.Mth.clamp((wantY-getY())*0.22,-0.16,0.16);
            double radial=recovering?-0.14:(hDist>2.6?0.23:0.04);
            double lat=recovering?0.22:0.13;
            Vec3 move=fwd.scale(radial).add(side.scale(lat));
            setDeltaMovement(net.minecraft.util.Mth.lerp(0.45,cur.x,move.x),vy,net.minecraft.util.Mth.lerp(0.45,cur.z,move.z));
            setSwimming(hDist>3.2 || recovering);
            float yaw=(float)Math.toDegrees(Math.atan2(-diff.x,diff.z));
            setYRot(yaw);setYHeadRot(yaw);setYBodyRot(yaw);
            return;
        }

        // Out of combat: swift agile swimming toward leader/order/shore
        setSwimming(true);
        double vy=net.minecraft.util.Mth.clamp(((IslandLayout.SEA_LEVEL-0.45)-getY())*0.20,-0.12,0.14);
        double tx=Double.NaN,tz=Double.NaN;
        if(castaway && captain==null){tx=castawayGoalX;tz=castawayGoalZ;}
        else if(captain!=null){
            Vec3 anchor=order!=null?Vec3.atCenterOf(order):(leader!=null?leader.position():null);
            if(anchor!=null && position().distanceToSqr(anchor.x,getY(),anchor.z)>6.25){tx=anchor.x;tz=anchor.z;}
        }
        if(!Double.isNaN(tx)){
            double dx=tx-getX(),dz=tz-getZ(),len=Math.hypot(dx,dz);
            if(len>0.5){
                setDeltaMovement(net.minecraft.util.Mth.lerp(0.45,cur.x,(dx/len)*0.22),vy,net.minecraft.util.Mth.lerp(0.45,cur.z,(dz/len)*0.22));
                float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
                setYRot(yaw);setYHeadRot(yaw);setYBodyRot(yaw);
                return;
            }
        }
        setDeltaMovement(cur.x*0.86,vy,cur.z*0.86);
    }

    private void swimStep(LivingEntity leader,boolean ranged){
        if(!isInWater() || onDeck)return;
        if(isAquaticSpecialist()){
            tickAquaticCombat(leader,ranged);
            return;
        }
        Vec3 cur=getDeltaMovement();
        double vy=cur.y;
        if(getY()<IslandLayout.SEA_LEVEL-0.62){
            vy=Math.min(0.11,vy+0.045);
        }else if(getY()<IslandLayout.SEA_LEVEL-0.32 && vy<0.02){
            vy+=0.022;
        }
        LivingEntity foe=getTarget();
        double tx=Double.NaN,tz=Double.NaN,spd=0.115;
        if(foe!=null && foe.isAlive() && !ranged && distanceToSqr(foe)>3.2){
            tx=foe.getX();tz=foe.getZ();spd=0.13;
        }else if(castaway && captain==null){
            if(foe==null || !ranged || distanceToSqr(foe)<36){
                tx=castawayGoalX;tz=castawayGoalZ;spd=job.armed()?0.112:0.125;
            }
        }else if(leader!=null || captain!=null){
            Vec3 anchor=order!=null?Vec3.atCenterOf(order):(leader!=null?leader.position():null);
            if(anchor!=null && position().distanceToSqr(anchor.x,getY(),anchor.z)>6.25){
                tx=anchor.x;tz=anchor.z;spd=0.135;
            }
        }
        if(!Double.isNaN(tx)){
            double dx=tx-getX(),dz=tz-getZ();
            double len=Math.hypot(dx,dz);
            if(len>0.4){
                double vx=net.minecraft.util.Mth.lerp(0.45,cur.x,(dx/len)*spd);
                double vz=net.minecraft.util.Mth.lerp(0.45,cur.z,(dz/len)*spd);
                setDeltaMovement(vx,vy,vz);
                if(foe==null || !foe.isAlive()){
                    float yaw=(float)Math.toDegrees(Math.atan2(-dx,dz));
                    setYRot(yaw);setYHeadRot(yaw);setYBodyRot(yaw);
                }
                return;
            }
        }
        setDeltaMovement(cur.x*0.85,vy,cur.z*0.85);
    }

    @Override public void tick(){
        super.tick();
        if(isAlive() && level() instanceof ServerLevel server){
            if(tickCount%20==0)Arcana.applySeamanship(this,statSea);
            if(tickCount%40==0)FactionGear.tickEntityArmorPerks(this);
            int path=effectiveMysticPath();
            if(path>=0){
                int rank=effectiveMysticTier();
                MysticCombat.tickFolk(server,this,path,rank);
                if(tickCount%20==0){
                    ArcanaSkills.passiveTick(this,path,rank);
                    if(path==7 && Firearms.overdrive(this))
                        server.sendParticles(ParticleTypes.CLOUD,getX(),getY()+1.15,getZ(),2,0.22,0.22,0.22,0.02);
                }
            } else MysticCombat.endChannel(this);
        } else if (!level().isClientSide) MysticCombat.endChannel(this);
    }

    @Override protected void customServerAiStep(){
        super.customServerAiStep();
        if(Sparring.move(this))return;
        UUID leaderId=movementLeader();
        if(!onDeck && isInWater() && (castaway || leaderId!=null || isAquaticSpecialist() || job.armed() && getTarget()!=null)){
            var leader=leaderId==null?null:level().getPlayerByUUID(leaderId);
            boolean ranged=branch==2 || getMainHandItem().getItem() instanceof Firearms.GunItem || getMainHandItem().getItem() instanceof BowItem;
            swimStep(leader,ranged);
        }else if(isSwimming() && !isInWater()){
            setSwimming(false);
        }
        if(!onDeck)drill.stride(this,getTarget());
        if((tickCount+getId())%6!=0||onDeck)return;
        LivingEntity target=getTarget();
        boolean sweeping=Contracts.sweepOwner(this)!=null;
        boolean escorting=escortOwner()!=null;
        var leader=leaderId==null?null:level().getPlayerByUUID(leaderId);
        if(escorting && (leader==null || !leader.isAlive() || leader.isSpectator())){
            setTarget(null);
            resetMovement();
            return;
        }
        if(sweeping && (leader==null || distanceToSqr(leader)>12*12)){
            setTarget(null);
            if(isUsingItem())stopUsingItem();
            if(leader!=null)walk(order,1.35);
            return;
        }
        boolean retreat=!escorting && (mode.equals("retreat")||mode.equals("peace"));
        boolean guard=mode.equals("guard");
        boolean charge=mode.equals("charge")||mode.equals("free");
        boolean ranged=branch==2 || getMainHandItem().getItem() instanceof Firearms.GunItem || getMainHandItem().getItem() instanceof BowItem;
        int aiLv=aiTier();
        double baseWeak=combatStyle==1?.14:combatStyle==4?.40:combatStyle==0?.26:(aiLv==1?.32:.22);
        double weakRatio=mystic?(combatStyle==4?.42:.30):(morale<20 && trait!=4?.50:morale<45 && trait!=4?.35:(conserve?.42:baseWeak));
        boolean weak=job==Job.TROOP&&trait!=4&&(morale<15||getHealth()<getMaxHealth()*weakRatio);
        if(weak)restUntil=tickCount+(mystic?45:80);
        BlockPos base=escorting?leader.blockPosition():(order!=null?order:home);
        boolean portDefenseRanged=ranged && CivicLife.isCivicManaged(this);
        double leash=sweeping?36:held?(ranged?34:7):charge?42:guard?10:job==Job.TROOP?(mystic?22:17):portDefenseRanged?36:26;
        double radius=sweeping?24:charge?30:portDefenseRanged?34:ranged?24:isCombatCapable()?(mystic?20:14):9;
        if(level() instanceof ServerLevel law && RealEstate.pursuing(law,this)){
            leash=radius=RealEstate.RESPONSE_RANGE;
            if(target!=null)base=target.blockPosition();
            held=false;
        }
        boolean recover=job==Job.TROOP&&tickCount<restUntil&&(!mystic||getHealth()<getMaxHealth()*.42);
        boolean outside=(job==Job.TROOP || escorting) && base.distSqr(blockPosition())>leash*leash;
        if(target!=null&&(!hostile(target)||target.blockPosition().distSqr(base)>leash*leash
            ||distanceToSqr(target)>radius*radius*(sweeping?1:1.6)))target=null;
        boolean skipPeacefulScan=!isCombatCapable() && getLastHurtByMob()==null
            && (level() instanceof ServerLevel sl2 && (site==null || !CivicLife.cachedPortWarAlert(sl2,site)));
        if(!skipPeacefulScan && !retreat&&!recover&&!outside&&(target==null||guard||mystic)&&(tickCount+getId())%18==0){
            double best=Double.MAX_VALUE;
            // Only count nearby committed attackers; avoid another query per enemy.
            var pressure=new java.util.IdentityHashMap<LivingEntity,Integer>();
            if(!ranged && !sweeping && isCombatCapable()){
                for(var ally:level().getEntitiesOfClass(Folk.class,getBoundingBox().inflate(5,2,5),
                    a->a!=this && a.isAlive() && a.getTarget()!=null && !a.onDeck && !BattleDrill.gun(a.getMainHandItem())))
                    if(!hostile(ally))pressure.merge(ally.getTarget(),1,Integer::sum);
            }
            for(var e:level().getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(radius,sweeping?radius:8,radius),this::hostile)){
                if(e.blockPosition().distSqr(base)>leash*leash)continue;
                double score=distanceToSqr(e);
                if(sweeping&&score>radius*radius)continue;
                if(leader!=null&&(leader.getLastHurtByMob()==e||e instanceof Mob mob&&mob.getTarget()==leader))score*=mystic?.04:.07;
                if(e==getLastHurtByMob())score*=.5;
                if(e==getTarget())score*=.72;
                else if(score>5 && e!=getLastHurtByMob()){
                    int engaged=pressure.getOrDefault(e,0);
                    if(engaged>=2)score*=1+Math.min(3,engaged-1)*.68;
                }
                if(e instanceof Mob opponent && opponent.getTarget() instanceof Folk ally && ally!=this
                    && (captain!=null?captain.equals(ally.captain):ally.style==style)
                    && (ally.branch==2 || ally.getHealth()<ally.getMaxHealth()*.4))
                    score*=combatStyle==0?.42:.55;
                if(combatStyle==4){
                    if(e.getHealth()<e.getMaxHealth()*.55)score*=.52;
                    else if(e.isBlocking())score*=1.35;
                }else if(combatStyle==3 || aiLv>=3){
                    if(e.getHealth()<e.getMaxHealth()*.45)score*=.72;
                    if(e instanceof Folk ef && (ef.branch==2 || ef.mystic || ef.astralPath>=0))score*=.62;
                }else if(mystic){
                    if(e.getHealth()<e.getMaxHealth()*.45)score*=.72;
                    if(e instanceof Folk ef && (ef.branch==2 || ef.mystic || ef.astralPath>=0))score*=.68;
                }
                // A candidate that cannot beat an already visible target needs no ray cast.
                if(score<best && getSensing().hasLineOfSight(e)){best=score;target=e;}
            }
        }
        if(!isCombatCapable()){
            if(target!=null){evade(target,7);nextRoutine=tickCount+100;}
            else if(order!=null)walk(order,1.04);
            else routine();
            return;
        }
        if(!retreat && !outside && target!=null && !drill.ready(this,target)){
            setTarget(target);
            getLookControl().setLookAt(target,30,25);
            return;
        }
        if(target==null){drill.cancel();drill.ready(this,null);}
        if(!retreat && !outside && drill.arm(this,target))return;
        ranged=BattleDrill.gun(getMainHandItem());
        int ePath=effectiveMysticPath();
        if(ePath>=0 && level() instanceof ServerLevel sl){
            if(mystic && (target!=null || getHealth()<getMaxHealth()*.65))tryUseMysticConsumable(sl,target);
            // Support & industrial mystics can heal/shield wounded captain or allies even between targets or while recovering
            if(target==null && (ePath==0 || ePath==2 || ePath==5 || ePath==7 || ePath==10) && astralReady(sl.getGameTime())){
                castAstral(null,6);
            }
        }
        if(!retreat && !outside && level() instanceof ServerLevel field)drill.supply(this,field,target);
        if(retreat||recover||outside||held&&base.distSqr(blockPosition())>16){
            if(ePath>=0 && recover && level() instanceof ServerLevel sl && astralReady(sl.getGameTime())){
                castAstral(target,6);
            }
            if(mystic && recover && target!=null && distanceToSqr(target)<64){evade(target,6);return;}
            drill.cancel();target=null;
        }
        setTarget(target);
        if(target==null){
            if(isUsingItem())stopUsingItem();
            if(order!=null){
                boolean behind=base.distSqr(blockPosition())>64;
                walk(order,behind||mode.equals("retreat")?1.32:1.06);
            }else if(leaderId!=null)stopWalking();
            else if(blockPosition().distSqr(home)>20*20)walk(home,1.04);
            else routine();
            return;
        }
        castAstral(target,6);
        if(level() instanceof ServerLevel sl && !equippedRelic.isEmpty() && sl.getGameTime()>=nextRelicTick && hasLineOfSight(target)){
            if(Relics.npcUseRangedRelic(sl,this,target))nextRelicTick=sl.getGameTime()+160;
        }
        double d=distanceToSqr(target);
        getLookControl().setLookAt(target,45,40);
        boolean wantsShield=(branch==0 || mystic || combatStyle==0 || (combatStyle==3 && aiLv>=2)) && combatStyle!=1;
        double shieldMinSq=(combatStyle==0 || combatStyle==3)?3.5:5.0;
        if(wantsShield && d>shieldMinSq && d<75 && getOffhandItem().is(Items.SHIELD)){
            if(!isUsingItem())startUsingItem(InteractionHand.OFF_HAND);
        }else if(isUsingItem())stopUsingItem();
        double meleeRange=getMainHandItem().is(Arsenal.IRON_HALBERD.get())||getMainHandItem().is(Arsenal.STEEL_HALBERD.get())?9.0
            :(isInWater() && isAquaticSpecialist()?7.2:5.2);
        double maxRangedSq=portDefenseRanged?1225.0:576.0;
        if(d<meleeRange&&hasLineOfSight(target)&&!(ePath==7 && ranged && !held && d>3.0)){
            getNavigation().stop();
            if(tickCount>=nextHit){
                swing(InteractionHand.MAIN_HAND);
                doHurtTarget(target);
                int baseCd=branch==1?15:20;
                if(combatStyle==1)baseCd=Math.max(12,baseCd-2);
                else if(aiLv==1)baseCd+=3;
                if(ePath==3 || ePath==11)baseCd=Math.max(12,baseCd-3);
                if(level() instanceof ServerLevel sl && bladeUntil>sl.getGameTime())baseCd=Math.max(11,baseCd-3);
                if(morale>=85)baseCd=(int)Math.round(baseCd*.85);
                else if(morale<45)baseCd=(int)Math.round(baseCd*1.18);
                nextHit=tickCount+Math.max(10,baseCd);
            }
            if(!sweeping)drill.maneuver(this,target,ranged,Math.sqrt(meleeRange),false,null);
        }else if(ranged&&d<maxRangedSq&&hasLineOfSight(target)){
            boolean clear=clearShot(target);
            if(clear)fireAt(target);
            if(!sweeping && drill.maneuver(this,target,true,2.2,!clear,null))return;
            if(!clear && !held && !sweeping && tickCount>=retry){
                var spot=BattleDrill.flank(this,target,true);
                if(!spot.equals(target.blockPosition()))walk(spot,1.13);
            }
            else if(clear)getNavigation().stop();
        }else if(!held||target.blockPosition().distSqr(base)<=16){
            if(!sweeping && !ranged && d<30 && hasLineOfSight(target)
                && drill.maneuver(this,target,false,Math.sqrt(meleeRange),false,null))return;
            drill.cancel();
            boolean useFlank=!held && d<100 && (branch==1 || combatStyle==2 || combatStyle==4 || aiLv>=3);
            walk(useFlank?BattleDrill.flank(this,target,false):target.blockPosition(),
                (branch==1||mystic||combatStyle==1||combatStyle==2)?1.28:1.12);
        }
        else walk(base,1.05);
    }
    double astralReach(){
        int path=effectiveMysticPath();
        if(path>=0 && path<Arcana.PATHS.length){
            double base=Math.max(8,Arcana.PATHS[path].primary().range());
            if(path==7)return 24; // Foundry gunner overdrive & squad support works at full firearm range
            return base;
        }
        return 14;
    }

    boolean canCastSecondary(){
        return effectiveMysticTier()>=2;
    }

    boolean astralReady(long now){
        int path=effectiveMysticPath();
        if(path<0)return false;
        var data=MysticCombat.folkData(this);
        boolean primary=!MysticCombat.maintained(this) && now>=data.getLong("arcanaCd");
        return primary || (canCastSecondary() && now>=data.getLong("arcanaCd2"));
    }

    void tryUseMysticConsumable(ServerLevel l,LivingEntity target){
        if(!mystic || rosterRef==null)return;
        long now=l.getGameTime();
        if(now<nextConsumableTick)return;
        var pouch=rosterRef.getList("consumables",10);
        if(pouch.isEmpty())return;
        int intelligence=aiTier();
        float hp=getHealth()/Math.max(1f,getMaxHealth());
        double dist=target==null?9999:distanceToSqr(target);
        int threat=intelligence>=3 && target!=null
            ? l.getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(6,3,6),this::hostile).size()
            : target==null?0:1;
        nextConsumableTick=now+switch(intelligence){case 4->16;case 3->24;default->36;};
        int bestSlot=-1;
        double bestScore=0;
        ItemStack chosen=ItemStack.EMPTY;
        for(int i=0;i<Math.min(CompanionLoadout.POUCH_SIZE,pouch.size());i++){
            var stack=CompanionLoadout.pouchItem(l,pouch,i);
            if(stack.isEmpty() || !OccultItems.canUseByCompanion(l,this,target,stack))continue;
            double score=0;
            if(stack.is(OccultItems.TIDE_DRAUGHT.get())){
                if(hp<.44f+intelligence*.065f || isOnFire() || hasEffect(MobEffects.POISON) || hasEffect(MobEffects.WITHER))
                    score=95-hp*50;
            }else if(stack.is(OccultItems.AEGIS_TALISMAN.get())){
                if(hp<.72f || threat>=2)score=40+threat*5+(intelligence>=4 && dist<36?12:0);
            }else if(stack.is(OccultItems.MIST_SCROLL.get())){
                if(hp<.43f || threat>=3)score=hp<.32f?105:55;
            }else if(stack.is(OccultItems.STAR_BOMB.get())){
                if(dist>=16 && dist<=196 && clearShot(target))score=25+(intelligence>=3?threat*9:0);
            }else if(stack.is(OccultItems.MITHRIL_OIL.get())){
                if(dist<49 && !BattleDrill.gun(getMainHandItem()))score=32;
            }else if(stack.is(OccultItems.SPIRIT_NEEDLE.get())){
                score=48+(intelligence>=4?18:0);
            }else if(stack.is(OccultItems.CALMING_ELIXIR.get())){
                score=44+(intelligence>=4?14:0);
            }
            if(score>bestScore){
                bestScore=score;
                bestSlot=i;
                chosen=stack;
            }
        }
        if(bestSlot>=0 && OccultItems.useByCompanion(l,this,target,chosen)){
            CompanionLoadout.setPouch(l,pouch,bestSlot,chosen);
            nextConsumableTick=now+(intelligence>=4?65:90);
            Campaign.get(l).setDirty();
        }
    }

    void castAstral(LivingEntity target,int cadence){
        if(!(level() instanceof ServerLevel l))return;
        int path=effectiveMysticPath();
        if(path<0)return;
        long now=l.getGameTime();
        int mTier=effectiveMysticTier();
        var skills=Arcana.PATHS[path];
        var arcana=MysticCombat.folkData(this);
        int spirit=MysticCombat.folkSpirit(arcana,path,mTier);
        boolean sustained=MysticCombat.sustained(path);
        int primaryCost=sustained?MysticCombat.openingCost(mTier):skills.primary().spiritCost();
        int secondaryCost=skills.secondary().spiritCost();
        boolean pReady=spirit>=primaryCost && !MysticCombat.maintained(this) && now>=arcana.getLong("arcanaCd");
        boolean sReady=spirit>=secondaryCost && canCastSecondary() && now>=arcana.getLong("arcanaCd2");
        if(!pReady && !sReady)return;

        double reach=astralReach();
        boolean validFoe=target!=null && hostile(target) && hasLineOfSight(target) && distanceToSqr(target)<=reach*reach;
        float hpPct=getHealth()/Math.max(1f,getMaxHealth());
        // 2.8.0 Single unified 11-block entity query partitions allies, closeFoes (<=5.6b) & midFoes (<=9.5b) in 1 pass (-66% AABB scans!)
        var nearAllies=new ArrayList<LivingEntity>();
        var closeFoes=new ArrayList<LivingEntity>();
        var midFoes=new ArrayList<LivingEntity>();
        boolean woundedAlly=hpPct<0.74f;
        for(var ent:l.getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(11.0),e->e!=this && e.isAlive() && !e.isSpectator())){
            if(astralAlly(ent) && hasLineOfSight(ent)){
                nearAllies.add(ent);
                if(!woundedAlly && ent.getHealth()<ent.getMaxHealth()*0.75f)woundedAlly=true;
            }else if(hostile(ent) && hasLineOfSight(ent)){
                double d2=distanceToSqr(ent);
                if(d2<=9.5*9.5){
                    midFoes.add(ent);
                    if(d2<=5.6*5.6)closeFoes.add(ent);
                }
            }
        }
        boolean tidalAid=false;
        if(path==5 && pReady){
            double range=MysticCombat.mantleRange(path,mTier);
            tidalAid=ArcanaSkills.needsTidalAid(this,mTier) || nearAllies.stream()
                .anyMatch(ally -> distanceToSqr(ally)<=range*range && ArcanaSkills.needsTidalAid(ally,mTier));
        }
        if(!validFoe && !tidalAid && !(woundedAlly && (path==0 || path==2 || path==7 || path==10)))return;
        double distSq=validFoe?distanceToSqr(target):9999;
        int color=skills.color();
        float dmg=(4.5f+tier*.25f)*MysticCombat.potency(mTier);
        Vec3 center=position();
        Vec3 look=validFoe?target.position().subtract(center).multiply(1,0,1).normalize():getLookAngle().multiply(1,0,1).normalize();
        if(look.lengthSqr()<1e-5)look=new Vec3(1,0,0);

        // Determine whether Secondary or Primary is tactically optimal right now
        boolean useSecondary=false;
        if(sReady){
            useSecondary=switch(path){
                case 0 -> closeFoes.size()>=2 || hpPct<0.62f;
                case 1 -> midFoes.size()>=2 || (validFoe && target.getArmorValue()>=8);
                case 2 -> !closeFoes.isEmpty() && hpPct<0.85f;
                case 3 -> !pReady || validFoe && distSq>25 || midFoes.size()>=2 && hpPct>=.65f;
                case 4 -> closeFoes.size()>=2 || hpPct<0.58f || validFoe && target.getArmorValue()>=12;
                case 5 -> !tidalAid && validFoe && distSq<=100;
                case 6 -> hpPct<0.68f || closeFoes.size()>=2;
                case 7 -> !closeFoes.isEmpty() || woundedAlly; // Foundry secondary: steam-screen knockback + team iron armor!
                case 8 -> !onDeck && validFoe && distSq>=16 && distSq<=90;
                case 9 -> hpPct<0.72f || midFoes.size()>=2;
                case 10 -> !closeFoes.isEmpty() || (!woundedAlly && validFoe && distSq<=100);
                case 11 -> closeFoes.size()>=2 || (validFoe && distSq<=64 && !pReady);
                default -> false;
            };
        }
        if(pReady && useSecondary && rosterRef!=null && aiTier()==2 && closeFoes.size()<2 && hpPct>.55f && path!=3)
            useSecondary=false;
        if(!useSecondary && !pReady){
            // Fall back to secondary if it makes tactical sense and primary is still on cooldown
            if(sReady && validFoe && (path!=7 || distSq<=49 || woundedAlly))useSecondary=true;
            else return;
        }

        if(!useSecondary && sustained){
            double range=MysticCombat.mantleRange(path,mTier);
            boolean closeThreat=validFoe && distSq<=range*range;
            boolean woundedInRange=hpPct<.74f || nearAllies.stream()
                .anyMatch(ally -> distanceToSqr(ally)<=range*range && ally.getHealth()<ally.getMaxHealth()*.75f);
            boolean needed=switch(path){
                case 3 -> closeThreat;
                case 5 -> tidalAid;
                case 10 -> closeThreat || woundedInRange;
                default -> false;
            };
            if(needed && MysticCombat.start(l,this,arcana,path,mTier,spirit) && (rosterRef!=null || atSea!=null))
                Campaign.get(l).setDirty();
            return;
        }
        int cost=useSecondary?secondaryCost:primaryCost;
        arcana.putInt("spiritCur",spirit-cost);
        if(rosterRef!=null || atSea!=null)Campaign.get(l).setDirty();
        int base=(useSecondary?skills.secondary():skills.primary()).cooldown()*20;
        long cdTicks=MysticCombat.cooldown(base,path==11?mTier:0)+(long)cadence*random.nextInt(30/cadence+1);
        arcana.putLong(useSecondary?"arcanaCd2":"arcanaCd",now+cdTicks);

        // Neutral (2) & Corsair (6) have NO native esoteric path: stitch together visible patchwork moves from donor nations!
        if(validFoe)drill.spell(this,path,useSecondary);
        ArcanaVfx.signature(l,center,look,path,useSecondary,color);
        int donorA=Math.floorMod(Long.hashCode(mysticSeed*31L+7),4); // 0=Southern,1=Northern,2=Saffron,3=Windmill/Lagoon
        switch(path){
            case 0 -> { // 莱万特 · 圣骑士途径（与玩家同口径：初/中/高阶梯进）
                if(useSecondary){
                    ArcanaSkills.shield(this,180+(mTier>=3?60:0),(mTier>=3?11:8)*MysticCombat.potency(mTier));
                    if(mTier>=3)ArcanaSkills.effect(this,MobEffects.DAMAGE_RESISTANCE,100,0);
                    for(var ally:nearAllies)ArcanaSkills.shield(ally,130,(mTier>=3?6.5f:4.0f)*MysticCombat.potency(mTier));
                    for(var foe:closeFoes){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?0.95f:0.80f),color);
                        foe.igniteForSeconds(mTier>=3?5:3);
                        if(mTier>=3)ArcanaSkills.effect(foe,MobEffects.WEAKNESS,100,0);
                        ArcanaSkills.shove(foe,center,mTier>=3?0.92:0.75,0.20);
                    }
                    ArcanaVfx.shockRing(l,center,6.5+(mTier>=3?1.5:0),color,ParticleTypes.FLAME);
                }else{
                    float healAmt=mTier==1?4.5f:mTier==2?6.0f:8.0f;
                    heal(healAmt);
                    ArcanaSkills.effect(this,MobEffects.DAMAGE_BOOST,150+mTier*20,mTier>=3?1:0);
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,150+mTier*20,mTier>=3?1:0);
                    if(mTier>=2){
                        ArcanaSkills.shield(this,130,mTier>=3?6.0f:3.0f);
                        if(mTier>=3)ArcanaSkills.cleanse(this); else ArcanaSkills.cleanseMovementDebuffs(this);
                    }
                    for(var ally:nearAllies){
                        ally.heal(healAmt);
                        ArcanaSkills.effect(ally,MobEffects.DAMAGE_BOOST,150+mTier*20,mTier>=3?1:0);
                        ArcanaSkills.effect(ally,MobEffects.MOVEMENT_SPEED,150+mTier*20,mTier>=3?1:0);
                        if(mTier>=2){
                            ArcanaSkills.shield(ally,130,mTier>=3?6.0f:3.0f);
                            if(mTier>=3)ArcanaSkills.cleanse(ally); else ArcanaSkills.cleanseMovementDebuffs(ally);
                        }
                    }
                    ArcanaVfx.rallyBanner(l,center,5.0+(mTier>=3?1.5:0),color,ParticleTypes.FLAME);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.BEACON_ACTIVATE,1.0f,SoundEvents.AMETHYST_BLOCK_CHIME,1.25f);
            }
            case 1 -> {
                if(useSecondary){
                    ArcanaSkills.vikingRally(this,mTier);
                    for(var ally:nearAllies) if(distanceToSqr(ally)<=81)ArcanaSkills.vikingRally(ally,mTier);
                    ArcanaVfx.rallyBanner(l,center,6.0,color,ParticleTypes.SNOWFLAKE);
                }else ArcanaSkills.vikingArmor(this,mTier);
                double limit=useSecondary?81:64;
                for(var foe:midFoes) if(distanceToSqr(foe)<=limit)
                    ArcanaSkills.vikingStrike(l,this,foe,mTier,useSecondary,color);
                ArcanaVfx.shockRing(l,center,7.0,color,ParticleTypes.SNOWFLAKE);
                ArcanaVfx.castSound(l,blockPosition(),useSecondary?SoundEvents.RAVAGER_ROAR:SoundEvents.PLAYER_HURT_FREEZE,
                    1.0f,SoundEvents.AMETHYST_BLOCK_CHIME,1.1f);
                nextHit=Math.min(nextHit,tickCount+5);
            }
            case 2 -> { // 自由港 · 万国杂学途 (拼凑各国秘术)
                int borrowCol=useSecondary?(donorA%2==0?0x8ce2ff:0x80dbff):(donorA%2==0?0xc8f6ca:0xffbb45);
                if(useSecondary){
                    counterUntil=now+125;
                    for(var foe:midFoes){
                        ArcanaSkills.effect(foe,MobEffects.WEAKNESS,115,0);
                        ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,85,0);
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*0.65f,borrowCol);
                    }
                    ArcanaVfx.shockRing(l,center,6.5,borrowCol,ParticleTypes.SNOWFLAKE);
                }else{
                    ArcanaSkills.shield(this,200,6+mTier*1.5f);
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,115,0);
                    for(var ally:nearAllies){
                        ArcanaSkills.cleanseMovementDebuffs(ally);
                        ally.heal(2.5f+mTier);
                        ArcanaSkills.effect(ally,MobEffects.DAMAGE_RESISTANCE,150,0);
                    }
                    for(var foe:closeFoes){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*0.55f,borrowCol);
                        ArcanaSkills.shove(foe,center,0.72,0.16);
                    }
                    ArcanaVfx.shockRing(l,center,5.2,borrowCol,ParticleTypes.CLOUD);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.EXPERIENCE_ORB_PICKUP,1.05f,SoundEvents.AMETHYST_BLOCK_CHIME,1.2f);
            }
            case 3 -> { // 大宁 · 修真者途径（龙虎山：金光咒 & 五雷正法·阳五雷）
                if(useSecondary){
                    Vec3 focus=validFoe?target.position():center.add(look.scale(3.0));
                    double strikeR=mTier>=3?8.5:7.0;
                    var struck=l.getEntitiesOfClass(LivingEntity.class,new AABB(focus,focus).inflate(strikeR),foe -> hostile(foe) && hasLineOfSight(foe))
                        .stream().sorted(Comparator.comparingDouble(this::distanceToSqr)).limit(mTier>=3?8:5).toList();
                    var pts=new ArrayList<Vec3>();
                    for(var foe:struck){
                        float mult=Monsters.isMonster(foe)?(mTier>=3?1.70f:1.50f):1f;
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?1.05f:0.90f)*mult,0xfff08a);
                        ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,65+(mTier>=3?25:0),mTier>=3?2:1);
                        ArcanaSkills.effect(foe,MobEffects.WEAKNESS,85+(mTier>=3?25:0),mTier>=3?1:0);
                        ArcanaSkills.effect(foe,MobEffects.GLOWING,120,0);
                        if(mTier>=3)foe.igniteForSeconds(2);
                        pts.add(foe.position());
                    }
                    ArcanaVfx.fiveThundersArt(l,getEyePosition().add(0,-0.2,0),focus,pts,strikeR,false);
                    ArcanaSkills.schedule(l,this,focus,mTier>=3?7.8:6.5,dmg*(mTier>=3?0.66f:0.56f),false,color);
                    ArcanaVfx.castSound(l,blockPosition(),SoundEvents.LIGHTNING_BOLT_THUNDER,1.0f,SoundEvents.LIGHTNING_BOLT_IMPACT,1.15f);
                }
            }
            case 4 -> { // 萨法尔 · 沙漠风暴途径
                ArcanaSkills.sandVeil(this,mTier,useSecondary);
                if(useSecondary){
                    for(var foe:midFoes){
                        ArcanaSkills.blind(l,foe,70+mTier*20);
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),ArcanaSkills.sandForce(mTier,true)*MysticCombat.potency(mTier),color);
                        foe.igniteForSeconds(mTier>=3?5:3);
                        if(mTier>=3){
                            ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,90,1);
                            ArcanaSkills.effect(foe,MobEffects.WEAKNESS,90,0);
                        }
                    }
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,110+(mTier>=3?25:0),1);
                    ArcanaSkills.effect(this,MobEffects.FIRE_RESISTANCE,140,0);
                    if(mTier>=3){
                        ArcanaSkills.effect(this,MobEffects.INVISIBILITY,110,0);
                        ArcanaSkills.shield(this,120,6.0f);
                    }
                    ArcanaVfx.vortex(l,center,5.2+(mTier>=3?1.2:0),3.4,color,ParticleTypes.FLAME);
                }else{
                    for(var foe:closeFoes){
                        ArcanaSkills.blind(l,foe,70+mTier*20);
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),ArcanaSkills.sandForce(mTier,false)*MysticCombat.potency(mTier),color);
                        if(mTier>=2){
                            ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,75,0);
                            ArcanaSkills.effect(foe,MobEffects.WEAKNESS,55,0);
                        }
                        if(mTier>=3){
                            foe.igniteForSeconds(3);
                            ArcanaSkills.effect(foe,MobEffects.WEAKNESS,80,0);
                        }
                    }
                    if(validFoe)ArcanaSkills.blind(l,target,70+mTier*20);
                    ArcanaSkills.effect(this,MobEffects.INVISIBILITY,70+mTier*18,0);
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,100+mTier*15,mTier>=2?1:0);
                    if(mTier>=3)ArcanaSkills.effect(this,MobEffects.DAMAGE_BOOST,100,0);
                    Vec3 dest=center.add(look.scale(3.0+mTier*0.55));
                    if(!onDeck && validFoe){
                        Vec3 flank=new Vec3(-look.z,0,look.x).scale(random.nextBoolean()?0.45:-0.45);
                        Vec3 dash=look.scale(0.82+mTier*0.08).add(flank);
                        setDeltaMovement(dash.x,0.22,dash.z);
                        hurtMarked=true;
                        dest=center.add(dash.scale(3.5));
                    }
                    ArcanaVfx.shadowStep(l,center,dest,color,ParticleTypes.FLAME);
                    nextHit=tickCount;
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.SAND_BREAK,1.0f,SoundEvents.AMETHYST_BLOCK_CHIME,1.25f);
            }
            case 5 -> { // 南洋 · 潮汐祭祀途径（中/高阶梯进）
                if(useSecondary){
                    Vec3 pullCenter=validFoe?target.position():center;
                    int pulled=0;
                    for(var foe:l.getEntitiesOfClass(LivingEntity.class,new AABB(pullCenter,pullCenter).inflate(mTier>=3?8.8:7.5),foe -> hostile(foe) && hasLineOfSight(foe))){
                        ArcanaSkills.shove(foe,pullCenter,mTier>=3?-1.10:-0.88,0.18);
                        ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,90+(mTier>=3?35:0),mTier>=3?2:1);
                        if(mTier>=3)ArcanaSkills.effect(foe,MobEffects.WEAKNESS,100,0);
                        if(ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?1.20f:1.05f),color))pulled++;
                    }
                    if(mTier>=2 && pulled>0)heal(Math.min(mTier>=3?7.0f:4.0f,pulled*(mTier>=3?1.75f:1.15f)));
                    ArcanaVfx.vortex(l,pullCenter,5.8+(mTier>=3?1.0:0),3.6,color,ParticleTypes.SPLASH);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.GENERIC_SPLASH,1.05f,SoundEvents.CONDUIT_ACTIVATE,1.2f);
            }
            case 6 -> { // 黑湾 · 黑旗杂糅途 (拼凑萨法尔盲沙/南洋涡流/黑雾劫掠)
                int stolenCol=useSecondary?(donorA%2==0?0x40dcf4:0x8ce2ff):(donorA%2==0?0xf0a878:0x8dfaf2);
                if(useSecondary){
                    int hits=0;
                    for(var foe:midFoes){
                        ArcanaSkills.shove(foe,center,-0.70,0.14);
                        ArcanaSkills.blind(l,foe,95);
                        if(ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*0.85f,stolenCol))hits++;
                    }
                    heal(Math.min(7f,hits*1.8f+1.5f));
                    ArcanaVfx.vortex(l,center,6.0,3.5,color,ParticleTypes.SQUID_INK);
                }else{
                    ArcanaSkills.effect(this,MobEffects.DAMAGE_BOOST,140,0);
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,115,0);
                    for(var foe:midFoes){
                        if(foe.distanceToSqr(this)>64)continue;
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*0.90f,stolenCol);
                        ArcanaSkills.effect(foe,MobEffects.WITHER,90,0);
                        ArcanaSkills.blind(l,foe,55);
                    }
                    if(!onDeck && validFoe){
                        Vec3 side=new Vec3(-look.z,0,look.x).scale(random.nextBoolean()?0.5:-0.5);
                        Vec3 lunge=look.scale(0.75).add(side);
                        setDeltaMovement(lunge.x,0.20,lunge.z);
                        hurtMarked=true;
                        ArcanaVfx.shadowStep(l,center,center.add(lunge.scale(3.0)),stolenCol,ParticleTypes.SQUID_INK);
                    }else{
                        ArcanaVfx.slashArc(l,center.add(0,0.6,0),look,6.0,stolenCol);
                    }
                    nextHit=tickCount;
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.WITHER_SHOOT,0.95f,SoundEvents.AMETHYST_BLOCK_CHIME,1.15f);
            }
            case 7 -> {
                if(useSecondary){
                    ArcanaSkills.foundryBrace(l,this,mTier);
                    for(var ally:nearAllies)ArcanaSkills.foundryBrace(l,ally,mTier);
                    double range=mTier>=3?7.8:6.5;
                    for(var foe:midFoes)if(distanceToSqr(foe)<=range*range)
                        ArcanaSkills.foundryVent(l,this,foe,mTier,true,color);
                    ArcanaVfx.steamVentRing(l,center,range,color);
                    if(!onDeck && validFoe && distSq<36)evade(target,6);
                }else{
                    ArcanaSkills.foundryPrepare(this,mTier,false);
                    if(BattleDrill.gun(getMainHandItem()))nextHit=tickCount;
                    if(mTier>=2)for(var ally:nearAllies)if(distanceToSqr(ally)<=100)
                        ArcanaSkills.foundryOverdrive(ally,65+mTier*15);
                    if(mTier>=3)for(var foe:closeFoes)if(distanceToSqr(foe)<=5.2*5.2)
                        ArcanaSkills.foundryVent(l,this,foe,mTier,false,color);
                    ArcanaVfx.forgeBodyAura(l,center,2.1+mTier*.35,color);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.ANVIL_USE,1.0f,SoundEvents.FIRE_EXTINGUISH,1.1f);
            }
            case 8 -> { // 泽兰 · 领航者途径
                ArcanaSkills.windSlip(this,mTier);
                if(useSecondary){
                    ArcanaSkills.effect(this,MobEffects.SLOW_FALLING,42+mTier*8,0);
                    if(!onDeck && validFoe){
                        setDeltaMovement(look.scale(mTier>=3?0.95:0.85).add(0,mTier>=3?0.72:0.62,0));
                        hurtMarked=true;
                        ArcanaVfx.shadowStep(l,center,center.add(look.scale(4.5)).add(0,1.8,0),color,ParticleTypes.CLOUD);
                    }
                    if(mTier>=3){
                        ArcanaSkills.shield(this,130,7.0f);
                        ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,140,1);
                        ArcanaSkills.effect(this,MobEffects.DAMAGE_BOOST,100,0);
                    }
                    ArcanaVfx.lightningFlash(l,center);
                    for(var foe:midFoes){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),ArcanaSkills.windForce(mTier,true)*MysticCombat.potency(mTier),color);
                        ArcanaSkills.shove(foe,center,mTier>=3?0.78:0.62,0.24);
                        if(mTier>=2)ArcanaSkills.effect(foe,MobEffects.WEAKNESS,mTier>=3?90:55,0);
                    }
                    ArcanaVfx.shockRing(l,center,6.5+(mTier>=3?1.2:0),color,ParticleTypes.CLOUD);
                    nextHit=Math.min(nextHit,tickCount+4);
                }else{
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,120+mTier*25,Math.min(2,mTier-1));
                    if(deckShip!=null)deckShip.tag.putLong("arcanaTailwindUntil",now+200+mTier*80);
                    for(var foe:midFoes){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),ArcanaSkills.windForce(mTier,false)*MysticCombat.potency(mTier),color);
                        ArcanaSkills.shove(foe,center,0.95+mTier*0.16,0.24);
                        if(mTier>=3){
                            ArcanaSkills.effect(foe,MobEffects.LEVITATION,15,1);
                            ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,80,1);
                        }
                    }
                    ArcanaVfx.shockRing(l,center,7.0,color,ParticleTypes.CLOUD);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.BREEZE_WIND_CHARGE_BURST.value(),1.05f,SoundEvents.AMETHYST_BLOCK_CHIME,1.3f);
            }
            case 9 -> { // 天驱·观星者途径（初/中/高阶梯进）
                if(useSecondary){
                    foresightUntil=now+(mTier>=3?180:140);
                    ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,150+(mTier>=3?40:0),1);
                    for(var foe:l.getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(mTier>=3?22:18),this::hostile)){
                        ArcanaSkills.effect(foe,MobEffects.GLOWING,180+(mTier>=3?60:0),0);
                        if(!hasLineOfSight(foe))continue;
                        ArcanaSkills.effect(foe,MobEffects.WEAKNESS,140+(mTier>=3?40:0),mTier>=3?1:0);
                        if(mTier>=3)ArcanaSkills.effect(foe,MobEffects.MOVEMENT_SLOWDOWN,90,0);
                        if(foe.distanceToSqr(this)<=(mTier>=3?144.0:100.0)){
                            ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?0.95f:0.78f),color);
                        }
                    }
                    ArcanaVfx.rallyBanner(l,center,4.5+(mTier>=3?1.5:0),color,ParticleTypes.END_ROD);
                }else if(validFoe){
                    int beamCap=mTier==1?2:mTier==2?3:5;
                    var targets=l.getEntitiesOfClass(LivingEntity.class,getBoundingBox().inflate(reach),
                        e->hostile(e) && hasLineOfSight(e) && distanceToSqr(e)<=reach*reach)
                        .stream().sorted(Comparator.comparingDouble(this::distanceToSqr)).limit(beamCap).toList();
                    if(targets.isEmpty())targets=List.of(target);
                    for(var foe:targets){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier==1?1.08f:mTier==2?1.22f:1.36f),color);
                        ArcanaSkills.effect(foe,MobEffects.GLOWING,160+mTier*25,0);
                        if(mTier>=2){
                            ArcanaSkills.effect(foe,MobEffects.WEAKNESS,100,mTier>=3?1:0);
                            ArcanaSkills.armorBreak(l,foe,mTier>=3?-.28:-.15,mTier>=3?130:100);
                        }
                    }
                    ArcanaVfx.beams(l,getEyePosition(),targets.stream().map(LivingEntity::getEyePosition).toList(),color);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.AMETHYST_BLOCK_RESONATE,1.15f,SoundEvents.BEACON_ACTIVATE,1.25f);
            }
            case 10 -> { // 天驱·海洋掌控者途径（中/高阶梯进）
                if(useSecondary){
                    Vec3 focus=validFoe?target.position():center;
                    double sealR=mTier>=3?8.2:7.0;
                    for(var foe:l.getEntitiesOfClass(LivingEntity.class,new AABB(focus,focus).inflate(sealR),foe -> hostile(foe) && hasLineOfSight(foe))){
                        ArcanaSkills.bind(l,foe,focus);
                        if(mTier>=3)ArcanaSkills.effect(foe,MobEffects.WEAKNESS,110,1);
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?0.86f:0.72f),color);
                    }
                    ArcanaSkills.schedule(l,this,focus,sealR,dmg*(mTier>=3?0.80f:0.68f),true,color);
                    ArcanaVfx.vortex(l,focus,mTier>=3?6.0:5.2,3.8,color,ParticleTypes.SPLASH);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.CONDUIT_ACTIVATE,1.05f,SoundEvents.AMETHYST_BLOCK_CHIME,1.25f);
            }
            case 11 -> { // 天驱·炼金术士途径（初/中/高阶梯进）
                if(useSecondary){
                    long cd1=arcana.getLong("arcanaCd");
                    if(cd1>now)arcana.putLong("arcanaCd",now+(long)((cd1-now)*0.40));
                    ArcanaSkills.shield(this,140,mTier>=3?8.0f:5.0f);
                    for(var foe:midFoes){
                        ArcanaVfx.mysticHurt(l,this,foe,l.damageSources().indirectMagic(this,this),dmg*(mTier>=3?1.36f:1.20f),color);
                        if(mTier>=3){
                            ArcanaSkills.effect(foe,MobEffects.WEAKNESS,100,0);
                            ArcanaSkills.effect(foe,MobEffects.GLOWING,120,0);
                        }
                        ArcanaSkills.shove(foe,center,mTier>=3?0.76:0.62,0.16);
                    }
                    ArcanaVfx.shockRing(l,center,7.5+(mTier>=3?1.0:0),color,ParticleTypes.ENCHANT);
                }else{
                    int dur=180+mTier*40;
                    bladeUntil=now+dur;
                    ArcanaSkills.shield(this,110,2+mTier*2);
                    if(mTier>=2)ArcanaSkills.effect(this,MobEffects.MOVEMENT_SPEED,dur,mTier>=3?1:0);
                    ArcanaSkills.effect(this,MobEffects.DAMAGE_BOOST,dur,0);
                    ArcanaVfx.slashArc(l,center.add(0,0.6,0),look,3.2+mTier*0.55,color);
                    nextHit=Math.min(nextHit,tickCount+3);
                }
                ArcanaVfx.castSound(l,blockPosition(),SoundEvents.ENCHANTMENT_TABLE_USE,1.1f,SoundEvents.AMETHYST_BLOCK_CHIME,1.45f);
            }
        }
    }

    boolean astralAlly(LivingEntity entity){
        if(entity==this || !(level() instanceof ServerLevel l) || !entity.isAlive())return false;
        UUID sweepOwner=Contracts.sweepOwner(this);
        if(sweepOwner!=null) return entity instanceof Player p && !p.isSpectator() && sweepOwner.equals(p.getUUID())
            || entity instanceof Folk f && (sweepOwner.equals(f.captain)||sweepOwner.equals(Contracts.sweepOwner(f)));
        var realms=Realms.get(l);
        if(entity instanceof Player player){
            var own=allegiance(l);
            return !player.isSpectator() && (player.getUUID().equals(captain)
                || own!=null && realms.faction(player.getUUID())==own && !hostile(player));
        }
        if(!(entity instanceof Folk other) || opponent(other))return false;
        if(captain!=null && captain.equals(other.captain))return true;
        HarborStyle own=allegiance(l), theirs=other.allegiance(l);
        return own!=null && theirs!=null && (own==theirs || realms.relation(own,theirs)==Realms.Relation.ALLY);
    }

    void fireAt(LivingEntity target){
        if(tickCount<nextHit)return;
        performRangedAttack(target,1);
        boolean isGun=getMainHandItem().getItem() instanceof Firearms.GunItem;
        int cd=isGun?Math.max(28,48-tier*2):Math.max(22,37-tier*2);
        if(isGun)cd=Firearms.drillCooldown(cd,effectiveMysticPath()==7?effectiveMysticTier():0,Firearms.overdrive(this),false);
        if(morale>=85)cd=(int)Math.round(cd*.85);
        else if(morale<45)cd=(int)Math.round(cd*1.18);
        nextHit=tickCount+Math.max(10,cd);
    }
    @Override public void performRangedAttack(LivingEntity e,float power){
        if(getMainHandItem().getItem() instanceof Firearms.GunItem gun){
            if(level() instanceof ServerLevel sl)fireGun(sl,e,gun);
            return;
        }
        var arrow=ProjectileUtil.getMobArrow(this,new ItemStack(Items.ARROW),power,getMainHandItem());
        double x=e.getX()-getX(),z=e.getZ()-getZ();
        double horiz=Math.hypot(x,z);
        float vel=onDeck?2.25f:1.75f;
        boolean boarding=deckShip!=null && deckShip.tag.getInt("boarding")>0;
        arrow.shoot(x,e.getY(.35)-arrow.getY()+horiz*(onDeck?.12:.16),z,vel,Math.max(1,(boarding?6:9)-tier-(trait==2?3:0)));
        arrow.setBaseDamage(1+tier*.5);arrow.pickup=AbstractArrow.Pickup.DISALLOWED;
        level().addFreshEntity(arrow);swing(InteractionHand.MAIN_HAND);
    }
    private void fireGun(ServerLevel level, LivingEntity target, Firearms.GunItem gun){
        boolean deckSeaTarget=onDeck && Monsters.isMonster(target);
        Vec3 chest=deckSeaTarget?getEyePosition():getEyePosition().add(0,-.37,0);
        Vec3 targetPoint=new Vec3(target.getX(),target.getY(deckSeaTarget?.82:.6),target.getZ());
        Vec3 forward=targetPoint.subtract(chest);
        Vec3 side=new Vec3(-forward.z,0,forward.x).normalize();
        Vec3 rawOrigin=level.clip(new ClipContext(chest,chest.add(side.scale(getMainArm()==HumanoidArm.RIGHT?.29:-.29)),
            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,this)).getLocation();
        Vec3 origin=deckSeaTarget?chest:(rawOrigin.distanceToSqr(chest)<=4?rawOrigin:chest.add(side.scale(getMainArm()==HumanoidArm.RIGHT?.29:-.29)));
        Vec3 aim=targetPoint.subtract(origin).normalize();
        boolean musket=gun==Firearms.MUSKET.get();
        double muzzleDistance=musket?1.08:gun.blast?.84:.65;
        Vec3 rawMuzzle=level.clip(new ClipContext(origin,origin.add(aim.scale(muzzleDistance)),
            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,this)).getLocation();
        Vec3 muzzle=deckSeaTarget?origin.add(aim.scale(muzzleDistance)):(rawMuzzle.distanceToSqr(origin)<=9?rawMuzzle:origin.add(aim.scale(muzzleDistance)));
        level.sendParticles(ParticleTypes.FLAME,muzzle.x,muzzle.y,muzzle.z,gun.blast?8:4,.08,.08,.08,.06);
        level.sendParticles(ParticleTypes.CAMPFIRE_COSY_SMOKE,muzzle.x,muzzle.y,muzzle.z,gun.blast?10:5,.15,.12,.15,.03);
        level.playSound(null,blockPosition(),SoundEvents.GENERIC_EXPLODE.value(),SoundSource.HOSTILE,
            .85f,gun.blast?.85f:gun.foundrySpecial?1.35f:1.15f);
        int ePath=effectiveMysticPath();
        boolean foundryOver=Firearms.overdrive(this);
        int foundryTier=ePath==7?effectiveMysticTier():0;
        double spread=gun.spread*Math.max(.38,1.48-tier*.13-(trait==2?.25:0))
            *Math.min(ePath==9?.70:1,Firearms.drillSpread(foundryTier,foundryOver));
        if(deckShip!=null && (deckShip.tag.getInt("boarding")>0 || deckSeaTarget))spread*=.65;
        double range=Math.min(onDeck?46:24,gun.range);
        double maxSpanSq=(range+4)*(range+4);
        Map<LivingEntity,Integer> hits=new LinkedHashMap<>();
        for(int i=0;i<gun.pellets;i++){
            Vec3 dir=aim.add(random.nextGaussian()*spread,random.nextGaussian()*spread,random.nextGaussian()*spread).normalize();
            Vec3 end=origin.add(dir.scale(range));
            // When shooting from deck rails down at orbiting sea monsters, start terrain clip past the ship's own gunwale rail!
            Vec3 clipStart=deckSeaTarget?origin.add(dir.scale(Math.min(4.0,origin.distanceTo(targetPoint)*0.45))):origin;
            Vec3 rawStop=level.clip(new ClipContext(clipStart,end,ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,this)).getLocation();
            Vec3 stop=rawStop.distanceToSqr(origin)<=maxSpanSq?rawStop:end;
            var hit=ProjectileUtil.getEntityHitResult(this,origin,stop,new AABB(origin,stop).inflate(deckSeaTarget?.55:.3),
                entity->entity instanceof LivingEntity living&&living.isAlive()&&!living.isSpectator(),origin.distanceToSqr(stop));
            if(hit!=null){
                stop=hit.getLocation();
                LivingEntity victim=(LivingEntity)hit.getEntity();
                if(hostile(victim))hits.merge(victim,1,Integer::sum);
            }
            double distance=origin.distanceTo(stop);
            for(double d=muzzleDistance;d<=distance;d+=3){
                Vec3 point=origin.add(dir.scale(d));
                level.sendParticles(foundryOver?ParticleTypes.CRIT:ParticleTypes.SMOKE,point.x,point.y,point.z,1,0,0,0,0);
            }
            if(hit!=null)level.sendParticles(ParticleTypes.CRIT,stop.x,stop.y,stop.z,2,.045,.045,.045,.02);
        }
        float baseDamage=gun.blast?2.6f+tier*.35f:musket?4.8f+tier*.95f:
            gun.foundrySpecial?4.2f+tier*.85f:3.8f+tier*.75f;
        float qMult=1.0f+(float)Arsenal.qualityOf(getMainHandItem()).dmgBonusPct;
        float damage=baseDamage*qMult*(float)Firearms.drillDamage(foundryTier,foundryOver);
        hits.forEach((victim,pellets)->{
            if(Monsters.isMonster(victim))victim.invulnerableTime=0;
            victim.hurt(level.damageSources().mobAttack(this),damage*pellets);
        });
        swing(InteractionHand.MAIN_HAND);
    }
    @Override public void die(net.minecraft.world.damagesource.DamageSource cause){
        if(!dead && level() instanceof ServerLevel server){
            MysticCombat.endChannel(this);
            if((onDeck || castaway) && captain==null && atSea!=null){
                if(deckShip!=null && deckShip.tag.getBoolean("landingCraft") && atSea.getInt("hp")>0)
                    LandingCraft.loss(server,deckShip.tag.getString("assaultFleet"),1);
                atSea.putInt("hp",0);Campaign.get(server).setDirty();
                if(deckShip!=null)Watch.notifyDeckCasualty(server,deckShip);
                if(!officerId.isEmpty() || !polityMysticId.isEmpty())
                    Campaign.resolveMysticDefeat(server,this,cause.getEntity(),0);
            }else if(!castaway || captain!=null){
                Campaign.fallen(server,this,cause.getEntity());
            }
        }
        super.die(cause);
    }
}
