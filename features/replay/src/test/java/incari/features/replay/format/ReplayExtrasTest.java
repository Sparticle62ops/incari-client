package incari.features.replay.format;

import static org.assertj.core.api.Assertions.assertThat;

import incari.features.replay.CameraPath;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplayExtrasTest {

    private static final ReplayHeader HEADER =
            new ReplayHeader(775, 0, 1_765_000_000_000L, "play.example.net", "26.3", "Steve");

    @TempDir
    Path folder;

    private Path replay(boolean finish) throws IOException {
        Path file = folder.resolve("a.ireplay");
        RandomAccessFile out = new RandomAccessFile(file.toFile(), "rw");
        ReplayWriter writer = ReplayWriter.create(out, HEADER);
        writer.packet(0, ReplayPhase.LOGIN, new byte[] {1, 2, 3}, 0, 3);
        writer.packet(500, ReplayPhase.PLAY, new byte[] {4, 5}, 0, 2);
        if (finish) {
            writer.finish(1_000);
        } else {
            writer.flushIfDue(Long.MAX_VALUE);
            writer.abandon();
        }
        return file;
    }

    private static ReplayExtras sample() {
        ReplayExtras extras = new ReplayExtras();
        extras.setName("  The final fight ");
        extras.mark(new ReplayExtras.Marker(900, "Win"));
        extras.mark(new ReplayExtras.Marker(100, ""));
        extras.path().setSmooth(false);
        extras.path().put(new CameraPath.Place(0, 1.5, 64, -3, 90, 10, 5));
        extras.path().put(new CameraPath.Place(3_000, 4, 70, 2, 180, 0, 0));
        extras.path().put(new CameraPath.TimeKey(0, 200));
        extras.hidden().add(new UUID(1, 2));
        return extras;
    }

    @Test
    void aFileWithoutATrailerHasNoExtrasAndEndsAtItsPackets() throws IOException {
        Path file = replay(true);
        try (RandomAccessFile in = new RandomAccessFile(file.toFile(), "r")) {
            assertThat(ReplayExtras.read(in).isEmpty()).isTrue();
            assertThat(ReplayExtras.bodyEnd(in)).isEqualTo(Files.size(file));
        }
    }

    @Test
    void theTrailerReadsBackAndIsReplacedNotAddedTo() throws IOException {
        Path file = replay(true);
        long packets = Files.size(file);
        try (RandomAccessFile io = new RandomAccessFile(file.toFile(), "rw")) {
            sample().write(io);
            sample().write(io);
            assertThat(ReplayExtras.bodyEnd(io)).isEqualTo(packets);
            ReplayExtras read = ReplayExtras.read(io);
            assertThat(read.name()).isEqualTo("The final fight");
            assertThat(read.markers()).extracting(ReplayExtras.Marker::at).containsExactly(100L, 900L);
            assertThat(read.markers().get(1).name()).isEqualTo("Win");
            assertThat(read.path().smooth()).isFalse();
            assertThat(read.path().places()).hasSize(2);
            assertThat(read.path().places().get(0).roll()).isEqualTo(5);
            assertThat(read.path().times()).containsExactly(new CameraPath.TimeKey(0, 200));
            assertThat(read.hidden()).containsExactly(new UUID(1, 2));
            new ReplayExtras().write(io);
            assertThat(io.length()).isEqualTo(packets);
        }
    }

    @Test
    void packetsStillReadWithATrailerEvenInAFileCutOff() throws IOException {
        for (boolean finish : new boolean[] {true, false}) {
            Path file = replay(finish);
            long end;
            try (RandomAccessFile io = new RandomAccessFile(file.toFile(), "rw")) {
                sample().write(io);
                end = ReplayExtras.bodyEnd(io);
            }
            try (ReplayReader reader = new ReplayReader(
                    new BufferedInputStream(new BoundedInputStream(Files.newInputStream(file), end)))) {
                assertThat(reader.next()).isTrue();
                assertThat(reader.next()).isTrue();
                assertThat(reader.time()).isEqualTo(500);
                assertThat(reader.next()).isFalse();
            }
        }
    }
}
