package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.governor.DeviceSnapshot;
import tech.elonext.ai.governor.GpuOffload;
import tech.elonext.ai.governor.GpuOffload.Record;
import tech.elonext.ai.governor.GpuOffload.Verdict;
import static org.junit.jupiter.api.Assertions.*;

/** T45: the GPU is optional, tried only when it can help, and the CPU is always the way back. */
class GpuOffloadTest {
    static DeviceSnapshot cool() { return new DeviceSnapshot(7600, 3500, false, 0, 80, false, false, false, 8); }

    @Test
    void cpuIsTheDefaultAndEveryConditionIsNeeded() {
        assertFalse(GpuOffload.choose(false, true, cool(), Record.NONE).gpu(), "desligada por padrão");
        assertTrue(GpuOffload.choose(true, false, cool(), Record.NONE).why.contains("não traz o motor"));
        assertFalse(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 2, 80, false, false, false, 8), Record.NONE).gpu(), "aquecido");
        assertFalse(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 0, 80, false, true, false, 8), Record.NONE).gpu(), "economia");
        assertFalse(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 0, 15, false, false, false, 8), Record.NONE).gpu(), "bateria baixa");
        assertTrue(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 0, 15, true, false, false, 8), Record.NONE).gpu(), "carregando");
        assertTrue(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 1, 80, false, false, false, 8), Record.NONE).gpu(), "térmico 1 passa");
        assertTrue(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 0, 20, false, false, false, 8), Record.NONE).gpu(), "20 % passa");
        assertFalse(GpuOffload.choose(true, true, new DeviceSnapshot(7600, 3500, false, 0, 19, false, false, false, 8), Record.NONE).gpu(), "19 % não");
        GpuOffload.Choice c = GpuOffload.choose(true, true, cool(), Record.NONE);
        assertEquals(GpuOffload.ALL_LAYERS, c.layers);
        assertTrue(c.why.contains("em teste"));
    }

    @Test
    void theGpuStaysOnlyWhenClearlyFaster() {
        assertSame(Record.NONE, GpuOffload.afterGpuAnswer(Record.NONE, 30, 10, 10), "resposta curta não decide");
        assertSame(Record.NONE, GpuOffload.afterGpuAnswer(Record.NONE, 30, 100, 0), "sem a velocidade da CPU não decide");
        assertSame(Record.NONE, GpuOffload.afterGpuAnswer(Record.NONE, 30, 23, 10), "23 tokens não decidem");
        assertEquals(Verdict.FASTER, GpuOffload.afterGpuAnswer(Record.NONE, 30, 24, 10).verdict, "24 tokens decidem");
        assertEquals(Verdict.FASTER, GpuOffload.afterGpuAnswer(Record.NONE, 11.5, 100, 10).verdict, "exatamente 15 % fica");
        Record slow = GpuOffload.afterGpuAnswer(Record.NONE, 11, 100, 10);
        assertEquals(Verdict.NOT_FASTER, slow.verdict, "10 % não basta");
        assertFalse(GpuOffload.choose(true, true, cool(), slow).gpu());
        Record fast = GpuOffload.afterGpuAnswer(Record.NONE, 12, 100, 10);
        assertEquals(Verdict.FASTER, fast.verdict);
        assertTrue(GpuOffload.choose(true, true, cool(), fast).why.contains("12.0 contra 10.0"));
    }

    @Test
    void aFailureIsRememberedAndRecordsSurviveARestart() {
        Record f = GpuOffload.afterFailure("motor encerrou");
        assertFalse(GpuOffload.choose(true, true, cool(), f).gpu());
        assertEquals(Verdict.FAILED, Record.parse(f.line()).verdict);
        assertEquals("motor encerrou", Record.parse(f.line()).reason);
        Record fast = Record.parse(GpuOffload.afterGpuAnswer(Record.NONE, 20, 64, 10).line());
        assertEquals(Verdict.FASTER, fast.verdict);
        assertEquals(20.0, fast.gpuTps, 1e-9);
        assertSame(Record.NONE, Record.parse("GPU_SEMPRE\tx"), "registro ilegível nunca liga a GPU");
        assertSame(Record.NONE, Record.parse(null));
    }
}
