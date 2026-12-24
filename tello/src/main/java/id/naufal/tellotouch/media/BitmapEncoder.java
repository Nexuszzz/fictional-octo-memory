package id.naufal.tellotouch.media;

import android.graphics.Bitmap;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLExt;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLUtils;
import android.os.SystemClock;
import android.view.Surface;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/** GPU renders annotated bitmaps into a hardware AVC encoder. Entirely owned by the recording worker. */
final class BitmapEncoder implements AutoCloseable {
    private MediaCodec codec;
    private Surface input;
    private EGLDisplay display = EGL14.EGL_NO_DISPLAY;
    private EGLContext context = EGL14.EGL_NO_CONTEXT;
    private EGLSurface window = EGL14.EGL_NO_SURFACE;
    private int program, texture;
    private int positionAttribute,uvAttribute,sampler;
    private final int width, height;
    private boolean muxStarted, eos;
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final FloatBuffer positions = floats(-1,-1, 1,-1, -1,1, 1,1);
    // Bitmaps start at the top left; GL framebuffer coordinates start at the bottom left.
    private final FloatBuffer coords = floats(0,1, 1,1, 0,0, 1,0);
    BitmapEncoder(int w, int h) throws IOException {
        width = w; height = h;
        try {
            MediaFormat format = MediaFormat.createVideoFormat("video/avc", w, h);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, Math.max(2_000_000, w * h * 6)); format.setInteger(MediaFormat.KEY_FRAME_RATE, 10);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            codec = MediaCodec.createEncoderByType("video/avc"); codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = codec.createInputSurface(); codec.start(); initGl();
        } catch (IOException | RuntimeException e) { close(); throw e; }
    }
    private static FloatBuffer floats(float... values) {
        FloatBuffer buffer = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder()).asFloatBuffer(); buffer.put(values).position(0); return buffer;
    }
    private void initGl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY); int[] versions = new int[2];
        require(EGL14.eglInitialize(display, versions, 0, versions, 1), "EGL initialize");
        int[] attributes = { EGL14.EGL_RED_SIZE,8, EGL14.EGL_GREEN_SIZE,8, EGL14.EGL_BLUE_SIZE,8,
                EGL14.EGL_ALPHA_SIZE,8, EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT, 0x3142,1, EGL14.EGL_NONE };
        EGLConfig[] configs = new EGLConfig[1]; int[] count = new int[1];
        require(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0, "EGL config");
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE}, 0);
        window = EGL14.eglCreateWindowSurface(display, configs[0], input, new int[]{EGL14.EGL_NONE}, 0);
        require(context != EGL14.EGL_NO_CONTEXT && window != EGL14.EGL_NO_SURFACE
                && EGL14.eglMakeCurrent(display, window, window, context), "EGL surface");
        int vertex = shader(GLES20.GL_VERTEX_SHADER, "attribute vec4 aPosition; attribute vec2 aUv; varying vec2 vUv; void main(){ gl_Position=aPosition; vUv=aUv; }");
        int fragment = shader(GLES20.GL_FRAGMENT_SHADER, "precision mediump float; varying vec2 vUv; uniform sampler2D image; void main(){ gl_FragColor=texture2D(image,vUv); }");
        program = GLES20.glCreateProgram(); GLES20.glAttachShader(program, vertex); GLES20.glAttachShader(program, fragment); GLES20.glLinkProgram(program);
        GLES20.glDeleteShader(vertex); GLES20.glDeleteShader(fragment);
        int[] ok = new int[1]; GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, ok, 0); require(ok[0] != 0, "GL program");
        positionAttribute=GLES20.glGetAttribLocation(program,"aPosition");uvAttribute=GLES20.glGetAttribLocation(program,"aUv");sampler=GLES20.glGetUniformLocation(program,"image");
        int[] ids = new int[1]; GLES20.glGenTextures(1, ids, 0); texture = ids[0]; GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D,0,GLES20.GL_RGBA,width,height,0,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,null);
    }
    private static int shader(int kind, String source) {
        int shader = GLES20.glCreateShader(kind); GLES20.glShaderSource(shader, source); GLES20.glCompileShader(shader);
        int[] ok = new int[1]; GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, ok, 0);
        if (ok[0] == 0) { String log = GLES20.glGetShaderInfoLog(shader); GLES20.glDeleteShader(shader); throw new IllegalStateException(log); } return shader;
    }
    private static void require(boolean ok, String message) { if (!ok) throw new IllegalStateException(message); }
    void frame(Bitmap bitmap, long ptsUs, Mp4File file) {
        drain(file, false); GLES20.glViewport(0, 0, width, height); GLES20.glUseProgram(program);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0); GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture);
        GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,bitmap);
        GLES20.glEnableVertexAttribArray(positionAttribute); GLES20.glVertexAttribPointer(positionAttribute, 2, GLES20.GL_FLOAT, false, 0, positions);
        GLES20.glEnableVertexAttribArray(uvAttribute); GLES20.glVertexAttribPointer(uvAttribute, 2, GLES20.GL_FLOAT, false, 0, coords);
        GLES20.glUniform1i(sampler, 0); GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);
        require(GLES20.glGetError() == GLES20.GL_NO_ERROR, "GL render");
        require(EGLExt.eglPresentationTimeANDROID(display, window, ptsUs * 1000), "EGL timestamp");
        require(EGL14.eglSwapBuffers(display, window), "EGL swap"); drain(file, false);
    }
    void finish(Mp4File file) { codec.signalEndOfInputStream(); drain(file, true); }
    private void drain(Mp4File file, boolean ending) {
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (!eos) {
            int index = codec.dequeueOutputBuffer(info, ending ? 10_000 : 0);
            if (index == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!ending) return; if (SystemClock.elapsedRealtime() > deadline) throw new IllegalStateException("Encoder EOS timeout");
            } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (muxStarted) throw new IllegalStateException("Encoder format changed twice"); file.start(codec.getOutputFormat()); muxStarted = true;
            } else if (index >= 0) {
                try {
                    ByteBuffer output = codec.getOutputBuffer(index);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0 && output != null) file.write(output, info);
                    eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                } finally { codec.releaseOutputBuffer(index, false); }
            }
        }
    }
    @Override public void close() {
        if (display != EGL14.EGL_NO_DISPLAY) {
            if (program != 0) GLES20.glDeleteProgram(program);
            if (texture != 0) GLES20.glDeleteTextures(1, new int[]{texture}, 0);
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window);
            if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context);
            EGL14.eglReleaseThread(); EGL14.eglTerminate(display); display = EGL14.EGL_NO_DISPLAY;
        }
        if (input != null) { input.release(); input = null; }
        if (codec != null) { try { codec.stop(); } catch (RuntimeException ignored) { } codec.release(); codec = null; }
    }
}
