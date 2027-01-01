package cn.archipelago;

import dev.ryanhcode.sable.Sable;
import java.util.ArrayDeque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.pathfinder.Path;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** World paths and deck movement use different coordinate systems. Transfer only at a usable landing. */
final class FollowerTravel {
    private static final String RIDE = "followingShip";
    private static final Map<ServerPlayer,FollowerTravel> ROUTES = new WeakHashMap<>();
    private final ArrayDeque<BlockPos> trail = new ArrayDeque<>();
    private Keel aboard;
    private BlockPos shore;

    static void update(ServerPlayer player,List<Keel> ships){
        var route=ROUTES.computeIfAbsent(player,key->new FollowerTravel());
        route.aboard=shipUnder(player,ships);
        route.shore=player.onGround() && !player.isInWater() && route.aboard==null
            ? Settlements.nearby(player.level(),player.blockPosition(),1) : null;
        if(route.aboard!=null || !player.onGround() || player.isInWater())return;
        BlockPos node=player.blockPosition().immutable();
        if(node.equals(route.trail.peekLast()))return;
        if(route.trail.peekLast()!=null && node.distSqr(route.trail.peekLast())>100)route.trail.clear();
        route.trail.addLast(node);
        while(route.trail.size()>18)route.trail.removeFirst();
    }

    static Keel shipUnder(ServerPlayer player,List<Keel> ships){
        if(player.isInWater())return null;
        var tracked=Sable.HELPER.getTrackingOrVehicleSubLevel(player);
        for(var ship:ships){
            if(ship.tag.getBoolean("wreck") || ship.tag.getBoolean("underConstruction"))continue;
            if(tracked==ship.body)return ship;
            if(ship.own(player) && "helm".equals(ship.tag.getString("mode"))
                    && player.position().distanceToSqr(ship.helm)<6.25)return ship;
        }
        return null;
    }

    static Path trailPath(Folk folk,ServerPlayer leader,BlockPos goal){
        var travel=ROUTES.get(leader);
        if(travel==null)return null;
        Set<BlockPos> candidates=new LinkedHashSet<>();
        if(folk.level().hasChunkAt(goal))candidates.add(goal);
        for(var it=travel.trail.descendingIterator();it.hasNext() && candidates.size()<6;){
            var node=it.next();
            if(node.distSqr(folk.blockPosition())<6 || !folk.level().hasChunkAt(node))continue;
            if(candidates.stream().noneMatch(other->other.distSqr(node)<5))candidates.add(node);
        }
        return candidates.isEmpty()?null:folk.getNavigation().createPath(candidates,0);
    }

    static boolean wasRiding(CompoundTag record){
        return record.getInt(RIDE)!=0;
    }

    static void clearRide(CompoundTag record){
        record.remove(RIDE);
    }

    static Vec3 deckSpawn(ServerPlayer player,CompoundTag record){
        if(!hasBerth(player,record))return null;
        var ship=ROUTES.get(player).aboard;
        var tile=Watch.passengerTile(ship,player.position(),null,player);
        return tile==null?null:Watch.feet(ship,Vec3.atCenterOf(tile));
    }

    static boolean isAboard(ServerPlayer player){
        var route=ROUTES.get(player);
        return route!=null && route.aboard!=null;
    }

    static boolean moored(Keel ship){
        return !ship.tag.getBoolean("wreck") && !ship.tag.getBoolean("underConstruction")
            && ship.tag.getBoolean("anchored")
            && Math.hypot(ship.tag.getDouble("vx"),ship.tag.getDouble("vz"))<.10;
    }

    static boolean withinBoardingRange(Keel ship,Vec3 point){
        var relative=point.subtract(ship.position());
        return Math.abs(relative.y)<6
            && Math.abs(relative.dot(ship.forward))<=ship.tag.getInt("length")*.5+7
            && Math.abs(relative.dot(ship.right))<=ship.tag.getInt("width")*.5+7;
    }

    static boolean usableTransfer(Keel ship,Vec3 shore,Vec3 deck,ServerPlayer player){
        double gap=shore.subtract(deck).horizontalDistanceSqr();
        if(gap>64 || Math.abs(shore.y-deck.y)>3.5)return false;
        var l=ship.level;
        // Clear low gunwales while still rejecting cabin walls and pier superstructures.
        double height=Math.max(shore.y,deck.y)+1.65;
        return l.clip(new ClipContext(new Vec3(shore.x,height,shore.z),new Vec3(deck.x,height,deck.z),
            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,player)).getType()==HitResult.Type.MISS;
    }

