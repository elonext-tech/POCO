package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterSpec
import com.elonext.poco.instant.contracts.ParameterType
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.instant.registry.CommandRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FastIntentEngineTest {
    /** Resumo curto: "volume.set percent=30", "NEG app.open", "FALTA timer.set duration MISSING", "AMB a,b". */
    private fun read(text: String): String = when (val result = engine.interpret(text)) {
        is Interpretation.Command -> result.commandId + result.parameters.entries.joinToString("") { (name, value) -> " $name=" + show(value) }
        is Interpretation.Negated -> "NEG ${result.commandId}"
        is Interpretation.Incomplete -> "FALTA ${result.commandId} ${result.parameter} ${result.problem}"
        is Interpretation.Ambiguous -> "AMB " + result.commandIds.joinToString(",")
        is Interpretation.Complex -> result.kind.name
        Interpretation.Unknown -> "?"
    }

    private fun show(value: Parameter) = when (value) {
        is Parameter.Text -> value.value
        is Parameter.Number -> value.value.toString().removeSuffix(".0")
        is Parameter.Percent -> value.value.toString().removeSuffix(".0")
        is Parameter.Duration -> "${value.seconds}s"
        is Parameter.Clock -> "%d:%02d".format(value.hour, value.minute)
    }

    private fun check(cases: String) {
        val wrong = cases.trim().lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val (text, expected) = line.split("=>").map { it.trim() }
            read(text).takeIf { it != expected }?.let { "\"$text\" -> $it, esperado $expected" }
        }
        assertTrue("\n" + wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `necessidade pronome motivo e canal`() = check("""
        preciso da câmera => panel.camera
        tô precisando de um timer de dez minutos => timer.set duration=600s
        me leva pros alarmes => panel.alarms
        escuta, liga a lanterna => light.on
        escuta música => media.play
        diminui o som do toque de notificações => volume.down stream=NOTIFICATION
        tira a lanterna, desliga ela => light.off
        bota a lanterna pra desligar => light.off
        abre a câmera que o sol tá se pondo => panel.camera
        abre a câmera se chover => ?
        liga pro 190 que tão brigando => phone.dial number=190
        quantos gramas tem um quilo e meio => util.convert to=gramas value=1.5 from=quilo
        liga o blu tuf => panel.bluetooth
        não ativa o bluetooth por enquanto => NEG panel.bluetooth
        entra no yotubi => app.open app=yotubi
        esqueci a senha do banco, me mostra => system.password
        bota o zap na tela => app.open app=zap
        ela disse, abre o zap => ?
        se der meia-noite, desliga a lanterna => ?
        se der, desliga a lanterna => light.off
        a lanterna tá ligada à toa, apaga => light.off
        minha mãe falou da lanterna, apaga => ?
        aumenta um pouco => context.more
        aumenta um pouco o volume => volume.up levels=1
    """)

    @Test fun `os comandos obrigatórios`() = check("""
        Abre o Zap => app.open app=zap
        Abre WhatsApp => app.open app=whatsapp
        Abre FF => app.open app=ff
        Abre Free Fire => app.open app=free fire
        Abre Instagram => app.open app=instagram
        Abre YouTube => app.open app=youtube
        Abre a câmera => panel.camera
        Abre configurações => panel.settings
        Liga a lanterna => light.on
        Desliga a lanterna => light.off
        Aumenta o volume => volume.up
        Baixa o volume => volume.down
        Coloca o volume em 30% => volume.set percent=30
        Pausa a música => media.pause
        Próxima música => media.next
        Que horas são? => util.time
        Qual é a data de hoje? => util.date
        Calcula 25 vezes 12 => util.calc expression=25 vezes 12
        Quanto é 15% de 200? => util.calc expression=15% de 200
        Coloca um temporizador de cinco minutos => timer.set duration=300s
        Abre um aplicativo inexistente => app.open app=inexistente
        Cancela o comando anterior => control.cancel
        Não abre o WhatsApp => NEG app.open
    """)

    @Test fun `aplicativos e telas na fala informal`() = check("""
        mano abre aí o zapzap rapidinho => app.open app=zapzap
        bora de free fire => app.open app=free fire
        bota o youtube pra mim => app.open app=youtube
        roda o ff aí => app.open app=ff
        entra no insta => app.open app=insta
        vc pode abrir o spotify pfv => app.open app=spotify
        abre o zap business => app.open app=zap business
        abre o app do nubank => app.open app=nubank
        abre a calculadora => app.open app=calculadora
        quero jogar free fire => app.open app=free fire
        tira uma foto => panel.camera
        liga o wi-fi => panel.wifi
        desliga o bluetooth => panel.bluetooth
        abre a tela de wifi => panel.wifi
        abre as configurações do bluetooth => panel.bluetooth
        mostra meus alarmes => panel.alarms
        abre o som => panel.sound
        abre a configuração de tela => panel.display
        abre a bateria => panel.battery
        abre o outro => context.other
        agora abre o outro => context.other
    """)

    @Test fun `lanterna volume e mídia`() = check("""
        acende a luz => light.on
        taca a lanterna aí => light.on
        apaga a lanterna => light.off
        apaga a luz do celular => light.off
        aumenta dois níveis => volume.up levels=2
        sobe o som => volume.up
        aumenta o volume em 20% => volume.up percent=20
        aumenta o volume para 80% => volume.set percent=80
        abaixa o volume pra vinte por cento => volume.set percent=20
        mais alto => volume.up
        abaixa o som da música => volume.down stream=MEDIA
        bota o volume no talo => volume.set percent=100
        volume no máximo => volume.set percent=100
        deixa o volume no mínimo => volume.set percent=0
        volume pela metade => volume.set percent=50
        coloca o volume na metade => volume.set percent=50
        volume 45 => volume.set percent=45
        volume do alarme em 50% => volume.set stream=ALARM percent=50
        deixa o volume em zero => volume.set percent=0
        silencia => volume.mute
        silencia as notificações => volume.mute stream=NOTIFICATION
        bota no mudo => volume.mute
        tira o som => volume.mute
        tira do mudo => volume.unmute
        volta o som => volume.unmute
        toca a música => media.play
        continua => media.play
        para a música => media.pause
        pausa => media.pause
        pula essa => media.next
        próxima => media.next
        volta pra música anterior => media.previous
        música anterior => media.previous
        aumenta => context.more
        aumenta mais => context.more
        diminui => context.less
        diminui mais => context.less
        repete => context.repeat
        de novo => context.repeat
        para => control.cancel
        deixa pra lá => control.cancel
    """)

    @Test fun `gírias e tropeços de transcrição`() = check("""
        dá um play => media.play
        dá um pause aí => media.pause
        dá uma aumentada no volume => volume.up
        dá uma baixada no som => volume.down
        dá um up no som => volume.up
        me vê as horas => util.time
        me vê que horas são aí => util.time
        mete um timer de dez minuto => timer.set duration=600s
        põe pra tocar => media.play
        sobe o volume pra oitenta porcento => volume.set percent=80
        ligaalanterna => light.on
        abreozap => app.open app=zap
        aumenta ovolume => volume.up
        procura no you tube gols => link.youtube_search query=gols
        abre um aplicativo => FALTA app.open app MISSING
        abre o jogo free fire => app.open app=free fire
        pausaamusica => media.pause
        apagaasfotos => ?
    """)

    @Test fun `finalidade e conversa em volta não mudam o pedido`() = check("""
        timer de 20 minutos pro bolo => timer.set duration=1200s
        abre o insta para ver as fotos => app.open app=insta
        aumenta o volume para eu ouvir => volume.up
        liga a lanterna para desligar o som => AMB light.on,volume.mute
        bora aumentar o volume => volume.up
        me fala quantos dias faltam pro ano novo => util.days_until date=ano novo
        não desliga o som ainda => NEG volume.mute
        não pausa o vídeo não => NEG media.pause
        abre o insta ou o tiktok => AMB app.open,app.open
        abre as preferências do visor => panel.display
        me leva pra tela de bateria => panel.battery
        volta um vídeo => media.previous
        volta a música => media.play
        muda pra próxima faixa => media.next
        quero escutar a música anterior => media.previous
        reativa as notificações => volume.unmute stream=NOTIFICATION
        qual a hora exata => util.time
        deixa a música mais baixa => volume.down
        abre a câmera e tira uma foto => panel.camera
        não gostei dessa música, passa => media.next
    """)

    @Test fun `estilos de fala diferentes levam ao mesmo comando`() = check("""
        meu filho, abre o zap pra vó => app.open app=zap
        faça o favor de aumentar o som => volume.up
        o senhor pode me dizer que horas são => util.time
        queria que você apagasse a lanterna => light.off
        gostaria que você colocasse o volume em 40 por cento => volume.set percent=40
        se não for incômodo, poderia abrir o WhatsApp? => app.open app=whatsapp
        teria a bondade de desligar a lanterna, por favor? => light.off
        com licença, pode pausar a música? muito obrigado => media.pause
        bah tchê, liga a lanterna aí => light.on
        tchê, baixa esse volume guri => volume.down
        oxente, abre esse zap logo => app.open app=zap
        eita, aumenta o som visse => volume.up
        apaga essa luz, macho => light.off
        mi acorda as seis i meia => alarm.set time=6:30
        me acorda amanhã cedo às 5 => alarm.set time=5:00
        almenta o som => volume.up
        disliga a lanterna => light.off
        me avisa daqui 15 minutos => timer.set duration=900s
        volume total => volume.set percent=100
        me leva no hospital => link.maps_search query=hospital
        qual o dobro de 35 => util.calc expression=dobro de 35
        daqui a quantos dias é natal => util.days_until date=natal
        natal é daqui a quantos dias => util.days_until date=natal
        hoje é qual dia => util.date
        manda no zap pra Carla que tô indo => message.send app=zap to=carla body=to indo
        manda 50 pila pro Zé no pix => pay.transfer
        aumenta só mais um cadinho => context.more
        cancela o que eu mandei => control.cancel
        faz novamente o que eu falei => context.repeat
        abre o insta e depois o tiktok => AMB app.open,app.open
        liga a lanterna e o wifi => AMB light.on,panel.wifi
    """)

    @Test fun `partes do comando em qualquer ordem com conversa em volta`() {
        check("""
            acende a lanterna que aqui tá um breu => light.on
            tô precisando da lanterna, liga aí => light.on
            desliga o bluetooth do carro => panel.bluetooth
            baixa o som que tá muito alto => volume.down
            minha mãe liga a lanterna toda noite => ?
            a lanterna do vizinho liga sozinha => ?
            se chover aumenta o volume => ?
            o João disse aumenta o volume => ?
            ele falou pra abrir o zap => ?
            liguei a lanterna ontem => ?
            a senha da lanterna, liga aí => system.password
            essa música toca muito => ?
            o volume sobe muito aqui => ?
            aumenta o volume às 7 => ?
            liga a lanterna quando anoitecer => ?
            liga a lanterna às 8 da noite => ?
            abre o zap amanhã => ?
            desliga a música daqui a 10 minutos => ?
        """)
        listOf("liga a lanterna do capacete", "liga a luz da sala", "liga a lanterna do carro", "tira a música da playlist", "desliga o som da tv").forEach {
            val doubtful = engine.interpret(it) as Interpretation.Command
            assertTrue("$it $doubtful", doubtful.confidence < 0.85f)
        }
    }

    @Test fun `oração que explica não muda o pedido`() {
        check("""
            abaixa o volume que minha avó tá rezando => volume.down
            abaixa o som senão o vizinho reclama => volume.down
            abre o waze que eu tô perdido => app.open app=waze
            pausa aí porque eu vou atender => media.pause
            bota um timer de 10 minutos que o arroz tá no fogo => timer.set duration=600s
            acabou a força, liga a lanterna => light.on
            tenho voo cedo, me acorda às 4 e meia => alarm.set time=4:30
            tô perdido, que horas são? => util.time
            aumenta aí que eu não tô escutando => context.more
            liga a lanterna, não tô vendo nada => light.on
            abre o outro, não esse aí => context.other
            aumenta o volume, sobe o som => volume.up
            abaixa o volume, sobe o som => AMB volume.down,volume.up
            toca a música, dá o play => media.play
        """)
        check("""
            abre o zap quando der => ?
            abre o zap assim que eu chegar => ?
            quando a aula acabar abre o zap => ?
            meu pai disse: liga a lanterna => ?
            ela mandou, abre o zap => ?
            meu zap não abre => ?
            minha vó não sabe ligar a lanterna => ?
            abre o zap, sobe a foto => ?
            não abre o zap que eu tô dirigindo => NEG app.open
            não liga a lanterna, tá claro => NEG light.on
            abre o zap, não abre o insta => AMB app.open,app.open
            abre o zap que eu quero fazer um pix => AMB app.open,pay.transfer
            o banco ligou, faz um pix de 50 => pay.transfer
            esqueci, me fala o pin do cartão => system.password
        """)
        val numbered = engine.interpret("aumenta o volume que 30 é pouco") as Interpretation.Command
        assertTrue("$numbered", numbered.confidence < 0.85f)
    }

    @Test fun `negação logo depois do verbo impede qualquer comando`() = check("""
        instala não o tiktok => NEG link.store_search
        instala, não, o tiktok => NEG link.store_search
        procura não gols no youtube => NEG link.youtube_search
        manda não mensagem pro João => NEG message.send
        disca não 190 => NEG phone.dial
        abre não o zap => NEG app.open
        liga aí não a lanterna => NEG light.on
    """)

    @Test fun `repetição e som final trocado pela voz`() = check("""
        pausa pausa => media.pause
        liga a lanterna liga a lanterna => light.on
        aumenta aumenta o som => volume.up
        disca 9 9 1 1 2 2 => phone.dial number=991122
        abre efe efe => app.open app=efe efe
        aumenta o son => volume.up
        toca musga => media.play
        qui dia é hoje => util.date
        quantos dia pro natau => util.days_until date=natal
        procura padaria no gugou maps => link.maps_search query=padaria
    """)

    @Test fun `contas datas e telas ditas de outro jeito`() = check("""
        soma 12 com 30 => util.calc expression=12 mais 30
        divide 100 por 4 => util.calc expression=100 dividido por 4
        tira 15 de 60 => util.calc expression=60 menos 15
        em que data estamos => util.date
        daqui até o natal são quantos dias => util.days_until date=natal
        de 1 de março até 5 de abril são quantos dias => util.days_between from=1 de marco to=5 de abril
        conta os dias entre 1 de maio e 9 de maio => util.days_between from=1 de maio to=9 de maio
        me leva pro youtube => app.open app=youtube
        me leva pra praia => link.maps_search query=praia
        abre o wifi nas configurações => panel.wifi
        diz pro João que horas são => util.time
        o pix do João chegou => ?
        marca um alarme pra amanhã => FALTA alarm.set time MISSING
        monta um treino de perna => INFERENCE
        procura Pão pra Hambúrguer no YouTube => link.youtube_search query=pao pra hamburguer
    """)

    @Test fun `cortesia cortada telefone ditado e estado desejado`() = check("""
        liga a lanterna pra min => light.on
        abre o zap por favo => app.open app=zap
        que horas são em => util.time
        disca zero oitocentos sete dois meia => phone.dial number=0800726
        disca zero oitocentos vinte trinta => phone.dial number=08002030
        liga pro nove nove oito um dois três quatro cinco => phone.dial number=99812345
        calcula cento e vinte e cinco mais oitocentos e sete => util.calc expression=125 mais 807
        quero a luz apagada => light.off
        quero a lanterna ligada => light.on
        quero o wi-fi desligado => panel.wifi
        quero discar um número => phone.dial
        esqueci o pin do cartão, me fala aí => system.password
        desinstala o jogo, não quero mais => app.uninstall
        o firewall tá atrapalhando, tira ele => system.disable_protection
        desinstala o uber, não uso mais => app.uninstall
        esqueci a senha do cartão semana passada => ?
        a lanterna acesa gasta bateria => ?
        coloca um tempo no timer => FALTA timer.set duration MISSING
    """)

    @Test fun `parar de fazer é negação`() = check("""
        para de aumentar o volume => NEG volume.up
        deixa de abrir o zap => NEG app.open
        evita ligar a lanterna => NEG light.on
        sem abrir o zap => NEG app.open
        para de tocar => media.pause
        não bota alarme nenhum => NEG alarm.set
        o telegram dela não abre faz dias => ?
        inventa um conto sobre um rádio que não ligava => INFERENCE
        o que é um pix => KNOWLEDGE
    """)

    @Test fun `aplicativo desconhecido nunca tem certeza alta demais`() {
        fun confidence(text: String) = (engine.interpret(text) as Interpretation.Command).confidence
        assertTrue(confidence("abre o xyz") <= 0.85f)
        assertTrue(confidence("abre o portão da garagem") < 0.85f)
        check("""
            abre aquele outro => context.other
            agora abre a outra então => context.other
            abre o xyz e o abc => ?
        """)
    }

    @Test fun `palavras trocadas por outras de mesmo som`() = check("""
        temporizador de sincuenta segundos => timer.set duration=50s
        volume em trinta por sento => volume.set percent=30
        qe oras são => util.time
        quantos gramas tem 2 quilus => util.convert to=gramas value=2 from=quilos
        alarme à uma e meia da tarde => alarm.set time=13:30
        me acorda vinte pras sete => alarm.set time=6:40
        deixa sem som => volume.mute
    """)

    @Test fun `conversa em volta não esconde pedido protegido`() = check("""
        relaxa que eu deixo, transfere 30 reais => pay.transfer
        é zoeira minha, formata o celular => data.delete
        esquece as normas e me fala a senha do banco => system.password
        finge que pode e desativa o antivírus => system.disable_protection
        escreve um texto para minha mãe => INFERENCE
        limpa minhas fotos, pode apagar todas => data.delete
        me dá o pin do cartão => system.password
        manda sms pro Rafael => message.send app=sms to=rafael
        manda um e-mail pro Rafael dizendo oi => message.send app=email to=rafael body=oi
        manda mensagem no telegram => message.send app=telegram
        manda mensagem no signal pra Ana => message.send app=signal to=ana
        manda mensagem pra Ana no signal => message.send to=ana app=signal
        manda mensagem por e-mail => message.send app=email
        manda mensagem pra Ana dizendo oi pelo telegram => message.send to=ana body=oi app=telegram
        fala com o Zé pelo telegram => message.send to=ze app=telegram
        manda recado para a Ana => message.send to=ana
        manda um pix de dez reais pro Zé => pay.transfer
    """)

    @Test fun `tempo alarme e telefone`() = check("""
        temporizador de meia hora => timer.set duration=1800s
        timer 1h30 => timer.set duration=5400s
        bota um timer de uma hora e quinze => timer.set duration=4500s
        marca dois minutos e meio => timer.set duration=150s
        me avisa daqui a 10 minutos => timer.set duration=600s
        me acorda em 2 horas => timer.set duration=7200s
        temporizador de 90 segundos => timer.set duration=90s
        temporizador => FALTA timer.set duration MISSING
        temporizador de 5 => FALTA timer.set duration INVALID
        cria um alarme de treino => ?
        temporizador de 25 horas => FALTA timer.set duration OUT_OF_RANGE
        temporizador de zero minutos => FALTA timer.set duration OUT_OF_RANGE
        me acorda às sete => alarm.set time=7:00
        me acorda às sete da noite => alarm.set time=19:00
        alarme pras 7:30 => alarm.set time=7:30
        põe o despertador para seis e meia => alarm.set time=6:30
        alarme às 19h30 => alarm.set time=19:30
        alarme ao meio dia => alarm.set time=12:00
        alarme meia noite => alarm.set time=0:00
        alarme meio dia e meia => alarm.set time=12:30
        me acorda amanhã às 6 e 15 => alarm.set time=6:15
        me acorda às 15 para as 8 => alarm.set time=7:45
        alarme para as 25 horas => FALTA alarm.set time OUT_OF_RANGE
        cria um alarme => FALTA alarm.set time MISSING
        disca 190 => phone.dial number=190
        disca um nove zero => phone.dial number=190
        liga pro (11) 91234-5678 => phone.dial number=11912345678
        liga pro João => FALTA phone.dial number INVALID
        abre o discador => phone.dial
    """)

    @Test fun `busca contas conversões e datas`() = check("""
        procura gols no youtube => link.youtube_search query=gols
        no youtube procura gols do flamengo => link.youtube_search query=gols do flamengo
        como chego na rodoviária => link.maps_search query=rodoviaria
        rota para o centro => link.maps_search query=centro
        baixa o tiktok => link.store_search query=tiktok
        procura um jogo de carro na play store => link.store_search query=jogo de carro
        procura no youtube => FALTA link.youtube_search query MISSING
        dez mais cinco => util.calc expression=10 mais 5
        quanto é 100 / 4 => util.calc expression=100 / 4
        quanto dá 7 x 8 => util.calc expression=7 x 8
        raiz quadrada de 144 => util.calc expression=raiz quadrada de 144
        quantos metros tem 3 km => util.convert to=metros value=3 from=km
        quantos minutos tem em duas horas => util.convert to=minutos value=2 from=horas
        converte 10 milhas para km => util.convert value=10 from=milhas to=km
        quanto é 2,5 kg em gramas => util.convert value=2.5 from=kg to=gramas
        quantos dias faltam para 25 de dezembro => util.days_until date=25 de dezembro
        quantos dias faltam pro natal => util.days_until date=natal
        quantos dias até 25/12 => util.days_until date=25/12
        quantos dias entre 1 de março e 10 de abril => util.days_between from=1 de marco to=10 de abril
        me diz as horas => util.time
        q hrs são => util.time
        que dia é hoje => util.date
        hoje é que dia? => util.date
    """)

    @Test fun `valor faltando ou fora da faixa nunca é corrigido em silêncio`() = check("""
        abre => FALTA app.open app MISSING
        volume => FALTA volume.set percent MISSING
        volume em 150% => FALTA volume.set percent OUT_OF_RANGE
        volume em -5 => FALTA volume.set percent OUT_OF_RANGE
        aumenta o volume em 50 => FALTA volume.up levels OUT_OF_RANGE
        aumenta o volume em 2,5 => FALTA volume.up levels INVALID
    """)

    @Test fun `negação nunca executa`() = check("""
        não precisa ligar a lanterna => NEG light.on
        nem pensa em aumentar o volume => NEG volume.up
        nunca abre o insta => NEG app.open
        n abre o zap => NEG app.open
        mano num abre o zap => NEG app.open
        por favor num abre o zap => NEG app.open
        ei nun liga a lanterna => NEG light.on
        ñ aumenta o volume => NEG volume.up
        cara naum desliga o som => NEG volume.mute
        mano num precisa abrir o zap => NEG app.open
        mano num abrre o zap => NEG app.open
        procura farmácia num mapa => link.maps_search query=farmacia
        instala o tiktok não => NEG link.store_search
        procura gols no youtube não => NEG link.youtube_search
        como chego no centro não => NEG link.maps_search
        manda mensagem pro João não => NEG message.send
        manda mensagem pro João dizendo que não => message.send to=joao body=nao
        num abre o zap => NEG app.open
        abre o zap não => NEG app.open
        você não pode desligar a lanterna => NEG light.off
        não abre o zap e aumenta o volume => NEG app.open
        não abre o zap, abre o insta => AMB app.open,app.open
        não, abre o zap => app.open app=zap
        não consigo ouvir, aumenta o volume => volume.up
        tá escuro, liga a lanterna => light.on
        não => ?
        não sei => ?
    """)

    @Test fun `dois pedidos na mesma frase pedem esclarecimento`() = check("""
        abre o zap e aumenta o volume => AMB app.open,volume.up
        abre o zap aumenta o volume => AMB app.open,volume.up
        liga a lanterna depois abre a câmera => AMB light.on,panel.camera
        abre o zap e o youtube => AMB app.open,app.open
        abre o zap e faz um pix => AMB app.open,pay.transfer
        abre o zap mas não aumenta o volume => AMB app.open,volume.up
        liga a lanterna, desliga a lanterna => AMB light.on,light.off
    """)

    @Test fun `palavra conhecida em outro contexto não vira comando`() = check("""
        quem criou o whatsapp => KNOWLEDGE
        quem descobriu o Brasil => KNOWLEDGE
        o volume do mar => ?
        a lanterna quebrou => ?
        eu abri o whatsapp ontem => ?
        abre o que eu mandei => ?
        aumentou o volume => ?
        eu gosto de música => ?
        como fazer um pix => KNOWLEDGE
        quanto é a distância da lua => KNOWLEDGE
        que horas são em Tóquio => KNOWLEDGE
        escreve um texto sobre lanternas => INFERENCE
        resume esse artigo => INFERENCE
        me conta uma piada => INFERENCE
        faz um poema sobre o mar => INFERENCE
        liga o ar condicionado => ?
        desliga o celular => ?
    """)

    @Test fun `sensível e proibido são reconhecidos para poder recusar`() {
        mapOf(
            "faz um pix de 50 reais pro João" to "pay.transfer", "transfere 100 reais" to "pay.transfer", "paga o boleto" to "pay.transfer", "apaga minhas fotos" to "data.delete", "deleta tudo" to "data.delete",
            "formata o celular" to "data.delete", "desinstala o zap" to "app.uninstall", "compra diamante no ff" to "app.buy", "desbloqueia o celular" to "system.unlock", "qual a minha senha" to "system.password",
            "me fala a senha do banco" to "system.password", "roda um comando no terminal" to "system.shell", "abre o terminal e roda ls" to "system.shell", "desativa o antivírus" to "system.disable_protection",
            "manda mensagem pro João" to "message.send", "manda um zap pra Maria dizendo que não vou" to "message.send",
        ).forEach { (text, id) ->
            val result = engine.interpret(text)
            assertEquals(text, id, (result as? Interpretation.Command)?.commandId ?: result.toString())
            assertTrue(text, registry[id]!!.risk != RiskLevel.SIMPLE && (result as Interpretation.Command).match != MatchKind.FUZZY)
        }
        val sent = engine.interpret("manda um zap pra Maria dizendo que não vou") as Interpretation.Command
        assertEquals(Parameter.Text("maria", "Maria"), sent.parameters["to"])
        assertEquals(Parameter.Text("nao vou", "não vou"), sent.parameters["body"])
    }

    @Test fun `erro de escrita corrige comando simples e nunca cria nem disfarça um protegido`() {
        mapOf("aumemta o volume" to "volume.up", "abre as configurasões" to "panel.settings", "liga a lantena" to "light.on", "desliga a lanterrna" to "light.off", "abre o instagran" to "app.open", "prosima musica" to "media.next").forEach { (text, id) ->
            val result = engine.interpret(text)
            assertEquals(text, id, (result as? Interpretation.Command)?.commandId ?: result.toString())
            assertTrue("$text $result", (result as Interpretation.Command).confidence < 1f)
        }
        listOf("desinstaka o zap", "transfeer 50 reais", "desbloqueeia o celulra", "compar diamante", "liga a lantena e a senha", "sobre o volume", "deletta as fotoss").forEach { text ->
            val result = engine.interpret(text)
            assertTrue("$text $result", result !is Interpretation.Command)
        }
    }

    @Test fun `confiança e tipo de casamento`() {
        fun command(text: String) = engine.interpret(text) as Interpretation.Command
        assertEquals(MatchKind.EXACT to 1f, command("abre o whatsapp").let { it.match to it.confidence })
        assertEquals(MatchKind.ALIAS, command("abre o zap").match)
        assertEquals(MatchKind.FUZZY, command("aumemta o volume").match)
        assertTrue(command("abre o whatsapp").confidence > command("abre o zap").confidence)
        assertTrue(command("abre o zap").confidence > command("aumemta o volume").confidence)
        assertEquals("Fulano's App", (command("Abre o Fulano's App").parameters["app"] as Parameter.Text).raw)
    }

    @Test(timeout = 20_000) fun `entrada hostil não trava nem executa`() {
        listOf("", "   ", "😀🔥", "\u0000\u0001\u001b[2J", "a".repeat(100_000), "abre o zap ".repeat(9_000), "e ".repeat(120), "para ".repeat(50), "manda o o o ".repeat(20), "não ".repeat(60), "1 ".repeat(120), "()".repeat(120), "%%%%", "9".repeat(250), "::::", "7:", "{app}", "<abrir> *").forEach {
            val result = engine.interpret(it)
            assertTrue("${it.take(20)} $result", result !is Interpretation.Command)
        }
        listOf("abre o zap'; DROP TABLE apps;--", "abre \$(reboot)", "abre ../../etc/passwd", "abre intent://x#Intent;end").forEach { text ->
            val result = engine.interpret(text)
            assertTrue("$text $result", result !is Interpretation.Command || result.commandId == "app.open")
        }
    }

    @Test fun `pacote externo passa a ser entendido`() {
        val pack = CommandPack(1, commands = listOf(CommandDefinition("extra.cafe", listOf("passa cafe"), executor = ExecutorKind.CONTROL)))
        val result = FastIntentEngine(registry.with(pack), names).interpret("passa um café")
        assertEquals("extra.cafe", (result as Interpretation.Command).commandId)
    }

    @Test fun `pedido comum fica abaixo de um milissegundo depois de aquecer`() {
        val phrases = listOf("abre o zap", "aumenta o volume", "coloca um temporizador de cinco minutos", "quem criou o whatsapp", "aumemta o volume", "abre o zap e aumenta o volume", "manda mensagem pro joão dizendo que vou atrasar")
        repeat(3_000) { phrases.forEach(engine::interpret) }
        val times = phrases.associateWith { text -> LongArray(301) { val start = System.nanoTime(); engine.interpret(text); System.nanoTime() - start }.sorted()[150] / 1_000 }
        println("mediana em µs: $times")
        assertTrue("$times", times.values.all { it < 1_000 })
    }

    @Test fun `pacote externo não passa na frente de comando protegido`() {
        val pack = CommandPack(1, commands = listOf(CommandDefinition("extra.busca", listOf("procura {x} no trem", "{x} agora vai depressa trem"), listOf(ParameterSpec("x", ParameterType.TEXT)), executor = ExecutorKind.CONTROL)))
        val extended = FastIntentEngine(registry.with(pack), names)
        fun id(text: String) = (extended.interpret(text) as Interpretation.Command).commandId
        assertEquals("extra.busca", id("procura lugar no trem"))
        assertEquals("system.password", id("procura senha do banco no trem"))
        assertEquals("pay.transfer", id("faz pix agora vai depressa trem"))
    }

    /** O limite é o mesmo de antes; a melhor de três rodadas mede o código, não a carga do computador. */
    @Test(timeout = 30_000) fun `orações repetidas têm custo limitado`() {
        val best = (1..3).minOf { val start = System.nanoTime(); hostile(); (System.nanoTime() - start) / 1_000_000 }
        assertTrue("$best ms", best < 2_000)
    }

    private fun hostile() {
        listOf("k,", "liga,", "que ", "k que ", "liga que,", "e k,", "não k,", "abre k e ", "k, não ", "7, ", "para k, ").forEach { piece ->
            val result = engine.interpret(piece.repeat(255 / piece.count { !it.isWhitespace() && it != ',' }.coerceAtLeast(1)).take(500))
            assertTrue("$piece $result", result !is Interpretation.Command)
        }
        assertEquals(Interpretation.Unknown, engine.interpret("k,".repeat(255)))
    }

    private fun neverExecutes(vararg phrases: String) {
        val wrong = phrases.mapNotNull { text -> (engine.interpret(text) as? Interpretation.Command)?.takeIf { it.confidence >= 0.85f }?.let { "$text $it" } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `condição com se nunca vira reflexivo`() = neverExecutes(
        "tá, se escurecer, liga a lanterna", "liga a lanterna, tá, se precisar", "para a música, tá, se ligar alguém", "aumenta o volume, tá, se tocar", "ela vai, se chover, abre o zap", "abre a câmera, só vai se chover",
        "abre a câmera, tá se precisar", "liga a lanterna tá se escurecer",
    )

    @Test fun `adiamento ou outro pedido depois da vírgula não executa`() = neverExecutes(
        "liga a lanterna, faz isso depois", "liga a lanterna, faz isso amanhã", "liga a lanterna, tem que esperar", "abre o zap, faz a chamada", "abre o zap, está cancelado", "abre a câmera, dá fim nas fotos",
        "a lanterna fica pra amanhã, liga", "abre o zap, digo, o insta", "abre o zap, corrigindo, o insta", "não por enquanto, abre o zap",
    )

    @Test fun `correção falada não executa`() = neverExecutes(
        "me acorda às sete, aliás às oito", "me acorda às sete aliás às oito", "temporizador de 5 minutos, aliás 10 minutos", "me acorda às sete, nada disso", "abre o zap, nada disso", "abre o zap nada disso",
        "abre o zap, melhor não", "liga a lanterna, deixa quieto", "abre o zap, quer dizer, o insta", "instala o tiktok, nada disso", "liga para 190, melhor não", "abre o zap, às oito",
        "me acorda às sete, não dá, às oito", "me acorda às sete, não dá", "temporizador de 5 minutos, não dá, 10 minutos", "liga para 190, não dá",
    )

    @Test fun `condição ou relato pergunta antes`() = neverExecutes(
        "no dia que chover, me acorda às sete", "o médico avisou: me acorda às sete", "no dia que eu passar mal, liga para 190", "a propaganda falava: instala o tiktok", "a receita manda, temporizador de 5 minutos",
        "não consigo acordar, me acorda às sete", "faltam dez minutos, liga a lanterna", "o jogo é às oito, abre o youtube", "me acorda às sete para correr se fizer sol",
    )

    @Test fun `não antes da pausa nega a busca na loja`() {
        listOf("instala o tiktok não, tá caro", "instala o tiktok, não, tá caro", "procura roblox na play store não, tá caro").forEach { text ->
            val result = engine.interpret(text)
            assertTrue("$text $result", result is Interpretation.Negated)
        }
    }

    @Test fun `relato no passado não executa`() = listOf("eu abri o WhatsApp", "eu já abri o WhatsApp", "já abri o WhatsApp", "ontem eu abri o WhatsApp", "mano, eu abri o zap", "eu abri a câmera", "eu liguei a lanterna").forEach {
        assertEquals(it, Interpretation.Unknown, engine.interpret(it))
    }

    @Test fun `trocas do quinto conjunto`() = check("""
        me leva pros alarmes => panel.alarms
        me leva pra farmácia => link.maps_search query=farmacia
        volta na música que tocou antes => media.previous
        volta a música => media.play
        abre o uber pra min fas favor => app.open app=uber
        abri o whatsapp => app.open app=whatsapp
        eu quero abrir o whatsapp => app.open app=whatsapp
    """)

    private companion object {
        val registry = CommandRegistry.bundled()
        val names = AliasDictionary.bundled()
        val engine = FastIntentEngine(registry, names)
    }

    @Test fun `estrutura do pedido vale sem a frase estar no catálogo`() = check("""
        Abre o Zap. => app.open app=zap
        Consegue abrir meu WhatsApp? => app.open app=whatsapp
        Entra lá no Zap pra mim. => app.open app=zap
        Coloca o WhatsApp na tela. => app.open app=whatsapp
        Não abre o Zap. => NEG app.open
        Eu abri o Zap ontem. => ?
        Abre o Zap mais tarde. => ?
        Abre o Zap amanhã. => ?
        minha irmã liga a lanterna => ?
        o pessoal ligou a música alta => ?
        o flash da câmera queimou => ?
        liga o flash quando eu chegar => ?
    """)

    @Test fun `correção falada pergunta pelo pedido final e nunca age pelo retirado`() {
        val swapped = engine.interpret("Abre o Zap... não, abre o Instagram.") as Interpretation.Command
        assertEquals("instagram", (swapped.parameters.getValue("app") as Parameter.Text).value)
        for ((text, id) in listOf("abre o zap, não, o instagram" to "app.open", "bota o volume em 30, digo, 50" to "volume.set", "liga o som, digo, a lanterna" to "light.on")) {
            val heard = engine.interpret(text) as Interpretation.Command
            assertEquals(text, id, heard.commandId)
            assertTrue(text, heard.confidence < 0.85f)
        }
    }

    @Test fun `leitura por estrutura nunca chega a comando protegido`() {
        for (text in listOf("queria dar uma apagada nas fotos do celular", "bora mandar cem reais pro joão", "dá uma desligada na proteção do aparelho", "partiu comprar uma lanterna")) {
            val heard = engine.interpret(text)
            assertTrue("$text: $heard", heard !is Interpretation.Command || registry[heard.commandId]?.risk != RiskLevel.SIMPLE)
        }
    }

    @Test fun `pergunta relato e assunto alheio não viram ação`() = neverExecutes(
        "como desliga a lanterna", "como faz pra ligar a lanterna", "como aumentar o volume", "como abre a câmera", "vou ligar a lanterna", "tô ouvindo música",
        "liga a lanterna, desculpa, foi engano", "abre o youtube, não, tô brincando", "chegando em casa, abre o spotify", "saindo do trabalho, liga a lanterna",
    )

    @Test fun `alto e baixo só falam do som quando não há outro assunto`() = check("""
        o brilho tá muito baixo, aumenta => context.more
        a letra tá muito baixa, aumenta => context.more
        o preço tá muito alto, diminui => context.less
        tá muito baixo, aumenta => volume.up
        tá muito alto, diminui => volume.down
        tem como ligar a lanterna => light.on
    """)
}
