package incari.features.replay;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * The storage limit (ADR 0080): which saved replays go so that those left take at most the limit.
 * The oldest go first; one the player put work into (named, marked, a camera path) never goes, nor
 * does the one just recorded or the one being recorded. Plain data: the client lists the files and
 * deletes what this picks.
 */
public final class ReplayStorage {

    private ReplayStorage() {}

    /**
     * One saved replay.
     *
     * @param startedAt when it was recorded, in milliseconds since 1970: older ones go first
     * @param kept whether it's never deleted (named, marked, a path laid, the one just made, or the
     *     one being made)
     */
    public record Entry(String id, long size, long startedAt, boolean kept) {}

    /**
     * The ids of {@code replays} to delete, oldest first, for the rest to take at most {@code
     * limit} bytes; none if {@code limit} is 0 or less (no limit). Kept ones count toward the
     * total but are never picked, so the total may stay over.
     */
    public static List<String> toDelete(List<Entry> replays, long limit) {
        List<String> picked = new ArrayList<>();
        if (limit <= 0) {
            return picked;
        }
        long total = 0;
        for (Entry replay : replays) {
            total += replay.size();
        }
        List<Entry> oldestFirst = new ArrayList<>(replays);
        oldestFirst.sort(Comparator.comparingLong(Entry::startedAt).thenComparing(Entry::id));
        for (Entry replay : oldestFirst) {
            if (total <= limit) {
                break;
            }
            if (!replay.kept()) {
                picked.add(replay.id());
                total -= replay.size();
            }
        }
        return picked;
    }
}
