"""Listas de fala sintética. IPA escrito à mão para os nomes: o espeak pt-br lê 'Elonext' como 'elonestch'."""
NAMES=["elonext","nexus","jarvis","assistente","it"]
PT={"elonext":["elonˈɛks","elonˈɛkst","elonˈɛkstʃi","ˌelonˈɛksi","ˈɛlʊ nˈɛks","ilonˈɛkst","elonˈɛkis","ɛlonˈɛksti"],
"nexus":["nˈɛksus","nˈɛksʊs","nˈɛkisus","nˈɛksuz"],
"jarvis":["ʒˈaɾvis","dʒˈaɾvis","ʒˈaɾəvis","dʒˈaɾəvis","ʒˈahvis"],
"assistente":["asistˈeɪŋtʃi","ˌasistˈeɪŋtʃy","asistˈeɪnte","ɐsistˈeɪŋtʃɪ"],
"it":["aɪ tʃˈi","aɪ tˈi","ˈaɪ tʃˈi","i tˈe"]}
EN={"elonext":["ˌɛloʊnˈɛkst","eɪloʊnˈɛks","ɛlonˈɛkstʃi","ɛlunˈɛksti","iloʊnˈɛkst","ɛlonˈɛksi","eɪlʊnˈɛks","ɛlu nˈɛkst"],
"nexus":["nˈɛksus","nˈɛksəs","nˈɛksʊs","nˈɛkisus","nˈɛksuz"],
"jarvis":["dʒˈɑːɹvɪs","ʒˈɑːɹvis","ʒˈɑːhvis","dʒˈɑːɾvis","ʒˈɑːvis","dʒˈɑːhvɪs"],
"assistente":["asistˈeɪntʃi","ɐsistˈɛntʃi","əsistˈeɪnti","ɑːsistˈeɪntʃi"],
"it":["aɪ tˈiː","aɪ tʃˈiː","ˈaɪ tʃi","iː tˈeɪ","i tˈɛ"]}
TXT={"elonext":["Elonext.","Elo Next.","Elonext!","Elonéxti."],"nexus":["Nexus.","Néxus.","Nexus!"],"jarvis":["Jarvis.","Járvis.","Djárvis."],
"assistente":["Assistente.","Assistente!","Ô assistente."],"it":["ai ti.","Ai Ti!","I tê.","I T."]}
PREF=["ei ","oi ","ˈo "]
NEAR="""telefone|próximo|anexo|conexão|sexo|nexo|nesse|eu neste|é honesto|pelo neste|Elon|aluno|é lógico|elo|texto|contexto|o texto|eles|elefante|elenco|eu não sei|jardim|já vi|já vou|Jair|já vale|serviço|Davi|ao vivo|carnaval|chaves|a chave|já viu|árvores|jarra|assistência|assistir|assiste|assisti|existente|persistente|insistente|resistência|consistente|tente|sente|gente|a gente|presente|de repente|aí tá|aí te|e aí|ai tio|vai ti|ali|aqui|Haiti|pai tio|oi tia|saí de|e ti|partido|Itália|até|e tem|vai ter|ai que|e te|isso|deixa|lixo|nexo causal|eu quero|você|nossa|nas suas|nossos|necessário|não é isso|dela|ela nem|melancia|eletricista|inteligente|acidente|cliente|estudante|sistema|abre|liga|volume|música|bom dia|boa noite|obrigado|tudo bem|calma|espera|sim|não|agora|depois|mamãe|meu amor|vem cá|computador|telefone celular|excelente|anéis|leões|lençol|Alexandre|Alex|Alexa|Alessandra|Eliana|Helena|Nelson|Néstor|Elisa|ônibus|Jesus|vírus|bônus|Vênus|menos|temos|versos|nervos|jovens|Marvin|marquês|táxis|jarros""".split("|")
SENT="""que horas são agora|abre o zap pra mim|a gente vai sair mais tarde|ele me ligou ontem à noite|tem pão na padaria da esquina|você viu o jogo de ontem|amanhã eu levo o carro na oficina|a reunião foi remarcada para sexta|coloca isso em cima da mesa|minha mãe chegou de viagem|o próximo ônibus passa às nove|preciso comprar arroz e feijão|liga a lanterna por favor|aumenta o volume da música|não esquece de trancar a porta|o anexo do e-mail não abriu|a conexão caiu de novo|já vi esse filme três vezes|ela assistiu a aula inteira|o cliente ficou muito contente|eu nem sei o que dizer|vai chover no fim da tarde|o telefone está sem bateria|de repente tudo ficou quieto|esse texto está sem contexto|já vou descer espera um pouco|e aí tudo bem com você|o médico pediu mais um exame|a prova de matemática estava difícil|eles moram perto do jardim""".split("|")
CMD=["que horas são?","abre o zap.","liga a lanterna.","aumenta o volume.","toca uma música.","como vai o tempo hoje?"]
# vozes por divisão
KT=[42,43,44,3,16,20,26,31]; KA=[5,13,22,27,33,36]           # Kokoro: teste, ajuste; o resto treina
ST=[3,8,5]; SA=[1]                                            # Supertonic: teste, ajuste
LTR,LAJ,LTE=range(0,700),range(700,800),range(800,904)        # LibriTTS-R (Piper)
CUSTOM={"luna":["lˈunɐ"],"sofia":["sofˈiɐ"],"computador":["koŋputadˈoɾ"],"estrela":["estɾˈɛlɐ"],"zeca":["zˈɛkɐ"],"meu amigo":["mˈeʊ amˈiɡʊ"],"tobias":["tobˈiɐs"],"pandora":["pɐ̃ŋdˈɔɾɐ"]}
