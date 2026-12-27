package tech.elonext.ai.onnx;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Assumptions;
import tech.elonext.ai.vision.RgbImage;

/** Models and pictures of the dedicated-vision ITs. Pictures are only read from disk: none is in the repository. */
final class SeeFiles {
    private SeeFiles() {}

    static File model(String name) {
        String ort = System.getProperty("elx.ort", ""), see = System.getProperty("elx.see", "");
        File f = new File(see, name);
        Assumptions.assumeTrue(!ort.isEmpty() && !see.isEmpty() && f.isFile(), "modelo ausente: " + name);
        return f;
    }

    static File images(String sub) {
        String dir = System.getProperty("elx.see.images", "");
        File f = new File(dir, sub);
        Assumptions.assumeTrue(!dir.isEmpty() && f.exists(), "imagens de teste ausentes: " + sub);
        return f;
    }

    static RgbImage load(File f) throws IOException {
        BufferedImage b = ImageIO.read(f);
        if (b == null) throw new IOException("imagem ilegível: " + f.getName());
        BufferedImage rgb = new BufferedImage(b.getWidth(), b.getHeight(), BufferedImage.TYPE_INT_RGB);
        rgb.createGraphics().drawImage(b, 0, 0, java.awt.Color.WHITE, null);
        return new RgbImage(b.getWidth(), b.getHeight(), rgb.getRGB(0, 0, b.getWidth(), b.getHeight(), null, 0, b.getWidth()));
    }

    /** Resident memory of this process in MB (Linux), to see what a loaded model costs. */
    static double rssMb() throws IOException {
        for (String l : java.nio.file.Files.readAllLines(new File("/proc/self/status").toPath())) if (l.startsWith("VmRSS")) return Double.parseDouble(l.replaceAll("[^0-9]", "")) / 1024;
        return -1;
    }
}
