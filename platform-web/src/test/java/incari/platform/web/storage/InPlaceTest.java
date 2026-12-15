package incari.platform.web.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.teavm.runtime.fs.VirtualFileAccessor;

/**
 * A world's region files left in the store (ADR 0041): the page reads one only when it opens it,
 * the server's worker opens them where they are, and neither sends the store what it already has.
 */
class InPlaceTest {

    private static final String WORLD = "/incari/game/saves/World";
    private static final String REGION = WORLD + "/region/r.0.0.mca";
    private static final String REPLAYS = "/incari/game/replays";
    private static final String REPLAY = REPLAYS + "/2026-12-08 World.ireplay";

    /** The store: files by path, opened handles counted. */
    private static final class Store implements InPlaceStore {
        final Map<String, byte[]> files = new HashMap<>();
        final boolean inPlace;
        int reads;
        int rangeReads;
        int open;
        final List<String> opened = new ArrayList<>();

        Store(boolean inPlace) {
            this.inPlace = inPlace;
        }

        @Override
        public boolean opensInPlace() {
            return inPlace;
        }

        @Override
        public byte[] read(String path) {
            reads++;
            byte[] bytes = files.get(path);
            return bytes == null ? new byte[0] : bytes.clone();
        }

        @Override
        public byte[] read(String path, int at, int length) {
            rangeReads++;
            byte[] bytes = files.getOrDefault(path, new byte[0]);
            int from = Math.min(at, bytes.length);
            return Arrays.copyOfRange(bytes, from, Math.min(bytes.length, from + length));
        }

        @Override
        public Handle open(String path) {
            opened.add(path);
            open++;
            files.putIfAbsent(path, new byte[0]);
            return new Handle() {
                boolean closed;

                @Override
                public int read(byte[] buffer, int offset, int length, int at) {
                    byte[] bytes = files.get(path);
                    int count = Math.max(0, Math.min(length, bytes.length - at));
                    System.arraycopy(bytes, at, buffer, offset, count);
                    return count;
                }

                @Override
                public void write(byte[] buffer, int offset, int length, int at) {
                    byte[] bytes = files.get(path);
                    if (at + length > bytes.length) {
                        bytes = Arrays.copyOf(bytes, at + length);
                    }
                    System.arraycopy(buffer, offset, bytes, at, length);
                    files.put(path, bytes);
                }

                @Override
                public int size() {
                    return files.get(path).length;
                }

                @Override
                public void truncate(int size) {
                    files.put(path, Arrays.copyOf(files.get(path), size));
                }

                @Override
                public void flush() {}

                @Override
                public void close() {
                    if (!closed) {
                        closed = true;
                        open--;
                    }
                }
            };
        }
    }

    private static TreeFileSystem tree(Store store) {
        TreeFileSystem files = new TreeFileSystem(new Journal("/incari", List.of()), () -> 3_000);
        files.setInPlaceStore(store);
        return files;
    }

    @Test
    void thePageReadsARegionFileOnlyWhenItOpensIt() throws IOException {
        Store store = new Store(false);
        store.files.put(REGION, bytes("chunks"));
        TreeFileSystem page = tree(store);
        page.loadStored(REGION, 700, 6);
        page.collectChanges();

        assertThat(page.getFile(REGION).length()).isEqualTo(6);
        assertThat(store.reads).isZero();
        assertThat(read(page, REGION)).isEqualTo("chunks");
        assertThat(read(page, REGION)).isEqualTo("chunks");
        assertThat(store.reads).isEqualTo(1);
        // Read, not changed: nothing to tell the store.
        assertThat(page.collectChanges()).isEmpty();
    }

