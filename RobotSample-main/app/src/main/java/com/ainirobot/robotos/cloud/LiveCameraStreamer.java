package com.ainirobot.robotos.cloud;

import android.Manifest;
import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.SurfaceTexture;
import android.graphics.YuvImage;
import android.hardware.Camera;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;
import android.util.Size;

import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Collections;
import java.util.List;

@SuppressWarnings("deprecation")
public final class LiveCameraStreamer {
    public interface FrameCallback {
        void onError(String error);
        void onFrame(String jpegBase64, int width, int height, String cameraId);
    }

    private static final String TAG = "LiveCameraStreamer";
    private static final long INACTIVITY_TIMEOUT_MS = 120_000;
    private static final long CAMERA2_TIMEOUT_MS = 3_000;
    private static final long FRAME_INTERVAL_MS = 150;
    private static final LiveCameraStreamer INSTANCE = new LiveCameraStreamer();

    private final Runnable stopOnInactivity = this::stop;
    private HandlerThread thread;
    private Handler handler;
    private FrameCallback callback;
    private int requestedIndex;
    private long lastFrameMs;
    private Runnable fallback;
    private CameraDevice cameraDevice;
    private CameraCaptureSession capture;
    private ImageReader reader;
    private Camera legacyCamera;
    private SurfaceTexture preview;

    private LiveCameraStreamer() { }

    public static LiveCameraStreamer getInstance() {
        return INSTANCE;
    }

    public synchronized boolean isRunning() {
        return handler != null;
    }

    public synchronized void refreshHeartbeat() {
        if (handler != null) {
            handler.removeCallbacks(stopOnInactivity);
            handler.postDelayed(stopOnInactivity, INACTIVITY_TIMEOUT_MS);
        }
    }

    public synchronized void start(Context context, int cameraIndex, FrameCallback frames) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        if (ContextCompat.checkSelfPermission(app, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            if (frames != null) frames.onError("Robot chưa được cấp quyền Camera. Hãy bấm Cho phép trên màn hình robot.");
            return;
        }
        if (handler != null && requestedIndex == cameraIndex) {
            callback = frames;
            refreshHeartbeat();
            return;
        }
        stop();
        requestedIndex = cameraIndex;
        callback = frames;
        lastFrameMs = 0;
        thread = new HandlerThread("LiveCamThread");
        thread.start();
        Handler source = new Handler(thread.getLooper());
        handler = source;
        refreshHeartbeat();
        source.post(() -> openCamera(app, source, cameraIndex));
    }

