package incari.features.autolectern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import incari.framework.event.Trades;
import java.util.List;
import org.junit.jupiter.api.Test;

class AutoLecternTest {

    private final AutoLecternModule module = new AutoLecternModule();

    @Test
    void defaultsMatchAnyBookAtFortyEmeralds() {
        assertThat(module.book.get()).isEqualTo(AutoLecternModule.Book.ANY);
        assertThat(module.level.get()).isZero();
        assertThat(module.price.get()).isEqualTo(40);
        assertThat(module.wait.get()).isEqualTo(100);
    }

    @Test
    void emptyTradesMatchNothing() {
        assertThatCode(() -> module.onTrades(new Trades(0, List.of()))).doesNotThrowAnyException();
    }
}
