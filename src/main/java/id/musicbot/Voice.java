package id.musicbot;

import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.VolumeCategory;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.PlayerConnectedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;

/** Sambungan ke Simple Voice Chat. */
public class Voice implements VoicechatPlugin {

    public static final String CATEGORY = "musicbot";

    private final MusicPlugin plugin;
    private volatile VoicechatServerApi api;

    public Voice(MusicPlugin plugin) {
        this.plugin = plugin;
    }

    public VoicechatServerApi api() {
        return api;
    }

    @Override
    public String getPluginId() {
        return "musicbot";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(VoicechatServerStartedEvent.class, event -> {
            api = event.getVoicechat();
            VolumeCategory category = api.volumeCategoryBuilder()
                    .setId(CATEGORY)
                    .setName("Musik")
                    .setDescription("Volume musik MusicBot")
                    .build();
            api.registerVolumeCategory(category);
        });
        // Player yang baru tersambung ke voice chat ikut mendengar lagu yang sedang diputar.
        registration.registerEvent(PlayerConnectedEvent.class,
                event -> plugin.runMain(plugin::refreshListeners));
    }
}
