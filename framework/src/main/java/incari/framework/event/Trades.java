package incari.framework.event;

import java.util.List;

/**
 * A villager's trades as the client sees them ({@link Events#TRADES}): what each trade sells and
 * for how much.
 *
 * @param villager an opaque id for the villager they came from
 * @param offers every trade the screen holds, in the game's order
 */
public record Trades(int villager, List<TradeOffer> offers) {

    /**
     * One trade.
     *
     * @param label what the trade sells, as the game shows it ("Mending")
     * @param id what the trade sells, by its registry name ("minecraft:mending"), empty when the
     *     registry doesn't name it
     * @param price what the trade costs, its first cost stack's size
     * @param level the enchantment's level, 0 when the trade isn't an enchanted book
     */
    public record TradeOffer(String label, String id, int price, int level) {}
}
