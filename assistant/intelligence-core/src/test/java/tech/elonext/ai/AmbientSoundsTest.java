package tech.elonext.ai;

import org.junit.jupiter.api.Test;
import tech.elonext.ai.agent.DeviceCommands;
import tech.elonext.ai.voice.AmbientSounds;
import tech.elonext.ai.voice.SpeechEngines.Sound;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;

class AmbientSoundsTest {
    @Test
    void theCertaintyIsSaid() {
        assertEquals("Estou ouvindo um gato.", AmbientSounds.describe(Arrays.asList(new Sound("Animal", 0.9f), new Sound("Cat", 0.9f)), -30));
        assertEquals("Parece água correndo, mas não tenho certeza.", AmbientSounds.describe(Collections.singletonList(new Sound("Water", 0.4f)), -30));
        assertEquals("Estou ouvindo um animal.", AmbientSounds.describe(Collections.singletonList(new Sound("Animal", 0.6f)), -30), "a classe ampla só fala quando nenhuma específica serviu");
        assertEquals("Ouvi um som, mas não consegui reconhecer o que é.", AmbientSounds.describe(Collections.singletonList(new Sound("Cat", 0.05f)), -30));
        assertEquals("Está quase tudo em silêncio por aqui.", AmbientSounds.describe(Collections.emptyList(), -70));
        assertEquals("Sim, estou ouvindo um cachorro.", AmbientSounds.answer(Collections.singletonList(new Sound("Bark", 0.8f)), -30, "um cachorro"));
        assertEquals("Não ouvi um cachorro. Estou ouvindo um gato.", AmbientSounds.answer(Collections.singletonList(new Sound("Meow", 0.8f)), -30, "um cachorro"));
    }

    @Test
    void theOwnersPhrases() {
        for (String s : new String[]{"que barulho é esse?", "que som é esse", "qual é esse barulho", "escuta o ambiente", "o que você tá ouvindo aí?", "identifica esse som", "tá ouvindo um cachorro?"})
            assertEquals(DeviceCommands.Kind.SOUND, kind(s), s);
        for (String s : new String[]{"você tá me ouvindo?", "aumenta o som", "que som bom", "o que é som?", "escuta aqui, abre o whatsapp"})
            assertNotEquals(DeviceCommands.Kind.SOUND, kind(s), s);
    }

    private static DeviceCommands.Kind kind(String s) { DeviceCommands.Command c = DeviceCommands.parse(s); return c == null ? null : c.kind; }
}
