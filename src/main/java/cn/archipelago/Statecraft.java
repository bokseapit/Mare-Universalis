package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import static cn.archipelago.WorldChart.*;
import static cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.IslandLayout.HarborStyle.ASTRAL;
import static cn.archipelago.IslandLayout.HarborStyle.NEUTRAL;
import static cn.archipelago.Realms.Relation.*;
import static cn.archipelago.MarketMath.*;

/** Port-to-port contracts settle even when neither island is loaded. */
final class Statecraft {
    record Port(Site site,HarborStyle flag,CompoundTag town,int[] stock){}
    record Freight(Port from,Port to,int good,int units,int silver,double score){}
    final List<Port> ports=new ArrayList<>();
    final ServerLevel level;
    final Realms realms;
    final Exchange exchange;
    final int[] strength=new int[10],shortage=new int[10],count=new int[10];
    Statecraft(ServerLevel level){
        this.level=level;realms=Realms.get(level);exchange=Exchange.get(level);
        var chart=WorldChart.of(level.getSeed());
        var sites=chart.strategic;
        for(var site:sites){
            var owner=realms.owner(chart,site);
            if(owner==null)continue;
            var t=Campaign.get(level).town(site,level);
            var inv=exchange.portInventory(site,level);
            int n=owner.flag().ordinal();
            count[n]++;
            int need=0;
            for(int i:new int[]{1,5,7})need+=Math.max(0,40-inv[i]);
            shortage[n]+=need;
            strength[n]+=(int)Math.round(Polity.garrisonPower(owner.flag(),t.getInt("guard")))
                +Math.min(40,t.getInt("fund")/30)+Math.min(20,t.getInt("grain")/10);
            ports.add(new Port(site,owner.flag(),t,inv));
        }
        var strategy=Polity.get(level);
        for(var n:Polity.NATIONS)if(count[n.ordinal()]>0)strength[n.ordinal()]+=strategy.diplomaticStrength(n);
    }
    static boolean permitsTreaty(HarborStyle a,HarborStyle b){return !Realms.isLockedHostile(a,b);}
    private static boolean canDeclareWar(HarborStyle n){return n!=NEUTRAL && n!=ASTRAL;}
    int trust(HarborStyle a,HarborStyle b){return realms.factionStanding(a,b);}
    void adjust(HarborStyle a,HarborStyle b,int value){
        realms.adjustFactionStanding(a,b,value);
    }
    Freight best(Port dest,HarborStyle carrier,int previous){
        Freight best=null;
        int budget=dest.town.getInt("fund");
        if(budget<15||carrier!=null&&realms.atWar(carrier,dest.flag))return null;
        boolean war=realms.warCount(dest.flag)>0;
        boolean besieged=Sieges.get(level).siegeAt(dest.site)!=null;
        for(var source:ports){
            if(Sieges.get(level).siegeAt(source.site)!=null || source==dest||carrier!=null&&realms.atWar(carrier,source.flag))continue;
            var rel=realms.relation(source.flag,dest.flag);
            if(rel==WAR||rel==TRUCE)continue;
            double distance=Math.hypot(source.site.x()-dest.site.x(),source.site.z()-dest.site.z());
            for(int i=0;i<GOODS.length;i++){
                if((besieged && (i!=7 || carrier==null)) || i==previous||source.stock[i]<85||dest.stock[i]>=76)continue;
                int offer=exchange.localPrices(source.site,level,i,source.stock[i])[0];
                int bid=exchange.localPrices(dest.site,level,i,dest.stock[i])[1];
                if(bid<=offer)continue;
                int cost=Math.max(1,(offer+bid+10)/20);
                int qty=Math.min(Math.min(source.stock[i]-65,76-dest.stock[i]),Math.min(12,(budget-10)/cost));
                if(qty==0)continue;
                double score=(bid-offer)*qty/(1+distance/2100)*(rel==ALLY?1.45:rel==TRADE?1.3:1);
                if(war&&(i==1||i==5||i==7))score*=2;
                if(besieged)score*=4;
                if(dest.stock[i]<25)score*=2;
                if(carrier==source.flag)score*=1.5;
                if(best==null||best.score<score)best=new Freight(source,dest,i,qty,cost*qty,score);
            }
        }
        return best;
    }
    void dispatch(Freight f){
        var a=f.from;var b=f.to;
        a.stock[f.good]-=f.units;
        exchange.savePortInventory(a.site,a.stock);
        Campaign.inc(b.town,"fund",-f.silver);Campaign.inc(a.town,"fund",f.silver);
        Campaign.get(level).setDirty();
    }
    void deliver(Port dest,HarborStyle origin,int good,int qty,int silver){
        dest.stock[good]+=qty;
        exchange.savePortInventory(dest.site,dest.stock);
        if(good==7)Campaign.inc(dest.town,"grain",qty*2);
        adjust(origin,dest.flag,Math.min(8,qty+1));
        exchange.creditMonth(exchange.corpForGood(good),silver*.6,"monthVoyages");
        exchange.creditMonth(15,silver*.08,"monthVoyages");
        var g=exchange.root.getList("goods",10).getCompound(good);
        g.putDouble("supply",g.getDouble("supply")+qty*.6);
        exchange.root.putLong("monthVoyages",exchange.root.getLong("monthVoyages")+1);
        exchange.setDirty();Campaign.get(level).setDirty();
    }
    void trade(long now){
        if(ports.isEmpty())return;
        Freight largest=null;
        int start=Math.floorMod(now/6000*5,ports.size());
        for(int i=0;i<Math.min(5,ports.size());i++){
            var f=best(ports.get((start+i)%ports.size()),null,-1);
            if(f==null)continue;
            dispatch(f);deliver(f.to,f.from.flag,f.good,f.units,f.silver);
            if(largest==null||largest.silver<f.silver)largest=f;
        }
        if(largest!=null){
            var f=largest;
            String text=f.from.site.name()+" → "+f.to.site.name()+"　"+GOODS[f.good].name+" "+f.units+" 箱，结算 "+f.silver+" 银";
            exchange.root.putString("lastFreight",text);
            if(now%12000==0)exchange.pushNews(level,"商讯",text,exchange.corpForGood(f.good),.006,f.good,-.004,false);
        }
    }
    int stress(HarborStyle n){return shortage[n.ordinal()]/Math.max(1,count[n.ordinal()]);}
    void council(long now,CompoundTag since,CompoundTag truce){
        int wars=0;double danger=0;HarborStyle first=null,second=null;
        var list=Polity.NATIONS;
        var chart=WorldChart.of(level.getSeed());
        var polity=Polity.get(level);
        var cult=AbyssalCult.get(level);
        boolean abyssCrisis=cult.ritual()>=75 || cult.isBossActive();

        // 1.3.0 Anti-Hegemon Power Balance: if one mainstream nation grows dominant, threatened neighbors band together!
        HarborStyle hegemon=null;
        int totalStr=0,aliveNations=0,maxStr=0;
        for(var n:list){
            if(count[n.ordinal()]==0)continue;
            aliveNations++;
            totalStr+=strength[n.ordinal()];
            if(Polity.doctrine(n).mainstream() && count[n.ordinal()]>=5 && strength[n.ordinal()]>maxStr){
                maxStr=strength[n.ordinal()];hegemon=n;
            }
        }
        double avgStr=aliveNations==0?1:totalStr/(double)aliveNations;
        if(hegemon!=null && maxStr<=avgStr*1.45)hegemon=null;

        for(var a:list)for(var b:list){
            if(a.ordinal()>=b.ordinal() || Commonwealth.extinct(level,a) || Commonwealth.extinct(level,b))continue;
            String k=a.ordinal()+":"+b.ordinal();
            var rel=realms.relation(a,b);
            int x=a.ordinal(),y=b.ordinal();
            if(rel==ALLY)adjust(a,b,2);
            if(rel==TRADE)adjust(a,b,1);
            // Anti-hegemon solidarity among non-hegemon mainstream states
            if(hegemon!=null && a!=hegemon && b!=hegemon && permitsTreaty(a,b) && rel!=WAR){
                if(realms.factionStanding(a,hegemon)<10 && realms.factionStanding(b,hegemon)<10)adjust(a,b,5);
            }
            if(rel==WAR){
                adjust(a,b,-4);
                long age=now-since.getLong(k);
                // Abyssal Crisis emergency truce so nations can focus on the dark tide
                if(abyssCrisis && age>=6000 && permitsTreaty(a,b)){
                    realms.setRelation(level,a,b,TRUCE,"面对渊潮教团外海异变威胁，双方紧急签署停火协议",true);
                    continue;
                }
                if(age>=12000&&(strength[x]<40||strength[y]<40||stress(a)+stress(b)>100||age>=60000)){
                    var weak=Commonwealth.wear(level,a)>Commonwealth.wear(level,b)?a:b;
                    var strong=weak==a?b:a;
                    if(Polity.canConquerCities(weak) && Polity.canConquerCities(strong)
                        && Commonwealth.seat(level,weak)!=null && Commonwealth.seat(level,strong)!=null
                        && Commonwealth.wear(level,weak)>=55 && Commonwealth.wear(level,strong)+15<Commonwealth.wear(level,weak)
                        && Commonwealth.forces(level,strong).total()*5L>Commonwealth.forces(level,weak).total()*6L
                        && now>=Commonwealth.state(level,weak).getLong("accordUntil"))
                        Commonwealth.surrender(level,weak,strong,now);
                    else realms.setRelation(level,a,b,TRUCE,"战费与补给压力迫使双方撤军",true);
                    continue;
                }
                wars++;
                for(var port:ports)if(port.flag==a||port.flag==b){
                    Campaign.inc(port.town,"fund",-Math.min(15,port.town.getInt("fund")));
                    Campaign.inc(port.town,"grain",-4);
                }
                Campaign.get(level).setDirty();continue;
            }
            if(rel==TRUCE){
                if(now-truce.getLong(k)>=24000)realms.setRelation(level,a,b,PEACE,"停火期满，重新开放航线",true);
                continue;
            }
            int trust=trust(a,b);
            boolean treatyAllowed=permitsTreaty(a,b);
            if(treatyAllowed&&rel==TRADE&&trust>=40&&realms.warCount(a)==0&&realms.warCount(b)==0){
                realms.setRelation(level,a,b,ALLY,"长期互供物资，签订联合护航协议",true);continue;
            }
            if(treatyAllowed&&rel==PEACE&&trust>=15){realms.setRelation(level,a,b,TRADE,"多次跨港交割后签署通商协定",true);continue;}
            if(treatyAllowed&&rel==ALLY&&trust<5){realms.setRelation(level,a,b,TRADE,"同盟互信下降，保留商约",true);continue;}
            if(treatyAllowed&&rel==TRADE&&trust< -10){realms.setRelation(level,a,b,PEACE,"商路损失导致协定暂停",true);continue;}
            if(rel!=PEACE||count[x]==0||count[y]==0||!canDeclareWar(a)&&!canDeclareWar(b)
                ||realms.warCount(a)+realms.warCount(b)>0)continue;
            // Smarter War Economics: financially/supply exhausted states do not declare reckless wars
            HarborStyle aggressor=canDeclareWar(a)?a:b;
            var aggLedger=polity.ledger(aggressor);
            if(aggLedger.treasury<1100 || aggLedger.supplies<260)continue;
            var ca=chart.capitals.stream().filter(s->s.style()==a).findFirst().orElseThrow();
            var cb=chart.capitals.stream().filter(s->s.style()==b).findFirst().orElseThrow();
            double distance=Math.hypot(ca.x()-cb.x(),ca.z()-cb.z());
            HarborStyle defender=aggressor==a?b:a;
            int estA=polity.perceivedStrength(aggressor,defender,now);
            int estSelf=strength[aggressor.ordinal()];
            int pressure=(treatyAllowed?0:6)+(distance<2500?2:0)
                +Math.min(4,(stress(a)+stress(b))/12);
            if(pressure>=4)adjust(a,b,-pressure);
            double risk=-trust(a,b)+pressure+(estSelf>estA?6:-4);
            if(trust(a,b)<=-40&&risk>danger&&estSelf>=40&&estA>=25){
                first=aggressor;
                second=first==a?b:a;
                danger=risk;
            }
        }
        if(wars<2&&first!=null){
            realms.setRelation(level,first,second,WAR,"航道争夺和物资竞争持续，双方动员舰队",true);
            // Alliance Mutual Defense: strong allies of the defender rally to honor their pact!
            for(var ally:list){
                if(ally==first || ally==second || !canDeclareWar(ally))continue;
                if(realms.relation(ally,second)==ALLY && realms.relation(ally,first)!=ALLY
                    && realms.warCount(ally)==0 && strength[ally.ordinal()]>=50
                    && polity.ledger(ally).treasury>=1000){
                    realms.setRelation(level,ally,first,WAR,"履行与"+chart.nations.get(second).name()+"的军事同盟条约，出兵协防",true);
                    break;
                }
            }
        }
    }
}
