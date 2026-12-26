package com.zrd.quizhud;

import android.content.Context;
import android.graphics.ImageFormat;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;
import android.util.Size;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * 省电相机：平时完全关闭，点触控板时才打开 -> 拍一张 -> 立刻释放。
 * 不走预览流，所以没有持续功耗。
 */
public class Cam2 {

    public interface Callback {
        void onReady();
        void onJpeg(byte[] jpeg);
        void onError(String msg);
    }

    private static final String TAG = "QuizHUD-cam";

    private final Context ctx;
    private final Callback cb;

    private CameraManager manager;
    private CameraDevice device;
    private CameraCaptureSession session;
    private ImageReader stillReader;
    private HandlerThread thread;
    private Handler handler;

    private Size stillSize;
    private int sensorOrientation = 270;
    private boolean opening = false;

    public Cam2(Context c, Callback cb) {
        this.ctx = c;
        this.cb = cb;
    }

    public boolean isReady() { return session != null; }
    public int sensorOrientation() { return sensorOrientation; }

    public void open() {
        if (opening || device != null) return;
        opening = true;
        try {
            thread = new HandlerThread("cam2");
            thread.start();
            handler = new Handler(thread.getLooper());
            manager = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            String id = manager.getCameraIdList()[0];
            CameraCharacteristics ch = manager.getCameraCharacteristics(id);
            Integer so = ch.get(CameraCharacteristics.SENSOR_ORIENTATION);
            if (so != null) sensorOrientation = so;
            StreamConfigurationMap map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            stillSize = choose(map.getOutputSizes(ImageFormat.JPEG), 1600);
            Log.i(TAG, "open: sensor=" + sensorOrientation + " still=" + stillSize);

            stillReader = ImageReader.newInstance(stillSize.getWidth(), stillSize.getHeight(), ImageFormat.JPEG, 3);
            stillReader.setOnImageAvailableListener(new ImageReader.OnImageAvailableListener() {
                public void onImageAvailable(ImageReader r) {
                    Image img = null;
                    byte[] data = null;
                    try {
                        img = r.acquireNextImage();
                        ByteBuffer buf = img.getPlanes()[0].getBuffer();
                        data = new byte[buf.remaining()];
                        buf.get(data);
                    } catch (Throwable t) {
                        Log.e(TAG, "read jpeg failed", t);
                    } finally {
                        if (img != null) img.close();
                    }
                    if (data == null) return;
                    Log.i(TAG, "jpeg " + data.length + " bytes");
                    cb.onJpeg(data);
                }
            }, handler);

            manager.openCamera(id, new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice d) {
                    device = d;
                    createSession();
                }
                public void onDisconnected(CameraDevice d) {
                    Log.w(TAG, "disconnected");
                    d.close();
                    device = null;
                    opening = false;
                }
                public void onError(CameraDevice d, int code) {
                    Log.e(TAG, "camera error " + code);
                    d.close();
                    device = null;
                    opening = false;
                    cb.onError("相机错误 " + code);
                }
            }, handler);
        } catch (Exception e) {
            Log.e(TAG, "open failed", e);
            opening = false;
            cb.onError("相机打不开: " + e.getMessage());
        }
    }

    private void createSession() {
        try {
            List<android.view.Surface> outputs = new ArrayList<>();
            outputs.add(stillReader.getSurface());
            device.createCaptureSession(outputs, new CameraCaptureSession.StateCallback() {
                public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    opening = false;
                    Log.i(TAG, "session ready");
                    cb.onReady();
                }
                public void onConfigureFailed(CameraCaptureSession s) {
                    Log.e(TAG, "session configure failed");
                    opening = false;
                    cb.onError("相机会话失败");
                }
            }, handler);
        } catch (Exception e) {
            Log.e(TAG, "createSession failed", e);
            opening = false;
            cb.onError("相机会话异常: " + e.getMessage());
        }
    }

    public void capture() {
        if (session == null || device == null) { cb.onError("相机未就绪"); return; }
        try {
            CaptureRequest.Builder b = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            b.addTarget(stillReader.getSurface());
            b.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF);
            b.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            b.set(CaptureRequest.JPEG_QUALITY, (byte) 90);
            b.set(CaptureRequest.JPEG_ORIENTATION, 0);
            session.capture(b.build(), new CameraCaptureSession.CaptureCallback() {
                public void onCaptureFailed(CameraCaptureSession s, CaptureRequest r,
                                            android.hardware.camera2.CaptureFailure f) {
                    Log.e(TAG, "capture failed reason=" + f.getReason());
                    cb.onError("快门失败");
                }
            }, handler);
        } catch (Exception e) {
            Log.e(TAG, "capture failed", e);
            cb.onError("抓拍失败: " + e.getMessage());
        }
    }

    /** 立刻关闭相机，释放功耗 */
    public void close() {
        try { if (session != null) session.close(); } catch (Exception ignored) {}
        session = null;
        try { if (device != null) device.close(); } catch (Exception ignored) {}
        device = null;
        opening = false;
        try { if (stillReader != null) stillReader.close(); } catch (Exception ignored) {}
        stillReader = null;
        HandlerThread t = thread;
        thread = null;
        handler = null;
        if (t != null) t.quitSafely();
        Log.i(TAG, "camera closed");
    }

    private Size choose(Size[] sizes, int targetW) {
        Size best = null;
        for (Size s : sizes) {
            float ar = (float) s.getWidth() / s.getHeight();
            if (Math.abs(ar - 4f / 3f) > 0.02f) continue;
            if (s.getWidth() > 2048) continue;
            if (best == null) best = s;
            else if (Math.abs(s.getWidth() - targetW) < Math.abs(best.getWidth() - targetW)) best = s;
        }
        if (best == null) best = sizes[0];
        return best;
    }
}
