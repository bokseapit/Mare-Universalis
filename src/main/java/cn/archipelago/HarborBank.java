package cn.archipelago;

import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import cn.archipelago.IslandLayout.HarborStyle;
import static cn.archipelago.IslandLayout.HarborStyle.*;
import static cn.archipelago.Campaign.*;

final class HarborBank {
    static final int STOCK=14;
    static final String NAME="自由港联合银行";
    static final int TERM=10, BASE=120000;
    private static final int MAX=1_000_000_000;
    static CompoundTag ledger(ServerLevel l){
        var d=Campaign.get(l);
        var b=section(d.root,"harborBank");
        if(!b.contains("cash")){
            b.putLong("cash",BASE);
            b.putLong("day",day(l));
            d.setDirty();
        }
        return b;
    }
    static CompoundTag account(ServerLevel l,UUID id){
        return section(section(ledger(l),"accounts"),id.toString());
    }
    static int creditLimit(CompoundTag h){
        return 500+Math.clamp(h.getInt("rep"),0,500)*10;
    }
    private static void cash(CompoundTag b,long change){
        b.putLong("cash",b.getLong("cash")+change);
    }
    private static long available(CompoundTag b){
        return Math.max(0,b.getLong("cash")-b.getLong("deposits")-5000);
    }
    private static void savings(CompoundTag b,CompoundTag a,int delta){
        a.putInt("savings",a.getInt("savings")+delta);
        b.putLong("deposits",b.getLong("deposits")+delta);
    }
    private static void paid(ServerLevel l,CompoundTag b,CompoundTag a,int amount,int fromSavings){
        if(amount<=0)return;
        int interest=Math.min(a.getInt("interest"),amount);
        a.putInt("interest",a.getInt("interest")-interest);
        a.putInt("principal",a.getInt("principal")-amount+interest);
        // Only the purse portion adds fresh cash to the bank vault; savings were already inside b.cash!
        int freshCash=Math.max(0,amount-Math.max(0,fromSavings));
        if(freshCash>0)cash(b,freshCash);
        if(interest>0){
            Exchange.get(l).creditMonth(STOCK,interest,null);
            b.putLong("netInterest",b.getLong("netInterest")+interest);
            b.putLong("interestEarned",b.getLong("interestEarned")+interest);
        }
        if(debt(a)==0){a.remove("due");a.remove("fraction");}
    }
    static int debt(CompoundTag a){return a.getInt("principal")+a.getInt("interest");}
    private static void accrue(CompoundTag a,int rate){
        int units=a.getInt("fraction")+a.getInt("principal")*rate;
        a.putInt("interest",Math.min(2*a.getInt("principal"),a.getInt("interest")+units/1000));
        a.putInt("fraction",units%1000);
    }
    static void settle(ServerLevel l){
        var b=ledger(l);
        long today=day(l);
        if(b.getLong("day")>=today)return;
        var data=Campaign.get(l);
        var accounts=section(b,"accounts");
        var pol=Polity.get(l);
        var exchange=Exchange.get(l);
        double fees=exchange.root.getDouble("bankFees");
        if(fees>=1){
            long revenue=(long)fees;
            exchange.root.putDouble("bankFees",fees-revenue);exchange.setDirty();
            int share=(int)Math.min(500_000-pol.ledger(NEUTRAL).treasury,revenue/5);
            pol.ledger(NEUTRAL).change(share,0,0,0);
            cash(b,revenue-share);
        }
        for(long date=b.getLong("day")+1;date<=today;date++){
            for(String key:accounts.getAllKeys()){
                var a=accounts.getCompound(key);
                int balance=a.getInt("savings");
                int units=balance+a.getInt("yieldFraction");
                int payout=(int)Math.min(Math.min(MAX-balance,units/1000),available(b));
                a.putInt("yieldFraction",units%1000);
                if(payout>0){
                    savings(b,a,payout);
                    b.putLong("netInterest",b.getLong("netInterest")-payout);
                    Exchange.get(l).creditMonth(STOCK,-payout,null);
                }
                if(debt(a)==0)continue;
                long due=a.getLong("due");
                accrue(a,date>due?20:10);
                if(date<due)continue;
                var id=UUID.fromString(key);
                var h=data.hero(id);
                int fromBank=Math.min(debt(a),a.getInt("savings"));
                savings(b,a,-fromBank);
                int fromPurse=Math.min(debt(a)-fromBank,Math.max(0,h.getInt("silver")));
                inc(h,"silver",-fromPurse);
                paid(l,b,a,fromBank+fromPurse,fromBank);
                if(date==due || debt(a)==0)Exchange.get(l).notifyPlayer(l,id,
                    "银行到期扣款 "+(fromBank+fromPurse)+" 银，"+(debt(a)==0?"本息已结清。":"仍欠 "+debt(a)+" 银，逾期利率生效。"));
            }
            for(var n:Polity.NATIONS){
                var a=b.getCompound("state_"+n.getSerializedName());
                if(n==CORSAIR || debt(a)==0)continue;
                var state=pol.ledger(n);
                accrue(a,5);
                int pay=Math.min(debt(a),Math.max(0,state.treasury-850)/(date>=a.getLong("due")?2:5));
                state.change(-pay,0,0,0);
                paid(l,b,a,pay,0);
            }
            b.putLong("day",date);
        }
        data.setDirty();pol.setDirty();
    }

