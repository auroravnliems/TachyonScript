package dev.tachyonscript.platform.paper.integration.packets;

import org.bukkit.entity.Player;
import org.bukkit.inventory.EquipmentSlot;

/** A player clicked a virtual entity. Delivered on the player's thread. */
public record VirtualClick(Player player, VirtualEntity entity, boolean attack, boolean sneaking, EquipmentSlot hand) {
}
