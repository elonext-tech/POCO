package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.diagnostics.PhoneTrial;
import tech.elonext.ai.diagnostics.PhoneTrial.Item;
import tech.elonext.ai.diagnostics.PhoneTrial.Place;
import tech.elonext.ai.diagnostics.PhoneTrial.Verdict;
import tech.elonext.ai.diagnostics.ProcessEnd;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

/** "Testar neste celular": what was not done is never approved, and the person has the last word on what was heard. */
class PhoneTrialTest {
    private static final long T = 1_800_000_000_000L;

    private static Verdict of(PhoneTrial t, Item i) { return line(t, i).verdict; }
    private static PhoneTrial.Line line(PhoneTrial t, Item i) { return t.lines().get(i.ordinal()); }

    private static PhoneTrial complete() {
        PhoneTrial t = new PhoneTrial();
        t.begin(T, 7);
        t.listening(true); t.memory(300, false); t.battery(4_000_000, false);
        for (int ms : new int[] {200, 900, 400}) t.said(Place.FRONT, true, ms, 1200, true);
        t.confirm(Place.FRONT, true);
        t.said(Place.OTHER_APP, true, 300, 1100, true); t.confirm(Place.OTHER_APP, true);
        t.screenOff(25); t.said(Place.SCREEN_OFF, true, 250, 1300, true); t.confirm(Place.SCREEN_OFF, true);
        t.memory(340, false); t.battery(3_990_000, false);
        t.end(T + 180_000);
        return t;
    }

    @Test void nothingDoneIsNeverApproved() {
        PhoneTrial t = new PhoneTrial();
        assertEquals(Item.values().length, t.count(Verdict.NOT_TESTED));
        t.begin(T, 7); t.end(T + 500_000);
        assertEquals(Item.values().length, t.count(Verdict.NOT_TESTED), "só abrir e fechar o teste não prova nada");
    }

    @Test void aWholeTestPassesAndTheBatteryIsOnlyMeasured() {
        PhoneTrial t = complete();
        for (Item i : Item.values()) assertEquals(i == Item.BATTERY ? Verdict.MEASURED : Verdict.PASSED, of(t, i), i.name());
        assertTrue(line(t, Item.BATTERY).why.startsWith("10,0 mAh em 180 s"), line(t, Item.BATTERY).why);
    }

    @Test void theGoalOfOneSecondIsExact() {
        for (int ms : new int[] {1000, 1001}) {
            PhoneTrial t = new PhoneTrial(); t.begin(T, 1);
            for (int i = 0; i < 3; i++) t.said(Place.FRONT, true, ms, 0, true);
            assertEquals(ms == 1000 ? Verdict.PASSED : Verdict.FAILED, of(t, Item.SPEED));
        }
        PhoneTrial two = new PhoneTrial(); two.begin(T, 1);
        two.said(Place.FRONT, true, 10, 0, true); two.said(Place.FRONT, true, 10, 0, true);
        assertEquals(Verdict.NOT_TESTED, of(two, Item.SPEED), "dois pedidos não bastam");
        assertEquals(Verdict.NOT_TESTED, of(two, Item.COMMANDS));
    }

    @Test void oneMisunderstoodRequestFailsAndIsCounted() {
        PhoneTrial t = complete();
        t.nothing(Place.FRONT);
        assertEquals(Verdict.FAILED, of(t, Item.COMMANDS));
        assertEquals("5 de 6 entendidos", line(t, Item.COMMANDS).why);
        assertEquals(Verdict.PASSED, of(t, Item.CALL));
    }

    @Test void thePersonHasTheLastWord() {
        PhoneTrial t = complete();
        t.confirm(Place.FRONT, false); t.confirm(Place.OTHER_APP, false);
        assertEquals(Verdict.FAILED, of(t, Item.HEARD)); assertEquals("o som saiu, mas você não ouviu", line(t, Item.HEARD).why);
        assertEquals(Verdict.FAILED, of(t, Item.OTHER_APP));
        PhoneTrial asked = new PhoneTrial(); asked.begin(T, 1); asked.said(Place.OTHER_APP, true, 10, 0, true);
        assertEquals(Verdict.NOT_TESTED, of(asked, Item.OTHER_APP), "sem a confirmação não passa");
    }

    @Test void theScreenMustReallyStayOff() {
        for (int s : new int[] {19, 20}) {
            PhoneTrial t = new PhoneTrial(); t.begin(T, 1);
            t.said(Place.SCREEN_OFF, true, 10, 0, true); t.confirm(Place.SCREEN_OFF, true); t.screenOff(s);
            assertEquals(s == 20 ? Verdict.PASSED : Verdict.NOT_TESTED, of(t, Item.SCREEN_OFF));
        }
        PhoneTrial deaf = new PhoneTrial(); deaf.begin(T, 1); deaf.screenOff(40); deaf.nothing(Place.SCREEN_OFF);
        assertEquals(Verdict.FAILED, of(deaf, Item.SCREEN_OFF));
    }

    @Test void beingEndedByThePhoneIsNoticedAfterwards() {
        PhoneTrial t = new PhoneTrial(); t.begin(T, 7); t.listening(true); t.said(Place.FRONT, true, 100, 50, true);
        PhoneTrial back = PhoneTrial.of(t.toJson());
        back.resumed(7, "x"); back.end(T + 300_000);
        assertEquals(Verdict.PASSED, of(back, Item.ALIVE), "o mesmo processo não é encerramento");
        back = PhoneTrial.of(t.toJson());
        back.resumed(8, ProcessEnd.words(2)); back.end(T + 300_000);
        assertEquals(Verdict.FAILED, of(back, Item.ALIVE));
        assertTrue(line(back, Item.ALIVE).why.contains("o sistema do celular encerrou"));
        assertEquals(Verdict.FAILED, of(PhoneTrial.of(back.toJson()), Item.ALIVE));
    }

    @Test void chargingOrGrowingIsNotApproved() {
        PhoneTrial t = complete(); t.battery(3_990_000, true);
        assertEquals(Verdict.NOT_TESTED, of(t, Item.BATTERY));
        t.memory(300 + PhoneTrial.MEMORY_GROWTH_MB, false);
        assertEquals(Verdict.FAILED, of(t, Item.MEMORY));
        PhoneTrial low = complete(); low.memory(310, true);
        assertEquals(Verdict.FAILED, of(low, Item.MEMORY));
    }

    @Test void theReportIsKeptWholeAndBrokenDataIsRefused() {
        PhoneTrial t = complete();
        String r = t.report("0.22.0", "Xiaomi X, Android 16", Arrays.asList("bateria sem restrição"));
        assertEquals(r, PhoneTrial.of(t.toJson()).report("0.22.0", "Xiaomi X, Android 16", Arrays.asList("bateria sem restrição")));
        for (Item i : Item.values()) assertTrue(r.contains(i.title + ": "), r);
        assertTrue(new PhoneTrial().report("0", "x", Collections.emptyList()).contains("não testado"));
        for (String bad : new String[] {null, "", "{", "[]", "{}", "{\"began\":1,\"said\":[{\"place\":\"LUA\"}]}"}) assertNull(PhoneTrial.of(bad), String.valueOf(bad));
    }
}
