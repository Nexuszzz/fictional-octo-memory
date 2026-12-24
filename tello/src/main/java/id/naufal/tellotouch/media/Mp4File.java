package id.naufal.tellotouch.media;

import android.content.Context;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.ParcelFileDescriptor;
import java.io.IOException;
import java.nio.ByteBuffer;

/** One recording worker owns this muxer and its descriptor. */
final class Mp4File implements AutoCloseable {
    private final GalleryFile file;
    private ParcelFileDescriptor descriptor;
    private MediaMuxer muxer;
    private boolean started, finished;
    private int track, frames;
    private long lastPts = -1;
    Mp4File(Context context, String group, boolean ai) throws IOException {
        file = new GalleryFile(context, group, ai, true);
        try { descriptor = file.descriptor(); muxer = new MediaMuxer(descriptor.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); }
        catch (IOException | RuntimeException e) { close(); throw e; }
    }
    void start(MediaFormat format) { track = muxer.addTrack(format); muxer.start(); started = true; }
    void write(ByteBuffer bytes, MediaCodec.BufferInfo info) {
        if (!started || info.size <= 0) return;
        if (info.presentationTimeUs <= lastPts) info.presentationTimeUs = lastPts + 1;
        muxer.writeSampleData(track, bytes, info); lastPts = info.presentationTimeUs; frames++;
    }
    GalleryFile.Saved finish() throws IOException {
        if (finished) throw new IOException("Video sudah diselesaikan");
        try {
            if (!started || frames == 0) throw new IOException("Belum ada frame video yang dapat disimpan");
            // Preserve a sensible final-frame duration rather than giving it zero duration.
            MediaCodec.BufferInfo eos = new MediaCodec.BufferInfo();
            eos.set(0, 0, lastPts + 100_000, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            muxer.writeSampleData(track, ByteBuffer.allocate(0), eos);
            muxer.stop(); started = false; muxer.release(); muxer = null;
            descriptor.close(); descriptor = null;
            GalleryFile.Saved saved = file.publish(); finished = true; return saved;
        } finally { if (!finished) close(); }
    }
    @Override public void close() {
        if (muxer != null) { try { muxer.release(); } catch (RuntimeException ignored) { } muxer = null; }
        if (descriptor != null) { try { descriptor.close(); } catch (IOException ignored) { } descriptor = null; }
        if (!finished) file.discard();
    }
}
