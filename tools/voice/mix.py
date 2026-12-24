"""Mistura de ruído real gravado e fala baixa. A fala não é esticada nem alterada de outra forma."""
import hashlib

import numpy as np


def speech_rms(audio):
    """Energia só dos trechos com fala: janelas de 20 ms a menos de 30 dB da mais forte."""
    frames = audio[: len(audio) // 320 * 320].reshape(-1, 320)
    power = np.mean(frames ** 2, axis=1)
    return float(np.sqrt(power[power > power.max() / 1000].mean()))


def read_noise(path):
    import soundfile
    noise, rate = soundfile.read(path, dtype="float32")
    if rate != 16000:
        raise ValueError("ruído precisa estar em 16 kHz")
    return noise


def add_noise(audio, noise, snr, seed):
    """Soma um trecho do ruído na relação pedida, em dB. O trecho depende só do seed."""
    start = int(hashlib.sha256(str(seed).encode()).hexdigest(), 16) % (len(noise) - len(audio))
    piece = noise[start:start + len(audio)]
    gain = speech_rms(audio) / float(np.sqrt(np.mean(piece ** 2))) / 10 ** (snr / 20)
    mixed = audio + piece * gain
    peak = float(np.abs(mixed).max())
    return mixed * (0.98 / peak) if peak > 0.98 else mixed


def quieter(audio, decibels):
    """Fala baixa: mesma gravação com menos nível, gravada em 16 bits como o microfone faria."""
    return audio * 10 ** (-decibels / 20)
