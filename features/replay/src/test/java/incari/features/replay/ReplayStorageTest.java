package incari.features.replay;

import static org.assertj.core.api.Assertions.assertThat;

import incari.features.replay.ReplayStorage.Entry;
import java.util.List;
import org.junit.jupiter.api.Test;

class ReplayStorageTest {

    private static final long MB = 1 << 20;

    @Test
    void theOldestGoUntilTheRestFit() {
        List<Entry> replays = List.of(
                new Entry("new", 40 * MB, 300, false),
                new Entry("old", 30 * MB, 100, false),
                new Entry("middle", 30 * MB, 200, false));
        assertThat(ReplayStorage.toDelete(replays, 50 * MB)).containsExactly("old", "middle");
        assertThat(ReplayStorage.toDelete(replays, 70 * MB)).containsExactly("old");
        assertThat(ReplayStorage.toDelete(replays, 100 * MB)).isEmpty();
    }

    @Test
    void keptOnesStayAndStillCount() {
        List<Entry> replays = List.of(
                new Entry("named", 60 * MB, 100, true),
                new Entry("plain", 30 * MB, 200, false),
                new Entry("just made", 30 * MB, 300, true));
        assertThat(ReplayStorage.toDelete(replays, 50 * MB)).containsExactly("plain");
    }

    @Test
    void noLimitDeletesNothing() {
        List<Entry> replays = List.of(new Entry("a", 900 * MB, 1, false));
        assertThat(ReplayStorage.toDelete(replays, 0)).isEmpty();
    }
}
