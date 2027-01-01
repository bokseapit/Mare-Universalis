package cn.archipelago;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.*;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import java.util.*;

final class Rig {
    static final DeferredRegister.Blocks BLOCKS=DeferredRegister.createBlocks("archipelago");
    static final DeferredRegister.Items ITEMS=DeferredRegister.createItems("archipelago");
    static DeferredBlock<Block> part(String name, Block material){
        var b=BLOCKS.registerSimpleBlock(name,BlockBehaviour.Properties.ofFullCopy(material).strength(2.5f,6f).noOcclusion());
        ITEMS.registerSimpleBlockItem(name,b);return b;
    }
    static class ShapedBlock extends Block {
        private final VoxelShape shape;
        ShapedBlock(BlockBehaviour.Properties p, VoxelShape shape){super(p);this.shape=shape;}
        @Override protected VoxelShape getShape(BlockState s,BlockGetter l,BlockPos pos,CollisionContext ctx){return shape;}
    }
    static class GunBlock extends HorizontalDirectionalBlock {
        private final VoxelShape shape;
        GunBlock(BlockBehaviour.Properties p){this(p,net.minecraft.world.phys.shapes.Shapes.block());}
        GunBlock(BlockBehaviour.Properties p,VoxelShape shape){super(p);this.shape=shape;}
        @Override protected com.mojang.serialization.MapCodec<? extends GunBlock> codec(){return simpleCodec(GunBlock::new);}
        @Override protected void createBlockStateDefinition(net.minecraft.world.level.block.state.StateDefinition.Builder<Block,net.minecraft.world.level.block.state.BlockState> b){b.add(FACING);}
        @Override protected VoxelShape getShape(BlockState s,BlockGetter l,BlockPos pos,CollisionContext ctx){return shape;}
        @Override public net.minecraft.world.level.block.state.BlockState getStateForPlacement(net.minecraft.world.item.context.BlockPlaceContext c){
            return defaultBlockState().setValue(FACING,c.getHorizontalDirection());
        }
        @Override protected net.minecraft.world.level.block.state.BlockState rotate(net.minecraft.world.level.block.state.BlockState s,Rotation r){
            return s.setValue(FACING,r.rotate(s.getValue(FACING)));
        }
    }
    static final class RatlineBlock extends GunBlock {
        private static final VoxelShape NORTH = box(0,0,13,16,16,16);
        private static final VoxelShape SOUTH = box(0,0,0,16,16,3);
        private static final VoxelShape WEST = box(13,0,0,16,16,16);
        private static final VoxelShape EAST = box(0,0,0,3,16,16);

        RatlineBlock(BlockBehaviour.Properties properties){super(properties);}

