package dev.tachyonscript.platform.paper.integration.packets;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The fallback table matches Minecraft 1.21.x; on a real server the indices are read (see the live probe). */
class MetadataIndexTest {

    @Test
    void withoutServerClassesEveryIndexIsTheMinecraft121Value() {
        MetadataIndex index = MetadataIndex.using(new ClassLoader(null) { });
        assertEquals(0, index.calibratedCount());
        assertEquals(31, index.size());
        assertEquals(0, index.flags);
        assertEquals(2, index.customName);
        assertEquals(3, index.customNameVisible);
        assertEquals(5, index.noGravity);
        assertEquals(10, index.teleportDuration);
        assertEquals(12, index.scale);
        assertEquals(15, index.billboard);
        assertEquals(22, index.glowColor);
        assertEquals(23, index.text);
        assertEquals(27, index.textStyle);
        assertEquals(23, index.item);
        assertEquals(24, index.itemTransform);
        assertEquals(23, index.blockState);
        assertEquals(8, index.interactionWidth);
        assertEquals(10, index.interactionResponse);
    }
}
