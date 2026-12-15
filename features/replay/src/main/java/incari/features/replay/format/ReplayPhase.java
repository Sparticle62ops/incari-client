package incari.features.replay.format;

/**
 * Which stage of the connection a recorded packet came in, as the game's protocol names them. A
 * replay starts with the server's login reply, then its configuration, then play; a server may
 * send the player back to configuration and on again.
 */
public enum ReplayPhase {
    LOGIN(0),
    CONFIGURATION(1),
    PLAY(2);

    private final int code;

    ReplayPhase(int code) {
        this.code = code;
    }

    /** How the file writes it: fixed, whatever the order here. */
    public int code() {
        return code;
    }

    /** The phase written as {@code code}. */
    public static ReplayPhase of(int code) throws ReplayException {
        return switch (code) {
            case 0 -> LOGIN;
            case 1 -> CONFIGURATION;
            case 2 -> PLAY;
            default -> throw new ReplayException("Damaged replay (phase " + code + ")");
        };
    }
}
