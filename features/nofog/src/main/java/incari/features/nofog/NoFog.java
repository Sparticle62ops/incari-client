package incari.features.nofog;

import incari.framework.Category;
import incari.framework.Module;

/**
 * No Fog: in the air you see as far as the render distance, on this client only ({@code
 * Game.noFog}). The air's fog goes, with rain's and the Nether's and the End's, and the sky's; the
 * fade at the render distance's edge goes too, so the world ends at a hard edge and chunks are seen
 * loading in. Water, lava, powder snow, blindness and darkness keep their fog.
 */
public final class NoFog extends Module {

    /** No Fog, off until the player turns it on. */
    public NoFog() {
        super("nofog", "No Fog", "No fog in the air: see as far as your render distance.", Category.VISUAL);
    }

    @Override
    protected void onEnable() {
        system().game().noFog(true);
    }

    @Override
    protected void onDisable() {
        system().game().noFog(false);
    }
}
