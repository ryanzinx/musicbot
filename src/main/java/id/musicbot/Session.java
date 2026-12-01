package id.musicbot;

import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.audiochannel.AudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.AudioPlayer;
import de.maxhenkel.voicechat.api.audiochannel.EntityAudioChannel;
import de.maxhenkel.voicechat.api.audiochannel.StaticAudioChannel;
import de.maxhenkel.voicechat.api.opus.OpusEncoder;
import de.maxhenkel.voicechat.api.opus.OpusEncoderMode;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Level;

/**
 * Antrean dan pemutaran untuk satu pendengar (atau seluruh server pada mode global).
 * Semua field diubah hanya dari main thread, kecuali yang volatile.
 */
public class Session {

    private final MusicPlugin plugin;
    private final UUID owner; // null = sesi global

    private final LinkedList<Track> queue = new LinkedList<>();
    private final Set<String> history = new LinkedHashSet<>();

    private Track current;
    private Track last;
    private AudioPlayer player;
    private StaticAudioChannel staticChannel;
    private PcmStream stream;
    private int generation; // dinaikkan tiap ganti lagu agar hasil lama diabaikan
    private boolean busy;
    private int failures;

    private boolean autoplay;
    private boolean loop;
    private volatile boolean paused;
    private volatile float volume;

    public Session(MusicPlugin plugin, UUID owner) {
        this.plugin = plugin;
        this.owner = owner;
        this.autoplay = plugin.getConfig().getBoolean("default-autoplay");
        setVolume(plugin.getConfig().getInt("default-volume", 50));
    }

    public Track current() { return current; }
    public List<Track> queue() { return queue; }
    public boolean autoplay() { return autoplay; }
    public boolean loop() { return loop; }
    public boolean paused() { return paused; }
    public int volume() { return Math.round(volume * 100); }

    public void setVolume(int percent) {
        volume = Math.max(0, Math.min(100, percent)) / 100f;
    }

    public void setPaused(boolean value) { paused = value; }
    public void setLoop(boolean value) { loop = value; }

    public void setAutoplay(boolean value) {
        autoplay = value;
        if (value && !busy && last != null) advance();
    }

    public void shuffle() {
        Collections.shuffle(queue);
    }

    /** Tambah ke antrean. Mengembalikan false jika antrean penuh. */
    public boolean add(Track track) {
        if (queue.size() >= plugin.getConfig().getInt("max-queue", 50)) return false;
        queue.add(track);
        if (!busy) advance();
        return true;
    }

    public void skip() {
        halt();
        advance();
    }

    public void stop() {
        queue.clear();
        last = null;
        paused = false;
        halt();
    }

    /** Hentikan lagu yang sedang berjalan atau dimuat. */
    private void halt() {
        generation++;
        busy = false;
        current = null;
        release();
    }

    private void release() {
        AudioPlayer old = player;
        player = null;
        staticChannel = null;
        if (old != null) old.stopPlaying();
        if (stream != null) {
            stream.close();
            stream = null;
        }
    }

    private void advance() {
        Track next = queue.poll();
        if (next != null) {
            load(next);
        } else if (autoplay && last != null) {
            findRelated(last);
        }
    }

    private void findRelated(Track seed) {
        busy = true;
        int ticket = ++generation;
        Set<String> played = Set.copyOf(history);

        if (seed.isLocal()) {
            List<File> choices = new ArrayList<>(plugin.library().list());
            choices.removeIf(f -> played.contains(Track.local(f).key()));
            if (choices.isEmpty()) { // semua sudah diputar, mulai lagi
                history.clear();
                choices.addAll(plugin.library().list());
            }
            if (choices.isEmpty()) {
                busy = false;
                return;
            }
            load(Track.local(choices.get(ThreadLocalRandom.current().nextInt(choices.size()))));
            return;
        }

        long max = plugin.getConfig().getLong("max-duration-seconds", 900);
        plugin.runAsync(() -> {
            try {
                Track found = plugin.ytDlp().related(seed.videoId(), played, max);
                plugin.runMain(() -> {
                    if (ticket != generation) return;
                    busy = false;
                    if (!queue.isEmpty()) advance();
                    else if (found != null && autoplay) load(found);
                    else tell("Autoplay: tidak ada lagu terkait.");
                });
            } catch (Exception e) {
                plugin.runMain(() -> fail(ticket, "Autoplay gagal", e));
            }
        });
    }

