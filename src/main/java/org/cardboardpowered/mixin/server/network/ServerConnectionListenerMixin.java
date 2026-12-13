package org.cardboardpowered.mixin.server.network;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import java.net.InetAddress;
import java.util.List;
import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerConnectionListener;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import org.cardboardpowered.bridge.network.ConnectionBridge;
import org.cardboardpowered.bridge.server.network.ServerConnectionListenerBridge;

import io.netty.channel.ChannelFuture;

@Mixin(ServerConnectionListener.class)
public class ServerConnectionListenerMixin implements ServerConnectionListenerBridge {

    @Shadow @Final private MinecraftServer server;

    // The channel may close inside Connection.tick(), which runs the disconnect
    // callback immediately. The next listener tick must still remove the entry,
    // but only owns the callback if it has not already run.
    @WrapWithCondition(method = "tick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/Connection;handleDisconnection()V"))
    private boolean cardboard$finishDisconnectOnce(Connection connection) {
        return !((ConnectionBridge) connection).cardboard$hasHandledDisconnection();
    }

    @Inject(method = "tick", at = @At("HEAD"))
    private void cardboard$configurationCallbacks(CallbackInfo ci) {
        // Network ticks also run while the first integrated owner is configuring,
        // before world ticks and Bukkit's main scheduler have started.
        int tick = this.server.getTickCount();
        io.papermc.paper.adventure.providers.ClickCallbackProviderImpl.ADVENTURE_CLICK_MANAGER.handleQueue(tick);
        io.papermc.paper.adventure.providers.ClickCallbackProviderImpl.DIALOG_CLICK_MANAGER.handleQueue(tick);
    }

    @Shadow
    @Final
    public List<ChannelFuture> channels;

    @Unique
    private boolean cardboard$acceptingConnections;

    @Override
    public void acceptConnections() {
        synchronized (channels) {
            cardboard$acceptingConnections = true;
            for (ChannelFuture future : channels)
                future.channel().config().setAutoRead(true);
        }
    }

    @Inject(at = @At("TAIL"), method = "startTcpServerListener")
    public void cardboard$applyAcceptingState(InetAddress ina, int i, CallbackInfo ci) {
        synchronized (channels) {
            for (ChannelFuture future : channels)
                // Dedicated listeners bind before plugins finish loading; LAN listeners bind afterwards.
                future.channel().config().setAutoRead(cardboard$acceptingConnections);
        }
    }

}
