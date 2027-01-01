package cn.archipelago.mixin;

import java.util.HashSet;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Wakes 1.4.1 queues immutable x/z keys per water layer using add, poll and clear.
 * Preserve FIFO and first arrival. Avoid scanning every previous wake on each
 * Sable hull sweep. No Wakes classes are linked when the mod is absent.
 */
@Pseudo
@Mixin(targets="com.leclowndu93150.wakes.simulation.QueueSet", remap=false)
abstract class WakeQueueMixin extends ConcurrentLinkedQueue<Object> {
    @Unique private transient HashSet<Object> archipelago$pending;

    @Inject(method="add(Ljava/lang/Object;)Z", at=@At("HEAD"), cancellable=true, require=0)
    private void archipelago$enqueue(Object node, CallbackInfoReturnable<Boolean> result) {
        synchronized(this){
            if(archipelago$pending==null)archipelago$pending=new HashSet<>(this);
            result.setReturnValue(archipelago$pending.add(java.util.Objects.requireNonNull(node)) && super.offer(node));
        }
    }

    @Override public synchronized Object poll(){
        var node=super.poll();
        if(node!=null && archipelago$pending!=null)archipelago$pending.remove(node);
        return node;
    }

    @Override public synchronized void clear(){
        super.clear();
        if(archipelago$pending!=null)archipelago$pending.clear();
    }
}
