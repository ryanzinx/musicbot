package id.musicbot;

import de.maxhenkel.voicechat.api.BukkitVoicechatService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MusicPlugin extends JavaPlugin implements Listener {

    public enum Mode { PERSONAL, NEARBY, GLOBAL }

    private static final UUID GLOBAL_KEY = new UUID(0, 0);

    private final Map<UUID, Session> sessions = new HashMap<>();
    private ExecutorService workers;
    private Library library;
    private YtDlp ytDlp;
    private Voice voice;
    private Mode mode;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        workers = Executors.newFixedThreadPool(4);
        library = new Library(new File(getDataFolder(), "songs"));
        loadSettings();

        BukkitVoicechatService service = getServer().getServicesManager().load(BukkitVoicechatService.class);
        if (service == null) {
            getLogger().severe("Simple Voice Chat tidak ditemukan!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        voice = new Voice(this);
        service.registerPlugin(voice);

        MusicCommand handler = new MusicCommand(this);
        PluginCommand command = getCommand("music");
        command.setExecutor(handler);
        command.setTabCompleter(handler);
        getServer().getPluginManager().registerEvents(this, this);

        checkTool(getConfig().getString("yt-dlp-path", "yt-dlp"), "--version");
        checkTool(getConfig().getString("ffmpeg-path", "ffmpeg"), "-version");
    }

    @Override
    public void onDisable() {
        stopAll();
        if (workers != null) workers.shutdownNow();
    }

    /** Baca ulang config. Semua musik dihentikan. */
    public void loadSettings() {
        reloadConfig();
        stopAll();
        try {
            mode = Mode.valueOf(getConfig().getString("mode", "personal").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            getLogger().warning("Mode tidak dikenal, memakai 'personal'");
            mode = Mode.PERSONAL;
        }
        ytDlp = new YtDlp(getConfig().getString("yt-dlp-path", "yt-dlp"),
                getConfig().getStringList("yt-dlp-extra-args"),
                new File(getDataFolder(), "cache"),
                getConfig().getLong("cache-max-mb", 1000) * 1024 * 1024);
    }

    private void checkTool(String path, String versionFlag) {
        runAsync(() -> {
            try {
                Process p = new ProcessBuilder(path, versionFlag)
                        .redirectErrorStream(true)
                        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                        .start();
                if (p.waitFor() != 0) getLogger().severe(path + " tidak berjalan dengan benar");
            } catch (Exception e) {
                getLogger().severe("Program '" + path + "' tidak ditemukan. Lihat README. " + e.getMessage());
            }
        });
    }

    public Mode mode() { return mode; }
    public Library library() { return library; }
    public YtDlp ytDlp() { return ytDlp; }
    public Voice voice() { return voice; }

    /** Sesi milik player (diabaikan pada mode global). */
    public Session session(UUID player) {
        UUID key = mode == Mode.GLOBAL ? GLOBAL_KEY : player;
        return sessions.computeIfAbsent(key,
                k -> new Session(this, mode == Mode.GLOBAL ? null : player));
    }

    public void refreshListeners() {
        sessions.values().forEach(Session::refreshListeners);
    }

    private void stopAll() {
        sessions.values().forEach(Session::stop);
        sessions.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (mode == Mode.GLOBAL) return;
        Session session = sessions.remove(event.getPlayer().getUniqueId());
        if (session != null) session.stop();
    }

    public void runAsync(Runnable task) {
        workers.execute(task);
    }

    /** Jalankan di main thread. False jika plugin sudah mati. */
    public boolean runMain(Runnable task) {
        if (!isEnabled()) return false;
        getServer().getScheduler().runTask(this, task);
        return true;
    }

    public void send(CommandSender target, String message) {
        target.sendMessage(Component.text("[Music] ", NamedTextColor.AQUA)
                .append(Component.text(message, NamedTextColor.WHITE)));
    }
}