    private void load(Track track) {
        busy = true;
        current = track;
        paused = false;
        int ticket = ++generation;
        tell("Memuat: " + track.display());

        String ffmpeg = plugin.getConfig().getString("ffmpeg-path", "ffmpeg");
        plugin.runAsync(() -> {
            try {
                File file = track.isLocal() ? track.file() : plugin.ytDlp().fetch(track.videoId());
                PcmStream opened = new PcmStream(ffmpeg, file);
                if (!plugin.runMain(() -> begin(ticket, track, opened))) opened.close();
            } catch (Exception e) {
                plugin.runMain(() -> fail(ticket, "Gagal memutar " + track.title(), e));
            }
        });
    }

    private void begin(int ticket, Track track, PcmStream opened) {
        if (ticket != generation) {
            opened.close();
            return;
        }
        try {
            VoicechatServerApi api = plugin.voice().api();
            AudioChannel channel = createChannel(api);
            if (channel == null) {
                opened.close();
                tell("Voice chat tidak tersambung. Musik dihentikan.");
                stop();
                return;
            }
            channel.setCategory(Voice.CATEGORY);

            OpusEncoder encoder = api.createEncoder(OpusEncoderMode.AUDIO);
            AudioPlayer created = api.createAudioPlayer(channel, encoder, () -> {
                if (paused) return new short[PcmStream.FRAME_SAMPLES];
                return opened.next(volume);
            });
            created.setOnStopped(() -> {
                encoder.close();
                opened.close();
                plugin.runMain(() -> finished(ticket));
            });

            stream = opened;
            player = created;
            last = track;
            failures = 0;
            remember(track);
            created.startPlaying();
            tell("Sedang diputar: " + track.display());
        } catch (RuntimeException e) {
            opened.close();
            fail(ticket, "Gagal memutar " + track.title(), e);
        }
    }

    private AudioChannel createChannel(VoicechatServerApi api) {
        if (api == null) return null;
        if (plugin.mode() == MusicPlugin.Mode.NEARBY && owner != null) {
            Player target = Bukkit.getPlayer(owner);
            if (target == null || api.getConnectionOf(owner) == null) return null;
            EntityAudioChannel channel = api.createEntityAudioChannel(UUID.randomUUID(), api.fromEntity(target));
            if (channel != null) {
                channel.setDistance((float) plugin.getConfig().getDouble("nearby-distance", 32));
            }
            return channel;
        }
        if (owner != null && api.getConnectionOf(owner) == null) return null;
        staticChannel = api.createStaticAudioChannel(UUID.randomUUID());
        refreshListeners();
        return staticChannel;
    }

    /** Pasang ulang daftar pendengar (mode personal dan global). */
    public void refreshListeners() {
        VoicechatServerApi api = plugin.voice().api();
        if (api == null || staticChannel == null) return;
        staticChannel.clearTargets();
        for (Player online : Bukkit.getOnlinePlayers()) {
            if (owner != null && !owner.equals(online.getUniqueId())) continue;
            VoicechatConnection connection = api.getConnectionOf(online.getUniqueId());
            if (connection != null) staticChannel.addTarget(connection);
        }
    }

    private void finished(int ticket) {
        if (ticket != generation) return;
        Track done = current;
        busy = false;
        current = null;
        release();
        if (loop && done != null) load(done);
        else advance();
    }

    private void fail(int ticket, String what, Exception e) {
        if (ticket != generation) return;
        plugin.getLogger().log(Level.WARNING, what, e);
        tell(what + ": " + e.getMessage());
        halt();
        // Berhenti setelah 3 kegagalan beruntun agar tidak mengulang tanpa henti.
        if (++failures < 3) {
            advance();
        } else {
            failures = 0;
            stop();
            tell("Terlalu banyak kegagalan, musik dihentikan.");
        }
    }

    private void remember(Track track) {
        history.remove(track.key());
        history.add(track.key());
        if (history.size() > 50) history.remove(history.iterator().next());
    }

    private void tell(String message) {
        if (owner == null) {
            plugin.getServer().getConsoleSender().sendMessage("[Music] " + message);
            for (Player p : Bukkit.getOnlinePlayers()) plugin.send(p, message);
        } else {
            Player p = Bukkit.getPlayer(owner);
            if (p != null) plugin.send(p, message);
        }
    }
}
