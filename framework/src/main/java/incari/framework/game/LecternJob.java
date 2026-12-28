package incari.framework.game;

/**
 * One lectern to cycle for Auto Lectern ({@link Game#cycleLectern}): the client breaks it, places
 * it back and reads the trades of the villager beside it, round after round.
 *
 * @param x the lectern's x
 * @param y the lectern's y
 * @param z the lectern's z
 * @param waitTicks how long to let the villager re-employ before reading its trades again
 */
public record LecternJob(int x, int y, int z, int waitTicks) {}
