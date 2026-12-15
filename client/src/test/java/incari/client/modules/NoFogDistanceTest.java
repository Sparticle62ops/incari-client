package incari.client.modules;

import static org.assertj.core.api.Assertions.assertThat;

import net.minecraft.client.renderer.fog.FogData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class NoFogDistanceTest {

    @Test
    void liftsTheAirsFogPastTheRenderDistancesCorners() {
        // The render distance's fade is a cylinder: its corners are √2 times as far as its sides.
        assertThat(ModuleEffects.liftedFog(192)).isGreaterThan(192 * (float) Math.sqrt(2));
    }

    @Test
    void liftsTheSkysFogPastTheSkyDisc() {
        assertThat(ModuleEffects.NO_SKY_FOG).isGreaterThan(512);
    }

    @AfterEach
    void off() {
        ModuleEffects.noFog(false);
    }

    @Test
    void keepsTheFadeWhenTheAirsFogWasNotLifted() {
        // Water, lava, powder snow, blindness and darkness: not the atmospheric environment.
        ModuleEffects.noFog(true);
        FogData fog = renderDistanceFade();
        ModuleEffects.fog(null, fog, 64);
        ModuleEffects.renderDistanceFog(fog);
        assertThat(fog.renderDistanceStart).isEqualTo(57.6f);
        assertThat(fog.renderDistanceEnd).isEqualTo(64);
    }

    private static FogData renderDistanceFade() {
        FogData fog = new FogData();
        fog.renderDistanceStart = 57.6f;
        fog.renderDistanceEnd = 64;
        return fog;
    }
}
