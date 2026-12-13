package org.cardboardpowered.mixin.server.network;

import com.destroystokyo.paper.profile.CraftPlayerProfile;
import com.mojang.authlib.GameProfile;
import io.papermc.paper.adventure.PaperAdventure;
import io.papermc.paper.connection.PaperPlayerLoginConnection;
import io.papermc.paper.profile.MutablePropertyMap;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketAddress;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.login.ServerboundHelloPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import net.minecraft.server.players.NameAndId;
import net.minecraft.server.players.PlayerList;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerPreLoginEvent;
import org.cardboardpowered.bridge.network.ConnectionBridge;
import org.cardboardpowered.bridge.server.network.ServerLoginPacketListenerImplBridge;
import org.cardboardpowered.bridge.server.players.PlayerListBridge;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@SuppressWarnings("deprecation")
@Mixin(value = ServerLoginPacketListenerImpl.class, priority = 999)
public abstract class ServerLoginPacketListenerImplMixin implements ServerLoginPacketListenerImplBridge {
    @Shadow abstract void startClientVerification(GameProfile profile);
    @Shadow @Final private MinecraftServer server;
    @Shadow @Final private Connection connection;
    @Shadow @Final private boolean transferred;
    @Shadow private String requestedUsername;
    @Shadow private GameProfile authenticatedProfile;
    @Shadow public abstract void disconnect(Component reason);

    @Unique private UUID cardboard$uuid;
    @Unique private String cardboard$hostname = "";
    @Unique private PaperPlayerLoginConnection cardboard$login;
    @Unique private boolean cardboard$started;
    @Unique private boolean cardboard$approved;

    @Override public Connection cb_get_connection() { return this.connection; }
    @Override public UUID cardboard$requestedUuid() { return this.cardboard$uuid; }
    @Override public String cardboard$profileName() { return this.requestedUsername; }
    @Override public boolean cardboard$transferred() { return this.transferred; }
    @Override public String getHostname() { return this.cardboard$hostname; }
    @Override public void setHostname(String hostname) { this.cardboard$hostname = hostname; }

    @Inject(method = "handleHello", at = @At("HEAD"))
    private void cardboard$rememberRequest(ServerboundHelloPacket packet, CallbackInfo ci) {
        this.cardboard$uuid = packet.profileId();
    }

    // Only the offline path uses legacy forwarding. Never replace a signed-in
    // profile, or the owner of the integrated server, with handshake values.
    @Redirect(method = "handleHello", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/network/ServerLoginPacketListenerImpl;startClientVerification(Lcom/mojang/authlib/GameProfile;)V"))
    private void cardboard$startVerification(ServerLoginPacketListenerImpl listener, GameProfile profile) {
        var owner = this.server.getSingleplayerProfile();
        boolean offline = !this.server.usesAuthentication() && (owner == null || !owner.id().equals(profile.id()));
        this.startClientVerification(offline ? cardboard$offlineProfile(profile) : profile);
    }

    @Unique
    private GameProfile cardboard$offlineProfile(GameProfile profile) {
        var bridge = (ConnectionBridge) this.connection;
        if (!org.spigotmc.SpigotConfig.bungee || this.connection.isMemoryConnection()
                || bridge.getSpoofedUUID() == null) return profile;
        var properties = new MutablePropertyMap();
        if (bridge.getSpoofedProfile() != null) {
            for (var property : bridge.getSpoofedProfile()) properties.put(property.name(), property);
        }
        return new GameProfile(bridge.getSpoofedUUID(), profile.name(), properties);
    }

    // Fabric calls this method once login queries have completed. Stay in
    // VERIFYING until the server thread has applied the result. Vanilla owns
    // the key exchange, option acknowledgements, timeout and duplicate login.
    @Inject(method = "verifyLoginAndFinishConnectionSetup", at = @At("HEAD"), cancellable = true)
    private void cardboard$preLogin(GameProfile profile, CallbackInfo ci) {
        if (this.cardboard$approved) return;
        ci.cancel();
        if (this.cardboard$started || !this.connection.isConnected()) return;
        this.cardboard$started = true;
        this.cardboard$login = new PaperPlayerLoginConnection((ServerLoginPacketListenerImpl) (Object) this);
        SocketAddress remote = this.connection.getRemoteAddress();
        InetAddress address = remote instanceof InetSocketAddress inet ? inet.getAddress() : InetAddress.getLoopbackAddress();
        SocketAddress raw = ((ConnectionBridge) this.connection).getRawAddress();
        CompletableFuture.supplyAsync(() -> {
            var event = new AsyncPlayerPreLoginEvent(profile.name(), address, raw, profile.id(), this.transferred,
                    CraftPlayerProfile.asBukkitCopy(profile), this.cardboard$hostname, this.cardboard$login);
            CraftServer.INSTANCE.getPluginManager().callEvent(event);
            return event;
        }, task -> Thread.ofVirtual().name("Cardboard pre-login").start(task))
        .thenAcceptAsync(event -> {
            if (!this.connection.isConnected() || this.connection.getPacketListener() != (Object) this) return;
            var updated = CraftPlayerProfile.asAuthlibCopy(event.getPlayerProfile());
            var result = event.getResult();
            var message = event.kickMessage();
            if (PlayerPreLoginEvent.getHandlerList().getRegisteredListeners().length != 0) {
                var sync = new PlayerPreLoginEvent(updated.name(), address, updated.id());
                if (result != PlayerPreLoginEvent.Result.ALLOWED) sync.disallow(result, message);
                CraftServer.INSTANCE.getPluginManager().callEvent(sync);
                result = sync.getResult();
                message = sync.kickMessage();
            }
            if (result != PlayerPreLoginEvent.Result.ALLOWED) {
                this.disconnect(PaperAdventure.asVanilla(message));
                return;
            }
            if (this.connection.isConnected()) {
                this.authenticatedProfile = updated;
                this.cardboard$approved = true;
            }
        }, this.server).exceptionallyAsync(failure -> {
            CraftServer.INSTANCE.getLogger().log(java.util.logging.Level.WARNING, "Pre-login failed for " + profile.name(), failure);
            if (this.connection.isConnected()) this.disconnect(Component.literal("Failed to verify username!"));
            return null;
        }, this.server);
    }

    @Redirect(method = "verifyLoginAndFinishConnectionSetup", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/server/players/PlayerList;canPlayerLogin(Ljava/net/SocketAddress;Lnet/minecraft/server/players/NameAndId;)Lnet/minecraft/network/chat/Component;"))
    private Component cardboard$validate(PlayerList players, SocketAddress address, NameAndId identity, GameProfile profile) {
        return CraftEventFactory.handleLoginResult(((PlayerListBridge) players).cardboard$canPlayerLogin(address, identity),
                this.cardboard$login, this.connection, profile, this.server, true);
    }

    @Inject(method = "handleLoginAcknowledgement", at = @At("HEAD"))
    private void cardboard$configurationThread(net.minecraft.network.protocol.login.ServerboundLoginAcknowledgedPacket packet, CallbackInfo ci) {
        net.minecraft.network.protocol.PacketUtils.ensureRunningOnSameThread(packet,
                (ServerLoginPacketListenerImpl) (Object) this, this.server.packetProcessor());
    }
}
