package com.lennersanchez.mausbotandroid;

import android.content.Context;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class BootstrapManager {
    static final String DEFAULT_ENTRY = "server/openmausbot.js";

    private final Context context;

    BootstrapManager(Context context) {
        this.context = context.getApplicationContext();
    }

    File runtimeDir() {
        return new File(context.getFilesDir(), "runtime");
    }

    File dataDir() {
        return new File(context.getFilesDir(), "data");
    }

    File homeDir() {
        return new File(context.getFilesDir(), "home");
    }

    File logFile() {
        return new File(new File(context.getFilesDir(), "logs"), "runtime.log");
    }

    String entryPoint() {
        try {
            JSONObject manifest = readManifest();
            String entry = manifest.optString("entry", DEFAULT_ENTRY).trim();
            return entry.isEmpty() ? DEFAULT_ENTRY : entry;
        } catch (Exception ignored) {
            return DEFAULT_ENTRY;
        }
    }

    File ensureRuntime() throws IOException {
        File runtime = runtimeDir();
        File entry = new File(runtime, entryPoint());
        String wantedVersion = manifestVersion();
        File marker = new File(runtime, ".bootstrap-version");
        String installedVersion = readText(marker);

        if (entry.isFile() && wantedVersion.equals(installedVersion)) {
            return runtime;
        }

        InputStream asset = openAsset("runtime/runtime.zip");
        if (asset == null) {
            if (entry.isFile()) {
                return runtime;
            }
            throw new IOException(
                    "Runtime payload missing: package assets/runtime/runtime.zip "
                            + "and jniLibs/arm64-v8a/libnode.so before building the APK. "
                            + "See docs/APK_TODO_ADENTRO.md.");
        }

        File staging = new File(context.getFilesDir(), "runtime-staging");
        deleteRecursively(staging);
        if (!staging.mkdirs()) {
            throw new IOException("Cannot create staging directory " + staging);
        }
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(asset))) {
            unzip(zip, staging);
        }
        if (!new File(staging, entryPoint()).isFile()) {
            deleteRecursively(staging);
            throw new IOException("runtime.zip does not contain " + entryPoint());
        }
        deleteRecursively(runtime);
        if (!staging.renameTo(runtime)) {
            throw new IOException("Cannot move extracted runtime into " + runtime);
        }
        writeText(new File(runtime, ".bootstrap-version"), wantedVersion);
        return runtime;
    }

    private JSONObject readManifest() throws Exception {
        InputStream asset = openAsset("runtime/runtime-manifest.json");
        if (asset == null) {
            return new JSONObject();
        }
        try (InputStream in = asset; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8));
        }
    }

    private String manifestVersion() {
        try {
            String version = readManifest().optString("version", "dev").trim();
            return version.isEmpty() ? "dev" : version;
        } catch (Exception ignored) {
            return "dev";
        }
    }

    private InputStream openAsset(String path) {
        try {
            return context.getAssets().open(path);
        } catch (IOException ignored) {
            return null;
        }
    }

    private static void unzip(ZipInputStream zip, File destination) throws IOException {
        String destinationPath = destination.getCanonicalPath();
        ZipEntry entry;
        byte[] buffer = new byte[64 * 1024];
        while ((entry = zip.getNextEntry()) != null) {
            File target = new File(destination, entry.getName());
            String targetPath = target.getCanonicalPath();
            if (!targetPath.equals(destinationPath)
                    && !targetPath.startsWith(destinationPath + File.separator)) {
                throw new IOException("Unsafe path in runtime.zip: " + entry.getName());
            }
            if (entry.isDirectory()) {
                if (!target.isDirectory() && !target.mkdirs()) {
                    throw new IOException("Cannot create directory " + target);
                }
            } else {
                File parent = target.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    throw new IOException("Cannot create directory " + parent);
                }
                try (BufferedOutputStream out =
                             new BufferedOutputStream(new FileOutputStream(target))) {
                    int read;
                    while ((read = zip.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            zip.closeEntry();
        }
    }

    private static String readText(File file) {
        if (!file.isFile()) {
            return "";
        }
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException ignored) {
            return "";
        }
    }

    private static void writeText(File file, String text) throws IOException {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void deleteRecursively(File file) throws IOException {
        if (!file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        if (!file.delete()) {
            throw new IOException("Cannot delete " + file);
        }
    }
}
