package id.musicbot;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;

/** Ubah file audio apa pun menjadi potongan PCM 48 kHz mono (20 ms) lewat ffmpeg. */
public class PcmStream implements AutoCloseable {

    public static final int FRAME_SAMPLES = 960;

    private final Process process;
    private final InputStream input;
    private byte[] first;

    public PcmStream(String ffmpeg, File file) throws IOException {
        process = new ProcessBuilder(ffmpeg, "-nostdin", "-loglevel", "quiet",
                "-i", file.getAbsolutePath(), "-vn", "-f", "s16le", "-ar", "48000", "-ac", "1", "pipe:1")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start();
        input = new BufferedInputStream(process.getInputStream(), 1 << 16);
        // Baca frame pertama sekarang (di thread async) agar file rusak langsung ketahuan.
        first = input.readNBytes(FRAME_SAMPLES * 2);
        if (first.length == 0) {
            close();
            throw new IOException("File audio tidak bisa dibaca");
        }
    }

    /** Frame berikutnya, atau null jika lagu sudah habis. */
    public short[] next(float volume) {
        try {
            byte[] bytes = first != null ? first : input.readNBytes(FRAME_SAMPLES * 2);
            first = null;
            if (bytes.length == 0) return null;
            short[] frame = new short[FRAME_SAMPLES];
            for (int i = 0; i < bytes.length / 2; i++) {
                int sample = (short) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] << 8));
                frame[i] = (short) (sample * volume);
            }
            return frame;
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void close() {
        process.destroyForcibly();
    }
}
