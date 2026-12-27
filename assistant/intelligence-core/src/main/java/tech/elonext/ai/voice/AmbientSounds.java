package tech.elonext.ai.voice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Everyday sounds in the owner's words (module 61). One short recording per request: it is listened to, named and
 * dropped, never stored, and what people say in it is not transcribed. The certainty is said, not hidden: a weak
 * guess is "parece" and nothing recognizable is admitted. Alarms are named, never judged as an emergency.
 */
public final class AmbientSounds {
    private AmbientSounds() {}

    public static final int RECORD_SECONDS = 6;
    static final float SURE = 0.45f, MAYBE = 0.15f;

    /** Portuguese name → AudioSet classes. Broad classes ("Animal", "Alarm") only speak when no specific one did. */
    private static final Map<String, String[]> NAMES = new LinkedHashMap<>();
    private static final Map<String, String[]> BROAD = new LinkedHashMap<>();
    static {
        name("um alarme de fumaça ou de incêndio", "Smoke detector, smoke alarm", "Fire alarm");
        name("uma sirene", "Siren", "Police car (siren)", "Ambulance (siren)", "Fire engine, fire truck (siren)", "Civil defense siren", "Emergency vehicle");
        name("um alarme de carro", "Car alarm");
        name("um despertador", "Alarm clock");
        name("uma campainha", "Doorbell", "Ding-dong", "Buzzer");
        name("alguém batendo na porta", "Knock");
        name("um telefone tocando", "Telephone", "Telephone bell ringing", "Ringtone");
        name("palmas", "Clapping", "Applause");
        name("um estalo de dedos", "Finger snapping");
        name("um choro de bebê", "Baby cry, infant cry");
        name("alguém chorando", "Crying, sobbing", "Whimper");
        name("uma risada", "Laughter", "Baby laughter", "Giggle", "Snicker", "Belly laugh", "Chuckle, chortle");
        name("tosse", "Cough", "Throat clearing");
        name("um espirro", "Sneeze");
        name("um ronco", "Snoring");
        name("um assobio", "Whistling", "Whistle");
        name("um grito", "Shout", "Yell", "Screaming", "Children shouting", "Bellow");
        name("alguém cantando", "Singing", "A capella", "Vocal music", "Male singing", "Female singing", "Child singing", "Choir");
        name("passos", "Walk, footsteps", "Run");
        name("um cachorro", "Dog", "Bark", "Yip", "Howl", "Bow-wow", "Growling", "Whimper (dog)");
        name("um gato", "Cat", "Purr", "Meow", "Caterwaul");
        name("um galo ou galinha", "Chicken, rooster", "Cluck", "Crowing, cock-a-doodle-doo");
        name("um pássaro", "Bird", "Bird vocalization, bird call, bird song", "Chirp, tweet", "Squawk", "Pigeon, dove", "Coo");
        name("um pato ou ganso", "Duck", "Quack", "Goose", "Honk");
        name("um boi ou vaca", "Cattle, bovinae", "Moo");
        name("um cavalo", "Horse", "Clip-clop", "Neigh, whinny");
        name("um porco", "Pig", "Oink");
        name("um inseto", "Insect", "Cricket", "Mosquito", "Fly, housefly", "Bee, wasp, etc.");
        name("um trovão", "Thunder", "Thunderstorm");
        name("chuva", "Rain", "Raindrop", "Rain on surface");
        name("vento", "Wind", "Wind noise (microphone)", "Rustling leaves");
        name("água correndo", "Water", "Water tap, faucet", "Sink (filling or washing)", "Bathtub (filling or washing)", "Stream", "Pour", "Waterfall", "Trickle, dribble");
        name("uma descarga", "Toilet flush");
        name("o mar", "Ocean", "Waves, surf");
        name("fogo", "Fire", "Crackle");
        name("fogos de artifício", "Fireworks", "Firecracker");
        name("uma buzina", "Vehicle horn, car horn, honking", "Toot", "Air horn, truck horn");
        name("uma moto", "Motorcycle");
        name("um caminhão ou ônibus", "Truck", "Bus");
        name("um trem ou metrô", "Train", "Rail transport", "Train horn", "Train whistle", "Subway, metro, underground");
        name("um avião ou helicóptero", "Aircraft", "Airplane", "Fixed-wing aircraft, airplane", "Helicopter", "Aircraft engine", "Jet engine");
        name("um carro", "Car", "Car passing by", "Traffic noise, roadway noise", "Motor vehicle (road)");
        name("uma furadeira ou serra", "Drill", "Power tool", "Sawing", "Chainsaw", "Jackhammer");
        name("uma martelada", "Hammer");
        name("um aspirador", "Vacuum cleaner");
        name("um secador de cabelo", "Hair dryer");
        name("um liquidificador", "Blender");
        name("um micro-ondas", "Microwave oven");
        name("um ventilador ou ar-condicionado", "Mechanical fan", "Air conditioning");
        name("louça", "Dishes, pots, and pans", "Cutlery, silverware");
        name("fritura", "Frying (food)", "Sizzle");
        name("vidro quebrando", "Shatter", "Glass");
        name("digitação", "Typing", "Computer keyboard", "Typewriter");
        name("um relógio", "Clock", "Tick", "Tick-tock");
        name("uma porta", "Door", "Slam", "Sliding door", "Creak");
        name("um sino", "Church bell", "Bell", "Bicycle bell", "Jingle bell", "Wind chime", "Chime");
        name("um violão ou guitarra", "Guitar", "Acoustic guitar", "Electric guitar");
        name("um piano ou teclado", "Piano", "Keyboard (musical)", "Electric piano");
        name("bateria ou percussão", "Drum", "Drum kit", "Snare drum", "Percussion");
        name("música", "Music", "Song", "Pop music", "Rock music", "Hip hop music", "Electronic music", "Musical instrument", "Background music");
        name("a voz de alguém", "Speech", "Male speech, man speaking", "Female speech, woman speaking", "Child speech, kid speaking", "Conversation", "Narration, monologue", "Whispering");
        name("várias pessoas falando", "Crowd", "Chatter", "Hubbub, speech noise, speech babble", "Children playing");
        broad("um alarme", "Alarm");
        broad("um animal", "Animal", "Domestic animals, pets", "Wild animals", "Livestock, farm animals, working animals", "Fowl");
        broad("um motor", "Engine", "Vehicle", "Idling", "Accelerating, revving, vroom", "Medium engine (mid frequency)", "Heavy engine (low frequency)");
        broad("um bipe", "Beep, bleep", "Ping", "Ding", "Reversing beeps");
        broad("um estouro ou uma batida forte", "Explosion", "Gunshot, gunfire", "Bang", "Boom", "Burst, pop", "Thump, thud", "Smash, crash");
    }

