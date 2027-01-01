package cn.archipelago;

import java.util.ArrayDeque;
import java.util.HashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import static net.minecraft.world.level.block.Blocks.*;

@GameTestHolder(Archipelago.ID)
@PrefixGameTestTemplate(false)
public final class ArmadaTest {
    @GameTest(template="empty",timeoutTicks=200)
    public static void astralLayouts(GameTestHelper test){
        for(int type=24;type<=25;type++){
            for(int battery=0;battery<=2;battery++)verify(test,new Slipway(type,0,0,0,battery,0),battery);
        }
        test.succeed();
    }

    private static void verify(GameTestHelper test,Slipway ship,int battery){
        String id="t="+ship.type+", a="+battery;
        boolean flagship=ship.type==25;
        test.assertTrue(ship.plan.style()==IslandLayout.HarborStyle.ASTRAL && ship.plan.flagship()==flagship
            && ship.length==(flagship?53:39) && ship.width==(flagship?13:11),id+" plan");
        int guns=0,bunks=0;
        BlockPos helm=null;
        for(var entry:ship.cells.entrySet()){
            BlockPos pos=entry.getKey();
            var state=entry.getValue();
            test.assertTrue(Shipyard.allowed(state),id+" disallowed "+state+" at "+pos);
            if(state.is(Rig.GUN.get())){
                guns++;
                var muzzle=pos.relative(state.getValue(HorizontalDirectionalBlock.FACING));
                test.assertFalse(ship.cells.containsKey(muzzle),id+" obstructed muzzle at "+muzzle);
            }
            if(state.is(Rig.HELM.get()))helm=pos;
            if(state.is(Rig.BERTH.get()))bunks++;
            if(state.is(SPRUCE_STAIRS)){
                test.assertFalse(ship.cells.containsKey(pos.above()) || ship.cells.containsKey(pos.above(2)),
                    id+" obstructed stair at "+pos);
            }
        }
        test.assertTrue(helm!=null,id+" missing helm");
        var seen=new HashSet<BlockPos>();
        var pending=new ArrayDeque<BlockPos>();
        pending.add(helm);
        seen.add(helm);
        while(!pending.isEmpty()){
            var pos=pending.removeFirst();
            for(var face:Direction.values()){
                var neighbor=pos.relative(face);
                if(ship.cells.containsKey(neighbor) && seen.add(neighbor))pending.add(neighbor);
            }
        }
        test.assertTrue(seen.size()==ship.cells.size(),id+" disconnected hull");
        int stacks=(ship.wood+63)/64+(ship.iron+63)/64+(ship.cloth+63)/64;
        int expected=battery==1?0:2*((flagship?10:6)+(battery==2?2:0));
        test.assertTrue(guns==expected,id+" guns "+guns+" expected "+expected);
        test.assertTrue(bunks>=(flagship?8:4),id+" bunks "+bunks);
        test.assertTrue(ship.iron<=220 && stacks<=26,id+" iron "+ship.iron+", stacks "+stacks);
        test.assertTrue(ship.masts.stream().allMatch(m->m.colA()==0xff1b2b52 && m.colB()==0xffd6b96a),
            id+" sail colors");
        for(var ornament:java.util.List.of(AMETHYST_BLOCK,LAPIS_BLOCK,CRYING_OBSIDIAN,SEA_LANTERN,GILDED_BLACKSTONE,END_ROD)){
            test.assertTrue(ship.cells.values().stream().anyMatch(state->state.is(ornament)),id+" missing "+ornament);
        }
        System.out.printf("ArmadaTest %s: %dx%d, guns=%d, bunks=%d, iron=%d, stacks=%d, connected=%d%n",
            id,ship.length,ship.width,guns,bunks,ship.iron,stacks,seen.size());
    }
}