    // Credit is booked before the council buys a hull or mobilizes recruits.
    static int nationalLoan(ServerLevel l,HarborStyle n,Polity.Ledger state,boolean war,WorldChart.Site port){
        if(n==CORSAIR || n==WILD || n==NEUTRAL || port==null || state.treasury>=1250 || state.supplies<220)return 0;
        var owner=Realms.get(l).owner(WorldChart.of(l.getSeed()),port);
        if(owner==null || owner.flag()!=n)return 0;
        var b=ledger(l);
        var a=section(b,"state_"+n.getSerializedName());
        if(debt(a)>0 || day(l)<a.getLong("next"))return 0;
        int amount=(war?1850:1450)-state.treasury;
        if(available(b)<amount)return 0;
        if(!war && ShipConstruction.queueOrder(l,n,port,"",Armada.ShipClass.SMALL)<0)return 0;
        cash(b,-amount);
        a.putInt("principal",amount);a.putLong("due",day(l)+15);a.putLong("next",day(l)+5);
        state.change(amount,0,0,0);
        if(!war)state.change(-380,-82,0,0);
        Polity.get(l).setDirty();Campaign.get(l).setDirty();
        Exchange.get(l).pushNews(l,"信贷",NAME+"向"+WorldChart.of(l.getSeed()).nations.get(n).name()
            +"发放 "+amount+" 银"+(war?"战时军需贷款":"船坞建设贷款")+"，期限 15 日。",STOCK,.004,-1,0,false);
        return amount;
    }