        @Override protected com.mojang.serialization.MapCodec<RatlineBlock> codec(){return simpleCodec(RatlineBlock::new);}
        @Override public boolean isLadder(BlockState state,LevelReader level,BlockPos pos,LivingEntity entity){
            return true;
        }
        @Override protected VoxelShape getShape(BlockState state,BlockGetter level,BlockPos pos,CollisionContext context){
            return switch(state.getValue(FACING)){
                case SOUTH->SOUTH;
                case WEST->WEST;
                case EAST->EAST;
                default->NORTH;
            };
        }
        @Override public BlockState getStateForPlacement(net.minecraft.world.item.context.BlockPlaceContext context){
            Direction face=context.getClickedFace();
            return defaultBlockState().setValue(FACING,face.getAxis().isHorizontal()?face:context.getHorizontalDirection().getOpposite());
        }
    }
    private static final VoxelShape SHAPE_GUN = Block.box(0,0,0,16,15,16);
    private static final VoxelShape SHAPE_HELM = Block.box(1,0,2,15,16,14);
    private static final VoxelShape SHAPE_CHEST = Block.box(0.5,0,1,15.5,14,15);
    private static final VoxelShape SHAPE_TENDER = Block.box(0,0,0,16,9,16);
    private static final VoxelShape SHAPE_WINCH = Block.box(0.5,0,2,15.5,13,14);
    private static final VoxelShape SHAPE_TABLE = Block.box(0,0,0,16,15,16);
    private static final VoxelShape SHAPE_ALTAR = Block.box(0,0,0,16,14,16);
    static DeferredBlock<Block> shapedPart(String name, Block material, VoxelShape shape){
        DeferredBlock<Block> b=BLOCKS.registerBlock(name,p->(Block)new ShapedBlock(p,shape),BlockBehaviour.Properties.ofFullCopy(material).strength(2.5f,6f).noOcclusion());
        ITEMS.registerSimpleBlockItem(name,b);return b;
    }
    static DeferredBlock<GunBlock> gun(){
        var b=BLOCKS.registerBlock("deck_gun",p->new GunBlock(p,SHAPE_GUN),BlockBehaviour.Properties.ofFullCopy(Blocks.IRON_BLOCK).strength(3,6).noOcclusion());
        ITEMS.registerSimpleBlockItem("deck_gun",b);return b;
    }
    static final DeferredBlock<GunBlock> GUN=gun();
    static final DeferredBlock<Block> HELM=shapedPart("helm",Blocks.OAK_PLANKS,SHAPE_HELM),
        KEEL=part("keel",Blocks.SPRUCE_PLANKS),
        LOCKER=part("magazine",Blocks.OAK_PLANKS), CAPSTAN=part("capstan",Blocks.SPRUCE_PLANKS),
        BERTH=part("berth",Blocks.OAK_PLANKS), PATCH=part("shipwright",Blocks.OAK_PLANKS);
    // Ship fittings use baked geometry so Iris, Sodium and Sable handle their transforms.
    static DeferredBlock<GunBlock> fitting(String id,boolean solid,boolean light){
        return fitting(id,solid,light,net.minecraft.world.phys.shapes.Shapes.block());
    }
    static DeferredBlock<GunBlock> fitting(String id,boolean solid,boolean light,VoxelShape shape){
        var props=BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PLANKS).strength(1.5f).noOcclusion();
        if(!solid)props.noCollission();
        if(light)props.lightLevel(s->14);
        var block=BLOCKS.registerBlock(id,p->new GunBlock(p,shape),props);
        ITEMS.registerSimpleBlockItem(id,block);return block;
    }
    static DeferredBlock<GunBlock> ratline(){
        var props=BlockBehaviour.Properties.ofFullCopy(Blocks.OAK_PLANKS).strength(1.5f).noOcclusion().noCollission();
        DeferredBlock<GunBlock> block=BLOCKS.registerBlock("ratline",RatlineBlock::new,props);
        ITEMS.registerSimpleBlockItem("ratline",block);
        return block;
    }
    static final class OccultAltarBlock extends Block {
        OccultAltarBlock(BlockBehaviour.Properties p){super(p);}
        @Override protected VoxelShape getShape(BlockState s,BlockGetter l,BlockPos pos,CollisionContext ctx){return SHAPE_ALTAR;}
        @Override protected net.minecraft.world.InteractionResult useWithoutItem(BlockState s, net.minecraft.world.level.Level l,
                                                                                 BlockPos pos, net.minecraft.world.entity.player.Player p,
                                                                                 net.minecraft.world.phys.BlockHitResult hit){
            if(!l.isClientSide && p instanceof net.minecraft.server.level.ServerPlayer sp){
                MysticCraft.openAltar(sp);
            }
            return net.minecraft.world.InteractionResult.sidedSuccess(l.isClientSide);
        }
    }
    static final class AstralForgeBlock extends Block {
        AstralForgeBlock(BlockBehaviour.Properties p){super(p);}
        @Override protected net.minecraft.world.InteractionResult useWithoutItem(BlockState s, net.minecraft.world.level.Level l,
                                                                                 BlockPos pos, net.minecraft.world.entity.player.Player p,
                                                                                 net.minecraft.world.phys.BlockHitResult hit){
            if(!l.isClientSide && p instanceof net.minecraft.server.level.ServerPlayer sp){
                MysticCraft.openForge(sp);
            }
            return net.minecraft.world.InteractionResult.sidedSuccess(l.isClientSide);
        }
    }
    static final DeferredBlock<Block> OCCULT_ALTAR = BLOCKS.registerBlock("occult_altar", OccultAltarBlock::new,
        BlockBehaviour.Properties.ofFullCopy(Blocks.DEEPSLATE_BRICKS).strength(3.5f, 8f).lightLevel(s -> 10).noOcclusion());
    static final DeferredBlock<Block> ASTRAL_FORGE = BLOCKS.registerBlock("astral_forge", AstralForgeBlock::new,
        BlockBehaviour.Properties.ofFullCopy(Blocks.ANVIL).strength(4.5f, 10f).lightLevel(s -> 13).noOcclusion());
    static {
        ITEMS.registerSimpleBlockItem("occult_altar", OCCULT_ALTAR, new Item.Properties().rarity(Rarity.RARE));
        ITEMS.registerSimpleBlockItem("astral_forge", ASTRAL_FORGE, new Item.Properties().rarity(Rarity.EPIC));
    }

    static final DeferredBlock<GunBlock>
        STAY=fitting("stay",false,false), SPLICE=fitting("splice",false,false), KNOT=fitting("knot",false,false),
        NET=ratline(), BATTEN=fitting("batten",false,false),
        BLOCK=fitting("pulley",false,false), COIL=fitting("coil",false,false), ANCHOR=fitting("anchor",false,false),
        EYE=fitting("prow_eye",true,false), WINDOW=fitting("lattice",true,true), BRACKET=fitting("dougong",false,false),
        DRUM=fitting("drum",true,false), CHART=fitting("chart",true,false,SHAPE_TABLE),
        COMPASS=fitting("astrolabe",true,false,SHAPE_TABLE), CHEST=fitting("sea_chest",true,false,SHAPE_CHEST),
        RACK=fitting("arms_rack",true,false), SHIELD=fitting("round_shield",true,false),
        VENT=fitting("boiler",true,true), BELL=fitting("ship_bell",false,false),
        DINGHY=fitting("tender",true,false,SHAPE_TENDER), WINCH=fitting("windlass",true,false,SHAPE_WINCH),
        STANDARD=fitting("standard",false,false);
    static void install(IEventBus bus){
        BLOCKS.register(bus);ITEMS.register(bus);
        bus.addListener((BuildCreativeModeTabContentsEvent e)->{
            if(e.getTabKey()==CreativeModeTabs.TOOLS_AND_UTILITIES)
                BLOCKS.getEntries().forEach(b->e.accept(b.get()));
        });
    }
}

