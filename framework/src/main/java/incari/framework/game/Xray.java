package incari.framework.game;

/**
 * What the client draws the world see-through to ({@link Game#overrideXray}), on this client only:
 * the picked blocks stay drawn and everything else goes unmeshed, so they show through. What's
 * hidden is still there, to mine and collide with. Server-side nothing changes.
 *
 * @param ores vanilla's ores, coal through ancient debris
 * @param lava lava
 * @param chests chests, trapped and ender chests, barrels and shulker boxes
 * @param spawners monster spawners
 */
public record Xray(boolean ores, boolean lava, boolean chests, boolean spawners) {

    /** Whether the choice hides anything at all: nothing picked means no filter. */
    public boolean anything() {
        return ores || lava || chests || spawners;
    }
}
