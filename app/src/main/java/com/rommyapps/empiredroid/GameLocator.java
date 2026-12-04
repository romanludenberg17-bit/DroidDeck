package com.rommyapps.empiredroid;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Finds the player's own copy of the game on the phone and checks that it is complete.
 * The usual support problems (wrong folder level, broken copy, damaged PhysX files,
 * non-Latin path) are reported with a plain explanation instead of a crash later.
 */
public class GameLocator {
    public static final String EXE = "mafia2.exe";
    /** SHA-256 of the GOG/Steam 2010 classic build of pc/mafia2.exe. */
    public static final String KNOWN_SHA256 = "31139a089d4bb61f4e777302c38dc7907dccbed3df4b8ca48b1ca93495cd542a";
    public static final long KNOWN_SIZE = 24338944L;

    private static final String[] ROOTS = {"/storage/emulated/0"};
    private static final int MAX_DEPTH = 5;

    /** Returns the game root (folder containing pc/mafia2.exe) or null. */
    public static File autoFind() {
        for (String r : ROOTS) {
            File root = new File(r);
            if (!root.canRead()) continue;
            File found = bfs(root);
            if (found != null) return found;
        }
        return null;
    }

    private static File bfs(File start) {
        ArrayDeque<File> queue = new ArrayDeque<>();
        ArrayDeque<Integer> depth = new ArrayDeque<>();
        queue.add(start); depth.add(0);
        while (!queue.isEmpty()) {
            File dir = queue.poll();
            int d = depth.poll();
            File root = normalize(dir);
            if (root != null) return root;
            if (d >= MAX_DEPTH) continue;
            File[] kids = dir.listFiles();
            if (kids == null) continue;
            for (File k : kids) {
                String n = k.getName();
                if (!k.isDirectory() || n.startsWith(".")) continue;
                if (d == 0 && n.equals("Android")) continue;
                queue.add(k); depth.add(d + 1);
            }
        }
        return null;
    }

    /**
     * Accepts the folder the user picked and returns the real game root:
     * handles picking the "pc" folder itself, or a parent with one nested game folder.
     */
    public static File normalize(File dir) {
        if (dir == null || !dir.isDirectory()) return null;
        if (findChild(dir, EXE) != null && dir.getName().equalsIgnoreCase("pc")) return dir.getParentFile();
        File pc = findChild(dir, "pc");
        if (pc != null && pc.isDirectory() && findChild(pc, EXE) != null) return dir;
        File[] kids = dir.listFiles();
        if (kids != null) {
            for (File k : kids) {
                if (!k.isDirectory()) continue;
                File kpc = findChild(k, "pc");
                if (kpc != null && findChild(kpc, EXE) != null) return k;
            }
        }
        return null;
    }

    static File findChild(File dir, String name) {
        File[] kids = dir.listFiles();
        if (kids == null) return null;
        for (File k : kids) if (k.getName().equalsIgnoreCase(name)) return k;
        return null;
    }