    @Test
    void theWorkerOpensRegionFilesWhereTheyAreAndTheJournalHasNothingToSend() throws IOException {
        Store store = new Store(true);
        store.files.put(REGION, bytes("chunks"));
        TreeFileSystem worker = tree(store);
        worker.load(WORLD, true, 1, null);
        worker.load(WORLD + "/region", true, 1, null);
        worker.loadStored(REGION, 700, 6);
        worker.collectChanges();

        VirtualFileAccessor region = worker.getFile(REGION).createAccessor(true, true, false);
        region.seek(6);
        region.write(bytes("+more"), 0, 5);
        region.close();
        assertThat(store.files.get(REGION)).isEqualTo(bytes("chunks+more"));
        assertThat(worker.getFile(REGION).length()).isEqualTo(11);
        assertThat(read(worker, REGION)).isEqualTo("chunks+more");
        assertThat(store.opened).containsExactly(REGION);

        // A new region file is made in the store when the server first opens it.
        worker.getFile(WORLD + "/region").createFile("r.1.0.mca");
        VirtualFileAccessor next = worker.getFile(WORLD + "/region/r.1.0.mca").createAccessor(true, true, false);
        next.write(bytes("new"), 0, 3);
        assertThat(store.files.get(WORLD + "/region/r.1.0.mca")).isEqualTo(bytes("new"));
        assertThat(worker.collectChanges()).isEmpty();

        // Handed back: sizes only, every handle let go.
        worker.closeStored(WORLD);
        assertThat(store.open).isZero();
        assertThat(worker.export(WORLD, true))
                .filteredOn(FileBundle.Entry::stored)
                .extracting(FileBundle.Entry::path, FileBundle.Entry::size)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple(REGION, 11),
                        org.assertj.core.groups.Tuple.tuple(WORLD + "/region/r.1.0.mca", 3));
    }

    @Test
    void handedOverInPlaceTheBundleCarriesSizesAndComesBackTheSame() throws IOException {
        Store store = new Store(false);
        TreeFileSystem page = tree(store);
        page.load(WORLD + "/level.dat", false, 500, bytes("level"));
        page.loadStored(REGION, 700, 6);
        // Written on the page (an imported world): in the store once flushed, sent as a size too.
        page.load(WORLD + "/region/r.5.5.mca", false, 800, bytes("imported"));
        page.collectChanges();

        byte[] encoded = FileBundle.encode(new FileBundle.Bundle(true, page.export(WORLD, true)));
        FileBundle.Bundle bundle = FileBundle.decode(encoded);

        assertThat(bundle.inPlace()).isTrue();
        assertThat(bundle.entries())
                .extracting(FileBundle.Entry::path, FileBundle.Entry::stored, FileBundle.Entry::size)
                .contains(
                        org.assertj.core.groups.Tuple.tuple(WORLD + "/level.dat", false, 5),
                        org.assertj.core.groups.Tuple.tuple(REGION, true, 6),
                        org.assertj.core.groups.Tuple.tuple(WORLD + "/region/r.5.5.mca", true, 8));
        assertThat(store.reads).isZero();
    }

    @Test
    void handedOverWithTheirBytesWhenNotInPlace() throws IOException {
        Store store = new Store(false);
        store.files.put(REGION, bytes("chunks"));
        TreeFileSystem page = tree(store);
        page.loadStored(REGION, 700, 6);

        List<FileBundle.Entry> entries = page.export(WORLD, false);

        assertThat(entries)
                .filteredOn(entry -> entry.path().equals(REGION))
                .singleElement()
                .satisfies(entry -> {
                    assertThat(entry.stored()).isFalse();
                    assertThat(entry.contents()).isEqualTo(bytes("chunks"));
                });
    }

    @Test
    void thePageMovesARegionFileByReadingItAndTheWorkerWont() throws IOException {
        Store pageStore = new Store(false);
        pageStore.files.put(REGION, bytes("chunks"));
        TreeFileSystem page = tree(pageStore);
        page.load("/incari/game/saves", true, 1, null);
        page.loadStored(REGION, 700, 6);
        page.collectChanges();
        assertThat(page.getFile("/incari/game/saves").adopt(page.getFile(WORLD), "Renamed"))
                .isTrue();
        assertThat(read(page, "/incari/game/saves/Renamed/region/r.0.0.mca")).isEqualTo("chunks");
        assertThat(page.collectChanges())
                .extracting(StoreOp::kind, StoreOp::path)
                .contains(org.assertj.core.groups.Tuple.tuple(
                        StoreOp.Kind.WRITE, "/incari/game/saves/Renamed/region/r.0.0.mca"));

        Store workerStore = new Store(true);
        TreeFileSystem worker = tree(workerStore);
        worker.load("/incari/game/saves", true, 1, null);
        worker.loadStored(REGION, 700, 6);
        assertThat(worker.getFile("/incari/game/saves").adopt(worker.getFile(WORLD), "Renamed"))
                .isFalse();
    }

    @Test
    void deletingARegionFileLetsItsHandleGoAndDeletesItFromTheStore() throws IOException {
        Store store = new Store(true);
        store.files.put(REGION, bytes("chunks"));
        TreeFileSystem worker = tree(store);
        worker.loadStored(REGION, 700, 6);
        worker.collectChanges();
        worker.getFile(REGION).createAccessor(true, true, false).close();
        assertThat(store.open).isEqualTo(1);

        assertThat(worker.getFile(REGION).delete()).isTrue();

        assertThat(store.open).isZero();
        assertThat(worker.collectChanges())
                .extracting(StoreOp::kind, StoreOp::path)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(StoreOp.Kind.DELETE, REGION));
    }

    @Test
    void replaysAreInPlaceAndStreamedAndRegionFilesOnlyInPlace() {
        assertThat(InPlaceFiles.matches(REPLAY)).isTrue();
        assertThat(InPlaceFiles.streamed(REPLAY)).isTrue();
        assertThat(InPlaceFiles.matches(REGION)).isTrue();
        assertThat(InPlaceFiles.streamed(REGION)).isFalse();
        assertThat(InPlaceFiles.matches(REPLAYS + "/notes.txt")).isFalse();
        assertThat(InPlaceFiles.matches("/incari/game/World.ireplay")).isFalse();
    }

    @Test
    void thePageReadsAReplayABlockAtATimeAndKeepsNoneOfIt() throws IOException {
        Store store = new Store(false);
        int size = StreamedFileAccessor.BLOCK * 2 + 1000;
        byte[] replay = new byte[size];
        for (int i = 0; i < size; i++) {
            replay[i] = (byte) (i * 31);
        }
        store.files.put(REPLAY, replay);
        TreeFileSystem page = tree(store);
        page.loadStored(REPLAY, 700, size);
        page.collectChanges();

        VirtualFileAccessor file = page.getFile(REPLAY).createAccessor(true, false, false);
        assertThat(file.size()).isEqualTo(size);
        byte[] all = new byte[size];
        int at = 0;
        byte[] buffer = new byte[8192];
        int count;
        while ((count = file.read(buffer, 0, buffer.length)) > 0) {
            System.arraycopy(buffer, 0, all, at, count);
            at += count;
        }
        assertThat(at).isEqualTo(size);
        assertThat(all).isEqualTo(replay);
        assertThat(store.reads).isZero();
        assertThat(store.rangeReads).isEqualTo(3);

        // Back to the start (watching jumps back): its block is read again.
        file.seek(10);
        assertThat(file.read(buffer, 0, 4)).isEqualTo(4);
        assertThat(Arrays.copyOf(buffer, 4)).isEqualTo(Arrays.copyOfRange(replay, 10, 14));
        assertThat(store.rangeReads).isEqualTo(4);
        file.close();

        // Still in the store only: its size, nothing for the store.
        assertThat(page.getFile(REPLAY).length()).isEqualTo(size);
        assertThat(page.measure("/incari")[2]).isEqualTo(1);
        assertThat(page.collectChanges()).isEmpty();
    }

    @Test
    void openedToWriteAReplayIsReadWhole() throws IOException {
        Store store = new Store(false);
        store.files.put(REPLAY, bytes("packets"));
        TreeFileSystem page = tree(store);
        page.loadStored(REPLAY, 700, 7);

        VirtualFileAccessor file = page.getFile(REPLAY).createAccessor(true, true, false);
        file.seek(7);
        file.write(bytes("+extras"), 0, 7);
        file.close();

        assertThat(store.reads).isEqualTo(1);
        assertThat(read(page, REPLAY)).isEqualTo("packets+extras");
    }

    @Test
    void aReplayWrittenOnThePageIsLetGoOfOnceStored() throws IOException {
        Store store = new Store(false);
        TreeFileSystem page = tree(store);
        page.load(REPLAYS, true, 1, null);
        page.collectChanges();
        page.getFile(REPLAYS).createFile("2026-12-08 World.ireplay");
        VirtualFileAccessor file = page.getFile(REPLAY).createAccessor(true, true, false);
        file.write(bytes("recorded"), 0, 8);
        file.close();

        // A change still to send: kept.
        assertThat(page.release(REPLAY)).isFalse();
        List<StoreOp> sent = page.collectChanges();
        assertThat(sent).extracting(StoreOp::path).contains(REPLAY);
        store.files.put(REPLAY, bytes("recorded"));

        assertThat(page.release(REPLAY)).isTrue();
        assertThat(page.measure("/incari")).containsExactly(0, 0, 1, 8);
        assertThat(page.getFile(REPLAY).length()).isEqualTo(8);
        assertThat(page.collectChanges()).isEmpty();
        assertThat(read(page, REPLAY)).isEqualTo("recorded");
        assertThat(store.reads).isZero();
        // Already let go of, or not an in-place file: nothing to do.
        assertThat(page.release(REPLAY)).isFalse();
        page.load("/incari/game/options.txt", false, 1, bytes("o"));
        assertThat(page.release("/incari/game/options.txt")).isFalse();
    }

    @Test
    void thePageRenamesAndDeletesAReplayLeftInTheStore() throws IOException {
        Store store = new Store(false);
        store.files.put(REPLAY, bytes("packets"));
        TreeFileSystem page = tree(store);
        page.load(REPLAYS, true, 1, null);
        page.loadStored(REPLAY, 700, 7);
        page.collectChanges();

        String renamed = REPLAYS + "/Fight.ireplay";
        assertThat(page.getFile(REPLAYS).adopt(page.getFile(REPLAY), "Fight.ireplay"))
                .isTrue();
        assertThat(page.collectChanges())
                .extracting(StoreOp::kind, StoreOp::path)
                .contains(
                        org.assertj.core.groups.Tuple.tuple(StoreOp.Kind.WRITE, renamed),
                        org.assertj.core.groups.Tuple.tuple(StoreOp.Kind.DELETE, REPLAY));
        assertThat(read(page, renamed)).isEqualTo("packets");

        store.files.put(renamed, bytes("packets"));
        assertThat(page.release(renamed)).isTrue();
        assertThat(page.getFile(renamed).delete()).isTrue();
        assertThat(page.collectChanges())
                .extracting(StoreOp::kind, StoreOp::path)
                .containsExactly(org.assertj.core.groups.Tuple.tuple(StoreOp.Kind.DELETE, renamed));
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    private static String read(TreeFileSystem files, String path) throws IOException {
        VirtualFileAccessor file = files.getFile(path).createAccessor(true, false, false);
        byte[] buffer = new byte[file.size()];
        int count = file.read(buffer, 0, buffer.length);
        file.close();
        return new String(buffer, 0, count, StandardCharsets.UTF_8);
    }
}
