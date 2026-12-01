package id.musicbot;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Pembungkus program yt-dlp. Semua method di sini memblokir: panggil dari thread async. */
public class YtDlp {

    private static final Pattern VIDEO_ID = Pattern.compile("[A-Za-z0-9_-]{11}");
    private static final Pattern YOUTUBE_URL = Pattern.compile(
            "https?://(www\\.|m\\.|music\\.)?(youtube\\.com|youtu\\.be)/\\S+", Pattern.CASE_INSENSITIVE);
    private static final String PRINT = "%(id)s\t%(duration)s\t%(title)s";

    private final String binary;
    private final List<String> extraArgs;
    private final File cache;
    private final long cacheLimitBytes;
    private final ConcurrentHashMap<String, Object> locks = new ConcurrentHashMap<>();

    public YtDlp(String binary, List<String> extraArgs, File cache, long cacheLimitBytes) {
        this.binary = binary;
        this.extraArgs = extraArgs;
        this.cache = cache;
        this.cacheLimitBytes = cacheLimitBytes;
        cache.mkdirs();
    }

    /** Cari lagu dari judul/penyanyi, atau baca info dari link YouTube. */
    public Track search(String query) throws IOException, InterruptedException {
        // Link selain YouTube diperlakukan sebagai kata pencarian, agar player
        // tidak bisa menyuruh server membuka alamat sembarangan.
        String target = YOUTUBE_URL.matcher(query).matches() ? query : "ytsearch1:" + query;
        List<Track> found = parse(run(60, List.of(
                "--flat-playlist", "--playlist-items", "1", "--no-playlist", "--print", PRINT, "--", target)));
        if (found.isEmpty()) throw new IOException("Lagu tidak ditemukan");
        return found.get(0);
    }

    /** Lagu terkait dari YouTube Mix, untuk autoplay. */
    public Track related(String videoId, Set<String> played, long maxSeconds)
            throws IOException, InterruptedException {
        String url = "https://www.youtube.com/watch?v=" + videoId + "&list=RD" + videoId;
        for (Track t : parse(run(60, List.of(
                "--flat-playlist", "--yes-playlist", "--playlist-items", "1:25", "--print", PRINT, "--", url)))) {
            if (!played.contains(t.key()) && t.seconds() > 0 && t.seconds() <= maxSeconds) return t;
        }
        return null;
    }

    /** Unduh audio ke cache (atau pakai yang sudah ada). */
    public File fetch(String videoId) throws IOException, InterruptedException {
        if (!VIDEO_ID.matcher(videoId).matches()) throw new IOException("ID video tidak valid");
        synchronized (locks.computeIfAbsent(videoId, k -> new Object())) {
            File existing = cached(videoId);
            if (existing != null) {
                existing.setLastModified(System.currentTimeMillis());
                return existing;
            }
            run(300, List.of("--no-playlist", "-f", "bestaudio/best", "--max-filesize", "200M",
                    "-o", new File(cache, "%(id)s.%(ext)s").getAbsolutePath(),
                    "--", "https://www.youtube.com/watch?v=" + videoId));
            File result = cached(videoId);
            if (result == null) throw new IOException("Unduhan gagal (file terlalu besar?)");
            trimCache(result);
            return result;
        }
    }

    /** Dipakai console: unduh link apa pun (YouTube / link file langsung) ke library sebagai mp3. */
    public void download(String url, String name, File folder, String ffmpeg)
            throws IOException, InterruptedException {
        String template = name == null ? "%(title).80s.%(ext)s" : name + ".%(ext)s";
        List<String> args = new ArrayList<>(List.of("--no-playlist", "-x", "--audio-format", "mp3",
                "--windows-filenames", "-o", new File(folder, template).getAbsolutePath()));
        if (ffmpeg.contains("/") || ffmpeg.contains("\\")) {
            args.add("--ffmpeg-location");
            args.add(ffmpeg);
        }
        args.add("--");
        args.add(url);
        run(600, args);
    }

    private File cached(String id) {
        File[] files = cache.listFiles((dir, n) -> n.startsWith(id + ".")
                && !n.endsWith(".part") && !n.endsWith(".ytdl"));
        return files == null || files.length == 0 ? null : files[0];
    }

    private synchronized void trimCache(File keep) {
        File[] files = cache.listFiles((dir, n) -> !n.endsWith(".part") && !n.endsWith(".ytdl"));
        if (files == null) return;
        long total = Arrays.stream(files).mapToLong(File::length).sum();
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (File f : files) {
            if (total <= cacheLimitBytes) return;
            if (f.equals(keep)) continue;
            long size = f.length();
            // File yang sedang diputar bisa gagal dihapus di Windows; tidak masalah.
            if (f.delete()) total -= size;
        }
    }

    private static List<Track> parse(String output) {
        List<Track> tracks = new ArrayList<>();
        for (String line : output.split("\\R")) {
            String[] p = line.split("\t", 3);
            if (p.length < 3 || !VIDEO_ID.matcher(p[0]).matches()) continue;
            long seconds = 0;
            try {
                seconds = (long) Double.parseDouble(p[1]);
            } catch (NumberFormatException ignored) {
                // "NA": durasi tidak diketahui (misalnya siaran langsung)
            }
            tracks.add(Track.youtube(p[0], p[2], seconds));
        }
        return tracks;
    }

    private String run(int timeoutSeconds, List<String> args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of(binary, "--ignore-config", "--no-warnings",
                "--encoding", "utf-8"));
        command.addAll(extraArgs);
        command.addAll(args);

        File out = Files.createTempFile("musicbot", ".out").toFile();
        File err = Files.createTempFile("musicbot", ".err").toFile();
        Process process = null;
        try {
            process = new ProcessBuilder(command).redirectOutput(out).redirectError(err).start();
            if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
                throw new IOException("yt-dlp terlalu lama (timeout)");
            }
            if (process.exitValue() != 0) {
                String message = new String(Files.readAllBytes(err.toPath()), StandardCharsets.UTF_8).strip();
                String last = message.substring(message.lastIndexOf('\n') + 1);
                throw new IOException(last.isEmpty() ? "yt-dlp gagal" : last);
            }
            return new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8);
        } finally {
            if (process != null && process.isAlive()) {
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
            out.delete();
            err.delete();
        }
    }
}
