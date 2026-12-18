package incari.features.damageindicator;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.event.Events;
import incari.framework.game.PlayerView;
import incari.framework.hud.Anchor;
import incari.framework.hud.HudCanvas;
import incari.framework.hud.HudElement;
import incari.framework.hud.Shape;
import incari.framework.setting.ColorSetting;
import incari.framework.setting.FloatSetting;
import org.jspecify.annotations.Nullable;

/**
 * Damage Indicator: a small arrow around the middle of the screen pointing where the last hit came
 * from, gone again when its time is up. It turns with the player, so it's drawn every frame, not
 * with the HUD's cached draws.
 *
 * <p>A hit counts when the game's hurt flash starts, or, while one is still on, when the attacker
 * the game remembers has moved somewhere else. A hit the game names no attacker for isn't shown:
 * pointing the wrong way would be worse than none.
 */
public final class DamageIndicator extends Module {

    /** How long a hit stays on screen, in seconds. */
    final FloatSetting duration = settings()
            .decimal("duration", "Show for", 0.5F, 4.0F, 0.25F, 2.0F)
            .formattedAs(seconds -> seconds + "s")
            .describedAs("How long the arrow stays after a hit.");

    /** How far from the middle of the screen the arrow sits, in GUI units. */
    final FloatSetting distance = settings()
            .decimal("distance", "Distance", 12.0F, 40.0F, 1.0F, 22.0F)
            .formattedAs(units -> Math.round(units) + " units")
            .describedAs("How far from the crosshair the arrow sits.");

    /** The arrow's color; it fades out over the last of its time. */
    final ColorSetting color = settings().color("color", "Color", 0xFF6B6B).describedAs("The arrow's color.");

    /** The hit: where the attacker stood when it landed, in the world, and when it did. */
    private record Hit(double x, double z, long atMillis) {}

    private @Nullable Hit hit;

    /** The hurt flash's ticks as the last tick saw them, to see a new one begin. */
    private int prevHurt;

    /** Damage Indicator, off until the player turns it on. */
    public DamageIndicator() {
        super(
                "damageindicator",
                "Damage Indicator",
                "Points where the last hit on you came from.",
                Category.COMBAT);
        hud(new Arrow());
        on(Events.TICK, this::tick);
    }

    /** The bearing to the attacker, degrees clockwise from north. */
    static double bearingTo(PlayerView player, PlayerView.HurtSource attacker) {
        double dx = attacker.x() - player.x();
        double dz = attacker.z() - player.z();
        return Math.toDegrees(Math.atan2(dx, -dz));
    }

    /** A bearing minus another, folded into -180 to 180. */
    static double turn(double bearing, float heading) {
        double turn = bearing - heading;
        while (turn > 180) {
            turn -= 360;
        }
        while (turn < -180) {
            turn += 360;
        }
        return turn;
    }

    /** How much of the arrow's color is left {@code ageMillis} after a hit that lasts {@code durationMillis}. */
    static int fade(int rgb, long ageMillis, long durationMillis) {
        long alpha = 255 - 255 * ageMillis / durationMillis;
        alpha = Math.max(0, Math.min(255, alpha));
        return (rgb & 0xFFFFFF) | ((int) alpha << 24);
    }

    private void tick() {
        PlayerView player = system().game().player();
        if (player == null) {
            hit = null;
            prevHurt = 0;
            return;
        }
        int hurt = player.hurtTicks();
        if (hurt == 0) {
            // The hurt flash is over; the arrow goes with it, and the next hit starts fresh.
            hit = null;
            prevHurt = 0;
            return;
        }
        PlayerView.@Nullable HurtSource attacker = player.lastHurtBy();
        if (attacker != null) {
            boolean fresh = hit == null || prevHurt == 0 || moved(hit, attacker);
            if (fresh) {
                hit = new Hit(attacker.x(), attacker.z(), system().game().millis());
            }
        }
        prevHurt = hurt;
    }

    /** Whether {@code attacker} stands somewhere else than {@code hit} remembered: a hit again. */
    private static boolean moved(Hit hit, PlayerView.HurtSource attacker) {
        double dx = attacker.x() - hit.x();
        double dz = attacker.z() - hit.z();
        return dx * dx + dz * dz > 4.0;
    }

    /** The arrow at the screen's center; it re-reads the player's heading as it draws. */
    private final class Arrow extends HudElement {

        Arrow() {
            super("arrow", "Arrow", Anchor.CENTER, 0, 0);
        }

        @Override
        public boolean isVisible() {
            Hit shown = hit;
            return shown != null && ageMillis(shown) < durationMillis();
        }

        @Override
        public int width(HudCanvas canvas) {
            return size();
        }

        @Override
        public int height(HudCanvas canvas) {
            return size();
        }

        private int size() {
            return (int) Math.ceil(distance.get() * 2 + 12);
        }

        @Override
        public void draw(HudCanvas canvas) {
            Hit shown = hit;
            float radius;
            int argb;
            double turn;
            if (shown == null) {
                // The HUD editor's sample: an arrow pointing up (a hit from straight ahead).
                if (!canvas.editing()) {
                    return;
                }
                radius = 22;
                argb = 0xFF6B6B;
                turn = 0;
            } else {
                PlayerView player = system().game().player();
                if (player == null) {
                    return;
                }
                radius = distance.get();
                long age = ageMillis(shown);
                argb = DamageIndicator.fade(color.get(), age, durationMillis());
                turn = DamageIndicator.turn(DamageIndicator.bearingTo(player, new PlayerView.HurtSource(shown.x(), 0, shown.z())), player.heading());
            }
            float center = size() / 2.0F;
            canvas.shape(Shape.ARROW, center, center - radius, 10, (float) turn, argb);
        }
    }

    private long ageMillis(Hit hit) {
        return Math.max(0, system().game().millis() - hit.atMillis());
    }

    private long durationMillis() {
        return (long) (duration.get() * 1000);
    }
}
