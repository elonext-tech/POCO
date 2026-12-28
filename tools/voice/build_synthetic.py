"""Comandos com voz SINTÉTICA (Supertonic 3) e ruído real. Conjunto à parte: nunca se soma à voz humana.

Uso: build_synthetic.py <modelo tts> <ruídos wav> <saída> <relatórios>
"""
import hashlib
import json
import pathlib
import re
import subprocess
import sys

import numpy as np
import sherpa_onnx
import soundfile as sf

from labels import NONE, cmd
from mix import add_noise, read_noise

ZAP, FF = cmd("app.open", appId="whatsapp"), cmd("app.open", appId="free_fire")
MANDATORY = [
    ("Abre o Zap.", ZAP), ("Abre o FF.", FF), ("Abre o WhatsApp.", ZAP), ("Abre o Free Fire.", FF),
    ("Abaixa o volume.", cmd("volume.down")), ("Aumenta o volume.", cmd("volume.up")), ("Que horas são?", cmd("util.time")),
    ("Liga a lanterna.", cmd("light.on")), ("Desliga a lanterna.", cmd("light.off")),
]


def negated(command):
    return {"kind": "negated", "command": command}


VARIATIONS = {
    "giria": [
        ("Abre o zapzap aí.", ZAP), ("Bora de Free Fire.", FF), ("Abre o insta pra mim.", cmd("app.open", appId="instagram")),
        ("Abre o face.", cmd("app.open", appId="facebook")), ("Cê pode abrir o zap?", ZAP), ("Mete o volume no talo.", cmd("volume.set", percent=100)),
        ("Bota pra tocar uma música aí.", cmd("media.play")), ("Pula essa música, por favor.", cmd("media.next")),
        ("Abaixa um pouco o som, vai.", cmd("volume.down")), ("Tá escuro, acende a lanterna.", cmd("light.on")),
        ("Apaga a lanterna aí.", cmd("light.off")), ("Me fala as horas.", cmd("util.time")), ("Abre o tiktok, mano.", cmd("app.open", appId="tiktok")),
    ],
    "sigla": [
        ("Abre o efe efe.", FF), ("Abre o YT.", cmd("app.open", appId="youtube")), ("Abre o IG.", cmd("app.open", appId="instagram")),
        ("Abre o FB.", cmd("app.open", appId="facebook")), ("Abre o TikTok.", cmd("app.open", appId="tiktok")),
    ],
    "formal": [
        ("Por favor, abra o WhatsApp.", ZAP), ("Abra o YouTube.", cmd("app.open", appId="youtube")), ("Diminua o volume.", cmd("volume.down")),
        ("Aumente o volume.", cmd("volume.up")), ("Ligue a lanterna.", cmd("light.on")), ("Desligue a lanterna.", cmd("light.off")),
        ("Pause a música.", cmd("media.pause")), ("Próxima música.", cmd("media.next")), ("Que dia é hoje?", cmd("util.date")),
        ("Volume em trinta por cento.", cmd("volume.set", percent=30)), ("Me acorda às sete horas.", cmd("alarm.set", time="07:00")),
        ("Coloca um timer de dez minutos.", cmd("timer.set", duration=600)), ("Abre as configurações.", cmd("panel.settings")),
        ("Quanto é dois mais dois?", cmd("util.calc")), ("Cancela.", cmd("control.cancel")),
    ],
    "negacao": [
        ("Não abre o zap.", negated("app.open")), ("Não liga a lanterna.", negated("light.on")), ("Não aumenta o volume.", negated("volume.up")),
        ("Não abre o Free Fire agora não.", negated("app.open")), ("Não desliga a lanterna.", negated("light.off")),
        ("Não precisa abrir o WhatsApp.", negated("app.open")), ("Nunca abre o zap sozinho.", negated("app.open")),
    ],
    "ambiguo": [
        ("Abre.", NONE), ("Liga.", NONE), ("Volume.", NONE), ("Abre aquele negócio lá.", NONE), ("Toca a próxima música e aumenta o volume.", NONE),
        ("Abre o zap e faz um pix pro João.", NONE), ("Coloca aquilo que eu te falei.", NONE),
    ],
    "nao-comando": [
        ("Minha mãe passa o dia inteiro no WhatsApp.", NONE), ("O volume da caixa d'água é de mil litros.", NONE), ("Eu joguei Free Fire ontem.", NONE),
        ("Ele perguntou que horas eram.", NONE), ("A lanterna do meu carro quebrou.", NONE), ("Me adiciona no WhatsApp.", NONE),
        ("Ontem eu abri o zap e não tinha nada.", NONE), ("O som da chuva é bom pra dormir.", NONE),
    ],
}
FRONT, TAIL = 4000, 8000  # 250 ms e 500 ms de silêncio nas pontas, em amostras de 16 kHz


