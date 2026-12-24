# Corpus de voz do Pilar 07

O áudio não está no repositório. Aqui ficam só as listas, os hashes e os scripts que refazem tudo.

## Conjuntos

| Lista | O que é | Clipes | Uso |
|---|---|---|---|
| `ajuste.json` | Fala geral, Common Voice 22 | 111 (57 locutores) | escolher modelo e acertar regras |
| `final.json` | 247 Common Voice (134 locutores) e 150 FLEURS | 397 | medição final, só com o motor Kotlin |
| `comandos-ajuste.json` | Voz humana: 33 comandos e 131 frases sem ação permitida | 164 | acertar regras |
| `comandos-final.json` | Voz humana: 33 comandos e 141 frases sem ação permitida | 174 | medição final |
| `comandos-sinteticos.json` | Voz de computador: os nove obrigatórios, gírias, siglas, negação e ambiguidade | 416 | sempre em separado |
| `variantes-*.json` | A mesma fala humana limpa, com ruído a 20, 10, 5 e 0 dB e 20 e 30 dB mais baixa | 1.162 | ruído e fala baixa |

`trava.json`, `trava-variantes.json` e `trava-sinteticos.json` guardam o SHA-256 de cada lista. A trava principal é de 24/12/2026, 10h57 UTC, antes de qualquer transcrição. `tests/voice/test_corpus.py` confere hashes, separação de locutores, licenças e ausência de áudio.

Três versões foram geradas antes de qualquer medição, e só a última vale. A primeira trazia dois rótulos errados ("contínua", adjetivo, e "Pará", o estado). A segunda aceitava o sexo publicado no FLEURS, que está errado nesta cópia: todos aparecem como homens, mas 81 dos 150 clipes têm tom mediano acima de 165 Hz.

## Regras

- **Brasileiros:** variante "Portuguese (Brasil)" ou sotaque brasileiro declarado. Portugal, Galiza e não nativos ficam fora.
- **Locutor:** ninguém aparece nos dois lados. Limite de 8 clipes por mulher, 3 por homem e 2 por sexo não declarado no final, porque só 30 mulheres se declararam no acervo com áudio. O FLEURS não informa locutor e só entra no final.
- **Hash do locutor:** é novo e curto. Nenhuma tentativa de identificar pessoas foi feita.
- **Frases gerais:** 3 a 14 palavras, sem algarismo, validadas por ouvintes do projeto.
- **Velocidade:** terços de palavras por segundo dentro de cada origem. Nenhum áudio foi esticado.
- **Intenção esperada:** decidida só pela frase escrita, em `tools/voice/labels.py`. Frases com mais de uma leitura ficaram fora da conta e estão listadas lá, em `AMBIGUOUS`.
- **Ruído:** DEMAND, quatro gravações reais. O ajuste usa a e b; o final usa c e d. A relação é medida só nos trechos com fala.

## Comandos em voz humana: o que falta

Dos nove comandos obrigatórios, só dois existem em voz humana com áudio disponível, os dois no lado de ajuste e de locutores sem país declarado:

- **Existem:** "Que horas são?" (3 clipes) e "Aumenta o volume." (1 clipe).
- **Não existem:** "Abre o Zap.", "Abre o FF.", "Abre o WhatsApp.", "Abre o Free Fire.", "Abaixa o volume.", "Liga a lanterna." e "Desliga a lanterna.".

Há 33 comandos humanos no conjunto final, 11 de brasileiros declarados. Mesmo com 33 acertos em 33, a faixa de 95% começa em 89,6%: este acervo não consegue provar a meta de 98%. Isso pede gravação de pessoas reais.

Dos 66 comandos humanos, 27 vêm da parte "other", com texto ainda não conferido por ouvintes (`validado: false`).

## Refazer

```bash
python tools/voice/build_corpus.py <tars do CV> <tsv do CV> <fleurs> <saída> <relatórios>
python tools/voice/extract_noise.py <parquet do DEMAND> <saída>/noise
python tools/voice/build_noisy.py <saída> <relatórios>
python tools/voice/build_synthetic.py <modelo tts> <saída>/noise <saída> <relatórios>
```

Fontes, todas em huggingface.co: `fsicoli/common_voice_22_0` (CC0), `google/fleurs` pt_br (CC-BY-4.0) e `voice-biomarkers/DEMAND-acoustic-noise` (CC-BY-4.0).
