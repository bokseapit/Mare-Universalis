package cn.archipelago;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.tags.*;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.*;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import static cn.archipelago.Campaign.*;
import static net.minecraft.world.level.block.Blocks.*;

final class Shipyard {
    private static final int MAX_TRACKED_PLAYER_BLOCKS = 256;
    private static final Map<UUID, Long> LAST_PROTECT_WARN = new WeakHashMap<>();

    static Keel shipAtBlock(ServerLevel l, BlockPos pos) {
        if (l == null || pos == null) return null;
        var sub = dev.ryanhcode.sable.Sable.HELPER.getContaining(l, pos);
        if (sub == null) return null;
        UUID subId = sub.getUniqueId();
        for (var s : Keel.all(l)) {
            if (subId.equals(s.body.getUniqueId())) return s;
        }
        return null;
    }

    static boolean isCoreShipBlock(BlockState s) {
        return s.is(Rig.HELM.get()) || s.is(Rig.KEEL.get()) || s.is(Rig.GUN.get())
            || s.is(Rig.CAPSTAN.get()) || s.is(Rig.PATCH.get()) || s.is(Rig.NET.get());
    }

    /** Non-structural interior furnishings/workstations players may freely rearrange on their OWN ships. */
    static boolean isRemovableInterior(BlockState s) {
        if (isCoreShipBlock(s)) return false;
        Block b = s.getBlock();
        return b instanceof ChestBlock || b instanceof BarrelBlock || b instanceof FurnaceBlock
            || b instanceof SmokerBlock || b instanceof BlastFurnaceBlock || b instanceof CraftingTableBlock
            || b instanceof BedBlock || b instanceof LanternBlock || b instanceof TorchBlock
            || b instanceof AnvilBlock || b instanceof GrindstoneBlock || b instanceof SmithingTableBlock
            || b instanceof LecternBlock || b instanceof CartographyTableBlock || b instanceof LoomBlock
            || b instanceof AbstractCauldronBlock || b instanceof SignBlock || b instanceof DoorBlock
            || b instanceof TrapDoorBlock || b instanceof LadderBlock || b instanceof FlowerPotBlock
            || b instanceof ButtonBlock || b instanceof PressurePlateBlock
            || s.is(BOOKSHELF) || s.is(BlockTags.WOOL_CARPETS) || s.is(TRIPWIRE_HOOK) || s.is(CHAIN)
            || s.is(Rig.LOCKER.get()) || s.is(Rig.BERTH.get())
            || s.is(Rig.OCCULT_ALTAR.get()) || s.is(Rig.ASTRAL_FORGE.get())
            || s.is(Rig.CHEST.get()) || s.is(Rig.WINCH.get()) || s.is(Rig.RACK.get())
            || s.is(Rig.CHART.get()) || s.is(Rig.COMPASS.get()) || s.is(Rig.DRUM.get()) || s.is(Rig.BELL.get());
    }

    private static boolean isTrackedPlayerBlock(Keel ship, BlockPos pos) {
        long rel = pos.subtract(ship.center).asLong();
        for (long v : ship.tag.getLongArray("playerBlocks")) {
            if (v == rel) return true;
        }
        return false;
    }

    static void trackPlayerBlock(Keel ship, BlockPos pos) {
        long rel = pos.subtract(ship.center).asLong();
        long[] prev = ship.tag.getLongArray("playerBlocks");
        for (long v : prev) if (v == rel) return;
        int keep = Math.min(prev.length, MAX_TRACKED_PLAYER_BLOCKS - 1);
        long[] next = new long[keep + 1];
        if (keep > 0) System.arraycopy(prev, prev.length - keep, next, 0, keep);
        next[keep] = rel;
        ship.tag.putLongArray("playerBlocks", next);
        Campaign.get(ship.level).setDirty();
    }

