package dev.agente.phone;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Dónde vive el servidor dentro de la app y cómo se saca del APK la primera vez.
 *
 * El APK trae assets/runtime.tar con el binario de Node para Android y el bundle
 * del servidor. Android no deja ejecutar nada desde assets, así que se extrae a
 * filesDir (privado de la app, sin root) y se marca el binario como ejecutable.
 */
public final class Runtime {
    public static final int PORT = 8799;

    private Runtime() {}

    public static File home(Context context) {
        return context.getFilesDir();
    }

    public static File node(Context context) {
        return new File(home(context), "runtime/node/bin/node");
    }

    public static File server(Context context) {
        return new File(home(context), "runtime/server/openmausbot.js");
    }

    /**
     * Librerías compartidas que acompañan al binario de Node.
     *
     * El binario las busca en /data/data/com.termux/files/usr/lib (así viene
     * compilado), una ruta que no existe en esta app. LD_LIBRARY_PATH se consulta
     * antes que esa ruta, así que apuntándola aquí el binario las encuentra.
     */
    public static File nodeLibDir(Context context) {
        return new File(home(context), "runtime/node/lib");
    }

    public static File dataDir(Context context) {
        return new File(home(context), "data");
    }

    public static File logFile(Context context) {
        File dir = new File(home(context), "logs");
        if (!dir.exists()) dir.mkdirs();
        return new File(dir, "server.log");
    }

    public static boolean staged(Context context) {
        return node(context).canExecute() && server(context).exists();
    }

    /** Extrae runtime.tar una sola vez; deja una marca para no repetirlo en cada arranque. */
    public static void stage(Context context) throws IOException {
        File marker = new File(home(context), ".runtime-staged");
        if (marker.exists() && staged(context)) return;

        File tar = new File(context.getCacheDir(), "runtime.tar");
        try (InputStream in = context.getAssets().open("runtime.tar");
             OutputStream out = new FileOutputStream(tar)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        }

        // toybox (incluido en Android) sabe leer tar; no hace falta empaquetar un extractor.
        Process process;
        try {
            process = new ProcessBuilder("tar", "-xf", tar.getAbsolutePath(), "-C", home(context).getAbsolutePath())
                    .redirectErrorStream(true)
                    .start();
        } catch (IOException error) {
            throw new IOException("no pude ejecutar tar para extraer el runtime: " + error.getMessage(), error);
        }
        try {
            int code = process.waitFor();
            if (code != 0) throw new IOException("tar terminó con código " + code);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("extracción interrumpida", interrupted);
        } finally {
            tar.delete();
        }

        File node = node(context);
        if (!node.setExecutable(true, true)) throw new IOException("no pude marcar el binario de Node como ejecutable");
        if (!staged(context)) throw new IOException("el runtime extraído no tiene node/bin/node o server/openmausbot.js");
        if (!marker.createNewFile()) throw new IOException("no pude escribir la marca de runtime");
    }
}
