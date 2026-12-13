package org.bukkit.craftbukkit.inventory;

import net.minecraft.world.Container;
import org.bukkit.block.Jukebox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.JukeboxInventory;
import org.cardboardpowered.bridge.world.ContainerBridge;

public class CraftInventoryJukebox extends CraftInventory implements JukeboxInventory {

    private final Jukebox snapshot;

    public CraftInventoryJukebox(Container inventory) {
        this(inventory, null);
    }

    public CraftInventoryJukebox(Container inventory, Jukebox snapshot) {
        super(inventory);
        this.snapshot = snapshot;
    }

    @Override
    public void setItem(int slot, ItemStack item) {
        if (this.snapshot != null && slot == 0) {
            // A detached block entity has no level. Stage both the song and HAS_RECORD
            // on its Bukkit state, and leave playback to the real block after update().
            this.snapshot.setRecord(item);
        } else {
            super.setItem(slot, item);
        }
    }

    @Override
    public void setRecord(ItemStack item) {
        this.setItem(0, item);
    }

    @Override
    public ItemStack getRecord() {
        return this.getItem(0);
    }

    @Override
    public Jukebox getHolder() {
        return this.snapshot != null ? this.snapshot : (Jukebox) ((ContainerBridge) this.inventory).getOwner();
    }
}
