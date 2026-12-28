package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.core.*;
import tech.elonext.ai.governor.DeviceSnapshot;
import java.time.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Sums told the way people tell them, end to end in the assistant without a model. Every sentence was written for this test. */
class EverydayMathTest {
    private static Response say(String text) {
        try {
            ZonedDateTime at = ZonedDateTime.of(2026, 12, 22, 10, 0, 0, 0, ZoneId.of("America/Sao_Paulo"));
            Intelligence ai = new Intelligence(JdbcDb.memory(), () -> at.toInstant().toEpochMilli(), at::getZone);
            FakeLlm llm = new FakeLlm();
            llm.installed = false;
            ai.setLlmProvider(llm);
            ai.setDevice(() -> new DeviceSnapshot(7680, 4000, false, 0, 80, false, false, false, 8, 216));
            return ai.handle(Request.text(text), null);
        } catch (Exception e) { throw new AssertionError(text, e); }
    }

    private static final String[][] RIGHT = {
        {"racha 312 reais entre 6 amigos, qto da pra cada um", "52"}, {"somos 5 pessoas e a conta deu 240, quanto fica pra cada", "48"}, {"eu e mais 3 amigos vamos dividir 200 reais, quanto pra cada um", "50"},
        {"paguei 90 num fone com 25% de desconto, quanto custava sem o desconto", "120"}, {"a camisa saiu por 68 com 15% off, qual o preço normal dela", "80"}, {"o preço sem desconto é 200, com 10% off fica qto", "180"},
        {"custava 200 com 10% de desconto quanto fica", "180"}, {"quanto fica se o preço cheio é 80 e tem 25% off", "60"}, {"o rodizio deu 250 mais 12% de serviço, quanto fica", "280"},
        {"geladeira em 18x de 199,90 da quanto no total", "3598.2"}, {"o celular custa 1500 a vista ou 12x de 145, qual a diferença", "240"}, {"moto com entrada de 2000 e mais 24x de 450, quanto pago no total", "12800"}, {"1200 em 8 vezes fica quanto cada parcela", "150"},
        {"5000 a 2% ao mes composto por 3 meses da quanto", "5306.04"}, {"com 7 litros a moto roda 245 km, com 10 litros roda quantos km", "350"}, {"3 pães custam 2,40, quanto custam 10", "8"}, {"se 2 kg de arroz custam 11, 7 kg custam quanto", "38.5"},
        {"rodei 510 km com 42,5 litros, quantos km por litro", "12"}, {"meu carro faz 11 km por litro, quantos litros pra andar 330 km", "30"}, {"meu carro faz 10 km por litro e a gasolina ta 6,20, quanto gasto pra rodar 150 km", "93"}, {"andei 240 km em 3 horas, qual a velocidade media", "80"},
        {"qtos metros quadrados tem uma sala de 5,5 x 4", "22"}, {"quarto com 4 m de comprimento e 3 m de largura, qual a area", "12"}, {"area do circulo de raio 5 com pi igual a 3,14", "78.5"}, {"jardim triangular de base 10 m e altura 7 m, qual a area", "35"},
        {"quero cercar uma horta de 8 por 12 metros com 3 fios de arame, quantos metros de arame", "120"}, {"terreno quadrado de 25 metros de lado, quantos metros de muro pra cercar", "100"},
        {"cozinha de 3 por 5 metros, cada caixa de piso cobre 1,8 m2, quantas caixas", "9"}, {"parede 8x3, a lata de tinta rende 20 m2, qtas latas preciso", "2"}, {"aquario de 60 x 30 x 40 cm cabe quantos litros", "72"}, {"piscina de 6m x 3m x 1,5m leva quantos litros de agua", "27000"},
        {"minhas notas foram 7, 8,5 e 10, qual a media", "8.5"}, {"tirei 6 7 e 8 em 3 provas, qual a minha media", "7"}, {"tirei 4, 6 e 7, quanto preciso na quarta prova pra ficar com media 6", "7"}, {"tirei 7 na primeira e sao 3 provas no total, quanto preciso pra passar com media 6", "5.5"},
        {"de 5 de março de 2027 até 9 de abril de 2027 são quantos dias", "35"}, {"hoje é 10/08/2026, quantos dias faltam pra 25/08/2026", "15"},
        {"7 km sao quantos metros", "7000"}, {"1 hora e 20 minutos da quantos minutos", "80"}, {"3 horas e meia são quantos minutos", "210"}, {"meia hora são quantos segundos", "1800"}, {"2 quilos e 300 gramas dá quantos gramas", "2300"}, {"98,6 fahrenheit é quanto em celsius", "37"},
        {"36 km/h é quantos metros por segundo", "10"}, {"4 gb são quantos mb", "4096"}, {"4 gb são quantos mb usando 1000", "4000"},
        {"2x + 9 = 25, x é quanto mano", "8"}, {"descobre o x: 7x + 3 = 24", "3"}, {"6x = 3x + 21, me diz o valor de x", "7"}, {"5x = 45, x vale quanto", "9"},
        {"pensei num número, tripliquei, tirei 4 e deu 20. qual é o número", "8"}, {"pensei em um numero, somei 5, multipliquei por 2 e deu 30, que numero é esse", "10"},
        {"um terço mais um sexto dá quanto em decimal", "0.5"}, {"comi 1/4 do bolo e minha irmã 1/2, sobrou quanto do bolo", "0.25"}, {"gastei um quinto do meu salário de 2500, quanto sobrou", "2000"}, {"gastei 30% do meu salario de 2000, quanto sobra", "1400"},
        {"tinha 150 reais, gastei 37 e paguei 48, quanto sobrou", "65"}, {"paguei com 50 uma compra de 36,75, quanto é o troco", "13.25"},
    };

