package tech.elonext.ai.app;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.ImageView;
import android.widget.LinearLayout;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.text.DateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import tech.elonext.ai.memory.Memory;
import tech.elonext.ai.vision.VisualMemory;

/**
 * Pictures the owner asked to keep ("guarda essa foto"), one per memory, sealed with the Keystore key of the local
 * copies, in the no-backup folder: they never leave the phone and are erased together with their memory. Everything
 * else the camera sees is discarded after the answer.
 */
final class KeptPictures implements VisualMemory.Pictures {
    private static final int SIDE = 1600;
    private final Core core;
    private final File dir;
    private final KeystoreSealer sealer = new KeystoreSealer();

    KeptPictures(Context c, Core core) { this.core = core; dir = new File(c.getNoBackupFilesDir(), "kept-pictures"); }

    private File file(long memory) { return new File(dir, memory + ".bin"); }

    @Override public boolean has(long memory) { return file(memory).isFile(); }
    @Override public void drop(long memory) { File f = file(memory); if (f.isFile() && !f.delete()) f.deleteOnExit(); }

    @Override public boolean keep(long memory) {
        VisionActivity v = VisionActivity.open;
        return v != null && v.picture(image -> core.ioThread.execute(() -> {
            try { save(memory, image); }
            catch (Exception e) {
                drop(memory);
                core.ai.audit.record("vision", "app", "foto pedida não foi guardada: " + e.getClass().getSimpleName());
                VisionAnswer.speak(core, "Não consegui guardar a foto. A descrição ficou guardada.");
            } finally { Arrays.fill(image, (byte) 0); }
        }));
    }

    private void save(long memory, byte[] image) throws Exception {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("pasta");
        File f = file(memory), tmp = new File(dir, memory + ".tmp");
        byte[] sealed = sealer.seal(image);
        try (FileOutputStream o = new FileOutputStream(tmp)) { o.write(sealed); o.getFD().sync(); }
        if (!tmp.renameTo(f)) { tmp.delete(); throw new java.io.IOException("gravar"); }
        if (core.ai.memory.get(memory) == null) drop(memory);   // erased while the picture was being taken
    }

    private Bitmap open(long memory) throws Exception {
        byte[] plain = sealer.open(Files.readAllBytes(file(memory).toPath()));
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(plain, 0, plain.length, o);
            int s = 1;
            while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= SIDE) s *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = s;
            return BitmapFactory.decodeByteArray(plain, 0, plain.length, o);
        } finally { Arrays.fill(plain, (byte) 0); }
    }

    /** What was kept, for the Imagens screen: the words, the date, the picture when there is one, and erasing. */
    void list(MainActivity a, LinearLayout col, String screen) {
        List<Memory> kept = core.ai.memory.fromSource(VisualMemory.SOURCE, 0, Long.MAX_VALUE, 100);
        Ui.add(col, Ui.label(a, "Guardado do que eu vi"));
        if (kept.isEmpty()) { Ui.add(col, Ui.muted(a, "Nada guardado. Depois de eu olhar algo, diga \"guarda isso\" para a descrição ou \"guarda essa foto\" para a imagem.")); return; }
        for (Memory m : kept) {
            LinearLayout card = Ui.card(a, Ui.body(a, m.text), Ui.muted(a, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Ui.PT).format(new Date(m.created))));
            android.view.View drop = Ui.button(a, "Apagar", false, v -> Ui.confirm(a, "Apagar", "Apaga a descrição" + (has(m.id) ? " e a foto" : "") + ". Não dá para desfazer.", "Apagar", () ->
                core.aiThread.execute(() -> { core.ai.memory.forget(m.id); core.ai.audit.record("memory", "app", "memória visual #" + m.id + " apagada"); a.runOnUiThread(() -> a.show(screen)); })));
            card.addView(has(m.id) ? Ui.actions(a, Ui.button(a, "Ver foto", false, v -> show(a, m)), drop) : Ui.actions(a, drop));
            Ui.add(col, card);
        }
    }

    private void show(MainActivity a, Memory m) {
        core.ioThread.execute(() -> {
            Bitmap b = null;
            try { b = open(m.id); } catch (Exception e) { core.ai.audit.record("vision", "app", "foto guardada não abriu: " + e.getClass().getSimpleName()); }
            Bitmap got = b;
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (got == null) { a.toast("Não consegui abrir a foto."); return; }
                ImageView v = new ImageView(a);
                v.setImageBitmap(got);
                v.setAdjustViewBounds(true);
                v.setContentDescription(m.text);
                AlertDialog d = Ui.dialog(a).setView(v).setPositiveButton("Fechar", null).show();
                if (d.getWindow() != null) d.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
            });
        });
    }
}
