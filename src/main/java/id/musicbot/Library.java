package id.musicbot;

import java.io.File;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Lagu yang disimpan di folder plugins/MusicBot/songs. */
public class Library {

    private static final Set<String> EXTENSIONS =
            Set.of("mp3", "ogg", "wav", "flac", "m4a", "opus", "webm", "aac");

    private final File folder;

    public Library(File folder) {
        this.folder = folder;
        folder.mkdirs();
    }

    public File folder() {
        return folder;
    }

    public List<File> list() {
        File[] files = folder.listFiles(f -> {
            if (!f.isFile()) return false;
            String name = f.getName();
            String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
            return EXTENSIONS.contains(ext);
        });
        if (files == null) return List.of();
        Arrays.sort(files, Comparator.comparing(f -> f.getName().toLowerCase(Locale.ROOT)));
        return List.of(files);
    }

    /** Cocokkan "#3" (nomor di /music list) atau nama lagu persis. Null jika tidak ada. */
    public File find(String query) {
        List<File> files = list();
        if (query.matches("#\\d{1,6}")) {
            int index = Integer.parseInt(query.substring(1)) - 1;
            return index >= 0 && index < files.size() ? files.get(index) : null;
        }
        for (File f : files) {
            if (nameOf(f).equalsIgnoreCase(query) || f.getName().equalsIgnoreCase(query)) return f;
        }
        return null;
    }

    public static String nameOf(File file) {
        String name = file.getName();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }
}