    @Test void answersEverydaySums() {
        List<String> wrong = new ArrayList<>();
        for (String[] c : RIGHT) { Response r = say(c[0]); if (r.route == Response.Route.REFUSE || !IaProBankTest.states(r.text, c[1])) wrong.add(c[0] + " → " + r.text); }
        assertEquals(Collections.emptyList(), wrong);
    }

    /** A number without a role, a missing piece or another subject: no result is made up. */
    private static final String[] NO_SUM = {
        "racha 312 reais entre 6 amigos com 10% de gorjeta e 20 de estacionamento, quanto pra cada", "a conta deu 240, eu paguei 50 e o resto dividimos entre 4 pessoas, quanto pra cada", "12x de 89,90 com 3% de desconto na primeira, quanto pago",
        "comprei 10x de 50 e ja paguei 3, quanto falta", "a vista é 900 e parcelado sai mais caro, qual compensa", "fiz 420 km com 35 litros em 6 horas, quantos km por litro", "sala de 6x4 com pé direito de 3, quantas caixas de piso de 2 m2",
        "quarto de 3 por 4 metros, o piso custa 45 o metro quadrado, quanto gasto", "caixa de 2m x 1m x 1m cheia até a metade, quantos litros", "caixa de 2m x 50cm x 1m, quantos litros", "tirei 5 e 6, quanto preciso pra media 7", "tirei 5 e 6 com peso 2, quanto preciso na terceira pra media 7",
        "gastei 45, 60 e 38 nas ultimas 4 semanas, qual a media por semana", "pensei num numero entre 1 e 10, qual é", "pensei num numero, elevei ao cubo e somei 2, deu 10", "comi 2/8 da pizza e tinha 3 pizzas, quanto sobrou", "gastei um terço de 900 e metade do resto, quanto sobrou", "tinha 100, gastei 20 e ganhei 30, quanto sobrou",
        "2 horas e 45 km são quantos minutos", "5 km são quantos litros", "a vista 900 ou 10x de 105 e frete de 30, qual a diferença", "o jogo foi 3 por 2, qual a media de gols", "comprei 3 camisas de 40 e 2 calças de 90, quanto deu a media", "3x + 2y = 10, x vale quanto",
        "qual o valor final de 100 sem desconto com 10% de aumento", "emprestei 1000 a 2% ao mes, quanto devo", "3 pedreiros fazem em 6 dias, quanto custam 10",
    };

    @Test void inventsNothing() {
        List<String> wrong = new ArrayList<>();
        for (String s : NO_SUM) { Response r = say(s); if (r.tools.toString().matches(".*(?:math|units|data)\\..*") && !s.startsWith("qual o valor final")) wrong.add(s + " → " + r.text); }
        assertEquals(Collections.emptyList(), wrong);
        assertFalse(say("qual o valor final de 100 sem desconto com 10% de aumento").text.contains("90,9"));
    }
}
