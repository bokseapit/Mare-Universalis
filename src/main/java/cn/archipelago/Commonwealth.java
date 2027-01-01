package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import cn.archipelago.WorldChart.Site;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.IslandLayout.HarborStyle.*;

/** Persist policy only. Totals are derived from the three authoritative locations. */
final class Commonwealth {
    static CompoundTag state(ServerLevel l,HarborStyle n){
        return Campaign.section(Campaign.get(l).root,"government:"+n.getSerializedName());
    }
    static boolean extinct(ServerLevel l,HarborStyle n){
        return n!=null && Polity.canConquerCities(n) && state(l,n).getBoolean("fallen");
    }
    static int wear(ServerLevel l,HarborStyle n){return state(l,n).getInt("wear");}
    static void strain(ServerLevel l,HarborStyle n,int change){
        if(n==null || n==WILD)return;
        var t=state(l,n);
        t.putInt("wear",Math.clamp(t.getInt("wear")+change,0,100));
        Campaign.get(l).setDirty();
    }
    static int transfer(ServerLevel l, HarborStyle n,int requested){
        if(n==null || n==WILD || requested<=0 || extinct(l,n))return 0;
        var p=Polity.get(l);
        var ledger=p.ledger(n);
        int sent=Math.min(requested,ledger.army);
        if(sent>0){ledger.change(0,0,-sent,0);p.setDirty();}
        return sent;
    }
    static void reinforce(ServerLevel l,Site s,CompoundTag town,int wanted){
        if(s.frontier() || Sieges.get(l).siegeAt(s)!=null)return;
        var r=Realms.get(l);
        var owner=r.owner(WorldChart.of(l.getSeed()),s);
        int count=Math.min(wanted,120-town.getInt("guard"));
        if(count<=0)return;
        if(owner!=null)count=transfer(l,owner.flag(),count);
        else if(r.sitePlayerOwner(s)==null)return;
        town.putInt("guard",town.getInt("guard")+count);
    }
    record Forces(int field,int reserve,int capital,int towns,int islands,int navy){
        int total(){return field+reserve+capital+towns+islands+navy;}
        String detail(){return "野战 "+field+" 预备 "+reserve+" 主城 "+capital+" 属港 "+towns+" 岛 "+islands+" 海军 "+navy;}
    }
    static Forces forces(ServerLevel l,HarborStyle n){
        var p=Polity.get(l);int pool=p.ledger(n).army, navy=0,cap=0,town=0,island=0;
        for(var f:p.fleets())if(f.nation==n)navy+=f.troops;
        var chart=WorldChart.of(l.getSeed());var r=Realms.get(l);var data=Campaign.get(l);
        for(var s:chart.strategic){
            var owner=r.owner(chart,s);if(owner==null || owner.flag()!=n)continue;
            var t=data.root.getCompound("c:"+s.key());
            int g=t.contains("guard")?t.getInt("guard"):s.capital()?50:8;
            if(s.capital())cap+=g;else if(s.resource())island+=g;else town+=g;
        }
        int reserve=Math.min(pool,(pool+navy+cap+town+island)/10);
        return new Forces(pool-reserve,reserve,cap,town,island,navy);
    }
    static Site seat(ServerLevel l,HarborStyle n){
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);
        Site fallback=null;
        for(var s:c.strategic){
            var owner=r.owner(c,s);
            if(owner==null || owner.flag()!=n)continue;
            if(s.capital() && s.style()==n)return s;
            if(fallback==null || s.capital() && !fallback.capital() || !s.resource() && fallback.resource())fallback=s;
        }
        return fallback;
    }
    static Site asylum(ServerLevel l,HarborStyle n){
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);
        Site free=null;
        for(var port:c.capitals){
            var host=r.owner(c,port);
            if(host==null || host.flag()==ASTRAL || host.flag()==CORSAIR || Sieges.get(l).siegeAt(port)!=null)continue;
            if(r.relation(n,host.flag())==Realms.Relation.ALLY)return port;
            if(host.flag()==NEUTRAL && !r.atWar(n,NEUTRAL))free=port;
        }
        return free;
    }
    static String status(ServerLevel l,HarborStyle n,Site base){
        if(extinct(l,n))return "灭国";
        if(base==null)return "流亡";
        if(base.resource())return "海岛行营";
        return base.capital() && base.style()==n?"本都":"迁都";
    }
    static void news(ServerLevel l,HarborStyle n,String body,double shock){
        var ex=Exchange.get(l);
        ex.pushNews(l,"政局",WorldChart.of(l.getSeed()).nations.get(n).name()+" · "+body,
            ex.corpForNation(n,false),shock,7,-shock*.55,true);
    }
    // Persist the removal request even when the Sable plot is unloaded. A restored
    // government must never inherit projections from a dissolved fleet.
    static boolean militaryProjection(CompoundTag t,HarborStyle n){
        return !t.hasUUID("owner") && !t.hasUUID("passengerId") && !t.getBoolean("exercise")
            && !t.getBoolean("wreck") && !t.getBoolean("expressDone")
            && n.getSerializedName().equals(t.getString("nation"))
            && (t.getInt("kind")==3 || t.getBoolean("landingCraft") || !t.getString("fleetId").isEmpty());
    }
    static void retireFleet(ServerLevel l,HarborStyle n){
        var ships=Keel.register(Campaign.get(l));
        for(String id:ships.getAllKeys()){
            var hull=ships.getCompound(id);
            if(militaryProjection(hull,n))hull.putBoolean("expressDone",true);
        }
    }
    static void relocate(ServerLevel l,HarborStyle n,long now){
        if(n==null || n==WILD)return;
        var t=state(l,n);var base=seat(l,n);
        String previous=t.getString("seat");
        boolean major=Polity.canConquerCities(n);
        boolean regained=base!=null && t.contains("lost");
        boolean newlyExiled=major && base==null && !t.contains("lost");
        if(major && base==null){
            if(!t.contains("lost"))t.putLong("lost",now);
            if(!t.getBoolean("fallen") && now-t.getLong("lost")>=120000L && Keel.all(l).stream().noneMatch(k->militaryProjection(k.tag,n) && l.players().stream().anyMatch(u->u.distanceToSqr(k.position())<160*160))){
                t.putBoolean("fallen",true);
                retireFleet(l,n);
                var r=Realms.get(l);
                r.onNationExtinct(l,n);
                for(var enemy:r.warEnemies(n))r.setRelation(l,n,enemy,Realms.Relation.TRUCE,"流亡政府解散",true);
                var p=Polity.get(l);
                for(var f:p.fleets())if(f.nation==n){
                    f.ships=0;f.troops=0;f.status=Polity.FleetStatus.REBUILDING;
                    f.homeSite="";f.targetSite="";f.mission=Polity.Mission.RESUPPLY;
                }
                var ledger=p.ledger(n);ledger.change(0,0,-ledger.army,-ledger.reserveShips);
                news(l,n,"流亡五日未能收复领土，政府解散，残部遣散",-.09);
            }
        }else if(base!=null && t.contains("lost")){
            t.remove("lost");t.remove("fallen");t.putInt("wear",25);

            news(l,n,"重建政府，驻地 "+base.name(),.07);
        }
        if(base!=null && !base.resource() && (regained || !previous.equals(base.key())))Exchange.get(l).restoreNation(l,n);
        Site host=base!=null?base:major && !extinct(l,n)?asylum(l,n):null;
        String key=host==null?"":host.key();
        if(!previous.equals(key) || !t.contains("seat") || newlyExiled){
            if(major && !regained && !extinct(l,n) && (t.contains("seat") || base==null || !base.capital() || base.style()!=n))
                news(l,n,status(l,n,base)+" · "+(host==null?"随残部撤离":host.name()),base==null?-.065:-.025);
            t.putString("seat",key);
        }
        var p=Polity.get(l);
        if(major)for(var f:p.fleets())if(f.nation==n)f.homeSite=base==null?"":base.key();
        for(var o:p.officersOf(n))if(o.status!=Polity.OfficerStatus.AT_SEA || extinct(l,n)){
            o.locationSite=key;
            if(extinct(l,n))o.status=Polity.OfficerStatus.AT_COURT;
        }
        p.setDirty();Campaign.get(l).setDirty();
    }
    static void blockade(ServerLevel l,Site site,CompoundTag siege,long now){
        var d=Campaign.get(l);var town=d.town(site,l);
        int cost=2+town.getInt("guard")/10;
        int stock=town.getInt("grain");
        town.putInt("grain",Math.max(0,stock-cost));
        int hunger=stock<cost?Math.min(8,siege.getInt("hunger")+1):0;
        siege.putInt("hunger",hunger);
        if(hunger>0){
            var owner=Realms.get(l).owner(WorldChart.of(l.getSeed()),site);
            if(owner!=null){
                strain(l,owner.flag(),2);
                if(hunger==1)news(l,owner.flag(),site.name()+" 围城断粮，急需粮运",-.035);
            }
            if(hunger>=2 && !Sieges.hasLiveObserver(l,site))
                town.putInt("guard",Math.max(0,town.getInt("guard")-Math.min(3,hunger-1)));
        }
        d.setDirty();Sieges.get(l).setDirty();
    }
    static void council(ServerLevel l,long now){
        var d=Campaign.get(l);if(now<=d.root.getLong("lastGovernment"))return;
        d.root.putLong("lastGovernment",now);d.setDirty();
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);var p=Polity.get(l);
        for(var site:c.strategic){
            var st=Sieges.get(l).siegeAt(site);
            if(st!=null){
                blockade(l,site,st,now);
                var besieger=HarborStyle.CODEC.byName(st.getString("attacker"));
                if(!st.getBoolean("playerActive") && besieger!=null)strain(l,besieger,2);
                var owner=r.owner(c,site);
                if(owner!=null)strain(l,owner.flag(),3);
            }
        }
        for(var n:Polity.NATIONS){
            relocate(l,n,now);
            if(!Polity.canConquerCities(n))continue;
            var base=seat(l,n);var t=state(l,n);
            if(base==null){restore(l,n,now);continue;}
            int wars=r.warCount(n);var ledger=p.ledger(n);
            strain(l,n,wars==0?-5:Math.min(10,3*wars+(ledger.supplies<120?3:0)+(base.capital()?0:2)));
            int fatigue=wear(l,n);
            if(wars>0)ledger.change(-fatigue/3,-fatigue/10,0,0);
            if(now%24000==0)allocate(l,n,base);
            if(fatigue>=75 && now>=t.getLong("accordUntil")){
                for(var enemy:r.warEnemies(n))if(Polity.canConquerCities(enemy) && seat(l,enemy)!=null
                    && wear(l,enemy)+15<fatigue && forces(l,enemy).total()*5L>forces(l,n).total()*6L){
                    surrender(l,n,enemy,now);break;
                }
            }
        }
    }
    static void allocate(ServerLevel l,HarborStyle n,Site base){
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);var f=forces(l,n);
        int budget=Math.min(12,Math.max(0,f.field()-f.total()/5));
        if(budget==0)return;
        var d=Campaign.get(l);
        for(var site:c.strategic){
            if(budget==0)break;
            var owner=r.owner(c,site);if(owner==null || owner.flag()!=n)continue;
            int target=site==base?f.total()/5:site.resource()?f.total()/40:f.total()/20;
            var town=d.town(site,l);int before=town.getInt("guard");
            reinforce(l,site,town,Math.min(budget,Math.min(5,target-before)));
            budget-=town.getInt("guard")-before;
        }
    }
    static void surrender(ServerLevel l,HarborStyle n,HarborStyle enemy,long now){
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);var p=Polity.get(l);
        var base=seat(l,n);Site ceded=null;
        if(base==null || seat(l,enemy)==null || !r.atWar(n,enemy))return;
        for(var site:c.strategic){
            var owner=r.owner(c,site);
            if(site==base || site.capital() || owner==null || owner.flag()!=n || Sieges.hasLiveObserver(l,site)
                || Sieges.get(l).siegeAt(site)!=null)continue;
            ceded=site;if(site.resource())break;
        }
        int sum=Math.min(500,p.ledger(n).treasury/5);
        p.ledger(n).change(-sum,0,0,0);p.ledger(enemy).change(sum,0,0,0);
        r.setRelation(l,n,enemy,Realms.Relation.TRUCE,"议降，赔款 "+sum+" 银",true);
        state(l,n).putLong("accordUntil",now+72000);strain(l,n,-40);
        if(ceded==null)news(l,n,"签订和约，赔付 "+sum+" 银",-.02);
        if(ceded!=null)Campaign.get(l).town(ceded,l);
        if(ceded!=null && r.transfer(ceded,c.nations.get(enemy))){
            var town=Campaign.get(l).town(ceded,l);
            relocate(l,n,now);
            if(!ceded.resource())Exchange.get(l).checkNationDelisting(l,n);
            p.ledger(n).change(0,0,town.getInt("guard"),0);
            town.putInt("guard",transfer(l,enemy,8));
            news(l,n,"割让 "+ceded.name()+"，守军撤回",-.045);
            news(l,enemy,"接管 "+ceded.name(),.035);
            relocate(l,enemy,now);
        }
        p.setDirty();
    }
    static void restore(ServerLevel l,HarborStyle n,long now){
        if(now%24000!=0)return;
        var c=WorldChart.of(l.getSeed());var r=Realms.get(l);var p=Polity.get(l);
        for(var s:c.strategic){
            if(s.founder()==null || s.founder().flag()!=n || s.resource())continue;
            var ctrl=WorldDirector.controlOf(l,c,s);
            var owner=ctrl.nation();
            UUID playerLord=ctrl.playerOwner();
            if((owner==null && playerLord==null) || (owner!=null && owner.flag()==n)
                || Sieges.hasLiveObserver(l,s) || Sieges.get(l).siegeAt(s)!=null)continue;
            var town=Campaign.get(l).town(s,l);
            boolean rebellion=extinct(l,n);
            if(town.getInt("guard")>(rebellion?5:10) || town.getInt("pop")<45)continue;
            if(owner!=null){
                if(rebellion && (wear(l,owner.flag())<65 || now-state(l,n).getLong("lost")<192000))continue;
                if(!rebellion && (!r.atWar(n,owner.flag()) || p.totalShips(n)<2 || p.ledger(n).army<15 || p.ledger(n).supplies<40))continue;
            }else{
                if(rebellion && now-state(l,n).getLong("lost")<192000)continue;
                if(!rebellion && (!r.playerAtWar(playerLord,n) || p.totalShips(n)<2 || p.ledger(n).army<15 || p.ledger(n).supplies<40))continue;
            }
            if(!r.transfer(s,c.nations.get(n)))continue;
            if(owner!=null)p.ledger(owner.flag()).change(0,0,town.getInt("guard"),0);
            if(rebellion){Campaign.inc(town,"pop",-30);p.ledger(n).change(0,0,30,0);}
            else p.ledger(n).change(0,-40,0,0);
            relocate(l,n,now);town.putInt("guard",transfer(l,n,15));
            if(owner!=null){
                Exchange.get(l).checkNationDelisting(l,owner.flag());
                relocate(l,owner.flag(),now);strain(l,owner.flag(),8);
                news(l,owner.flag(),s.name()+(rebellion?" 爆发复国起义":" 被流亡军收复"),-.06);
            }else{
                news(l,n,s.name()+(rebellion?" 爆发复国起义":" 被流亡军收复"),.05);
            }
            p.setDirty();
            break;
        }
    }
}
