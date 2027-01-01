package cn.archipelago;

import java.util.*;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import com.mojang.brigadier.arguments.StringArgumentType;
import static net.minecraft.commands.Commands.*;

record Bulletin(CompoundTag data) implements CustomPacketPayload {
    static final Type<Bulletin> ID=new Type<>(ResourceLocation.fromNamespaceAndPath("archipelago","notice"));
    static final StreamCodec<RegistryFriendlyByteBuf,Bulletin> CODEC=StreamCodec.of(
        (b,p)->b.writeNbt(p.data),b->new Bulletin(b.readNbt()));
    static java.util.function.Consumer<CompoundTag> receive=t->{};
    @Override public Type<Bulletin> type(){return ID;}
    static void register(RegisterPayloadHandlersEvent e){
        e.registrar("060").playToClient(ID,CODEC,(msg,ctx)->receive.accept(msg.data));
    }
    static void commands(RegisterCommandsEvent e){
        e.getDispatcher().register(literal("crew").executes(c->Campaign.action(c.getSource().getPlayerOrException(),"party"))
            .then(argument("action",StringArgumentType.greedyString()).executes(c->Campaign.action(
                c.getSource().getPlayerOrException(),StringArgumentType.getString(c,"action")))));
    }
    Bulletin(String title,String summary){
        this(new CompoundTag());data.putString("title",title);data.putString("summary",summary);
        data.put("rows",new ListTag());
    }
    Bulletin add(String label,String detail,String cmd){
        var row=new CompoundTag();row.putString("label",label);row.putString("detail",detail);row.putString("cmd",cmd);
        data.getList("rows",10).add(row);return this;
    }
    Bulletin addRow(String label,String detail,String cmd,int accent,int barPct,String badge,boolean compactCard){
        var row=new CompoundTag();
        row.putString("label",label);row.putString("detail",detail);row.putString("cmd",cmd);
        if(accent!=0)row.putInt("accent",accent);
        if(barPct>=0)row.putInt("bar",Math.clamp(barPct,0,100));
        if(badge!=null && !badge.isEmpty())row.putString("badge",badge);
        if(compactCard)row.putBoolean("card",true);
        data.getList("rows",10).add(row);return this;
    }
    void open(ServerPlayer p){PacketDistributor.sendToPlayer(p,new Bulletin(data.copy()));}
}
