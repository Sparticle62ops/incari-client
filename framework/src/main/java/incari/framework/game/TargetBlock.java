package incari.framework.game;

/**
 * The block under the player's crosshair ({@link Game#targetBlock}).
 *
 * @param x the block's x
 * @param y the block's y
 * @param z the block's z
 * @param lectern whether the block is a lectern
 */
public record TargetBlock(int x, int y, int z, boolean lectern) {}
