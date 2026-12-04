package com.rommyapps.empiredroid;

import android.os.Environment;
import android.util.Log;

import org.apache.commons.compress.archivers.sevenz.Port64SevenZReader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Mafia II needs the NVIDIA PhysX System Software (legacy 2.8.3 runtime). NVIDIA's licence does not let
 * us ship it, so the player brings the installer they downloaded from NVIDIA. Running that installer
 * under the engine hangs, so we unpack it on the phone instead (it is a 7-Zip payload behind the
 * NVIDIA package launcher) and lay the files and registry keys out the way its PhysX.nvi does.
 */
public final class PhysxSetup {
    private static final String TAG = "PhysxSetup";
    private static final String PF86 = "Program Files (x86)/NVIDIA Corporation/PhysX";
    private static final byte[] SIG = {0x37, 0x7A, (byte) 0xBC, (byte) 0xAF, 0x27, 0x1C};

    private PhysxSetup() {}

    /** True when the 2.8 runtime is in place: Engine/v2.8.x/PhysXCore.dll. */
    public static boolean installed(File driveC) {
        for (String pf : new String[]{"Program Files (x86)", "Program Files"}) {
            File[] vers = new File(driveC, pf + "/NVIDIA Corporation/PhysX/Engine").listFiles();
            if (vers == null) continue;
            for (File v : vers) if (v.getName().startsWith("v2.8") && new File(v, "PhysXCore.dll").isFile()) return true;
        }
        return false;
    }

    /** NVIDIA PhysX installer the player put in the game folder or in Downloads (newest first wins). */
    public static File findInstaller(File gameRoot) {
        File best = null;
        File dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        for (File root : new File[]{gameRoot, dl}) {
            File f = scan(root, 0);
            if (f != null && (best == null || f.lastModified() > best.lastModified())) best = f;
        }
        return best;
    }

