package tech.elonext.ai.agent;

import tech.elonext.ai.util.Text;

/**
 * The maker's Android and where its settings hide what a listening assistant needs (battery, start with the phone,
 * restricted settings). Only words and public screens: nothing is changed for the owner and no private screen is opened.
 * A maker that is not here gets the plain Android path, which exists on all of them.
 */
public enum PhoneMaker {
    XIAOMI("HyperOS ou MIUI (Xiaomi, Redmi, POCO)", "Bateria › \"Sem restrições\"", "ative \"Início automático\" na tela do aplicativo e, em \"Outras permissões\", libere abrir janelas em segundo plano", "poco|redmi|xiaomi|blackshark"),
    SAMSUNG("One UI (Samsung)", "Bateria › \"Sem restrições\"", "em Bateria › Limites de uso em segundo plano, deixe o ELONEXT fora dos \"apps em suspensão\"", "samsung"),
    MOTOROLA("Android da Motorola", "Bateria › \"Sem restrições\"", "", "motorola|lenovo"),
    OPPO("ColorOS, Realme UI ou OxygenOS", "Uso da bateria › \"Permitir atividade em segundo plano\"", "ative \"Permitir início automático\" na mesma tela", "oppo|realme|oneplus"),
    VIVO("Funtouch OS ou OriginOS (vivo, iQOO)", "Bateria › \"Permitir alto consumo em segundo plano\"", "ative \"Início automático\" nas permissões do aplicativo", "vivo|iqoo"),
    HONOR("MagicOS ou EMUI (Honor, Huawei)", "Bateria › \"Inicialização\": gerencie manualmente e permita tudo", "", "honor|huawei"),
    ASUS("ZenUI ou ROG UI (ASUS)", "Bateria › \"Sem restrições\"", "permita o ELONEXT no gerenciador de início automático", "asus"),
    TRANSSION("HiOS ou XOS (Tecno, Infinix)", "Bateria › \"Sem restrições\"", "permita o ELONEXT no gerenciador de início automático", "tecno|infinix|itel"),
    GENERIC("Android padrão", "Bateria › \"Sem restrições\"", "", "");

    /** Name of the system, where to free the battery, and the extra switch some makers have (empty when there is none). */
    public final String system, battery, start;
    private final String brands;
    PhoneMaker(String system, String battery, String start, String brands) { this.system = system; this.battery = battery; this.start = start; this.brands = brands; }

    public static PhoneMaker of(String manufacturer, String brand) {
        String b = Text.fold((brand == null ? "" : brand) + " " + (manufacturer == null ? "" : manufacturer));
        for (PhoneMaker m : values()) if (!m.brands.isEmpty() && b.matches(".*\\b(?:" + m.brands + ")\\b.*")) return m;
        return GENERIC;
    }

    public String guide() { return "Na tela do aplicativo: " + battery + "." + (start.isEmpty() ? "" : " Depois, " + start + ".") + " Os nomes podem mudar um pouco conforme a versão."; }
}
