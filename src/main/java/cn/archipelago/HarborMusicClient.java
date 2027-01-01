package cn.archipelago;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.sounds.AbstractTickableSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;

/**
 * Smooth client-side crossfading BGM engine for Mare Universalis (海权风云).
 * Plays Title Theme on the main menu, dynamically crossfades between 16 in-world themes,
 * respects Minecraft's native MUSIC volume slider, and suppresses overlapping vanilla piano tracks.
 */
final class HarborMusicClient {
    private static volatile String serverTrack = HarborMusic.SEA_CALM;
    private static String currentKey = "";
    private static String pendingKey = "";
    private static int pendingTicks = 0;
    private static FadeMusicInstance activeTrack;
    private static FadeMusicInstance fadingTrack;
    private static int restartDelay = 0;

    private HarborMusicClient() {}

    static void onServerTrack(String track) {
        if (track != null && HarborMusic.TRACKS.containsKey(track)) {
            serverTrack = track;
        }
    }

    static void onLogout() {
        serverTrack = HarborMusic.SEA_CALM;
        pendingKey = "";
        pendingTicks = 0;
        fadeOutCurrent();
    }

    static String activeTrackKey() {
        return currentKey;
    }

    /** Suppresses vanilla Minecraft background music while on TitleScreen or inside an Archipelago world so OST never clashes! */
    static void onPlaySound(PlaySoundEvent event) {
        var sound = event.getSound();
        if (sound == null || sound.getSource() != SoundSource.MUSIC) return;
        var loc = sound.getLocation();
        if ("archipelago".equals(loc.getNamespace())) return;
        var mc = Minecraft.getInstance();
        boolean onMenu = mc.level == null && mc.getOverlay() == null && isMenuScreen(mc.screen);
        boolean inWorld = mc.level != null && Wind.hasClientSeed;
        if (onMenu || inWorld) {
            event.setSound(null);
        }
    }

    static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getSoundManager() == null) return;

        // If user turned Music volume to 0%, keep silent cleanly
        if (mc.options.getSoundSourceVolume(SoundSource.MUSIC) <= 0.001f) {
            stopAll(mc);
            return;
        }

        String desired = resolveDesiredTrack(mc);
        if (desired == null) {
            fadeOutCurrent();
            return;
        }

        // Stop vanilla MusicManager so it doesn't queue vanilla tracks underneath
        mc.getMusicManager().stopPlaying();

        // Hysteresis: switch UP into combat/boss/menu fast (10 ticks = 0.5s), switch DOWN gently (50 ticks = 2.5s)
        if (!desired.equals(currentKey)) {
            if (!desired.equals(pendingKey)) {
                pendingKey = desired;
                pendingTicks = 0;
            } else {
                pendingTicks++;
            }
            int threshold = isUrgent(desired) || currentKey.isEmpty() ? 10 : 50;
            if (pendingTicks >= threshold) {
                startTrack(mc, desired);
                pendingKey = "";
                pendingTicks = 0;
            }
        } else {
            pendingKey = "";
            pendingTicks = 0;
            // Seamlessly restart loop after a brief 2-second atmospheric breath when the track ends
            if (activeTrack == null || activeTrack.isStopped() || !mc.getSoundManager().isActive(activeTrack)) {
                if (++restartDelay >= 40) {
                    restartDelay = 0;
                    startTrack(mc, currentKey);
                }
            } else {
                restartDelay = 0;
            }
        }

        // Clean up finished fading track reference
        if (fadingTrack != null && (fadingTrack.isStopped() || !mc.getSoundManager().isActive(fadingTrack))) {
            fadingTrack = null;
        }
    }

    private static boolean isMenuScreen(net.minecraft.client.gui.screens.Screen s) {
        if (s == null) return false;
        String n = s.getClass().getSimpleName();
        return !(n.contains("LevelLoading") || n.contains("Progress") || n.contains("ReceivingLevel")
            || n.contains("ConnectScreen") || n.contains("GenericMessage"));
    }

    private static String resolveDesiredTrack(Minecraft mc) {
        if (mc.getOverlay() != null) return null;
        if (mc.level == null) {
            return isMenuScreen(mc.screen) ? HarborMusic.TITLE_THEME : null;
        }
        if (!Wind.hasClientSeed) return null;
        return serverTrack;
    }

    private static boolean isUrgent(String key) {
        return HarborMusic.BOSS_ABYSSAL.equals(key)
            || HarborMusic.BATTLE_NAVAL.equals(key)
            || HarborMusic.BATTLE_SKIRMISH.equals(key)
            || HarborMusic.ARENA_TOURNEY.equals(key)
            || HarborMusic.TITLE_THEME.equals(key);
    }

    private static void startTrack(Minecraft mc, String key) {
        SoundEvent se = HarborMusic.soundOf(key);
        if (se == null) return;
        fadeOutCurrent();
        currentKey = key;
        activeTrack = new FadeMusicInstance(se);
        mc.getSoundManager().play(activeTrack);
    }

    private static void fadeOutCurrent() {
        if (activeTrack != null && !activeTrack.isStopped()) {
            if (fadingTrack != null && !fadingTrack.isStopped()) fadingTrack.forceStop();
            activeTrack.beginFadeOut();
            fadingTrack = activeTrack;
        }
        activeTrack = null;
        currentKey = "";
    }

    private static void stopAll(Minecraft mc) {
        if (activeTrack != null) {
            activeTrack.forceStop();
            mc.getSoundManager().stop(activeTrack);
            activeTrack = null;
        }
        if (fadingTrack != null) {
            fadingTrack.forceStop();
            mc.getSoundManager().stop(fadingTrack);
            fadingTrack = null;
        }
        currentKey = "";
        pendingKey = "";
        pendingTicks = 0;
    }

    private static final class FadeMusicInstance extends AbstractTickableSoundInstance {
        private static final float TARGET_VOL = 0.72f;
        private static final float FADE_IN_STEP = TARGET_VOL / 45.0f;  // ~2.25s smooth fade-in
        private static final float FADE_OUT_STEP = TARGET_VOL / 40.0f; // ~2.0s smooth fade-out
        private boolean fadingOut = false;

        FadeMusicInstance(SoundEvent event) {
            super(event, SoundSource.MUSIC, SoundInstance.createUnseededRandom());
            this.looping = false;
            this.delay = 0;
            this.volume = 0.02f;
            this.pitch = 1.0f;
            this.relative = true;
            this.attenuation = Attenuation.NONE;
            this.x = 0.0;
            this.y = 0.0;
            this.z = 0.0;
        }

        void beginFadeOut() {
            this.fadingOut = true;
        }

        void forceStop() {
            this.fadingOut = true;
            this.volume = 0.0f;
            this.stop();
        }

        @Override
        public boolean canStartSilent() {
            return true;
        }

        @Override
        public void tick() {
            if (fadingOut) {
                this.volume -= FADE_OUT_STEP;
                if (this.volume <= 0.005f) {
                    this.volume = 0.0f;
                    this.stop();
                }
            } else if (this.volume < TARGET_VOL) {
                this.volume = Math.min(TARGET_VOL, this.volume + FADE_IN_STEP);
            }
        }
    }
}
