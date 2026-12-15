package incari.features.replay.format;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayFileTest {

    private static final ReplayHeader HEADER =
            new ReplayHeader(775, 0, 1_765_000_000_000L, "play.example.net", "26.3", "Steve");

    @TempDir
    Path folder;

    @Test
    void packetsComeBackInOrderWithTheirTimesAndPhases() throws IOException {
        Path file = folder.resolve("a.ireplay");
        byte[] big = new byte[100_000];
        new Random(1).nextBytes(big);
        try (RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw")) {
            ReplayWriter writer = ReplayWriter.create(out, HEADER);
            writer.packet(0, ReplayPhase.LOGIN, new byte[] {1, 2, 3}, 0, 3);
            writer.packet(40, ReplayPhase.CONFIGURATION, new byte[] {9, 4, 5, 9}, 1, 2);
            writer.packet(30, ReplayPhase.PLAY, big, 0, big.length);
            writer.packet(5_000, ReplayPhase.PLAY, new byte[0], 0, 0);
            writer.finish(6_000);
        }

        try (ReplayReader reader = new ReplayReader(Files.newInputStream(file))) {
            assertThat(reader.header().title()).isEqualTo("play.example.net");
            assertThat(reader.header().player()).isEqualTo("Steve");
            assertThat(reader.header().lengthMillis()).isEqualTo(6_000);

            assertThat(reader.next()).isTrue();
            assertThat(reader.time()).isZero();
            assertThat(reader.phase()).isEqualTo(ReplayPhase.LOGIN);
            assertThat(Arrays.copyOf(reader.buffer(), reader.length())).containsExactly(1, 2, 3);

            assertThat(reader.next()).isTrue();
            assertThat(reader.time()).isEqualTo(40);
            assertThat(reader.phase()).isEqualTo(ReplayPhase.CONFIGURATION);
            assertThat(Arrays.copyOf(reader.buffer(), reader.length())).containsExactly(4, 5);

            assertThat(reader.next()).isTrue();
            assertThat(reader.time())
                    .as("a time that goes back is the last one's")
                    .isEqualTo(40);
            assertThat(Arrays.copyOf(reader.buffer(), reader.length())).isEqualTo(big);

            assertThat(reader.next()).isTrue();
            assertThat(reader.time()).isEqualTo(5_000);
            assertThat(reader.length()).isZero();

            assertThat(reader.next()).isFalse();
            assertThat(reader.ended()).isTrue();
            assertThat(reader.lengthMillis()).isEqualTo(6_000);
        }
    }

    @Test
    void theHeaderAloneReadsWithoutThePackets() throws IOException {
        Path file = folder.resolve("b.ireplay");
        try (RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw")) {
            ReplayWriter writer = ReplayWriter.create(out, HEADER);
            writer.packet(10, ReplayPhase.PLAY, new byte[] {7}, 0, 1);
            writer.finish(12_345);
        }
        try (InputStream in = Files.newInputStream(file)) {
            ReplayHeader header = ReplayReader.header(in);
            assertThat(header).isEqualTo(HEADER.withLength(12_345));
            assertThat(header.finished()).isTrue();
        }
    }

    @Test
    void aRecordingCutOffPlaysToItsLastFlush() throws IOException {
        Path file = folder.resolve("c.ireplay");
        RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw");
        ReplayWriter writer = ReplayWriter.create(out, HEADER);
        writer.packet(100, ReplayPhase.PLAY, new byte[] {1}, 0, 1);
        writer.packet(2_000, ReplayPhase.PLAY, new byte[] {2}, 0, 1);
        writer.flushIfDue(ReplayWriter.FLUSH_EVERY);
        writer.packet(9_000, ReplayPhase.PLAY, new byte[] {3}, 0, 1);
        // The game closed here: the last packet never reached the file.
        byte[] cut = Files.readAllBytes(file);
        writer.abandon();

        try (ReplayReader reader = new ReplayReader(new ByteArrayInputStream(cut))) {
            assertThat(reader.header().finished()).isFalse();
            assertThat(reader.next()).isTrue();
            assertThat(reader.next()).isTrue();
            assertThat(reader.time()).isEqualTo(2_000);
            assertThat(reader.next()).isFalse();
            assertThat(reader.lengthMillis()).as("the last packet's time").isEqualTo(2_000);
        }
    }

    @Test
    void refusesWhatIsntAReplay() {
        assertThatThrownBy(() -> new ReplayReader(new ByteArrayInputStream(new byte[] {'P', 'K', 3, 4, 0, 0, 0, 0})))
                .isInstanceOf(ReplayException.class)
                .hasMessage("Not a replay file");
    }

    @Test
    void refusesANewerFormat() {
        byte[] newer = {0x49, 0x52, 0x50, 0x4C, 0, (byte) (ReplayHeader.VERSION + 1), 0, 0, 0, 0};
        assertThatThrownBy(() -> ReplayReader.header(new ByteArrayInputStream(newer)))
                .isInstanceOf(ReplayException.class)
                .hasMessage("Made by a newer Incari");
    }
}
