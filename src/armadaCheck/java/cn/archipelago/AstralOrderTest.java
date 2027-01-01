package cn.archipelago;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static cn.archipelago.IslandLayout.HarborStyle.*;

@GameTestHolder(Archipelago.ID)
@PrefixGameTestTemplate(false)
public final class AstralOrderTest {
    @GameTest(template="empty",timeoutTicks=200)
    public static void commerceAndDiscovery(GameTestHelper test){
        var l=test.getLevel();
        var profile=new GameProfile(UUID.randomUUID(),"AstralOrderTest");
        var p=new FakePlayer(l,profile);
        p.connection=new ServerGamePacketListenerImpl(l.getServer(),new Connection(PacketFlow.SERVERBOUND),
            p,CommonListenerCookie.createInitial(profile,false)) {
            @Override public void send(Packet<?> packet){}
        };
        p.setGameMode(GameType.SURVIVAL);
        var campaign=Campaign.get(l);
        var hero=campaign.hero(p.getUUID());
        var chart=WorldChart.of(l.getSeed());
        var sanctum=chart.capitals.stream().filter(Arcana::isSanctum).findFirst().orElseThrow();
        var branches=chart.capitals.stream().filter(s->s.style()!=ASTRAL && s.style()!=CORSAIR).toList();
        test.assertTrue(branches.size()==8,"Eight branch cities");
        var pos=test.absolutePos(new BlockPos(2,2,2)).atY(135);
        for(int h=0;h<3;h++)for(int dz=0;dz<=1;dz++)l.setBlock(pos.offset(0,h,dz),net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(),18);
        p.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+.5,0,0);
        var clerk=new Folk(Folk.TYPE.get(),l);
        clerk.site=branches.getFirst();clerk.key="astral_branch:"+clerk.site.key();clerk.home=pos.south();
        clerk.dress(Folk.Job.TRADE,ASTRAL,"试验执事",2,0,0);
        clerk.moveTo(pos.getX()+.5,pos.getY(),pos.getZ()+1.5,180,0);
        test.assertTrue(l.addFreshEntity(clerk),"Clerk spawned");
        test.assertTrue(l.getEntity(clerk.getId())==clerk && AstralOrder.isSeller(clerk),"Clerk registered and available");
        test.assertTrue(p.hasLineOfSight(clerk),"Clerk is visible to the player");
        test.assertFalse(p.isCreative(),"Buyer is in survival mode");

        hero.putInt("silver",2000);
        test.assertTrue(route(p,clerk,"buy","chart")==0 && hero.getInt("silver")==2000,"Chart locked below 30 favor");
        Realms.get(l).adjustPlayerStanding(l,p.getUUID(),ASTRAL,30);
        int first=route(p,clerk,"buy","chart"), repeat=route(p,clerk,"buy","chart");
        test.assertTrue(first==1 && repeat==0 && hero.getInt("silver")==1480 && !hero.getBoolean("astralDiscovered"),
            "Chart purchase is limited and costs 520: "+first+"/"+repeat+", silver "+hero.getInt("silver"));
        test.assertTrue(route(p,clerk,"quest","0")==1 && route(p,clerk,"claim","0")==0,"Collection checked server-side");
        p.getInventory().add(new ItemStack(OccultItems.ESSENCE_SHARD.get(),3));
        test.assertTrue(route(p,clerk,"claim","0")==1 && route(p,clerk,"claim","0")==0
            && (Arcana.knowsFormula(hero,9,1) && Arcana.tier(l,p.getUUID(),9)==0) && hero.getInt("rep")==8,"Collection pays once and grants formula");
        route(p,clerk,"quest","1");
        Contracts.onHuntKill(l,p.getUUID());
        Contracts.onHuntKill(l,p.getUUID(),true);
        Contracts.onHuntKill(l,p.getUUID(),true);
        test.assertTrue(route(p,clerk,"claim","1")==0,"An ordinary bandit kill is not a quest monster");
        Contracts.onHuntKill(l,p.getUUID(),true);
        test.assertTrue(route(p,clerk,"claim","1")==1 && (Arcana.knowsFormula(hero,10,1) && Arcana.tier(l,p.getUUID(),10)==0),"Monster completion grants Tide Seal formula");
        route(p,clerk,"quest","2");
        test.assertTrue(route(p,clerk,"claim","2")==0,"Delivery requires a different branch");
        String destination=hero.getCompound("astralQuests").getCompound("2").getString("destination");
        clerk.site=branches.stream().filter(s->s.key().equals(destination)).findFirst().orElseThrow();
        clerk.key="astral_branch:"+destination;
        test.assertTrue(route(p,clerk,"claim","2")==1 && (Arcana.knowsFormula(hero,11,1) && Arcana.tier(l,p.getUUID(),11)==0),"Designated clerk accepts delivery");

