package incari.framework.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import incari.framework.Category;
import incari.framework.setting.Settings;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LangTest {

    @AfterEach
    void english() {
        Lang.install(text -> text);
    }

    @Test
    void textWithoutTranslationStaysEnglish() {
        Lang.install(Map.of("Hello", "Hallo")::get);
        assertEquals("Hallo", Lang.tr("Hello"));
        assertEquals("Goodbye", Lang.tr("Goodbye"));
    }

    @Test
    void argumentsFillInOrderOrByNumber() {
        Lang.install(Map.of("%s joined %s", "%2$s: %1$s ist beigetreten")::get);
        assertEquals("Lobby: Steve ist beigetreten", Lang.format("%s joined %s", "Steve", "Lobby"));
        assertEquals("100% of 3", Lang.fill("100%% of %s", 3));
        assertEquals("ends with %", Lang.fill("ends with %"));
    }

    @Test
    void declaredTextIsTranslatedWhenRead() {
        Settings settings = new Settings();
        var key = settings.bool("on", "Show status", true).describedAs("Turns %s on and off.", "Zoom");
        assertEquals("Show status", key.name());
        Lang.install(Map.of(
                "Show status", "Status anzeigen",
                "Turns %s on and off.", "Schaltet %s ein und aus.",
                "Zoom", "Vergrößern",
                "Combat", "Kampf")::get);
        assertEquals("Status anzeigen", key.name());
        assertEquals("Schaltet Vergrößern ein und aus.", key.description());
        assertEquals("Kampf", Category.COMBAT.label());
    }
}