    private static File scan(File dir, int depth) {
        if (dir == null) return null;
        File[] list = dir.listFiles();
        if (list == null) return null;
        File found = null;
        for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isFile() && n.contains("physx") && n.endsWith(".exe") && f.length() > 5_000_000
                    && (found == null || f.lastModified() > found.lastModified())) found = f;
        }
        if (found != null || depth >= 2) return found;
        for (File f : list) {
            if (!f.isDirectory()) continue;
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.equals("pc") || n.equals("edit") || n.startsWith("sds") || n.startsWith(".")) continue;
            File r = scan(f, depth + 1);
            if (r != null) return r;
        }
        return null;
    }

    /**
     * Unpacks the installer into the prefix. Returns null on success, otherwise a short reason for
     * the support report.
     */
    public static String install(File installer, File wineDir) {
        File driveC = new File(wineDir, "drive_c");
        File base = new File(driveC, PF86);
        final int[] copied = {0};
        final boolean[] core = {false};
        try (RandomAccessFile raf = new RandomAccessFile(installer, "r")) {
            long off = findSignature(raf);
            if (off < 0) return "not an NVIDIA PhysX package (no 7z payload)";
            // NVIDIA packs with the BCJ2 filter, which stock SevenZFile cannot decode.
            Port64SevenZReader.read(raf.getChannel(), off, new Port64SevenZReader.Visitor() {
                @Override public boolean want(String name) { return rel(name) != null; }

                @Override public void entry(String name, InputStream data) throws IOException {
                    String rel = rel(name);
                    File dst = new File(base, rel);
                    dst.getParentFile().mkdirs();
                    try (OutputStream out = new FileOutputStream(dst)) {
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = data.read(buf)) > 0) out.write(buf, 0, n);
                    }
                    copied[0]++;
                    if (rel.startsWith("Engine/v2.8") && rel.endsWith("/PhysXCore.dll")) core[0] = true;
                    // Older games look for the loader next to the system DLLs.
                    if (rel.startsWith("Common/") && !rel.contains("64"))
                        copy(dst, new File(driveC, "windows/syswow64/" + dst.getName()));
                }
            });
        } catch (OutOfMemoryError oom) {
            return "not enough memory to unpack (close other apps and try again)";
        } catch (Exception ex) {
            Log.w(TAG, "install", ex);
            return "unpack failed: " + ex;
        }
        if (!core[0]) return "package has no 2.8 runtime (" + copied[0] + " files)";
        try {
            writeRegistry(new File(wineDir, "system.reg"));
        } catch (IOException ex) {
            return "registry: " + ex;
        }
        return null;
    }

    /** Path under the PhysX install folder for the runtime parts Mafia II uses, else null. */
    private static String rel(String name) {
        name = name.replace('\\', '/');
        int at = name.indexOf("PhysX/files/");
        if (at < 0) return null;
        String rel = name.substring(at + "PhysX/files/".length());
        // Common loaders + legacy 2.x engines; PhysX 3 / APEX GPU modules are not used by Mafia II.
        return rel.startsWith("Common/") || rel.startsWith("Engine/v2.") ? rel : null;
    }

    private static long findSignature(RandomAccessFile raf) throws IOException {
        long len = Math.min(raf.length(), 16L << 20);
        byte[] buf = new byte[(int) len];
        raf.seek(0);
        raf.readFully(buf);
        outer:
        for (int i = 0; i + SIG.length <= buf.length; i++) {
            for (int j = 0; j < SIG.length; j++) if (buf[i + j] != SIG[j]) continue outer;
            return i;
        }
        return -1;
    }

    private static void copy(File src, File dst) throws IOException {
        dst.getParentFile().mkdirs();
        try (InputStream in = new java.io.FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = in.read(b)) > 0) out.write(b, 0, n);
        }
    }

    /** Same keys PhysX.nvi adds, for both registry views; CPU simulation since phones have no CUDA. */
    private static void writeRegistry(File reg) throws IOException {
        String text = reg.isFile() ? new String(java.nio.file.Files.readAllBytes(reg.toPath()), StandardCharsets.UTF_8) : "";
        if (text.contains("Port64 PhysX")) return;
        String path = "C:\\\\Program Files (x86)\\\\NVIDIA Corporation\\\\PhysX\\\\Engine";
        long t = System.currentTimeMillis() / 1000;
        String ver = String.format(Locale.ROOT, "dword:%08x", 9260703);
        StringBuilder sb = new StringBuilder("\n;; Port64 PhysX\n");
        for (String root : new String[]{"Software\\\\AGEIA Technologies", "Software\\\\Wow6432Node\\\\AGEIA Technologies"}) {
            sb.append('[').append(root).append("] ").append(t).append('\n')
              .append("\"HwSelection\"=\"CPU\"\n")
              .append("\"PhysXCore Path\"=\"").append(path).append("\"\n")
              .append("\"PhysX Version\"=").append(ver).append('\n')
              .append("\"PhysX (GPU) Version\"=").append(ver).append('\n')
              .append("\"PhysX BuildCL\"=dword:00000000\n\n");
            sb.append('[').append(root).append("\\\\PhysX_A32_Engines] ").append(t).append('\n');
            String[][] engines = {{"2.7.1", "2b"}, {"2.7.3", "35"}, {"2.7.4", "21"}, {"2.7.5", "28"},
                    {"2.7.6", "21"}, {"2.8.0", "2a"}, {"2.8.1", "36"}, {"2.8.3", "2b"}};
            for (String[] e : engines) sb.append('"').append(e[0]).append("\"=dword:000000").append(e[1]).append('\n');
            sb.append('\n');
        }
        for (String root : new String[]{"Software\\\\NVIDIA Corporation", "Software\\\\Wow6432Node\\\\NVIDIA Corporation"}) {
            sb.append('[').append(root).append("\\\\PhysX_SystemSoftware] ").append(t).append('\n')
              .append("\"PhysX (GPU) Version\"=\"9.26.0703\"\n")
              .append("\"PhysXCore Path\"=\"").append(path).append("\"\n\n");
        }
        try (OutputStream out = new FileOutputStream(reg, true)) {
            out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
        }
    }
}