    /** Full check. Result: {ok, root, exe, edition, sizeBytes, errors:[], warnings:[]} */
    public static JSONObject verify(File picked, boolean hash) {
        JSONObject res = new JSONObject();
        JSONArray errors = new JSONArray(), warnings = new JSONArray();
        try {
            File root = normalize(picked);
            if (root == null) {
                if (definitiveEdition(picked)) {
                    errors.put(Lang.t("Это Mafia II: Definitive Edition. Она не поддерживается: нужна Mafia II Classic (2010) из Steam или GOG.", "This is Mafia II: Definitive Edition. It is not supported: you need Mafia II Classic (2010) from Steam or GOG."));
                    return finish(res, errors, warnings);
                }
                errors.put(Lang.t("В этой папке нет игры. Нужна папка, внутри которой лежит папка pc с файлом mafia2.exe.", "No game in this folder. Pick the folder that holds a pc folder with mafia2.exe inside."));
                return finish(res, errors, warnings);
            }
            res.put("root", root.getAbsolutePath());
            String path = root.getAbsolutePath();
            if (!path.matches("[\\x20-\\x7E]+"))
                errors.put(Lang.t("В пути к игре есть русские буквы или спецсимволы. Переименуйте папки латиницей, например /Games/Mafia2.", "The game path has non-Latin letters or special characters. Rename the folders in Latin letters, for example /Games/Mafia2."));
            if (path.contains(":") || path.contains("\\"))
                errors.put(Lang.t("В пути к игре есть символ «:» или «\\». Переименуйте папку.", "The game path contains \":\" or \"\\\". Rename the folder."));

            File pc = findChild(root, "pc");
            File exe = findChild(pc, EXE);
            res.put("exe", "pc/" + exe.getName());
            long size = exe.length();
            if (size < 1024 * 1024) errors.put(Lang.t("Файл mafia2.exe повреждён или скопирован не до конца (" + size + " байт).", "mafia2.exe is damaged or was not copied completely (" + size + " bytes)."));
            else if (isPe64(exe)) errors.put(Lang.t("Этот mafia2.exe 64-битный — это Definitive Edition, она не поддерживается. Нужна Mafia II Classic (2010).", "This mafia2.exe is 64-bit, which means Definitive Edition. It is not supported: you need Mafia II Classic (2010)."));
            else if (!isPe32(exe)) errors.put(Lang.t("Файл mafia2.exe не похож на исполняемый файл Windows. Скопируйте игру заново.", "mafia2.exe does not look like a Windows program. Copy the game again."));

            String edition = "Classic edition";
            if (hash && size == KNOWN_SIZE) {
                String sha = sha256(exe);
                if (!KNOWN_SHA256.equals(sha)) {
                    edition = Lang.t("Classic edition, изменённый exe", "Classic edition, modified exe");
                    warnings.put(Lang.t("mafia2.exe отличается от оригинала. Если игра не запустится, верните оригинальный файл из Steam или GOG.", "mafia2.exe differs from the original. If the game does not start, restore the original file from Steam or GOG."));
                }
            } else if (size != KNOWN_SIZE) {
                edition = Lang.t("Неизвестная версия", "Unknown version");
                warnings.put(Lang.t("Версия mafia2.exe не проверялась в лаунчере. Рекомендуем Classic edition из Steam или GOG. Definitive Edition не поддерживается.", "This mafia2.exe version has not been tested with the launcher. Classic edition from Steam or GOG is recommended. Definitive Edition is not supported."));
            }
            boolean steam = findChild(pc, "steam_api.dll") != null;
            res.put("edition", edition + (steam ? " · Steam" : Lang.t(" · без DRM", " · DRM-free")));
            res.put("steam", steam);

            File sds = findChild(pc, "sds");
            if (sds == null || !sds.isDirectory()) {
                File esds = findChild(root, "edit");
                if (esds == null) errors.put(Lang.t("Не найдены архивы игры (папка pc/sds). Скорее всего, игра скопирована не полностью.", "The game archives (pc/sds) are missing. The game was probably not copied completely."));
            } else {
                int empty = countEmpty(sds, 0);
                if (empty > 0) errors.put(Lang.t("В папке pc/sds " + empty + " пустых файлов. Копирование оборвалось, скопируйте игру ещё раз.", empty + " empty files in pc/sds. The copy was cut short; copy the game again."));
            }

            int physxBroken = 0, physxFound = 0;
            File[] pcFiles = pc.listFiles();
            if (pcFiles != null) for (File f : pcFiles) {
                String n = f.getName().toLowerCase(Locale.ENGLISH);
                if (f.isFile() && (n.startsWith("physx") || n.startsWith("nxcooking") || n.startsWith("apex"))) {
                    physxFound++;
                    if (f.length() == 0) physxBroken++;
                }
            }
            if (physxBroken > 0) errors.put(Lang.t("Файлы PhysX в папке pc повреждены (" + physxBroken + " шт. по 0 байт). Скопируйте их заново.", "PhysX files in pc are damaged (" + physxBroken + " files of 0 bytes). Copy them again."));
            if (physxFound == 0) warnings.put(Lang.t("В папке pc нет файлов PhysX. Игра может вылететь при загрузке.", "No PhysX files in pc. The game may crash while loading."));

            res.put("sizeBytes", dirSize(root, 0));
        } catch (Exception e) {
            errors.put(Lang.t("Не удалось прочитать папку: " + e.getMessage(), "Could not read the folder: " + e.getMessage()));
        }
        return finish(res, errors, warnings);
    }

    private static JSONObject finish(JSONObject res, JSONArray errors, JSONArray warnings) {
        try {
            res.put("ok", errors.length() == 0);
            res.put("errors", errors);
            res.put("warnings", warnings);
        } catch (JSONException ignored) {}
        return res;
    }

    static boolean definitiveEdition(File dir) {
        if (dir == null || !dir.isDirectory()) return false;
        File[] kids = dir.listFiles();
        if (kids == null) return false;
        for (File k : kids) {
            String n = k.getName().toLowerCase(Locale.ENGLISH);
            if (k.isFile() && n.contains("definitive") && n.endsWith(".exe")) return true;
            if (k.isDirectory() && n.equals("pc") && definitiveEdition(k)) return true;
        }
        return false;
    }

    private static boolean isPe64(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.read() != 'M' || r.read() != 'Z') return false;
            r.seek(0x3C);
            int off = Integer.reverseBytes(r.readInt());
            if (off <= 0 || off > f.length() - 6) return false;
            r.seek(off);
            if (r.readInt() != 0x50450000) return false;
            return (Short.reverseBytes(r.readShort()) & 0xffff) == 0x8664;
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isPe32(File f) {
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            if (r.read() != 'M' || r.read() != 'Z') return false;
            r.seek(0x3C);
            int off = Integer.reverseBytes(r.readInt());
            if (off <= 0 || off > f.length() - 6) return false;
            r.seek(off);
            if (r.readInt() != 0x50450000) return false;
            int machine = Short.reverseBytes(r.readShort()) & 0xffff;
            return machine == 0x14c;
        } catch (Exception e) {
            return false;
        }
    }

    private static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new FileInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static int countEmpty(File dir, int depth) {
        int c = 0;
        File[] kids = dir.listFiles();
        if (kids == null || depth > 6) return 0;
        for (File k : kids) {
            if (k.isDirectory()) c += countEmpty(k, depth + 1);
            else if (k.getName().toLowerCase(Locale.ENGLISH).endsWith(".sds") && k.length() == 0) c++;
        }
        return c;
    }

    private static long dirSize(File dir, int depth) {
        long s = 0;
        File[] kids = dir.listFiles();
        if (kids == null || depth > 8) return 0;
        for (File k : kids) s += k.isDirectory() ? dirSize(k, depth + 1) : k.length();
        return s;
    }
}
