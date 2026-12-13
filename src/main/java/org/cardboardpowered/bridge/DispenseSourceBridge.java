package org.cardboardpowered.bridge;

import org.bukkit.util.Vector;

/** State belongs to one activation, including any fallback in that activation. */
public interface DispenseSourceBridge {
    void cardboard$setVelocity(Vector override);
    Vector cardboard$velocity();
}