        clerk.site=sanctum;clerk.key="astral_hq:"+sanctum.key();
        hero.putInt("silver",5000); // Ensure sufficient silver regardless of per-world regional scarcity markup on ABYSS_PEARL
        var stock=AstralOrder.stock(l);
        test.assertTrue(route(p,clerk,"buy","abyss")==1 && route(p,clerk,"buy","abyss")==1
            && route(p,clerk,"buy","abyss")==0 && stock.getInt("abyss")==0,"Monthly HQ stock caps purchases");
        stock.putLong("month",stock.getLong("month")-1);
        stock=AstralOrder.stock(l);
        test.assertTrue(stock.getInt("abyss")==2 && stock.getInt("material0")==6 && stock.getInt("relic0")==1,
            "Old month stock refreshes");

        var hidden=Admiralty.worldMap(p);
        assertMap(test,hidden,sanctum,false);
        p.moveTo(sanctum.x()+260.01,75,sanctum.z(),0,0);
        Settlements.discoverAstral(l,p,sanctum,campaign);
        test.assertFalse(hero.getBoolean("astralDiscovered"),"Beyond 260 blocks is hidden");
        p.moveTo(sanctum.x()+260,110,sanctum.z(),0,0);
        Settlements.discoverAstral(l,p,sanctum,campaign);
        assertMap(test,Admiralty.worldMap(p),sanctum,true);
        hero.putBoolean("astralDiscovered",false);
        p.setItemInHand(InteractionHand.MAIN_HAND,new ItemStack(OccultItems.ASTRAL_CHART.get()));
        p.getMainHandItem().getItem().use(l,p,InteractionHand.MAIN_HAND);
        test.assertTrue(hero.getBoolean("astralDiscovered"),"Chart writes the same persistent discovery flag");

        long blocks=BuiltInRegistries.BLOCK.keySet().stream().filter(id->id.getNamespace().equals(Archipelago.ID)).count();
        long items=BuiltInRegistries.ITEM.keySet().stream().filter(id->id.getNamespace().equals(Archipelago.ID)).count()-blocks;
        int recipes=l.getServer().getResourceManager().listResources("recipe",
            id->id.getNamespace().equals(Archipelago.ID) && id.getPath().endsWith(".json")).size();
        test.assertTrue(items>=224 && blocks==29 && recipes==254,"Registry counts: "+items+"/"+blocks+"/"+recipes);
        System.out.printf("AstralOrderTest: discovery, eight branches, three quests, stock; registry %d/%d/%d%n",items,blocks,recipes);
        test.succeed();
    }

    private static int route(FakePlayer player,Folk clerk,String action,String offer){
        return AstralOrder.route(player,new String[]{"astral",action,Integer.toString(clerk.getId()),offer});
    }

    private static void assertMap(GameTestHelper test,CompoundTag snapshot,WorldChart.Site sanctum,boolean discovered){
        var nation=snapshot.getList("polities",10).stream().map(CompoundTag.class::cast)
            .filter(n->n.getInt("id")==ASTRAL.ordinal()).findFirst().orElseThrow();
        boolean port=snapshot.getList("ports",10).stream().map(CompoundTag.class::cast)
            .anyMatch(n->n.getBoolean("cap") && n.getInt("founder")==ASTRAL.ordinal());
        boolean fleet=snapshot.getList("strategicFleets",10).stream().map(CompoundTag.class::cast)
            .anyMatch(n->n.getInt("owner")==ASTRAL.ordinal());
        test.assertTrue(snapshot.getBoolean("astralDiscovered")==discovered && nation.getBoolean("hidden")!=discovered
            && nation.getInt("capX")== (discovered?sanctum.x():0) && nation.getInt("capZ")== (discovered?sanctum.z():0)
            && port==discovered && fleet==discovered,"Astral strategic map visibility should be "+discovered);
    }
}