    static boolean service(WorldChart.Site site){
        return site!=null && !site.resource() && !site.frontier() && site.style()!=CORSAIR && site.style()!=WILD;
    }
    static WorldChart.Site branch(ServerPlayer p){
        var l=p.serverLevel();
        if(!p.isAlive() || p.isSpectator() || RealEstate.isJailed(l,p.getUUID())
            || !(l.getChunkSource().getGenerator() instanceof IslandGenerator) || p.getY()<62 || p.getY()>100)return null;
        var chart=WorldChart.of(l.getSeed());
        var site=chart.nearestPort(p.getX(),p.getZ(),155);
        if(!service(site))return null;
        var owner=Realms.get(l).owner(chart,site);
        if(owner!=null && owner.flag()==CORSAIR)return null;
        double x=p.getX()-site.dockX(),z=p.getZ()-site.landing();
        if(Math.hypot(x,z)<=38)return site;
        var desk=BankHall.desk(site,l.getSeed());
        return desk!=null && desk.closerToCenterThan(p.position(),site.capital() && site.style()==NEUTRAL?32:14)?site:null;
    }
    static void interact(PlayerInteractEvent.RightClickBlock event){
        if(!(event.getEntity() instanceof ServerPlayer p) || event.getHand()!=InteractionHand.MAIN_HAND
            || !p.serverLevel().getBlockState(event.getPos()).is(Blocks.LODESTONE))return;
        var site=branch(p);
        if(site==null || !event.getPos().equals(BankHall.desk(site,p.serverLevel().getSeed())))return;
        event.setCanceled(true);event.setCancellationResult(InteractionResult.SUCCESS);
        route(p,new String[]{"bank","open"});
    }
    static int route(ServerPlayer p,String[] args){
        var site=branch(p);
        if(site==null){msg(p,"请到非海盗港口的码头或银行柜台办理。");return 0;}
        var l=p.serverLevel();settle(l);
        var d=Campaign.get(l);var h=d.hero(p.getUUID());var b=ledger(l);var a=account(l,p.getUUID());
        if(args.length<2)return 0;
        if(!args[1].equals("open")){
            if(args.length!=3)return 0;
            int amount=switch(args[2]){case "100"->100;case "500"->500;case "1000"->1000;case "all"->MAX;default->0;};
            if(amount<=0)return 0;
            if(!transfer(l,h,a,args[1],amount)){
                msg(p,"余额或额度不足，或已有未还贷款。");return 0;
            }
        }
        d.setDirty();
        int due=debt(a);
        boolean mktOpen=Exchange.get(l).isMarketOpen(l);
        var view=new Bulletin(NAME+" · "+site.name(),"随身 "+h.getInt("silver")+"银 · 存款 "+a.getInt("savings")+"银 · 待还 "+due+"银");
        Campaign.attachPage(view,p,2,"estate open");
        String[] labels={"存入","取出","借款","还款"},verbs={"deposit","withdraw","borrow","repay"};
        for(int i=0;i<4;i++){
            if(i==2 && due>0 || i==3 && due==0)continue;
            for(String value:new String[]{"100","500","all"})
                view.addRow(labels[i]+(value.equals("all")?(i==2?"全部额度":"全部"):value+" 银"),"","bank "+verbs[i]+" "+value,0xff70e2cc,-1,"",true);
        }
        view.add(due==0?"个人信用额度 "+creditLimit(h)+" 银":"本金 "+a.getInt("principal")+" 银 · 利息 "+a.getInt("interest")+" 银",
            due==0?"借款期 10 日，日息 1%。":"距到期 "+Math.max(0,a.getLong("due")-day(l))+" 日 · 逾期日息 2%。","");
        view.add("证券交易所",mktOpen?"股票和期货开市中":"股票和期货休市中","mkt open stocks bank");
        view.add("银行经营 · 贷款与储备（股票代码 ZY01）","累计利息收入 "+b.getLong("interestEarned")+" 银 · 可贷资金 "+available(b)+" 银","");
        for(var n:Polity.NATIONS){
            var loan=b.getCompound("state_"+n.getSerializedName());
            if(debt(loan)>0)view.add(WorldChart.of(l.getSeed()).nations.get(n).name()+" · 国家贷款","本息余额 "+debt(loan)+" 银","");
        }
        view.open(p);return 1;
    }

    static boolean transfer(ServerLevel l,CompoundTag h,CompoundTag a,String verb,int amount){
        if(amount<=0)return false;
        var b=ledger(l);
        int purse=h.getInt("silver"),balance=a.getInt("savings");
        switch(verb){
            case "deposit" -> {
                if(amount==MAX)amount=purse;
                if(amount<=0 || amount>purse || amount>MAX-balance)return false;
                savings(b,a,amount);cash(b,amount);inc(h,"silver",-amount);
            }
            case "withdraw" -> {
                if(amount==MAX)amount=balance;
                if(amount<=0 || amount>balance || amount>Integer.MAX_VALUE-purse)return false;
                savings(b,a,-amount);cash(b,-amount);inc(h,"silver",amount);
            }
            case "borrow" -> {
                if(amount==MAX)amount=creditLimit(h);
                if(debt(a)>0 || amount>creditLimit(h) || amount>available(b) || amount>Integer.MAX_VALUE-purse)return false;
                a.putInt("principal",amount);a.putLong("due",day(l)+TERM);
                cash(b,-amount);inc(h,"silver",amount);
            }
            case "repay" -> {
                amount=Math.min(amount,debt(a));
                if(amount<=0 || amount>(long)balance+purse)return false;
                int saved=Math.min(balance,amount);
                savings(b,a,-saved);inc(h,"silver",saved-amount);paid(l,b,a,amount,saved);
            }
            default -> {return false;}
        }
        Campaign.get(l).setDirty();return true;
    }

}
