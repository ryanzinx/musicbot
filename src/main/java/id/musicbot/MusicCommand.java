package id.musicbot;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

public class MusicCommand implements TabExecutor {

    private static final Set<String> CONTROLS = Set.of(
            "skip", "stop", "pause", "resume", "autoplay", "volume", "loop", "shuffle", "remove", "clear");
    private static final int PAGE_SIZE = 10;

    private final MusicPlugin plugin;

    public MusicCommand(MusicPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("music.use")) {
            reply(sender, "Kamu tidak punya izin.");
            return true;
        }
        if (args.length == 0) {
            help(sender);
            return true;
        }

        UUID target = sender instanceof Player p ? p.getUniqueId() : null;

        // /music for <player> <perintah...> : console/admin mengatur musik player lain
        if (args[0].equalsIgnoreCase("for")) {
            if (!admin(sender)) return true;
            if (args.length < 3) {
                reply(sender, "Pakai: music for <player> <perintah>");
                return true;
            }
            Player other = Bukkit.getPlayerExact(args[1]);
            if (other == null) {
                reply(sender, "Player tidak online.");
                return true;
            }
            target = other.getUniqueId();
            args = Arrays.copyOfRange(args, 2, args.length);
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        String rest = String.join(" ", Arrays.copyOfRange(args, 1, args.length)).strip();

        switch (sub) {
            case "help" -> help(sender);
            case "list" -> list(sender, rest);
            case "download", "add" -> download(sender, args);
            case "delete" -> delete(sender, rest);
            case "reload" -> {
                if (admin(sender)) {
                    plugin.loadSettings();
                    reply(sender, "Config dimuat ulang. Mode: " + plugin.mode().name().toLowerCase(Locale.ROOT));
                }
            }
            case "play", "queue", "now", "skip", "stop", "pause", "resume", "autoplay",
                 "volume", "loop", "shuffle", "remove", "clear" -> {
                boolean global = plugin.mode() == MusicPlugin.Mode.GLOBAL;
                if (target == null && !global) {
                    reply(sender, "Dari console pakai: music for <player> " + sub + " ...");
                    return true;
                }
                if (global && CONTROLS.contains(sub) && !sender.hasPermission("music.dj")) {
                    reply(sender, "Mode global: perintah ini khusus DJ (music.dj).");
                    return true;
                }
                playback(sender, target, sub, rest);
            }
            default -> help(sender);
        }
        return true;
    }

    private void playback(CommandSender sender, UUID target, String sub, String rest) {
        if (sub.equals("play")) {
            play(sender, target, rest);
            return;
        }
        Session s = plugin.session(target);
        switch (sub) {
            case "queue" -> {
                reply(sender, "Diputar: " + (s.current() == null ? "-" : s.current().display()));
                List<Track> queue = s.queue();
                if (queue.isEmpty()) reply(sender, "Antrean kosong.");
                for (int i = 0; i < queue.size(); i++) reply(sender, (i + 1) + ". " + queue.get(i).display());
            }
            case "now" -> reply(sender, s.current() == null ? "Tidak ada lagu."
                    : s.current().display() + (s.paused() ? " [pause]" : "")
                    + " | volume " + s.volume() + " | autoplay " + onOff(s.autoplay())
                    + " | loop " + onOff(s.loop()));
            case "skip" -> {
                reply(sender, "Lagu dilewati.");
                s.skip();
            }
            case "stop" -> {
                s.stop();
                reply(sender, "Musik dihentikan dan antrean dikosongkan.");
            }
            case "pause" -> {
                s.setPaused(true);
                reply(sender, "Dijeda.");
            }
            case "resume" -> {
                s.setPaused(false);
                reply(sender, "Dilanjutkan.");
            }
            case "autoplay" -> {
                boolean value = toggle(rest, s.autoplay());
                reply(sender, "Autoplay " + onOff(value));
                s.setAutoplay(value);
            }
            case "loop" -> {
                s.setLoop(toggle(rest, s.loop()));
                reply(sender, "Loop " + onOff(s.loop()));
            }
            case "volume" -> {
                Integer value = number(rest);
                if (value != null) s.setVolume(value);
                reply(sender, "Volume: " + s.volume());
            }
            case "shuffle" -> {
                s.shuffle();
                reply(sender, "Antrean diacak.");
            }
            case "remove" -> {
                Integer n = number(rest);
                if (n == null || n < 1 || n > s.queue().size()) reply(sender, "Nomor antrean tidak valid.");
                else reply(sender, "Dihapus: " + s.queue().remove(n - 1).title());
            }
            case "clear" -> {
                s.queue().clear();
                reply(sender, "Antrean dikosongkan.");
            }
            default -> help(sender);
        }
    }

