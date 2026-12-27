package org.cardboardpowered.ci;

import com.comphenix.protocol.PacketType;
import com.comphenix.protocol.ProtocolLibrary;
import dev.jorel.commandapi.CommandAPICommand;
import dev.jorel.commandapi.arguments.StringArgument;
import dev.jorel.commandapi.executors.CommandExecutor;
import org.bukkit.plugin.java.JavaPlugin;

/** Exercise both libraries against the server's live registries. */
public final class CommandAPIProbe extends JavaPlugin {
    @Override
    public void onEnable() {
        new CommandAPICommand("cardboardcommandapitest")
            .withArguments(new StringArgument("value"))
            .executes((CommandExecutor) (sender, args) -> {
                var type = PacketType.Play.Server.KEEP_ALIVE;
                var packet = ProtocolLibrary.getProtocolManager().createPacket(type);
                long id = 0x1020304050607080L;
                packet.getLongs().write(0, id);
                if (!type.equals(packet.getType()) || packet.getLongs().read(0) != id
                        || !packet.getHandle().getClass().getSimpleName().equals("ClientboundKeepAlivePacket")) {
                    throw new AssertionError("ProtocolLib resolved the wrong keep-alive packet or field");
                }
                // This is a private packet instance, never put it on a live connection.
                sender.sendMessage("PROTOCOLLIB_KEEPALIVE_PASS");
                sender.sendMessage("COMMANDAPI_PROBE_OK:" + args.get("value"));
            })
            .register();
    }
}
