package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.Intelligence;
import tech.elonext.ai.core.Request;

import static org.junit.jupiter.api.Assertions.*;

class TaughtNamesTest {
    @Test void aNameTheOwnerTaughtIsKnownAndOneThatSoundsLikeItIsDoubted() {
        Intelligence ai = new Intelligence(JdbcDb.memory(), () -> 1_800_000_000_000L, () -> java.time.ZoneId.of("America/Sao_Paulo"));
        assertTrue(ai.taughtNames().isEmpty());
        assertTrue(ai.understood("liga para o cau"), "sem nome ensinado, nada muda");
        ai.handle(Request.text("lembre que minha irmã se chama Kauane"), null);
        assertTrue(ai.taughtNames().contains("Kauane"), ai.taughtNames().toString());
        assertFalse(ai.understood("liga para a Cauani"), "quase o nome ensinado: ouvir de novo");
        assertTrue(ai.understood("liga para a Kauane"));
        assertTrue(ai.understood("liga para a Roberta"), "outro nome continua valendo");
        assertTrue(ai.understood("que horas são"));
        ai.handle(Request.text("esquece que minha irmã se chama Kauane"), null);
    }
}