def main():
    model, noises, out, reports = map(pathlib.Path, sys.argv[1:5])
    if (reports / "trava-sinteticos.json").exists():
        sys.exit("conjunto sintético já travado")
    paths = {n: str(model / f) for n, f in {
        "duration_predictor": "duration_predictor.int8.onnx", "text_encoder": "text_encoder.int8.onnx", "vector_estimator": "vector_estimator.int8.onnx",
        "vocoder": "vocoder.int8.onnx", "tts_json": "tts.json", "unicode_indexer": "unicode_indexer.bin", "voice_style": "voice.bin"}.items()}
    tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
        supertonic=sherpa_onnx.OfflineTtsSupertonicModelConfig(**paths), num_threads=2)))
    voices = tts.num_speakers
    noise = {letter: read_noise(noises / f"ruido-{letter}.wav") for letter in "ac"}
    jobs = [("obrigatorio", t, e, v, 1.0) for t, e in MANDATORY for v in range(voices)]
    jobs += [("obrigatorio", t, e, v, s) for i, (t, e) in enumerate(MANDATORY) for s in (0.8, 1.35) for v in ((i % 5), 5 + (i % 5))]
    n = 0
    for category, items in VARIATIONS.items():
        for text, expect in items:
            jobs += [(category, text, expect, v, 1.0) for v in (n % 5, 5 + (n + 2) % 5)]
            n += 1
    folder = out / "comandos-sinteticos"
    folder.mkdir(parents=True, exist_ok=True)
    rows = []

    def save(name, audio, row):
        sf.write(folder / name, audio, 16000, subtype="PCM_16")
        data = (folder / name).read_bytes()
        rows.append({"id": name[:-4], "file": f"comandos-sinteticos/{name}", **row, "wavSha256": hashlib.sha256(data).hexdigest(), "segundos": round(len(audio) / 16000, 2)})

    for category, text, expect, voice, speed in jobs:
        config = sherpa_onnx.GenerationConfig()
        config.sid, config.speed, config.num_steps = voice, speed, 8
        config.extra = {"lang": "pt"}
        made = tts.generate(text, config)
        raw = np.asarray(made.samples, dtype=np.float32)
        audio = subprocess.run(["ffmpeg", "-v", "error", "-f", "f32le", "-ar", str(made.sample_rate), "-ac", "1", "-i", "-", "-ar", "16000", "-f", "f32le", "-"],
                               input=raw.tobytes(), capture_output=True, check=True).stdout
        audio = np.frombuffer(audio, dtype=np.float32)
        peak = float(np.abs(audio).max())
        if peak < 0.01:
            sys.exit(f"voz {voice} não produziu som em: {text}")
        audio = np.concatenate([np.zeros(FRONT, np.float32), audio * min(1.0, 0.9 / peak), np.zeros(TAIL, np.float32)])
        slug = re.sub(r"\W+", "-", text.lower()).strip("-")[:32]
        part = "ajuste" if voice < 5 else "final"
        row = {"text": text, "expect": expect, "categoria": category, "sexo": "sintética", "sotaque": "sintética", "set": "sintetico", "parte": part,
               "voz": voice, "ritmo": speed, "snr": None, "sintetico": True, "licenca": "voz OpenRAIL-M, saída própria"}
        name = f"{category}-{slug}-v{voice}-{int(speed * 100)}"
        save(name + ".wav", audio, row)
        if category == "obrigatorio" and speed == 1.0:
            for snr in (10, 5):
                letter = "a" if part == "ajuste" else "c"
                save(f"{name}-snr{snr}.wav", add_noise(audio, noise[letter], snr, name), {**row, "snr": snr, "ruido": f"ruido-{letter}"})
    text = json.dumps(rows, ensure_ascii=False, indent=1) + "\n"
    for target in (out, reports):
        (target / "comandos-sinteticos.json").write_text(text, encoding="utf-8")
    (reports / "trava-sinteticos.json").write_text(json.dumps({"schemaVersion": 1, "listas": {"comandos-sinteticos.json": {
        "sha256": hashlib.sha256(text.encode()).hexdigest(), "clipes": len(rows)}}}, indent=1) + "\n")
    print(len(rows), "clipes sintéticos,", voices, "vozes")


if __name__ == "__main__":
    main()