    private void play(CommandSender sender, UUID target, String query) {
        if (query.isEmpty()) {
            reply(sender, "Pakai: /music play <judul / penyanyi / link / #nomor>");
            return;
        }
        if (plugin.voice().api() == null) {
            reply(sender, "Voice chat server belum siap.");
            return;
        }
        if (plugin.mode() != MusicPlugin.Mode.GLOBAL && plugin.voice().api().getConnectionOf(target) == null) {
            reply(sender, "Player belum tersambung ke Simple Voice Chat (pasang mod-nya).");
            return;
        }

        boolean forceYoutube = query.toLowerCase(Locale.ROOT).startsWith("yt:");
        File local = forceYoutube ? null : plugin.library().find(query);
        if (local != null) {
            enqueue(sender, target, Track.local(local));
            return;
        }
        if (query.startsWith("#")) {
            reply(sender, "Nomor lagu tidak ada. Cek /music list");
            return;
        }

        String search = forceYoutube ? query.substring(3).strip() : query;
        reply(sender, "Mencari: " + search);
        Session requested = plugin.session(target);
        long max = plugin.getConfig().getLong("max-duration-seconds", 900);
        plugin.runAsync(() -> {
            try {
                Track found = plugin.ytDlp().search(search);
                plugin.runMain(() -> {
                    // Batalkan jika player keluar atau config di-reload saat mencari.
                    if (target != null && Bukkit.getPlayer(target) == null) return;
                    if (plugin.session(target) != requested) return;
                    if (found.seconds() <= 0 || found.seconds() > max) {
                        reply(sender, "Ditolak: siaran langsung atau durasi lebih dari " + max + " detik.");
                    } else {
                        enqueue(sender, target, found);
                    }
                });
            } catch (Exception e) {
                plugin.getLogger().warning("Pencarian gagal: " + e.getMessage());
                plugin.runMain(() -> reply(sender, "Pencarian gagal: " + e.getMessage()));
            }
        });
    }

    private void enqueue(CommandSender sender, UUID target, Track track) {
        if (plugin.session(target).add(track)) reply(sender, "Ditambahkan: " + track.display());
        else reply(sender, "Antrean penuh.");
    }

    private void list(CommandSender sender, String rest) {
        List<File> files = plugin.library().list();
        if (files.isEmpty()) {
            reply(sender, "Belum ada lagu. Console: music download <link> [nama]");
            return;
        }
        int pages = (files.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        Integer wanted = number(rest);
        int page = wanted == null ? 1 : Math.max(1, Math.min(pages, wanted));
        reply(sender, "Daftar lagu (halaman " + page + "/" + pages + ")");
        for (int i = (page - 1) * PAGE_SIZE; i < Math.min(files.size(), page * PAGE_SIZE); i++) {
            reply(sender, "#" + (i + 1) + " " + Library.nameOf(files.get(i)));
        }
    }

    private void download(CommandSender sender, String[] args) {
        if (!admin(sender)) return;
        if (args.length < 2 || !args[1].matches("(?i)https?://.+")) {
            reply(sender, "Pakai: music download <link> [nama lagu]");
            return;
        }
        String name = null;
        if (args.length > 2) {
            // Buang karakter yang bisa keluar folder atau dibaca sebagai template yt-dlp.
            name = String.join(" ", Arrays.copyOfRange(args, 2, args.length))
                    .replaceAll("[\\\\/:*?\"<>|%$]", "").replaceAll("^\\.+", "").strip();
            if (name.isEmpty()) name = null;
        }
        String finalName = name;
        String ffmpeg = plugin.getConfig().getString("ffmpeg-path", "ffmpeg");
        reply(sender, "Mengunduh...");
        plugin.runAsync(() -> {
            try {
                plugin.ytDlp().download(args[1], finalName, plugin.library().folder(), ffmpeg);
                plugin.runMain(() -> reply(sender, "Unduhan selesai. Cek: music list"));
            } catch (Exception e) {
                plugin.runMain(() -> reply(sender, "Unduhan gagal: " + e.getMessage()));
            }
        });
    }

    private void delete(CommandSender sender, String query) {
        if (!admin(sender)) return;
        File file = plugin.library().find(query);
        if (file == null) reply(sender, "Lagu tidak ditemukan. Pakai nama persis atau #nomor.");
        else if (file.delete()) reply(sender, "Dihapus: " + file.getName());
        else reply(sender, "Gagal menghapus (mungkin sedang diputar).");
    }

    private boolean admin(CommandSender sender) {
        if (sender.hasPermission("music.admin")) return true;
        reply(sender, "Khusus admin (music.admin).");
        return false;
    }

    private void help(CommandSender sender) {
        for (String line : new String[]{
                "/music play <judul/penyanyi/link/#nomor>  (awali yt: untuk paksa YouTube)",
                "/music skip | stop | pause | resume | now",
                "/music queue | remove <n> | clear | shuffle",
                "/music autoplay [on/off] | loop [on/off] | volume <0-100>",
                "/music list [halaman]"}) {
            reply(sender, line);
        }
        if (sender.hasPermission("music.admin")) {
            reply(sender, "/music download <link> [nama] | delete <nama/#n> | reload");
            reply(sender, "/music for <player> <perintah>");
        }
    }

    private void reply(CommandSender sender, String message) {
        plugin.send(sender, message);
    }

    private static boolean toggle(String input, boolean current) {
        if (input.equalsIgnoreCase("on")) return true;
        if (input.equalsIgnoreCase("off")) return false;
        return !current;
    }

    private static String onOff(boolean value) {
        return value ? "ON" : "OFF";
    }

    private static Integer number(String text) {
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> options = new ArrayList<>();
        if (args.length == 1) {
            options.addAll(List.of("play", "skip", "stop", "pause", "resume", "now", "queue", "remove",
                    "clear", "shuffle", "autoplay", "loop", "volume", "list", "help"));
            if (sender.hasPermission("music.admin")) options.addAll(List.of("download", "delete", "reload", "for"));
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("autoplay") || args[0].equalsIgnoreCase("loop"))) {
            options.addAll(List.of("on", "off"));
        } else if (args.length == 2 && args[0].equalsIgnoreCase("for")) {
            return null; // daftar nama player bawaan
        }
        String typed = args[args.length - 1].toLowerCase(Locale.ROOT);
        options.removeIf(o -> !o.startsWith(typed));
        return options;
    }
}
