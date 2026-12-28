package incari.features.autolectern;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.event.Events;
import incari.framework.event.LeaveListener;
import incari.framework.event.Trades;
import incari.framework.game.LecternJob;
import incari.framework.game.TargetBlock;
import incari.framework.setting.ChoiceSetting;
import incari.framework.setting.IntSetting;

import java.util.Locale;

/**
 * Auto Lectern: cycles a librarian's trades until it offers the book the player wants. Turned on
 * while looking at a lectern, the client breaks it, places it back from the player's main hand and
 * reads the villager's trades round after round: each re-employ rerolls the books. When a trade
 * inside the price and level bounds shows up, the cycle stops and the game says so. The client
 * works alone: only the game's own digging, placing and trading.
 */
public final class AutoLecternModule extends Module {

    /** The books to cycle for, as the game names them; the first entry matches every book. */
    public enum Book {
        ANY("Any"),
        MENDING("Mending"),
        FORTUNE("Fortune"),
        SILK_TOUCH("Silk Touch"),
        EFFICIENCY("Efficiency"),
        UNBREAKING("Unbreaking"),
        PROTECTION("Protection"),
        SHARPNESS("Sharpness"),
        SMITE("Smite"),
        BANE_OF_ARTHROPODS("Bane of Arthropods"),
        FIRE_ASPECT("Fire Aspect"),
        KNOCKBACK("Knockback"),
        LOOTING("Looting"),
        SWEEPING_EDGE("Sweeping Edge"),
        POWER("Power"),
        PUNCH("Punch"),
        FLAME("Flame"),
        INFINITY("Infinity"),
        FEATHER_FALLING("Feather Falling"),
        DEPTH_STRIDER("Depth Strider"),
        THORNS("Thorns"),
        RESPIRATION("Respiration"),
        AQUA_AFFINITY("Aqua Affinity"),
        SOUL_SPEED("Soul Speed"),
        FROST_WALKER("Frost Walker"),
        QUICK_CHARGE("Quick Charge"),
        MULTISHOT("Multishot"),
        PIERCING("Piercing"),
        RIPTIDE("Riptide"),
        LOYALTY("Loyalty"),
        IMPALING("Impaling"),
        CHANNELING("Channeling"),
        DENSITY("Density"),
        BREACH("Breach"),
        WIND_BURST("Wind Burst");

        private final String label;

        Book(String label) {
            this.label = label;
        }

        /** What the settings screen calls it. */
        public String label() {
            return label;
        }
    }

    final ChoiceSetting<Book> book = settings()
            .choice("book", "Book wanted", Book.values(), Book.ANY, Book::label)
            .describedAs("The enchanted book to cycle for. Any matches every book.");
    final IntSetting level = settings()
            .integer("level", "Level, 0 is any", 0, 5, 0)
            .describedAs("The enchantment's level to stop at. 0 takes any level.");
    final IntSetting price = settings()
            .integer("price", "Max emeralds", 1, 64, 40)
            .describedAs("The trade must cost at most this many emeralds.");
    final IntSetting wait = settings()
            .integer("wait", "Ticks between rounds", 20, 600, 100)
            .describedAs("How long the villager gets to re-employ between rounds: too short and the trades don't reroll. Read again after the cycle starts.");

    /** Auto Lectern, off until the player turns it on. */
    public AutoLecternModule() {
        super("autolectern", "Auto Lectern", "Cycles a librarian's trades until it offers the book you want.", Category.UTILITY);
        on(Events.TRADES, this::onTrades);
        on(Events.LEAVE, this::left);
    }

    @Override
    protected void onEnable() {
        TargetBlock target = system().game().targetBlock();
        if (target == null || !target.lectern()) {
            system().game().showMessage("Auto Lectern", "Look at the lectern to cycle, then turn it on.");
            return;
        }
        LecternJob job = new LecternJob(target.x(), target.y(), target.z(), wait.get());
        system().game().cycleLectern(job);
        system().game().showMessage("Auto Lectern", "Cycling until " + book.get().label() + " shows up.");
    }

    @Override
    protected void onDisable() {
        system().game().cycleLectern(null);
    }

    private void onTrades(Trades trades) {
        Book want = book.get();
        String wantLabel = want.label().toLowerCase(Locale.ROOT);
        int wantedLevel = level.get();
        int maxPrice = price.get();
        for (Trades.TradeOffer offer : trades.offers()) {
            String label = offer.label().toLowerCase(Locale.ROOT);
            String id = offer.id().toLowerCase(Locale.ROOT);
            boolean named = want == Book.ANY || label.contains(wantLabel) || id.contains(wantLabel);
            boolean levelled = wantedLevel == 0 || offer.level() == wantedLevel;
            if (named && levelled && offer.price() <= maxPrice) {
                stop(offer.label() + " for " + offer.price() + " emeralds: found.");
                return;
            }
        }
    }

    private void left() {
        system().game().cycleLectern(null);
    }

    /** Stops the cycle and says why. */
    private void stop(String message) {
        system().game().cycleLectern(null);
        system().game().showMessage("Auto Lectern", message);
    }
}