    private static void untrackPlayerBlock(Keel ship, BlockPos pos) {
        long rel = pos.subtract(ship.center).asLong();
        long[] prev = ship.tag.getLongArray("playerBlocks");
        if (prev.length == 0) return;
        var kept = new ArrayList<Long>(prev.length);
        boolean removed = false;
        for (long v : prev) {
            if (v == rel && !removed) { removed = true; continue; }
            kept.add(v);
        }
        if (!removed) return;
        long[] next = new long[kept.size()];
        for (int i = 0; i < kept.size(); i++) next[i] = kept.get(i);
        ship.tag.putLongArray("playerBlocks", next);
        Campaign.get(ship.level).setDirty();
    }

    private static void warnThrottled(ServerLevel l, ServerPlayer p, String text) {
        long now = l.getGameTime();
        long prev = LAST_PROTECT_WARN.getOrDefault(p.getUUID(), -1000L);
        if (now - prev >= 40L) {
            LAST_PROTECT_WARN.put(p.getUUID(), now);
            msg(p, text);
        }
    }

    /** Evaluates whether player p may break block state at pos on ship (false = cancel event). */
    static boolean allowShipBreak(ServerLevel l, ServerPlayer p, Keel ship, BlockPos pos, BlockState state) {
        if (p == null || ship == null || p.isCreative()) return true;
        if (!ship.own(p)) {
            warnThrottled(l, p, "⚓ 生存模式下无法直接拆毁他方舰船结构，请通过炮战击沉，或接舷击败守军！");
            return false;
        }
        if (isCoreShipBlock(state)) {
            warnThrottled(l, p, "⚓ 舰船核心结构（船舵/龙骨/舰炮/绞盘/修船台/船舷绳梯）不可直接挖毁；如需处理旧船请在港口船坞「拆解舰船」。");
            return false;
        }
        if (isTrackedPlayerBlock(ship, pos)) {
            untrackPlayerBlock(ship, pos);
            return true;
        }
        if (isRemovableInterior(state)) return true;
        warnThrottled(l, p, "⚓ 原船船壳与帆桅结构不可直接挖毁；货柜/床位/箱柜/灯饰/工作台等内饰可自由增删，或到港口船坞「拆解舰船」。");
        return false;
    }

    /** Evaluates whether player p may place block state at pos on ship (false = cancel event). */
    static boolean allowShipPlace(ServerLevel l, ServerPlayer p, Keel ship, BlockPos pos, BlockState state) {
        if (p == null || ship == null || p.isCreative()) return true;
        if (!ship.own(p)) {
            warnThrottled(l, p, "⚓ 生存模式下无法在他方舰船上随意搭建方块。");
            return false;
        }
        if (state.is(Rig.HELM.get())) {
            warnThrottled(l, p, "⚓ 舰船已配备唯一船舵，无法重复放置船舵。");
            return false;
        }
        trackPlayerBlock(ship, pos);
        return true;
    }

    static boolean isInteractiveShipBlock(BlockState s) {
        Block b = s.getBlock();
        return b instanceof DoorBlock || b instanceof TrapDoorBlock || b instanceof FenceGateBlock
            || b instanceof ButtonBlock || b instanceof LeverBlock || b instanceof ChestBlock
            || b instanceof BarrelBlock || b instanceof AbstractFurnaceBlock || b instanceof CraftingTableBlock
            || b instanceof BedBlock || b instanceof BellBlock || b instanceof AnvilBlock
            || b instanceof GrindstoneBlock || b instanceof SmithingTableBlock || b instanceof LecternBlock
            || b instanceof CartographyTableBlock || b instanceof LoomBlock || b instanceof SignBlock
            || s.is(Rig.HELM.get()) || s.is(Rig.GUN.get()) || s.is(Rig.CAPSTAN.get())
            || s.is(Rig.PATCH.get()) || s.is(Rig.LOCKER.get()) || s.is(Rig.BERTH.get())
            || s.is(Rig.CHEST.get()) || s.is(Rig.CHART.get()) || s.is(Rig.COMPASS.get())
            || s.is(Rig.BELL.get()) || s.is(Rig.DRUM.get()) || s.is(Rig.OCCULT_ALTAR.get())
            || s.is(Rig.ASTRAL_FORGE.get());
    }

