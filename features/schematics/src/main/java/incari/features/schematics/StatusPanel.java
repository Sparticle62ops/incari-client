package incari.features.schematics;

import incari.framework.game.Mirror;
import incari.framework.game.PlayerView;
import incari.framework.hud.Anchor;
import incari.framework.hud.HudCanvas;
import incari.framework.hud.HudElement;
import incari.framework.hud.TextElement;
import incari.framework.hud.Tone;
import incari.framework.lang.Lang;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The loaded schematic, how far it's built and how it's placed, in a few lines. The lines are made
 * again only when something they say changed ({@link #changed}) or the language did, not each frame.
 */
final class StatusPanel extends HudElement {

    /** The widest a line may be before it's cut short. */
    static final int MAX_WIDTH = 170;

    private final SchematicsModule module;
    private final List<String> lines = new ArrayList<>();
    private final List<Tone> tones = new ArrayList<>();
    private boolean stale = true;
    private boolean editingLines;
    private @Nullable String language;

    StatusPanel(SchematicsModule module) {
        super("status", "Schematic", Anchor.TOP_LEFT, 4, 60);
        this.module = module;
    }

    /** What it says may have changed: its lines are made again when next drawn. */
    void changed() {
        stale = true;
    }

    @Override
    public boolean isVisible() {
        return module.isLoaded();
    }

    @SuppressWarnings("ReferenceEquality") // Lang hands out the same String until the language changes.
    private List<String> lines(HudCanvas canvas) {
        boolean editing = canvas.editing() && !module.isLoaded();
        // A line the panel always has: another String means another language.
        String now = Lang.tr("%s of %s placed");
        if (stale || editing != editingLines || now != language) {
            stale = false;
            editingLines = editing;
            language = now;
            build(canvas, editing);
        }
        return lines;
    }

    private void build(HudCanvas canvas, boolean editing) {
        lines.clear();
        tones.clear();
        SchematicsModule.Loaded now = module.loaded();
        if (now == null) {
            if (editing) {
                add(Lang.tr("Castle"), Tone.ACCENT);
                add(Lang.format("%s of %s placed", 1200, 4000), Tone.TEXT);
                add(Lang.format("%s wrong", 3), Tone.WARNING);
            }
            return;
        }
        add(fit(canvas, now.schematic.name()), Tone.ACCENT);
        Verifier verifier = now.verifier;
        int total = now.schematic.blockCount();
        add(Lang.format("%s of %s placed", Math.min(verifier.right(), total), total), Tone.TEXT);
        int wrong = verifier.wrongBlocks() + verifier.wrongStates();
        int extra = verifier.extra();
        if (wrong > 0 && extra > 0) {
            add(Lang.format("%s wrong, %s extra", wrong, extra), Tone.WARNING);
        } else if (wrong > 0) {
            add(Lang.format("%s wrong", wrong), Tone.WARNING);
        } else if (extra > 0) {
            add(Lang.format("%s extra", extra), Tone.WARNING);
        } else if (verifier.lookedAtAll() && verifier.right() >= total) {
            add(Lang.tr("Finished"), Tone.POSITIVE);
        }
        Placement placement = now.placement;
        String corner = placement.minX() + " " + placement.minY() + " " + placement.minZ();
        int degrees = placement.turns() * 90;
        boolean mirrored = placement.mirror() != Mirror.NONE;
        String placed;
        if (degrees != 0 && mirrored) {
            placed = Lang.format("%s, turned %s°, mirrored", corner, degrees);
        } else if (degrees != 0) {
            placed = Lang.format("%s, turned %s°", corner, degrees);
        } else if (mirrored) {
            placed = Lang.format("%s, mirrored", corner);
        } else {
            placed = corner;
        }
        add(placed, Tone.MUTED);
        if (!module.isHere()) {
            add(where(placement.dimension()), Tone.WARNING);
        }
        if (module.layers.get() != SchematicsModule.Layers.ALL) {
            add(
                    module.layers.get() == SchematicsModule.Layers.ONE
                            ? Lang.format("Layer %s", module.layer())
                            : Lang.format("Up to layer %s", module.layer()),
                    Tone.MUTED);
        }
    }

    /** Where it's placed, for a player in another dimension: "In the Overworld", translated. */
    static String where(@Nullable String dimension) {
        if (PlayerView.OVERWORLD.equals(dimension)) {
            return Lang.tr("In the Overworld");
        }
        if (PlayerView.NETHER.equals(dimension)) {
            return Lang.tr("In the Nether");
        }
        if (PlayerView.END.equals(dimension)) {
            return Lang.tr("In the End");
        }
        return Lang.tr("In another dimension");
    }

    private void add(String line, Tone tone) {
        lines.add(line);
        tones.add(tone);
    }

    /** {@code text} cut short with an ellipsis to fit {@link #MAX_WIDTH}. */
    static String fit(HudCanvas canvas, String text) {
        if (canvas.textWidth(text) <= MAX_WIDTH) {
            return text;
        }
        String cut = text;
        while (!cut.isEmpty() && canvas.textWidth(cut + "...") > MAX_WIDTH) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut.strip() + "...";
    }

    @Override
    public int width(HudCanvas canvas) {
        int width = 0;
        for (String line : lines(canvas)) {
            width = Math.max(width, canvas.textWidth(line));
        }
        return width == 0 ? 0 : width + TextElement.PAD_X * 2;
    }

    @Override
    public int height(HudCanvas canvas) {
        int count = lines(canvas).size();
        return count == 0 ? 0 : count * canvas.lineHeight() + TextElement.PAD_Y * 2 - 1;
    }

    @Override
    public void draw(HudCanvas canvas) {
        List<String> text = lines(canvas);
        if (text.isEmpty()) {
            return;
        }
        canvas.fill(0, 0, width(canvas), height(canvas), Tone.BACKGROUND);
        for (int i = 0; i < text.size(); i++) {
            canvas.text(text.get(i), TextElement.PAD_X, TextElement.PAD_Y + i * canvas.lineHeight(), tones.get(i));
        }
    }
}
