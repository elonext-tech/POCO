import espeakng_loader
from phonemizer.backend.espeak.wrapper import EspeakWrapper
EspeakWrapper.set_library(espeakng_loader.get_library_path());EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
from phonemizer.backend import EspeakBackend
_B={}
def ph(texts,lang='pt-br'):
    if lang not in _B:_B[lang]=EspeakBackend(lang,with_stress=True,preserve_punctuation=True,language_switch='remove-flags')
    return [t.strip() for t in _B[lang].phonemize(texts,strip=True)]
