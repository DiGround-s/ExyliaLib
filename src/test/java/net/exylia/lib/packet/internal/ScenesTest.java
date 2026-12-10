package net.exylia.lib.packet.internal;

import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertNull;

/** A viewer with no box up costs nothing: the packet is not even read (a null event would throw if it were). */
class ScenesTest {

    @Test
    void anUnsealedViewerIsNotFollowed() {
        UUID viewer = UUID.randomUUID();
        for (var type : new com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon[]{
                PacketType.Play.Server.SPAWN_ENTITY, PacketType.Play.Server.ENTITY_RELATIVE_MOVE,
                PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION, PacketType.Play.Server.ENTITY_TELEPORT,
                PacketType.Play.Server.DESTROY_ENTITIES, PacketType.Play.Server.JOIN_GAME}) {
            assertDoesNotThrow(() -> Scenes.onSend(null, type, viewer));
        }
        assertNull(Scenes.viewOf(viewer), "a view was made for a viewer with no box");
    }
}
