package id.musicbot;

import java.io.File;

/** Satu lagu: dari YouTube (videoId terisi) atau file lokal (file terisi). */
public record Track(String title, String videoId, File file, long seconds) {

    public static Track youtube(String id, String title, long seconds) {
        return new Track(title, id, null, seconds);
    }

    public static Track local(File file) {
        return new Track(Library.nameOf(file), null, file, 0);
    }

    public boolean isLocal() {
        return file != null;
    }

    public String key() {
        return isLocal() ? "file:" + file.getName() : "yt:" + videoId;
    }

    public String display() {
        if (seconds <= 0) return title;
        return title + " (" + String.format("%d:%02d", seconds / 60, seconds % 60) + ")";
    }
}