    static boolean isPlaceableItem(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return false;
        Item item = stack.getItem();
        return item instanceof BlockItem || item instanceof BucketItem || item instanceof HangingEntityItem
            || item instanceof ArmorStandItem || item instanceof PlaceOnWaterBlockItem;
    }

    /**
     * 2.14.2 Intercepts forbidden ship block placements BEFORE BlockItem.useOn consumes the item stack!
     * Inside Sable SubLevels, cancelling only BlockEvent.EntityPlaceEvent happens after item consumption
     * and causes torches/blocks to vanish from the player's hotbar. Blocking at RightClickBlock with
     * TriState.FALSE + inventory sync preserves 100% of the player's items while still letting them
     * open doors/containers on NPC ships!
     */
    static void onRightClickBlock(PlayerInteractEvent.RightClickBlock e) {
        if (!(e.getLevel() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative() || p.isSpectator()) return;
        ItemStack held = e.getItemStack();
        if (!isPlaceableItem(held)) return;
        BlockPos clicked = e.getPos();
        BlockPos placePos = e.getFace() != null ? clicked.relative(e.getFace()) : clicked;
        Keel ship = shipAtBlock(l, clicked);
        if (ship == null) ship = shipAtBlock(l, placePos);
        if (ship == null) return;
        boolean denied = false;
        String warnText = null;
        if (!ship.own(p)) {
            warnText = "⚓ 生存模式下无法在他方舰船上随意搭建方块。";
            denied = true;
        } else if (held.getItem() instanceof BlockItem bi && bi.getBlock().defaultBlockState().is(Rig.HELM.get())) {
            warnText = "⚓ 舰船已配备唯一船舵，无法重复放置船舵。";
            denied = true;
        }
        if (!denied) return;
        boolean allowBlockUse = !p.isSecondaryUseActive() && isInteractiveShipBlock(l.getBlockState(clicked));
        e.setUseItem(TriState.FALSE);
        if (!allowBlockUse) {
            if (warnText != null) warnThrottled(l, p, warnText);
            e.setCanceled(true);
            e.setCancellationResult(InteractionResult.FAIL);
        }
        p.inventoryMenu.sendAllDataToRemote();
        if (p.containerMenu != p.inventoryMenu) p.containerMenu.sendAllDataToRemote();
    }

    static void onBlockBreak(BlockEvent.BreakEvent e) {
        if (!(e.getLevel() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!(e.getPlayer() instanceof ServerPlayer p) || p.isCreative()) return;
        Keel ship = shipAtBlock(l, e.getPos());
        if (ship == null) return;
        if (!allowShipBreak(l, p, ship, e.getPos(), e.getState())) {
            e.setCanceled(true);
        }
    }

    static void onBlockPlace(BlockEvent.EntityPlaceEvent e) {
        if (!(e.getLevel() instanceof ServerLevel l) || !(l.getChunkSource().getGenerator() instanceof IslandGenerator)) return;
        if (!(e.getEntity() instanceof ServerPlayer p) || p.isCreative()) return;
        Keel ship = shipAtBlock(l, e.getPos());
        if (ship == null) return;
        if (!allowShipPlace(l, p, ship, e.getPos(), e.getPlacedBlock())) {
            e.setCanceled(true);
            p.inventoryMenu.sendAllDataToRemote();
        }
    }
    static boolean allowed(BlockState s){
        return s.is(BlockTags.PLANKS)||s.is(BlockTags.LOGS)||s.is(BlockTags.WOOL)||s.is(BlockTags.WOODEN_SLABS)
            ||s.is(BlockTags.WOODEN_STAIRS)||s.is(BlockTags.WOODEN_FENCES)||s.is(BlockTags.WOODEN_TRAPDOORS)
            ||s.is(BlockTags.WOODEN_DOORS)||s.is(BlockTags.FENCE_GATES)||s.is(BlockTags.BANNERS)
            ||s.is(BlockTags.BEDS)||s.is(BlockTags.BUTTONS)||s.is(BlockTags.SIGNS)||s.is(BlockTags.WOOL_CARPETS)
            ||s.is(GLASS)||s.is(GLASS_PANE)||s.is(CHEST)||s.is(BARREL)||s.is(FURNACE)||s.is(CRAFTING_TABLE)
            ||s.is(LADDER)||s.is(CHAIN)||s.is(LANTERN)||s.is(SOUL_LANTERN)||s.is(IRON_BLOCK)||s.is(IRON_BARS)
            ||s.is(CUT_COPPER)||s.is(COPPER_BLOCK)||s.is(POLISHED_BLACKSTONE_BRICKS)||s.is(BLACK_STAINED_GLASS)||s.is(POLISHED_BLACKSTONE)||s.is(TORCH)||s.is(WALL_TORCH)
            ||s.is(BOOKSHELF)||s.is(SMOKER)||s.is(SMITHING_TABLE)||s.is(LECTERN)||s.is(TRIPWIRE_HOOK)
            ||s.is(BlockTags.WOODEN_PRESSURE_PLATES)||s.is(BlockTags.FLOWER_POTS)||s.is(CAULDRON)||s.is(ANVIL)||s.is(GRINDSTONE)
            ||s.is(PRISMARINE_BRICK_STAIRS)||s.is(DARK_PRISMARINE_STAIRS)||s.is(DARK_PRISMARINE)
            ||s.is(AMETHYST_BLOCK)||s.is(LAPIS_BLOCK)||s.is(CRYING_OBSIDIAN)||s.is(SEA_LANTERN)
            ||s.is(GILDED_BLACKSTONE)||s.is(END_ROD)
            ||s.is(DARK_PRISMARINE_SLAB)||s.is(WAXED_CUT_COPPER)||s.is(POLISHED_ANDESITE)
            ||s.is(CARTOGRAPHY_TABLE)||s.is(CHISELED_POLISHED_BLACKSTONE)||s.is(LOOM)
            ||s.is(WHITE_STAINED_GLASS)||s.is(CYAN_STAINED_GLASS)||s.is(RED_STAINED_GLASS)||s.is(YELLOW_STAINED_GLASS)
            ||s.is(RED_TERRACOTTA)||s.is(BLUE_TERRACOTTA)||s.is(CYAN_TERRACOTTA)||s.is(CUT_SANDSTONE)
            ||s.is(STRIPPED_BAMBOO_BLOCK)||s.is(BAMBOO_MOSAIC)||s.is(BAMBOO_MOSAIC_SLAB)
            ||Rig.BLOCKS.getEntries().stream().anyMatch(b->s.is(b.get()));
    }
    static Set<BlockPos> scan(ServerPlayer p,BlockPos helm){
        var l=p.serverLevel();
        if(!l.getBlockState(helm).is(Rig.HELM.get())||helm.getY()<64||helm.getY()>78||
            !helm.closerToCenterThan(p.position(),7)||dev.ryanhcode.sable.Sable.HELPER.getContaining(l,helm)!=null)return null;
        var seen=new HashSet<BlockPos>();var blocks=new LinkedHashSet<BlockPos>();
        var queue=new ArrayDeque<BlockPos>();queue.add(helm);int keels=0,helms=0;
        while(!queue.isEmpty()){
            var q=queue.removeFirst();if(!seen.add(q))continue;
            if(!l.hasChunkAt(q)){msg(p,"请加载整个船体。");return null;}
            var state=l.getBlockState(q);
            if(state.isAir()||Slipway.openWater(state))continue;
            if(!allowed(state)||!l.mayInteract(p,q)||!l.getWorldBorder().isWithinBounds(q)){
                msg(p,"请断开码头或移除非船材 "+state.getBlock().getName().getString()+"  "+q.toShortString());return null;
            }
            if(Math.abs(q.getX()-helm.getX())>22 || Math.abs(q.getZ()-helm.getZ())>88 ||
                q.getY()<59 || q.getY()>122 || blocks.size()>=18000){
                msg(p,"超出船体边界，请断开栈桥。最多 18000 方块。");return null;
            }
            blocks.add(q);if(state.is(Rig.KEEL.get()))keels++;if(state.is(Rig.HELM.get()))helms++;
            for(var dir:Direction.values())queue.add(q.relative(dir));
        }
        if(keels<1||helms!=1||blocks.size()<8){
            msg(p,"至少八个相连方块，含包铁龙骨和唯一船舵。");return null;
        }
        for(var q:blocks)if(q.getY()<=65){
            int y=q.getY()-1;
            while(blocks.contains(new BlockPos(q.getX(),y,q.getZ())))y--;
            if(y<64&&!Slipway.openWater(l.getBlockState(new BlockPos(q.getX(),y,q.getZ())))){msg(p,"龙骨下需有海水。");return null;}
        }
        if(blocks.stream().noneMatch(q->q.getY()<66 && Slipway.openWater(l.getBlockState(q.below())))){
            msg(p,"请在海面上建造。");return null;
        }
        return blocks;
    }
    static void survey(ServerPlayer p,BlockPos o){
        var set=scan(p,o);if(set==null)return;
        var bb=dev.ryanhcode.sable.companion.math.BoundingBox3i.from(set);
        String suffix=" "+o.getX()+" "+o.getY()+" "+o.getZ();
        new Bulletin("船坞 · 结构检查","方块 "+set.size()+"   宽 "+(bb.maxX-bb.minX+1)+"   长 "+(bb.maxZ-bb.minZ+1)+"   船首朝北")
            .add("确认组装下水","全部相连船材将随船移动，请检查连接处","nav launch"+suffix)
            .add("保存个人蓝图","覆盖上一份个人设计，仅保存方块外形。创造模式可复建","nav copy"+suffix).open(p);
    }
    static void save(ServerPlayer p,CompoundTag hero,BlockPos o,Set<BlockPos> blocks){
        var entries=new ListTag();
        for(var q:blocks){
            var t=NbtUtils.writeBlockState(p.serverLevel().getBlockState(q));
            t.putLong("at",q.subtract(o).asLong());entries.add(t);
        }
        hero.put("pattern",entries);hero.putInt("patternY",Math.clamp(o.getY(),64,78));
        msg(p,"已保存 "+entries.size()+" 个方块。蓝图不含容器内容。");
    }
    static void paste(ServerPlayer p,CompoundTag hero,BlockPos o){
        var list=hero.getList("pattern",10);var l=p.serverLevel();
        int hy=hero.contains("patternY")?Math.clamp(hero.getInt("patternY"),64,78):65;
        var helm=new BlockPos(o.getX(),hy,o.getZ());
        if(!p.isCreative() || list.isEmpty() || !o.closerToCenterThan(p.position(),96))return;
        Map<BlockPos,BlockState> copy=new LinkedHashMap<>();
        for(int i=0;i<list.size();i++){
            var t=list.getCompound(i);var q=helm.offset(BlockPos.of(t.getLong("at")));
            if(!l.hasChunkAt(q) || !l.getWorldBorder().isWithinBounds(q)||!l.mayInteract(p,q)||
                (!l.getBlockState(q).isAir()&&!l.getBlockState(q).is(WATER))){msg(p,"复建位置受阻。");return;}
            var state=NbtUtils.readBlockState(l.holderLookup(net.minecraft.core.registries.Registries.BLOCK),t);
            if(!allowed(state))return;
            copy.put(q,state);
        }
        var box=dev.ryanhcode.sable.companion.math.BoundingBox3i.from(copy.keySet());
        if(!l.getEntitiesOfClass(net.minecraft.world.entity.LivingEntity.class,AABB.of(box.toMojang()),
            e->!(e instanceof net.minecraft.world.entity.animal.WaterAnimal)).isEmpty() ||
            !l.getBlockState(new BlockPos(o.getX(),61,o.getZ())).is(WATER)){msg(p,"请在无人深水区复建。");return;}
        copy.forEach((q,state)->l.setBlock(q,state,2|16));msg(p,"复建完成，右键船舵下水。");
    }
}

