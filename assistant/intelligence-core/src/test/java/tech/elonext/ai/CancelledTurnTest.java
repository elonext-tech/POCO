package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import static org.junit.jupiter.api.Assertions.*;

/** Um pedido cancelado enquanto era entendido não faz nada depois. */
class CancelledTurnTest {
    private static final Intelligence.Sink GONE = new Intelligence.Sink() { @Override public boolean cancelled() { return true; } };

    @Test void nothingIsDoneForACancelledRequest() {
        RoutinesTest.Env e = new RoutinesTest.Env();
        for (String s : new String[] {"abre o spotify", "aumenta o volume", "timer de 10 minutos"}) assertEquals(Response.Route.ERROR, e.ai.handle(Request.text(s), GONE).route, s);
        assertTrue(e.fx.ran.isEmpty(), e.fx.ran.toString());
        e.ai.handle(Request.text("me lembra de pagar a luz amanhã às 9"), GONE);
        assertTrue(e.ai.reminders.pending().isEmpty());
        e.say("abre o spotify");
        assertEquals(1, e.fx.ran.size(), "o seguinte funciona");
    }
}