    private synchronized void openCamera(Context app, Handler source, int cameraIndex) {
        if (handler != source) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                if (openCamera2(app, source, cameraIndex)) return;
            } catch (CameraAccessException | RuntimeException error) {
                Log.w(TAG, "Camera2 unavailable, trying Camera1", error);
                closeCamera2();
            }
        }
        openLegacyCamera(source, cameraIndex);
    }

    @SuppressLint("MissingPermission")
    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private boolean openCamera2(Context context, Handler source, int cameraIndex) throws CameraAccessException {
        CameraManager manager = (CameraManager) context.getSystemService(Context.CAMERA_SERVICE);
        if (manager == null) return false;
        String[] cameras = manager.getCameraIdList();
        if (cameras.length == 0) return false;
        int index = cameraIndex >= 0 ? cameraIndex % cameras.length : 0;
        if (cameraIndex < 0) {
            for (int candidate = 0; candidate < cameras.length; candidate++) {
                Integer facing = manager.getCameraCharacteristics(cameras[candidate]).get(CameraCharacteristics.LENS_FACING);
                if (facing != null && facing == CameraCharacteristics.LENS_FACING_FRONT) {
                    index = candidate;
                    break;
                }
            }
        }
        int selectedIndex = index;
        String cameraId = cameras[selectedIndex];
        Size size = chooseSize(manager.getCameraCharacteristics(cameraId));
        ImageReader opening = ImageReader.newInstance(size.getWidth(), size.getHeight(), ImageFormat.YUV_420_888, 2);
        reader = opening;
        fallback = () -> fallbackToLegacy(source, opening, selectedIndex);
        source.postDelayed(fallback, CAMERA2_TIMEOUT_MS);
        opening.setOnImageAvailableListener(images -> readImage(source, images, cameraId), source);
        manager.openCamera(cameraId, new CameraDevice.StateCallback() {
            @Override public void onOpened(CameraDevice camera) {
                synchronized (LiveCameraStreamer.this) {
                    if (handler != source || reader != opening) {
                        camera.close();
                        return;
                    }
                    cameraDevice = camera;
                    createCapture(source, opening, camera, selectedIndex);
                }
            }

            @Override public void onDisconnected(CameraDevice camera) {
                camera.close();
                fallbackToLegacy(source, opening, selectedIndex);
            }

            @Override public void onError(CameraDevice camera, int error) {
                camera.close();
                fallbackToLegacy(source, opening, selectedIndex);
            }
        }, source);
        return true;
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private void createCapture(Handler source, ImageReader opening, CameraDevice camera, int cameraIndex) {
        try {
            camera.createCaptureSession(Collections.singletonList(opening.getSurface()),
                    new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession session) {
                            synchronized (LiveCameraStreamer.this) {
                                if (handler != source || reader != opening) {
                                    session.close();
                                    return;
                                }
                                capture = session;
                                try {
                                    CaptureRequest.Builder request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                                    request.addTarget(opening.getSurface());
                                    session.setRepeatingRequest(request.build(), null, source);
                                } catch (CameraAccessException | RuntimeException error) {
                                    Log.w(TAG, "Camera2 preview failed", error);
                                    fallbackToLegacy(source, opening, cameraIndex);
                                }
                            }
                        }

                        @Override public void onConfigureFailed(CameraCaptureSession session) {
                            session.close();
                            fallbackToLegacy(source, opening, cameraIndex);
                        }
                    }, source);
        } catch (CameraAccessException | RuntimeException error) {
            Log.w(TAG, "Camera2 session failed", error);
            fallbackToLegacy(source, opening, cameraIndex);
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private synchronized void readImage(Handler source, ImageReader images, String cameraId) {
        if (handler != source || reader != images) return;
        try (Image image = images.acquireLatestImage()) {
            if (image == null || !frameDue()) return;
            cancelFallback();
            emitFrame(toNv21(image), image.getWidth(), image.getHeight(), cameraId);
        } catch (RuntimeException error) {
            Log.w(TAG, "Camera2 frame encode failed", error);
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private synchronized void fallbackToLegacy(Handler source, ImageReader opening, int cameraIndex) {
        if (handler != source || reader != opening) return;
        closeCamera2();
        openLegacyCamera(source, cameraIndex);
    }

    private void openLegacyCamera(Handler source, int cameraIndex) {
        try {
            int count = Camera.getNumberOfCameras();
            if (count == 0) {
                fail("Robot không có camera khả dụng.");
                return;
            }
            int selected = cameraIndex >= 0 ? cameraIndex % count : 0;
            Camera camera = Camera.open(selected);
            legacyCamera = camera;
            Camera.Parameters parameters = camera.getParameters();
            List<Camera.Size> sizes = parameters.getSupportedPreviewSizes();
            Camera.Size best = null;
            if (sizes != null && !sizes.isEmpty()) {
                for (Camera.Size size : sizes) {
                    if (size.width <= 1280 && size.height <= 720
                            && (best == null || size.width * size.height > best.width * best.height)) {
                        best = size;
                    }
                }
                if (best == null) best = sizes.get(sizes.size() - 1);
                parameters.setPreviewSize(best.width, best.height);
            }
            parameters.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(parameters);
            Camera.Size actual = camera.getParameters().getPreviewSize();
            preview = new SurfaceTexture(0);
            camera.setPreviewTexture(preview);
            camera.setPreviewCallback((data, activeCamera) ->
                    readLegacyFrame(source, activeCamera, data, actual.width, actual.height, Integer.toString(selected)));
            camera.startPreview();
        } catch (IOException | RuntimeException error) {
            Log.w(TAG, "Camera1 preview failed", error);
            fail("Không thể mở camera: " + error.getMessage());
        }
    }

    private synchronized void readLegacyFrame(Handler source, Camera camera, byte[] data,
                                              int width, int height, String cameraId) {
        if (handler != source || legacyCamera != camera || data == null || !frameDue()) return;
        try {
            emitFrame(data, width, height, cameraId);
        } catch (RuntimeException error) {
            Log.w(TAG, "Camera1 frame encode failed", error);
        }
    }

    private boolean frameDue() {
        long time = SystemClock.elapsedRealtime();
        if (time - lastFrameMs < FRAME_INTERVAL_MS) return false;
        lastFrameMs = time;
        return true;
    }

    private void emitFrame(byte[] nv21, int width, int height, String cameraId) {
        if (callback == null) return;
        YuvImage frame = new YuvImage(nv21, ImageFormat.NV21, width, height, null);
        ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
        if (frame.compressToJpeg(new Rect(0, 0, width, height), 65, jpeg)) {
            callback.onFrame(Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP), width, height, cameraId);
        }
    }

    private void fail(String error) {
        FrameCallback frames = callback;
        stop();
        if (frames != null) frames.onError(error);
    }

    public synchronized void stop() {
        if (handler == null) return;
        handler.removeCallbacks(stopOnInactivity);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) closeCamera2();
        handler = null;
        callback = null;
        if (legacyCamera != null) {
            try {
                legacyCamera.setPreviewCallback(null);
                legacyCamera.stopPreview();
            } catch (RuntimeException error) {
                Log.w(TAG, "Could not stop Camera1 preview", error);
            } finally {
                legacyCamera.release();
                legacyCamera = null;
            }
        }
        if (preview != null) {
            preview.release();
            preview = null;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
            thread.quitSafely();
        } else {
            thread.quit();
        }
        thread = null;
    }

    private void cancelFallback() {
        if (fallback != null) {
            handler.removeCallbacks(fallback);
            fallback = null;
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private void closeCamera2() {
        cancelFallback();
        if (capture != null) {
            capture.close();
            capture = null;
        }
        if (cameraDevice != null) {
            cameraDevice.close();
            cameraDevice = null;
        }
        if (reader != null) {
            reader.close();
            reader = null;
        }
    }

    @TargetApi(Build.VERSION_CODES.LOLLIPOP)
    private static Size chooseSize(CameraCharacteristics characteristics) {
        StreamConfigurationMap map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(ImageFormat.YUV_420_888);
        if (sizes == null || sizes.length == 0) return new Size(640, 480);
        Size best = null;
        for (Size size : sizes) {
            if (size.getWidth() <= 1280 && size.getHeight() <= 720
                    && (best == null || size.getWidth() * size.getHeight() > best.getWidth() * best.getHeight())) {
                best = size;
            }
        }
        return best != null ? best : sizes[sizes.length - 1];
    }

    @TargetApi(Build.VERSION_CODES.KITKAT)
    private static byte[] toNv21(Image image) {
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] output = new byte[width * height * 3 / 2];
        Image.Plane[] planes = image.getPlanes();
        ByteBuffer y = planes[0].getBuffer();
        ByteBuffer u = planes[1].getBuffer();
        ByteBuffer v = planes[2].getBuffer();
        int offset = 0;
        for (int row = 0; row < height; row++) {
            for (int col = 0; col < width; col++) {
                output[offset++] = y.get(row * planes[0].getRowStride() + col * planes[0].getPixelStride());
            }
        }
        for (int row = 0; row < height / 2; row++) {
            for (int col = 0; col < width / 2; col++) {
                output[offset++] = v.get(row * planes[2].getRowStride() + col * planes[2].getPixelStride());
                output[offset++] = u.get(row * planes[1].getRowStride() + col * planes[1].getPixelStride());
            }
        }
        return output;
    }
}
