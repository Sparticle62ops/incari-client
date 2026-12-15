package incari.features.replay.format;

import java.io.IOException;

/** A file that isn't a replay this build can play; the message says why, in plain words. */
public final class ReplayException extends IOException {

    private static final long serialVersionUID = 1L;

    /** With the reason, as the replay list shows it. */
    public ReplayException(String message) {
        super(message);
    }
}
