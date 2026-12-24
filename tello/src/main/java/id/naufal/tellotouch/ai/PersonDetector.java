package id.naufal.tellotouch.ai;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.tensorflow.lite.DataType;
import org.tensorflow.lite.Interpreter;

/**
 * Detektor orang 100% lokal (offline) untuk DJI Tello berbasis Google AI Edge LiteRT + XNNPACK (CPU 2 thread).
 * Memakai berkas bobot bersama person_efficientdet_lite0_int8.tflite dari aset APK tanpa internet.
 */
public final class PersonDetector implements AutoCloseable {
    public static final String ASSET = "person_efficientdet_lite0_int8.tflite";
    public static final int SIZE = 320;
    public static final float THRESHOLD = .45f;
    private final Interpreter interpreter;
    private final Bitmap square = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    private final Canvas canvas = new Canvas(square);
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final int[] pixels = new int[SIZE * SIZE];
    private final ByteBuffer input = ByteBuffer.allocateDirect(SIZE * SIZE * 3).order(ByteOrder.nativeOrder());
    private final float[][][] boxes;
    private final float[][] classes, scores;
    private final float[] count = new float[1];
    private final Map<Integer, Object> outputs = new HashMap<>();
    /**
     * Memuat model EfficientDet-Lite0 INT8 lewat memory-map READ_ONLY, mengaktifkan LiteRT CPU 2 thread + XNNPACK,
     * dan memvalidasi bentuk tensor input (1x320x320x3 UINT8) serta 4 tensor output deteksi.
     */
    public PersonDetector(Context context) throws IOException {
        ByteBuffer model;
        try (AssetFileDescriptor asset = context.getAssets().openFd(ASSET);
             FileInputStream file = new FileInputStream(asset.getFileDescriptor())) {
            model = file.getChannel().map(FileChannel.MapMode.READ_ONLY, asset.getStartOffset(), asset.getDeclaredLength());
        }
        Interpreter created = new Interpreter(model, new Interpreter.Options().setNumThreads(2).setUseXNNPACK(true));
        try {
            created.allocateTensors();
            if (!Arrays.equals(created.getInputTensor(0).shape(), new int[]{1, SIZE, SIZE, 3})
                    || created.getInputTensor(0).dataType() != DataType.UINT8 || created.getOutputTensorCount() != 4)
                throw new IOException("Model person tidak cocok");
            int[] shape = created.getOutputTensor(0).shape();
            if (shape.length != 3 || shape[0] != 1 || shape[2] != 4 || shape[1] < 1 || shape[1] > 100
                    || !Arrays.equals(created.getOutputTensor(1).shape(), new int[]{1, shape[1]})
                    || !Arrays.equals(created.getOutputTensor(2).shape(), new int[]{1, shape[1]})
                    || created.getOutputTensor(3).numElements() != 1)
                throw new IOException("Output model person tidak cocok");
            for (int i = 0; i < 4; i++) if (created.getOutputTensor(i).dataType() != DataType.FLOAT32)
                throw new IOException("Tipe output model person tidak cocok");
            boxes = new float[1][shape[1]][4]; classes = new float[1][shape[1]]; scores = new float[1][shape[1]];
        } catch (IOException | RuntimeException e) { created.close(); square.recycle(); throw e; }
        interpreter = created;
        outputs.put(0, boxes); outputs.put(1, classes); outputs.put(2, scores); outputs.put(3, count);
    }
    /**
     * Menjalankan inferensi deteksi orang pada satu frame kamera Tello (320x320 RGB UINT8)
     * melalui interpreter.runForMultipleInputsOutputs() lalu memfilter kelas orang (COCO 0) >= 0,45.
     */
    public List<PersonBox> detect(Bitmap frame) {
        BoxMath.Fit fit = BoxMath.fit(SIZE, SIZE, frame.getWidth(), frame.getHeight());
        canvas.drawColor(Color.BLACK);
        canvas.drawBitmap(frame, null, new RectF(fit.left(), fit.top(), fit.left() + fit.width(), fit.top() + fit.height()), paint);
        square.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        input.clear();
        // Pinned model consumes RGB UINT8 bytes (not BGR, not an extra float normalization).
        for (int rgb : pixels) { input.put((byte) (rgb >> 16)); input.put((byte) (rgb >> 8)); input.put((byte) rgb); }
        input.rewind(); interpreter.runForMultipleInputsOutputs(new Object[]{input}, outputs);
        List<PersonBox> people = new ArrayList<>();
        int n = Float.isFinite(count[0]) ? Math.max(0, Math.min(boxes[0].length, (int) count[0])) : 0;
        for (int i = 0; i < n; i++) {
            PersonBox person = BoxMath.person(boxes[0][i], classes[0][i], scores[0][i], THRESHOLD, fit, SIZE);
            if (person != null) people.add(person);
        }
        return people;
    }
    /** Menutup interpreter LiteRT dan membebaskan bitmap kerja saat deteksi AI dihentikan. */
    @Override public void close() { interpreter.close(); square.recycle(); }
}
