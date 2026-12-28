package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * T41 · objective 54: an audio file is cut into speech segments and decoded block by block. Synthetic tones stand for
 * speech and a scripted recognizer for the model: this proves the cutting, timing and formats, not recognition quality.
 */
class FileTranscriberTest {
    /** Stereo (or mono) WAV with tones where {@code speech} is true, at the given rate and bit depth. */
    static byte[] wav(int rate, int channels, int bits, double[][] parts) {
        int frames = 0;
        for (double[] p : parts) frames += (int) (p[0] * rate);
        int bytes = bits / 8;
        ByteBuffer bb = ByteBuffer.allocate(44 + 8 + frames * channels * bytes).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(0x46464952).putInt(36 + 8 + frames * channels * bytes).putInt(0x45564157);
        bb.putInt(0x5453494c).putInt(0);   // an empty LIST chunk before fmt, as some recorders write
        bb.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels).putInt(rate).putInt(rate * channels * bytes).putShort((short) (channels * bytes)).putShort((short) bits);
        bb.putInt(0x61746164).putInt(frames * channels * bytes);
        int t = 0;
        for (double[] p : parts) {
            int n = (int) (p[0] * rate);
            for (int i = 0; i < n; i++, t++) {
                double v = p[1] > 0 ? 0.3 * Math.sin(2 * Math.PI * 220 * t / rate) : 0.0005 * Math.sin(t);
                for (int c = 0; c < channels; c++) {
                    if (bits == 16) bb.putShort((short) Math.round(v * 32767));
                    else { int x = (int) Math.round(v * 8388607); bb.put((byte) x).put((byte) (x >> 8)).put((byte) (x >> 16)); }
                }
            }
        }
        return bb.array();
    }

    @Test void speechIsCutIntoTimedSegmentsFromAStereo44kFile() throws Exception {
        VoiceCoreTest.Script asr = new VoiceCoreTest.Script("bom dia a todos", "vamos começar a reunião");
        FileTranscriber ft = new FileTranscriber(new VoiceCoreTest.FakeVad(), asr);
        List<long[]> progress = new ArrayList<>();
        List<FileTranscriber.Segment> segs = ft.transcribe(FileTranscriber.wav(new ByteArrayInputStream(
            wav(44_100, 2, 16, new double[][] {{1.0, 0}, {2.0, 1}, {1.5, 0}, {1.5, 1}, {1.0, 0}}))), (ms, n) -> progress.add(new long[] {ms, n}), null);
        assertEquals(2, segs.size(), segs.toString());
        assertEquals("[00:00] bom dia a todos\n[00:04] vamos começar a reunião", FileTranscriber.toText(segs));
        assertTrue(segs.get(0).startMs >= 600 && segs.get(0).startMs <= 1000, "início perto de 1 s, com folga antes: " + segs.get(0).startMs);
        assertTrue(segs.get(1).startMs >= 4100 && segs.get(1).startMs <= 4500, "segundo trecho perto de 4,5 s: " + segs.get(1).startMs);
        assertTrue(Math.abs(asr.lengths.get(0) - 16_000 * 2.6) < 16_000 * 0.4, "trecho 1 com a fala e as folgas, a 16 kHz: " + asr.lengths.get(0));
        long[] last = progress.get(progress.size() - 1);
        assertTrue(Math.abs(last[0] - 7000) < 100, "progresso cobre os 7 s: " + last[0]);
    }

    @Test void longSpeechIsSplitAt20SecondsAnd24BitMonoIsRead() throws Exception {
        VoiceCoreTest.Script asr = new VoiceCoreTest.Script("um", "dois", "três");
        List<FileTranscriber.Segment> segs = new FileTranscriber(new VoiceCoreTest.FakeVad(), asr).transcribe(
            FileTranscriber.wav(new ByteArrayInputStream(wav(16_000, 1, 24, new double[][] {{45.0, 1}, {1.0, 0}}))), null, null);
        assertEquals(3, segs.size(), segs.toString());
        for (int len : asr.lengths) assertTrue(len <= 16_000 * 20, "nenhum trecho passa de 20 s: " + len);
        assertEquals("[00:40] três", segs.get(2).toString());
    }

    @Test void cancelStopsAndSilenceGivesNothing() throws Exception {
        VoiceCoreTest.Script asr = new VoiceCoreTest.Script("x", "y");
        int[] reads = {0};
        FileTranscriber.PcmSource src = FileTranscriber.wav(new ByteArrayInputStream(wav(16_000, 1, 16, new double[][] {{30.0, 1}})));
        List<FileTranscriber.Segment> segs = new FileTranscriber(new VoiceCoreTest.FakeVad(), asr).transcribe(src, null, () -> ++reads[0] > 3);
        assertTrue(segs.size() <= 1, "parou cedo: " + segs);
        assertTrue(new FileTranscriber(new VoiceCoreTest.FakeVad(), new VoiceCoreTest.Script("z")).transcribe(
            FileTranscriber.wav(new ByteArrayInputStream(wav(16_000, 1, 16, new double[][] {{5.0, 0}}))), null, null).isEmpty(), "silêncio: nada");
        assertThrows(java.io.IOException.class, () -> FileTranscriber.wav(new ByteArrayInputStream("ID3 mp3 de verdade".getBytes("UTF-8"))));
    }
}
