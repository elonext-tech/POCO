"""O ruído entra na relação pedida, sempre no mesmo trecho, e a fala baixa só muda de nível."""
import pathlib
import sys
import unittest

import numpy as np

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2] / "tools" / "voice"))
import mix  # noqa: E402


class MixTest(unittest.TestCase):
    def setUp(self):
        random = np.random.default_rng(7)
        t = np.arange(32000) / 16000
        self.voice = (0.1 * np.sin(2 * np.pi * 200 * t)).astype(np.float32)
        self.voice[:8000] = 0
        self.noise = random.normal(0, 0.02, 160000).astype(np.float32)

    def test_ratio_is_the_requested_one(self):
        for snr in (20, 10, 5, 0):
            added = mix.add_noise(self.voice, self.noise, snr, "x") - self.voice
            measured = 20 * np.log10(mix.speech_rms(self.voice) / np.sqrt(np.mean(added ** 2)))
            self.assertAlmostEqual(measured, snr, delta=0.1)

    def test_same_seed_same_audio(self):
        a, b, c = (mix.add_noise(self.voice, self.noise, 5, s) for s in ("x", "x", "y"))
        self.assertTrue(np.array_equal(a, b))
        self.assertFalse(np.array_equal(a, c))

    def test_never_clips(self):
        self.assertLessEqual(np.abs(mix.add_noise(self.voice * 9, self.noise, 0, "x")).max(), 0.9801)

    def test_silence_is_not_speech(self):
        self.assertAlmostEqual(mix.speech_rms(self.voice), 0.1 / np.sqrt(2), delta=0.001)

    def test_quieter_only_changes_level(self):
        self.assertTrue(np.allclose(mix.quieter(self.voice, 20) * 10, self.voice, atol=1e-6))


if __name__ == "__main__":
    unittest.main()
