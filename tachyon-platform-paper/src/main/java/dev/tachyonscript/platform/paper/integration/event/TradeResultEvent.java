package dev.tachyonscript.platform.paper.integration.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;

/** The result slot of a trading window changed (Minecraft 26.4 and newer). */
public final class TradeResultEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final MerchantRecipe trade;
    private final ItemStack result;

    public TradeResultEvent(Player player, MerchantRecipe trade, ItemStack result) {
        super(player);
        this.trade = trade;
        this.result = result;
    }

    /** The offer, or null if the items match none. */
    public MerchantRecipe trade() {
        return trade;
    }

    public ItemStack result() {
        return result;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }
}
