package incari.features.motionblur;

import incari.framework.Category;
import incari.framework.Module;
import incari.framework.event.Events;
import incari.framework.setting.IntSetting;

/**
 * Motion Blur: the world smeared along the way it moves on screen as the player turns and moves
 * ({@code Game.motionBlur}). The hand and the HUD stay sharp. It costs a full-screen pass a frame,
 * so it's off until the player turns it on.
 */
public final class MotionBlurModule extends Module {

    final IntSetting strength = settings()
            .integer("strength", "Strength", 10, 100, 50)
            .formattedAs(percent -> percent + "%")
            .describedAs("How long the smear is: at 100% it covers the whole movement of a frame at 60 fps.");

    /** Motion Blur, off until the player turns it on. */
    public MotionBlurModule() {
        super(
                "motionblur",
                "Motion Blur",
                "Blurs the world as you turn and move. Costs some frame rate.",
                Category.VISUAL);
        on(Events.TICK, this::apply);
    }

    private void apply() {
        system().game().motionBlur(strength.get() / 100F);
    }

    @Override
    protected void onEnable() {
        apply();
    }

    @Override
    protected void onDisable() {
        system().game().motionBlur(0);
    }
}
