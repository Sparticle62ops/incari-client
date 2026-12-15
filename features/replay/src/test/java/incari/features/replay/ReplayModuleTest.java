package incari.features.replay;

import static org.assertj.core.api.Assertions.assertThat;

import incari.framework.setting.BooleanSetting;
import incari.framework.setting.IntSetting;
import incari.framework.setting.Key;
import incari.framework.testing.TestGame;
import incari.framework.testing.TestReplay;
import org.junit.jupiter.api.Test;

class ReplayModuleTest {

    private final ReplayModule module = new ReplayModule();
    private final TestGame game = new TestGame(module);
    private final TestReplay replay = game.replay;

    @Test
    void nothingRecordsOnJoiningUntilAskedAndStopsWhenOff() {
        module.setEnabled(true);
        assertThat(replay.servers).isFalse();
        assertThat(replay.singleplayer).isFalse();

        ((BooleanSetting) module.settings().get("servers")).set(true);
        assertThat(replay.servers).isTrue();
        ((BooleanSetting) module.settings().get("singleplayer")).set(true);
        assertThat(replay.singleplayer).isTrue();
        ((BooleanSetting) module.settings().get("servers")).set(false);
        assertThat(replay.servers).isFalse();

        module.setEnabled(false);
        assertThat(replay.singleplayer).isFalse();
    }

    @Test
    void settingsChangedWhileOffWaitForItToBeOn() {
        ((BooleanSetting) module.settings().get("singleplayer")).set(true);
        assertThat(replay.singleplayer).isFalse();
        module.setEnabled(true);
        assertThat(replay.singleplayer).isTrue();
    }

    @Test
    void theKeysWorkTheReplayBeingWatched() {
        module.setEnabled(true);
        replay.watching = true;
        replay.length = 120_000;
        replay.position = 30_000;

        press(ReplayModule.KEY_P);
        assertThat(replay.paused).isTrue();
        press(ReplayModule.KEY_P);
        assertThat(replay.paused).isFalse();

        press(ReplayModule.RIGHT);
        assertThat(replay.position).isEqualTo(40_000);
        press(ReplayModule.LEFT);
        press(ReplayModule.LEFT);
        assertThat(replay.position).isEqualTo(20_000);

        press(ReplayModule.UP);
        assertThat(replay.speed).isEqualTo(2);
        press(ReplayModule.DOWN);
        press(ReplayModule.DOWN);
        assertThat(replay.speed).isEqualTo(0.5F);

        press(ReplayModule.KEY_R);
        assertThat(replay.timelinesOpened).isEqualTo(1);
    }

    @Test
    void theReplayModsKeysMarkLightRollAndLayAPath() {
        module.setEnabled(true);
        replay.watching = true;
        replay.position = 12_000;

        press(ReplayModule.KEY_M);
        assertThat(replay.marks).containsExactly(12_000L);
        press(ReplayModule.KEY_B);
        assertThat(replay.playersOpened).isEqualTo(1);
        press(ReplayModule.KEY_Z);
        assertThat(replay.lit).isTrue();

        game.hold(Key.keyboard(ReplayModule.KEY_J), true);
        game.ticks(3);
        game.hold(Key.keyboard(ReplayModule.KEY_J), false);
        assertThat(replay.roll).isGreaterThan(0);
        press(ReplayModule.KEY_K);
        assertThat(replay.roll).isZero();

        press(ReplayModule.KEY_I);
        press(ReplayModule.KEY_U);
        assertThat(replay.cameraKeyframes).isEqualTo(1);
        assertThat(replay.timeKeyframes).isEqualTo(1);
        press(ReplayModule.KEY_H);
        assertThat(replay.pathShown).isTrue();
        press(ReplayModule.KEY_O);
        assertThat(replay.smoothPath).isFalse();
        press(ReplayModule.ENTER);
        assertThat(replay.playingPath).isTrue();
        press(ReplayModule.ENTER);
        assertThat(replay.playingPath).isFalse();
    }

    @Test
    void markersCanBeAddedWhileRecording() {
        module.setEnabled(true);
        replay.recording = true;
        replay.recordedMillis = 5_000;
        press(ReplayModule.KEY_M);
        assertThat(replay.marks).containsExactly(5_000L);
    }

    @Test
    void theKeysDoNothingOutsideAReplay() {
        module.setEnabled(true);
        press(ReplayModule.KEY_P);
        press(ReplayModule.RIGHT);
        press(ReplayModule.KEY_R);
        press(ReplayModule.KEY_M);
        press(ReplayModule.KEY_I);
        assertThat(replay.marks).isEmpty();
        assertThat(replay.cameraKeyframes).isZero();
        assertThat(replay.paused).isFalse();
        assertThat(replay.position).isZero();
        assertThat(replay.timelinesOpened).isZero();
    }

    @Test
    void theMenuButtonOpensTheReplays() {
        module.setEnabled(true);
        assertThat(module.menuButtons()).singleElement().satisfies(button -> {
            assertThat(button.label()).isEqualTo("Replays");
            button.action().run();
        });
        assertThat(replay.listsOpened).isEqualTo(1);
    }

    @Test
    void theLightShowsWhileRecording() {
        module.setEnabled(true);
        assertThat(game.drawHud().drawn).noneMatch(line -> line.contains("REC"));
        replay.recording = true;
        replay.recordedMillis = 83_400;
        replay.recordedBytes = 12L * 1024 * 1024 + 5;
        assertThat(game.drawHud().drawn).anyMatch(line -> line.startsWith("text \"REC 1:23  12 MB\""));
    }

    @Test
    void theRecordKeyStartsAndStops() {
        module.setEnabled(true);
        press(ReplayModule.F7);
        assertThat(replay.starts).isEqualTo(1);
        assertThat(replay.recording).isTrue();
        press(ReplayModule.F7);
        assertThat(replay.stops).isEqualTo(1);
        assertThat(replay.recording).isFalse();
    }

    @Test
    void turningItOffStopsTheRecording() {
        module.setEnabled(true);
        replay.recording = true;
        module.setEnabled(false);
        assertThat(replay.recording).isFalse();
    }

    @Test
    void theStorageLimitIsInMegabytes() {
        module.setEnabled(true);
        assertThat(replay.storageLimit).isEqualTo(500);
        ((IntSetting) module.settings().get("limit")).set(0);
        assertThat(replay.storageLimit).isZero();
        ((IntSetting) module.settings().get("limit")).set(4);
        assertThat(replay.storageLimit).isEqualTo(200);
        assertThat(module.limit.format(0)).isEqualTo("No limit");
        assertThat(module.limit.format(40)).isEqualTo("2000 MB");
    }

    @Test
    void theTimelineShowsWhileWatching() {
        module.setEnabled(true);
        assertThat(game.drawHud().drawn).noneMatch(line -> line.contains(" / "));
        replay.watching = true;
        replay.position = 65_000;
        replay.length = 600_000;
        replay.paused = true;
        assertThat(game.drawHud().drawn)
                .anyMatch(line -> line.startsWith("text \"1:05 / 10:00\""))
                .anyMatch(line -> line.startsWith("text \"Paused  1x\""));
    }

    private void press(int scancode) {
        game.press(Key.keyboard(scancode));
        game.tick();
    }
}