    static BlockPos landing(Keel ship,ServerPlayer player){
        if(!moored(ship))return null;
        var route=ROUTES.get(player);
        if(route!=null && route.shore!=null && validLanding(ship,player,route.shore))return route.shore;
        if(route!=null && route.trail.peekLast()!=null){
            var prior=route.trail.peekLast();
            if(validLanding(ship,player,prior))return prior;
        }
        if(shipUnder(player,List.of(ship))==null)return null;
        // Check nearby pier and shore next to the hull, without loading terrain or walking the water.
        int length=ship.tag.getInt("length"),beam=ship.tag.getInt("width");
        var center=ship.position();
        var deck=ship.tag.getLongArray("deck");
        if(deck.length==0)return null;
        double height=Watch.feet(ship,Vec3.atCenterOf(BlockPos.of(deck[0]))).y;
        for(int extra=1;extra<=8;extra+=2){
            for(int offset=0;offset<=length/2+4;offset+=3){
                for(int along:offset==0?new int[]{0}:new int[]{offset,-offset}){
                    for(int side:new int[]{-1,1}){
                        var point=center.add(ship.forward.scale(along)).add(ship.right.scale(side*(beam*.5+extra)));
                        var ground=Settlements.nearby(ship.level,BlockPos.containing(point.x,height,point.z),0);
                        if(validLanding(ship,player,ground))return ground;
                    }
                }
            }
        }
        return null;
    }

    static boolean validLanding(Keel ship,ServerPlayer player,BlockPos tile){
        if(tile==null)return false;
        var ground=Vec3.atBottomCenterOf(tile);
        if(!withinBoardingRange(ship,ground) || !Settlements.safe(ship.level,tile))return false;
        for(long key:ship.tag.getLongArray("deck")){
            var deckTile=BlockPos.of(key);
            var deck=Watch.feet(ship,Vec3.atCenterOf(deckTile));
            if(deck.subtract(ground).horizontalDistanceSqr()<=64 && Math.abs(deck.y-ground.y)<=3.5
                    && Watch.validDeck(ship,deckTile) && usableTransfer(ship,ground,deck,player))return true;
        }
        return false;
    }

    static BlockPos nextLanding(Keel ship,ServerPlayer player,BlockPos landing,Set<BlockPos> reserved){
        var blocked=new java.util.HashSet<>(reserved);
        for(int attempt=0;attempt<12;attempt++){
            var tile=Settlements.nearby(ship.level,landing,5,blocked);
            if(tile==null)return null;
            if(validLanding(ship,player,tile)){
                reserved.add(tile);
                return tile;
            }
            blocked.add(tile);
        }
        return null;
    }

    static void markAshore(CompoundTag record,BlockPos tile){
        record.putLong("disembarkedAt",tile.asLong());
    }

    static BlockPos shoreWait(ServerPlayer player,CompoundTag record){
        if(!record.contains("disembarkedAt"))return null;
        var tile=BlockPos.of(record.getLong("disembarkedAt"));
        if(!isAboard(player) && player.onGround() && !player.isInWater() && player.blockPosition().distSqr(tile)<12*12){
            record.remove("disembarkedAt");
            return null;
        }
        return tile;
    }

    static boolean restoreOnDeck(ServerPlayer player,Folk folk,CompoundTag state){
        var route=ROUTES.get(player);
        if(route==null || route.aboard==null || state.getInt(RIDE)!=route.aboard.id)return false;
        var tile=Watch.passengerTile(route.aboard,player.position(),null,player);
        if(tile==null)return false;
        Watch.boardFollower(folk,route.aboard,tile);
        return true;
    }

    static boolean hasBerth(ServerPlayer player,CompoundTag state){
        var route=ROUTES.get(player);
        return route!=null && route.aboard!=null && route.aboard.id==state.getInt(RIDE);
    }

    static boolean maintainPassenger(ServerPlayer player,Folk folk,CompoundTag state){
        var route=ROUTES.get(player);
        if(route==null)return wasRiding(state);
        int ride=state.getInt(RIDE);
        if(ride!=0){
            var ship=Keel.register(Campaign.get(player.serverLevel())).getCompound("s"+ride);
            if(ship.getInt("id")==ride && !ship.getBoolean("wreck")){
                if(folk!=null && !folk.onDeck && route.aboard!=null && route.aboard.id==ride)
                    restoreOnDeck(player,folk,state);
                return true;
            }
            clearRide(state);
            if(folk!=null && folk.onDeck)Watch.releaseFollower(folk);
        }
        if(route.aboard==null)return false;
        // Stay on the shore side until the player issues a boarding command.
        if(folk!=null && !Sparring.busy(folk)){
            BlockPos wait=route.trail.peekLast();
            folk.order=wait!=null && wait.distSqr(folk.blockPosition())<24*24?wait:null;
            if(folk.getTarget()==null && folk.lastGoal!=null && !folk.lastGoal.equals(folk.order))folk.stopWalking();
        }
        return true;
    }

    static void boardPassenger(CompoundTag state,Folk folk,Keel ship,BlockPos tile){
        Watch.boardFollower(folk,ship,tile);
        state.remove("disembarkedAt");
        state.putInt(RIDE,ship.id);
    }

    static boolean riding(CompoundTag state,Keel ship){
        return state.getInt(RIDE)==ship.id;
    }
}
