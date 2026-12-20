package org.cardboardpowered.impl;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CardboardModdedBlockTest {
    @org.junit.jupiter.api.BeforeAll
    static void bootstrapMinecraft() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
    }

    @Test
    void blockWithMatchingItemCanBeUsedAsRecipeChoice() {
        CardboardModdedBlock block = new CardboardModdedBlock("minecraft:stone");

        assertTrue(block.isBlock());
        assertTrue(block.isItem());
    }

    @Test
    void blockWithoutMatchingItemIsNotAnItem() {
        CardboardModdedBlock block = new CardboardModdedBlock("minecraft:water");

        assertTrue(block.isBlock());
        assertFalse(block.isItem());
    }
}