    private static void name(String pt, String... classes) { NAMES.put(pt, classes); }
    private static void broad(String pt, String... classes) { BROAD.put(pt, classes); }

    /** One recognized sound in Portuguese with the strongest probability among its classes. */
    public static final class Heard {
        public final String name; public final float probability;
        Heard(String n, float p) { name = n; probability = p; }
    }

    /** At most three sounds, strongest first; empty when nothing was clear enough. */
    public static List<Heard> read(List<SpeechEngines.Sound> sounds) {
        List<Heard> out = match(NAMES, sounds);
        if (out.isEmpty()) out = match(BROAD, sounds);
        out.sort((a, b) -> Float.compare(b.probability, a.probability));
        // A song has singers and instruments in it: naming the voice too says nothing new.
        boolean music = !out.isEmpty() && out.get(0).name.equals("música");
        if (music) out.removeIf(h -> h.name.equals("a voz de alguém") && h.probability < 0.3f);
        return out.size() > 3 ? new ArrayList<>(out.subList(0, 3)) : out;
    }

    private static List<Heard> match(Map<String, String[]> names, List<SpeechEngines.Sound> sounds) {
        List<Heard> out = new ArrayList<>();
        for (Map.Entry<String, String[]> e : names.entrySet()) {
            float best = 0;
            for (String c : e.getValue()) for (SpeechEngines.Sound s : sounds) if (s.label.equalsIgnoreCase(c)) best = Math.max(best, s.probability);
            if (best >= MAYBE) out.add(new Heard(e.getKey(), best));
        }
        return out;
    }

    /** "Estou ouvindo música. Parece ter também cachorro." */
    public static String describe(List<SpeechEngines.Sound> sounds, double levelDb) {
        List<Heard> h = read(sounds);
        if (h.isEmpty()) return levelDb < -58 ? "Está quase tudo em silêncio por aqui." : "Ouvi um som, mas não consegui reconhecer o que é.";
        List<String> sure = new ArrayList<>(), maybe = new ArrayList<>();
        for (Heard x : h) (x.probability >= SURE ? sure : maybe).add(x.name);
        StringBuilder b = new StringBuilder();
        if (!sure.isEmpty()) b.append("Estou ouvindo ").append(join(sure)).append('.');
        if (!maybe.isEmpty()) b.append(sure.isEmpty() ? "Parece " : " Também parece ter ").append(join(maybe)).append(sure.isEmpty() ? ", mas não tenho certeza." : ".");
        return b.toString();
    }

    /** Answers "está ouvindo um cachorro?" when a sound was named, and describes everything otherwise. */
    public static String answer(List<SpeechEngines.Sound> sounds, double levelDb, String about) {
        if (about != null) for (Heard h : read(sounds)) if (h.name.equals(about))
            return h.probability >= SURE ? "Sim, estou ouvindo " + about + "." : "Parece que sim: talvez " + about + ".";
        return (about == null ? "" : "Não ouvi " + about + ". ") + describe(sounds, levelDb);
    }

    private static String join(List<String> l) {
        return l.size() == 1 ? l.get(0) : String.join(", ", l.subList(0, l.size() - 1)) + " e " + l.get(l.size() - 1);
    }

    /** "tem um cachorro latindo?": the Portuguese name asked about, or null. */
    public static String asked(String folded) {
        String t = folded.toLowerCase(Locale.ROOT);
        for (String n : NAMES.keySet()) for (String w : n.split(" ou |[^\\p{L}-]+")) {
            String f = tech.elonext.ai.util.Text.fold(w).toLowerCase(Locale.ROOT);
            if (f.length() > 3 && !f.matches("alguem|batendo|voz|varias|pessoas|falando|carro") && t.matches(".*\\b" + java.util.regex.Pattern.quote(f) + "\\b.*")) return n;
        }
        return null;
    }
}
