package com.ainirobot.robotos.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import com.ainirobot.coreservice.client.RobotApi;
import com.ainirobot.robotos.bridge.RobotMapManager;
import com.ainirobot.robotos.maputils.GlobalData;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * CloudRobotManager - Outbound Persistent WebSocket Client for LeHoang Cloud Server.
 * Supports Remote Pairing (6-digit code / QR), Telemetry Streaming, and Remote Commands.
 */
public class CloudRobotManager {
    private static final String TAG = "CloudRobotManager";
    private static final String PREF_NAME = "lehoang_prefs";

    public static final String KEY_SERVER_WS_URL = "cloud_server_ws_url";
    public static final String KEY_ROBOT_ID = "cloud_robot_id";
    public static final String KEY_ROBOT_NAME = "cloud_robot_name";
    public static final String KEY_DEVICE_TOKEN = "cloud_device_token";
    public static final String KEY_ORG_ID = "cloud_org_id";
    public static final String KEY_ORG_NAME = "cloud_org_name";
    public static final String KEY_SITE_ID = "cloud_site_id";
    public static final String KEY_SITE_NAME = "cloud_site_name";
    public static final String KEY_IS_PAIRED = "cloud_is_paired";
    public static final String KEY_CLOUD_ENABLED = "cloud_enabled";

    public static final String DEFAULT_SERVER_WS = "ws://192.168.0.123:5050/ws/robot";

    private static CloudRobotManager sInstance;

    private Context mContext;
    private SharedPreferences mPrefs;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final Gson mGson = new Gson();

    private volatile WebSocketClient mWebSocketClient;
    private volatile WebSocketClient mRegisteredSocket;
    private final AtomicBoolean mIsConnecting = new AtomicBoolean(false);
    private boolean mIsConnected = false;
    private String mPendingPairCode = null;
    private PairingCallback mPendingPairCallback = null;

    private long mLastTelemetrySentTime = 0;
    private static final long TELEMETRY_MIN_INTERVAL_MS = 250; // Throttled at ~4Hz for cloud bandwidth

    public interface CloudStatusListener {
        void onConnectionStateChanged(boolean isConnected, String message);
        void onPairingResult(boolean success, String message);
        void onCommandReceived(String command, String parameter);
    }

    public interface PairingCallback {
        void onResult(boolean success, String message);
    }

    private final CopyOnWriteArrayList<CloudStatusListener> mListeners = new CopyOnWriteArrayList<>();

    public static synchronized CloudRobotManager getInstance() {
        if (sInstance == null) {
            sInstance = new CloudRobotManager();
        }
        return sInstance;
    }

    private CloudRobotManager() {
    }

    public void init(Context context) {
        if (mContext != null) return;
        mContext = context.getApplicationContext();
        mPrefs = mContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        AdMediaManager.getInstance().init(mContext);

        // Auto-generate fallback Robot ID if none exists
        if (TextUtils.isEmpty(getRobotId())) {
            String androidId = "";
            try {
                androidId = Settings.Secure.getString(mContext.getContentResolver(), Settings.Secure.ANDROID_ID);
            } catch (Throwable ignored) {}
            if (TextUtils.isEmpty(androidId)) {
                androidId = "ORION_" + Build.SERIAL;
            }
            if (androidId.length() > 8) {
                androidId = androidId.substring(androidId.length() - 8);
            }
            saveRobotId("LH-LUCKI-" + androidId.toUpperCase());
        }

        Log.i(TAG, "CloudRobotManager initialized. RobotId: " + getRobotId() + ", IsPaired: " + isPaired());

        // Auto connect if paired and enabled
        if (isPaired() && isCloudEnabled()) {
            connect();
        }
    }

    public void addListener(CloudStatusListener listener) {
        if (listener != null && !mListeners.contains(listener)) {
            mListeners.add(listener);
            // Notify current state immediately
            listener.onConnectionStateChanged(mIsConnected, mIsConnected ? "Đã kết nối Cloud" : "Chưa kết nối Cloud");
        }
    }

    public void removeListener(CloudStatusListener listener) {
        if (listener != null) {
            mListeners.remove(listener);
        }
    }

    public synchronized void connect() {
        if (mIsConnecting.get() || (mWebSocketClient != null && mWebSocketClient.isOpen())) {
            return;
        }

        String wsUrl = getServerWsUrl();
        if (TextUtils.isEmpty(wsUrl)) {
            wsUrl = DEFAULT_SERVER_WS;
            saveServerWsUrl(wsUrl);
        }

        try {
            URI uri = new URI(wsUrl);
            mIsConnecting.set(true);
            Log.i(TAG, "Connecting to Cloud WebSocket: " + uri);

            mWebSocketClient = new WebSocketClient(uri) {
                @Override
                public void onOpen(ServerHandshake handshakedata) {
                    mIsConnecting.set(false);
                    mIsConnected = true;
                    Log.i(TAG, "WebSocket connected successfully to Cloud: " + getURI());

                    // If we have a pending pairing request, send PAIR message
                    if (!TextUtils.isEmpty(mPendingPairCode)) {
                        sendPairMessage(mPendingPairCode);
                    } else {
                        // Otherwise register session
                        sendRegisterMessage();
                    }

                    postConnectionState(true, "Đã kết nối Cloud Server");
                }

                @Override
                public void onMessage(String message) {
                    handleIncomingCloudMessage(this, message);
                }

                @Override
                public void onClose(int code, String reason, boolean remote) {
                    mIsConnecting.set(false);
                    mIsConnected = false;
                    Log.w(TAG, "WebSocket closed by " + (remote ? "server" : "client") + ". Code: " + code + ", Reason: " + reason);
                    postConnectionState(false, "Mất kết nối Cloud: " + reason);
                    if (mPendingPairCallback != null) {
                        mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                        postPairingResult(false, "Không thể kết nối máy chủ (" + code + "). Vui lòng kiểm tra địa chỉ LAN/Internet.");
                    }
                    scheduleReconnect();
                }

                @Override
                public void onError(Exception ex) {
                    mIsConnecting.set(false);
                    mIsConnected = false;
                    String err = ex != null && ex.getMessage() != null ? ex.getMessage() : "Lỗi mạng";
                    Log.e(TAG, "WebSocket error: " + err);
                    postConnectionState(false, "Lỗi kết nối Cloud: " + err);
                    if (mPendingPairCallback != null) {
                        mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                        postPairingResult(false, "Không thể kết nối máy chủ: " + err + ". Nếu dùng Wi-Fi nội bộ, hãy chọn [🏠 LAN (192.168.0.123)]");
                    }
                    scheduleReconnect();
                }
            };

            mWebSocketClient.connect();
        } catch (Throwable t) {
            mIsConnecting.set(false);
            mIsConnected = false;
            Log.e(TAG, "Failed to initiate WebSocket connection: " + t.getMessage());
            postConnectionState(false, "Không thể mở kết nối: " + t.getMessage());
            scheduleReconnect();
        }
    }

    public synchronized void disconnect() {
        mMainHandler.removeCallbacks(mReconnectRunnable);
        mRegisteredSocket = null;
        if (mWebSocketClient != null) {
            try {
                mWebSocketClient.close();
            } catch (Throwable ignored) {}
            mWebSocketClient = null;
        }
        mIsConnecting.set(false);
        mIsConnected = false;
        postConnectionState(false, "Đã ngắt kết nối");
    }

    private final Runnable mReconnectRunnable = new Runnable() {
        @Override
        public void run() {
            if (isCloudEnabled() && isPaired() && !mIsConnected && !mIsConnecting.get()) {
                Log.i(TAG, "Attempting auto-reconnect to Cloud...");
                connect();
            }
        }
    };

    private final Runnable mPairTimeoutRunnable = new Runnable() {
        @Override
        public void run() {
            if (mPendingPairCallback != null) {
                Log.w(TAG, "Pairing timed out after 12 seconds");
                disconnect();
                postPairingResult(false, "Quá thời gian chờ phản hồi (Timeout). Nếu robot đang dùng Wi-Fi nội bộ, hãy chọn [🏠 LAN (192.168.0.123)] thay vì Internet.");
            }
        }
    };

    private void scheduleReconnect() {
        mMainHandler.removeCallbacks(mReconnectRunnable);
        if (isCloudEnabled() && isPaired()) {
            mMainHandler.postDelayed(mReconnectRunnable, 5000); // Retry every 5 seconds
        }
    }

    public interface GetCodeCallback {
        void onSuccess(String pairCode, String serverWsUrl);
        void onError(String error);
    }

    /**
     * Request a new 6-digit code directly from Cloud Server via HTTP API
     */
    public void requestPairCodeFromCloud(final String serverWsOrHttpUrl, final GetCodeCallback callback) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String httpUrl = serverWsOrHttpUrl;
                    if (TextUtils.isEmpty(httpUrl)) {
                        httpUrl = DEFAULT_SERVER_WS;
                    }
                    if (httpUrl.startsWith("ws://")) {
                        httpUrl = "http://" + httpUrl.substring(5);
                    } else if (httpUrl.startsWith("wss://")) {
                        httpUrl = "https://" + httpUrl.substring(6);
                    }
                    if (httpUrl.contains("/ws/robot")) {
                        httpUrl = httpUrl.replace("/ws/robot", "/api/fleet/pairing/generate");
                    } else if (!httpUrl.endsWith("/api/fleet/pairing/generate")) {
                        if (!httpUrl.endsWith("/")) httpUrl += "/";
                        httpUrl += "api/fleet/pairing/generate";
                    }

                    Log.i(TAG, "Requesting pair code from: " + httpUrl);
                    java.net.URL url = new java.net.URL(httpUrl);
                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    conn.setDoOutput(true);

                    JsonObject body = new JsonObject();
                    body.addProperty("robotName", getRobotName());
                    body.addProperty("model", "OrionStar Lucki");

                    byte[] postBytes = body.toString().getBytes("UTF-8");
                    conn.getOutputStream().write(postBytes);
                    conn.getOutputStream().flush();

                    int respCode = conn.getResponseCode();
                    if (respCode == 200) {
                        java.io.BufferedReader reader = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream()));
                        StringBuilder sb = new StringBuilder();
                        String line;
                        while ((line = reader.readLine()) != null) sb.append(line);
                        reader.close();

                        JsonObject resJson = new JsonParser().parse(sb.toString()).getAsJsonObject();
                        final String pairCode = resJson.has("pairCode") ? resJson.get("pairCode").getAsString() : "";
                        final String serverWsUrl = resJson.has("serverWsUrl") ? resJson.get("serverWsUrl").getAsString() : "";

                        mMainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (callback != null) callback.onSuccess(pairCode, serverWsUrl);
                            }
                        });
                    } else {
                        final String err = "HTTP " + respCode + ": Máy chủ phản hồi lỗi";
                        mMainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (callback != null) callback.onError(err);
                            }
                        });
                    }
                } catch (final Throwable t) {
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (callback != null) callback.onError("Lỗi kết nối: " + t.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    /**
     * Direct LAN connection without needing 6-digit code
     */
    public synchronized void quickConnectToCloud(String serverWsUrl, PairingCallback callback) {
        if (!TextUtils.isEmpty(serverWsUrl)) {
            saveServerWsUrl(serverWsUrl.trim());
        }
        setCloudEnabled(true);
        savePairingInfo(getRobotId(), "TK_DIRECT_" + Build.SERIAL, "ORG_DEFAULT", "Lê Hoàng Robotics", "SITE_DEFAULT", "Trụ Sở Chính");
        mPendingPairCode = null;
        mPendingPairCallback = callback;
        mMainHandler.removeCallbacks(mPairTimeoutRunnable);
        mMainHandler.postDelayed(mPairTimeoutRunnable, 12000);
        disconnect();
        connect();
    }

    /**
     * Start Remote Pairing using 6-digit Code or QR token
     */
    public synchronized void pairWithCloud(String serverWsUrl, String pairCode, PairingCallback callback) {
        if (!TextUtils.isEmpty(serverWsUrl)) {
            saveServerWsUrl(serverWsUrl.trim());
        }
        mPendingPairCode = pairCode != null ? pairCode.trim() : "";
        mPendingPairCallback = callback;

        mMainHandler.removeCallbacks(mPairTimeoutRunnable);
        mMainHandler.postDelayed(mPairTimeoutRunnable, 12000);

        if (mWebSocketClient != null && mWebSocketClient.isOpen()) {
            sendPairMessage(mPendingPairCode);
        } else {
            disconnect();
            connect();
        }
    }

    private void sendPairMessage(String pairCode) {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "PAIR");
            json.addProperty("pairCode", pairCode);
            json.addProperty("robotId", getRobotId());
            json.addProperty("name", getRobotName());
            json.addProperty("model", "OrionStar Lucki");
            json.addProperty("sn", Build.SERIAL);
            json.addProperty("battery", 100);

            sendJson(json.toString());
            Log.i(TAG, "Sent PAIR request with code: " + pairCode);
        } catch (Throwable t) {
            Log.e(TAG, "Error sending pair message: " + t.getMessage());
            postPairingResult(false, "Lỗi gửi yêu cầu ghép nối: " + t.getMessage());
        }
    }

    private String getAppVersionName() {
        try {
            if (mContext != null) {
                return mContext.getPackageManager().getPackageInfo(mContext.getPackageName(), 0).versionName;
            }
        } catch (Throwable ignored) {}
        return "1.0";
    }

    private com.google.gson.JsonArray buildAvailableMapsArray() {
        com.google.gson.JsonArray arr = new com.google.gson.JsonArray();
        try {
            java.util.List<String> maps = RobotMapManager.getAvailableMapList();
            if (maps != null) {
                for (String m : maps) {
                    if (!TextUtils.isEmpty(m)) arr.add(m.trim());
                }
            }
        } catch (Throwable ignored) {}
        return arr;
    }

    public void sendAvailableMapsToCloud() {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "MAP_LIST");
            json.addProperty("robotId", getRobotId());
            json.add("availableMaps", buildAvailableMapsArray());
            sendJson(json.toString());
        } catch (Throwable t) {
            Log.e(TAG, "Error sending MAP_LIST: " + t.getMessage());
        }
    }

    private void sendRegisterMessage() {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "REGISTER");
            json.addProperty("robotId", getRobotId());
            json.addProperty("deviceToken", getDeviceToken());
            json.addProperty("name", getRobotName());
            json.addProperty("model", "OrionStar Lucki");
            json.addProperty("battery", 100);
            json.addProperty("appVersion", getAppVersionName());
            json.add("availableMaps", buildAvailableMapsArray());

            sendJson(json.toString());
            Log.i(TAG, "Sent REGISTER request for RobotId: " + getRobotId());
        } catch (Throwable t) {
            Log.e(TAG, "Error sending register message: " + t.getMessage());
        }
    }

    public synchronized void sendTelemetry(int battery, boolean isCharging, double poseX, double poseY, double poseAngle, String mapName, String status, boolean emergencyStop) {
        if (!mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now - mLastTelemetrySentTime < TELEMETRY_MIN_INTERVAL_MS) {
            return; // Throttle to prevent network flooding
        }
        mLastTelemetrySentTime = now;

        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "TELEMETRY");
            json.addProperty("robotId", getRobotId());
            json.addProperty("battery", battery);
            json.addProperty("isCharging", isCharging);
            json.addProperty("poseX", poseX);
            json.addProperty("poseY", poseY);
            json.addProperty("poseAngle", poseAngle);
            json.addProperty("mapName", !TextUtils.isEmpty(mapName) ? mapName : "");
            json.addProperty("status", !TextUtils.isEmpty(status) ? status : "Online");
            json.addProperty("emergencyStop", emergencyStop);
            json.addProperty("appVersion", getAppVersionName());

            sendJson(json.toString());
            sendHealthDiagnosticsIfDue(battery, isCharging, mapName, emergencyStop, false);
        } catch (Throwable ignored) {}
    }

    private long mLastHealthSentTime = 0;
    private static final long HEALTH_REPORT_INTERVAL_MS = 30000;
    private int mLastHealthBattery = 100;
    private boolean mLastHealthCharging = false;
    private String mLastHealthMap = "";
    private boolean mLastHealthEstop = false;

    public void sendHealthDiagnosticsIfDue(int battery, boolean isCharging, String mapName, boolean emergencyStop, boolean force) {
        mLastHealthBattery = battery;
        mLastHealthCharging = isCharging;
        if (!TextUtils.isEmpty(mapName)) mLastHealthMap = mapName;
        mLastHealthEstop = emergencyStop;

        long now = System.currentTimeMillis();
        if (!force && (now - mLastHealthSentTime < HEALTH_REPORT_INTERVAL_MS)) {
            return;
        }
        mLastHealthSentTime = now;

        new Thread(() -> {
            try {
                if (mContext == null || !mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) return;
                JsonObject h = new JsonObject();

                boolean coreConnected = false;
                boolean poseValid = false;
                int stationCount = 0;
                String currentMap = !TextUtils.isEmpty(mLastHealthMap) ? mLastHealthMap : RobotMapManager.getCurrentMapName();
                try {
                    coreConnected = RobotApi.getInstance().isApiConnectedService();
                    if (coreConnected) {
                        com.ainirobot.coreservice.client.actionbean.Pose p = RobotApi.getInstance().getCurrentPose();
                        poseValid = (p != null);
                        java.util.List<com.ainirobot.coreservice.client.actionbean.Pose> places = RobotApi.getInstance().getPlaceList();
                        if (places != null) stationCount = places.size();
                    }
                } catch (Throwable ignored) {}

                h.addProperty("lidarOk", coreConnected);
                h.addProperty("lidarStatus", coreConnected ? "Radar/LiDAR trực tuyến" : "Chưa kết nối CoreService");
                h.addProperty("slamOk", coreConnected);
                h.addProperty("slamPoseValid", poseValid);
                h.addProperty("slamMapName", currentMap != null ? currentMap : "");
                h.addProperty("slamStationCount", stationCount);
                h.addProperty("coreServiceConnected", coreConnected);

                int camCount = 0;
                boolean camOk = false;
                try {
                    android.hardware.camera2.CameraManager cm = (android.hardware.camera2.CameraManager) mContext.getSystemService(Context.CAMERA_SERVICE);
                    if (cm != null) {
                        String[] ids = cm.getCameraIdList();
                        camCount = ids != null ? ids.length : 0;
                    }
                    camOk = camCount > 0 || mContext.getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_CAMERA_ANY);
                } catch (Throwable ignored) {}
                h.addProperty("cameraOk", camOk);
                h.addProperty("cameraCount", camCount);

                double tempC = 0;
                int voltageMv = 0;
                String batHealth = "Good";
                try {
                    android.content.Intent bs = mContext.registerReceiver(null, new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
                    if (bs != null) {
                        tempC = bs.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, 0) / 10.0;
                        voltageMv = bs.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, 0);
                        int bh = bs.getIntExtra(android.os.BatteryManager.EXTRA_HEALTH, android.os.BatteryManager.BATTERY_HEALTH_GOOD);
                        switch (bh) {
                            case android.os.BatteryManager.BATTERY_HEALTH_OVERHEAT: batHealth = "Overheat"; break;
                            case android.os.BatteryManager.BATTERY_HEALTH_DEAD: batHealth = "Dead"; break;
                            case android.os.BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE: batHealth = "OverVoltage"; break;
                            case android.os.BatteryManager.BATTERY_HEALTH_COLD: batHealth = "Cold"; break;
                            default: batHealth = "Good"; break;
                        }
                    }
                } catch (Throwable ignored) {}
                h.addProperty("batteryPercent", mLastHealthBattery);
                h.addProperty("batteryTempC", tempC);
                h.addProperty("batteryVoltageMv", voltageMv);
                h.addProperty("batteryHealth", batHealth);
                h.addProperty("isCharging", mLastHealthCharging);
                h.addProperty("emergencyStop", mLastHealthEstop);

                long ramFreeMb = 0, ramTotalMb = 0;
                try {
                    android.app.ActivityManager am = (android.app.ActivityManager) mContext.getSystemService(Context.ACTIVITY_SERVICE);
                    if (am != null) {
                        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
                        am.getMemoryInfo(mi);
                        ramFreeMb = mi.availMem / (1024 * 1024);
                        ramTotalMb = mi.totalMem / (1024 * 1024);
                    }
                } catch (Throwable ignored) {}
                h.addProperty("ramFreeMb", ramFreeMb);
                h.addProperty("ramTotalMb", ramTotalMb);

                double diskFreeGb = 0, diskTotalGb = 0;
                try {
                    android.os.StatFs stat = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
                    diskFreeGb = Math.round((stat.getAvailableBytes() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0;
                    diskTotalGb = Math.round((stat.getTotalBytes() / (1024.0 * 1024.0 * 1024.0)) * 100.0) / 100.0;
                } catch (Throwable ignored) {}
                h.addProperty("storageFreeGb", diskFreeGb);
                h.addProperty("storageTotalGb", diskTotalGb);

                int rssi = 0, linkMbps = 0;
                try {
                    android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager) mContext.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wm != null && wm.getConnectionInfo() != null) {
                        rssi = wm.getConnectionInfo().getRssi();
                        linkMbps = wm.getConnectionInfo().getLinkSpeed();
                    }
                } catch (Throwable ignored) {}
                h.addProperty("wifiRssiDbm", rssi);
                h.addProperty("wifiLinkMbps", linkMbps);
                h.addProperty("androidVersion", Build.VERSION.RELEASE != null ? Build.VERSION.RELEASE : "");
                h.addProperty("hardwareModel", Build.MODEL != null ? Build.MODEL : "");
                h.addProperty("appVersion", getAppVersionName());

                JsonObject envelope = new JsonObject();
                envelope.addProperty("type", "HEALTH_REPORT");
                envelope.addProperty("robotId", getRobotId());
                envelope.addProperty("healthJson", h.toString());
                sendJson(envelope.toString());
            } catch (Throwable ignored) {}
        }).start();
    }

    public synchronized void sendTaskCompleted(String taskType, String status, String notes) {
        if (!mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) {
            return;
        }
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "TASK_COMPLETED");
            json.addProperty("robotId", getRobotId());
            json.addProperty("taskType", !TextUtils.isEmpty(taskType) ? taskType : "");
            json.addProperty("status", !TextUtils.isEmpty(status) ? status : "COMPLETED");
            json.addProperty("notes", !TextUtils.isEmpty(notes) ? notes : "");
            sendJson(json.toString());
        } catch (Throwable ignored) {}
    }

    public synchronized void sendAlert(String alertType, String message) {
        if (!mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) {
            return;
        }
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "ALERT");
            json.addProperty("robotId", getRobotId());
            json.addProperty("alertType", alertType);
            json.addProperty("message", message);
            sendJson(json.toString());
        } catch (Throwable ignored) {}
    }

    private void sendJson(String json) {
        if (mWebSocketClient != null && mWebSocketClient.isOpen()) {
            mWebSocketClient.send(json);
        }
    }

    /**
     * Upload real SLAM stations/places from robot CoreService & disk to Cloud Server
     */
    public void uploadStationsToCloud(final String targetMapName) {
        if (!mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) {
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String mapName = targetMapName;
                    if (TextUtils.isEmpty(mapName)) {
                        mapName = RobotMapManager.getCurrentMapName();
                    }
                    if (TextUtils.isEmpty(mapName) && GlobalData.getInstance() != null) {
                        mapName = GlobalData.getInstance().getCurrentMapName();
                    }
                    if (TextUtils.isEmpty(mapName)) {
                        mapName = "tăng 2-1110154527";
                    }

                    JsonObject root = new JsonObject();
                    root.addProperty("type", "STATIONS_UPDATE");
                    root.addProperty("robotId", getRobotId());
                    root.addProperty("mapName", mapName);

                    JsonArray placesArray = new JsonArray();
                    try {
                        if (RobotApi.getInstance().isApiConnectedService()) {
                            java.util.List<com.ainirobot.coreservice.client.actionbean.Pose> placeList = RobotApi.getInstance().getPlaceList();
                            if (placeList != null && !placeList.isEmpty()) {
                                for (com.ainirobot.coreservice.client.actionbean.Pose p : placeList) {
                                    if (p == null || TextUtils.isEmpty(p.getName())) continue;
                                    JsonObject item = new JsonObject();
                                    item.addProperty("name", p.getName());
                                    item.addProperty("x", Math.round(p.getX() * 100.0) / 100.0);
                                    item.addProperty("y", Math.round(p.getY() * 100.0) / 100.0);
                                    item.addProperty("theta", Math.round(p.getTheta() * 100.0) / 100.0);
                                    placesArray.add(item);
                                }
                            }
                        }
                    } catch (Throwable ignored) {}

                    if (placesArray.size() == 0) {
                        JsonObject mapJson = RobotMapManager.buildMapDataJson(mapName);
                        if (mapJson != null && mapJson.has("places")) {
                            placesArray = mapJson.getAsJsonArray("places");
                        }
                    }

                    root.add("places", placesArray);
                    String payload = root.toString();
                    sendJson(payload);
                    Log.i(TAG, "Sent STATIONS_UPDATE with " + placesArray.size() + " stations for map: " + mapName);
                    sendAlert("INFO", "Robot đã tải lên " + placesArray.size() + " điểm trạm cho bản đồ " + mapName);
                } catch (Throwable t) {
                    Log.e(TAG, "uploadStationsToCloud error: " + t.getMessage(), t);
                }
            }
        }).start();
    }

    /**
     * Upload real SLAM map image & stations from robot disk to Cloud Server
     */
    public void uploadCurrentMapToCloud(final String targetMapName) {
        if (!mIsConnected || mWebSocketClient == null || !mWebSocketClient.isOpen()) {
            Log.w(TAG, "Cannot upload map: WebSocket not open");
            return;
        }

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String mapName = targetMapName;
                    if (TextUtils.isEmpty(mapName)) {
                        mapName = RobotMapManager.getCurrentMapName();
                    }
                    if (TextUtils.isEmpty(mapName) && GlobalData.getInstance() != null) {
                        mapName = GlobalData.getInstance().getCurrentMapName();
                    }
                    if (TextUtils.isEmpty(mapName)) {
                        mapName = "tăng 2-1110154527";
                    }

                    Log.i(TAG, "Building map data for Cloud upload: " + mapName);
                    JsonObject mapJson = RobotMapManager.buildMapDataJson(mapName);
                    if (mapJson != null) {
                        mapJson.addProperty("type", "MAP_DATA");
                        mapJson.addProperty("robotId", getRobotId());
                        mapJson.addProperty("mapName", mapName);

                        String payload = mapJson.toString();
                        sendJson(payload);
                        Log.i(TAG, "Successfully streamed MAP_DATA to Cloud Server for map: " + mapName + " (" + payload.length() + " bytes)");
                    }
                } catch (Throwable t) {
                    Log.e(TAG, "Error in uploadCurrentMapToCloud: " + t.getMessage(), t);
                }
            }
        }).start();
    }

    private void uploadElevatorMapStations(String mapName) {
        new Thread(() -> {
            try {
                JsonArray places = RobotMapManager.getStoredMapPlaces(mapName);
                if (places.size() == 0) return;
                JsonObject payload = new JsonObject();
                payload.addProperty("type", "MAP_STATIONS");
                payload.addProperty("robotId", getRobotId());
                payload.addProperty("mapName", mapName);
                payload.add("places", places);
                sendJson(payload.toString());
            } catch (Exception e) {
                Log.w(TAG, "Could not send the saved points for " + mapName, e);
            }
        }, "fleet-elevator-map").start();
    }

    private void handleIncomingCloudMessage(WebSocketClient source, String jsonString) {
        if (source != mWebSocketClient) return;
        try {
            JsonObject json = new JsonParser().parse(jsonString).getAsJsonObject();
            if (!json.has("type")) return;

            String type = json.get("type").getAsString().toUpperCase();
            Log.d(TAG, "Received message from Cloud: " + type);

            switch (type) {
                case "PAIR_SUCCESS": {
                    mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                    mPendingPairCode = null;
                    String deviceToken = json.has("deviceToken") ? json.get("deviceToken").getAsString() : "";
                    String robotId = json.has("robotId") ? json.get("robotId").getAsString() : getRobotId();
                    String orgId = json.has("orgId") ? json.get("orgId").getAsString() : "";
                    String orgName = json.has("orgName") ? json.get("orgName").getAsString() : "";
                    String siteId = json.has("siteId") ? json.get("siteId").getAsString() : "";
                    String siteName = json.has("siteName") ? json.get("siteName").getAsString() : "";
                    String message = json.has("message") ? json.get("message").getAsString() : "Ghép nối thành công!";

                    savePairingInfo(robotId, deviceToken, orgId, orgName, siteId, siteName);
                    mRegisteredSocket = source;
                    postPairingResult(true, message);
                    postConnectionState(true, "Đã ghép nối & kết nối Cloud thành công");
                    mMainHandler.postDelayed(() -> {
                        uploadStationsToCloud(null);
                        uploadCurrentMapToCloud(null);
                    }, 1500);
                    break;
                }

                case "PAIR_FAILED": {
                    mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                    mPendingPairCode = null;
                    String message = json.has("message") ? json.get("message").getAsString() : "Ghép nối thất bại";
                    postPairingResult(false, message);
                    break;
                }

                case "REGISTER_SUCCESS": {
                    mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                    if (getRobotId().equalsIgnoreCase(stringValue(json, "robotId"))) {
                        mRegisteredSocket = source;
                    }
                    String message = json.has("message") ? json.get("message").getAsString() : "Xác thực phiên thành công";
                    postConnectionState(true, message);
                    if (mPendingPairCallback != null) {
                        postPairingResult(true, "Kết nối thành công tới Cloud Server!");
                    }
                    mMainHandler.postDelayed(() -> {
                        uploadStationsToCloud(null);
                        uploadCurrentMapToCloud(null);
                    }, 1500);
                    break;
                }

                case "REGISTER_FAILED": {
                    mMainHandler.removeCallbacks(mPairTimeoutRunnable);
                    mRegisteredSocket = null;
                    Log.w(TAG, "Cloud session registration failed. Device token may be invalid.");
                    postConnectionState(false, "Phiên đăng ký bị từ chối");
                    if (mPendingPairCallback != null) {
                        postPairingResult(false, "Phiên đăng ký bị từ chối bởi Server");
                    }
                    break;
                }

                case "COMMAND": {
                    String command = json.has("command") ? json.get("command").getAsString() : "";
                    String parameter = json.has("parameter") ? json.get("parameter").getAsString() : "";
                    if (!TextUtils.isEmpty(command)) {
                        String cUpper = command.trim().toUpperCase();
                        if (cUpper.equals("GET_ELEVATOR_MAP")) {
                            for (String map : RobotMapManager.getAvailableMapList()) {
                                if (map.equalsIgnoreCase(parameter)) {
                                    uploadElevatorMapStations(map);
                                    break;
                                }
                            }
                        } else if (cUpper.equals("GET_MAP") || cUpper.equals("REQUEST_MAP") || cUpper.equals("SYNC_MAP") || cUpper.equals("CMD_GET_MAP_DATA")) {
                            uploadStationsToCloud(parameter);
                            uploadCurrentMapToCloud(parameter);
                            sendAvailableMapsToCloud();
                        } else if (cUpper.equals("GET_MAP_LIST") || cUpper.equals("SYNC_MAP_LIST")) {
                            sendAvailableMapsToCloud();
                        } else if (cUpper.equals("GET_STATIONS") || cUpper.equals("SYNC_STATIONS")) {
                            uploadStationsToCloud(parameter);
                        } else if (cUpper.equals("SYNC_ADS")) {
                            AdMediaManager.getInstance().syncFromCloudJson(mContext, parameter, new Runnable() {
                                @Override
                                public void run() {
                                    sendAlert("INFO", "Robot đã đồng bộ xong " + AdMediaManager.getInstance().getCachedAdFiles().size() + " ảnh quảng cáo từ Cloud");
                                }
                            });
                        } else if (cUpper.equals("OTA_UPDATE")) {
                            handleOtaUpdate(parameter);
                        } else if (cUpper.equals("REQUEST_HEALTH")) {
                            sendHealthDiagnosticsIfDue(mLastHealthBattery, mLastHealthCharging, mLastHealthMap, mLastHealthEstop, true);
                        } else if (cUpper.equals("START_LIVE_CAMERA")) {
                            int camIdx = -1;
                            try {
                                if (!TextUtils.isEmpty(parameter)) camIdx = Integer.parseInt(parameter.trim());
                            } catch (Throwable ignored) {}
                            LiveCameraStreamer.getInstance().start(mContext, camIdx, new LiveCameraStreamer.FrameCallback() {
                                @Override
                                public void onFrame(String base64Jpeg, int width, int height, String cameraId) {
                                    try {
                                        JsonObject frame = new JsonObject();
                                        frame.addProperty("type", "CAMERA_FRAME");
                                        frame.addProperty("robotId", getRobotId());
                                        frame.addProperty("frameBase64", base64Jpeg);
                                        frame.addProperty("width", width);
                                        frame.addProperty("height", height);
                                        frame.addProperty("cameraId", cameraId);
                                        sendJson(frame.toString());
                                    } catch (Throwable ignored) {}
                                }

                                @Override
                                public void onError(String message) {
                                    sendAlert("WARNING", "📹 Live Camera: " + message);
                                }
                            });
                        } else if (cUpper.equals("STOP_LIVE_CAMERA")) {
                            LiveCameraStreamer.getInstance().stop();
                        } else if (cUpper.equals("ELEVATOR_MQTT_CONFIG")) {
                            applyElevatorMqttConfig(source, parameter);
                            return;
                        } else if (cUpper.equals("ELEVATOR_FLOOR_CONFIG")) {
                            if (source == mRegisteredSocket && applyElevatorFloorConfig(parameter)) {
                                postCommandReceived(command, "");
                            }
                            return;
                        }
                    }
                    postCommandReceived(command, parameter);
                    break;
                }

                case "PONG": {
                    // Heartbeat keepalive
                    break;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Error processing incoming cloud message: " + t.getMessage());
        }
    }

    private synchronized void applyElevatorMqttConfig(WebSocketClient source, String parameter) {
        if (source != mWebSocketClient || source != mRegisteredSocket || !isPaired() || !isCloudEnabled()) {
            return;
        }
        try {
            JsonObject config = new JsonParser().parse(parameter).getAsJsonObject();
            String robotId = getRobotId().trim().toLowerCase(Locale.ROOT)
                    .replaceAll("[ .:]", "-").replaceAll("[^a-z0-9_-]", "").replaceAll("^[-_]+|[-_]+$", "");
            robotId = robotId.substring(0, Math.min(64, robotId.length()));
            if (!robotId.isEmpty() && robotId.equals(stringValue(config, "robotId"))) {
                ElevatorMqttManager.getInstance().applyConfigJson(parameter);
            } else {
                Log.w(TAG, "Ignored elevator MQTT binding for a different robot");
            }
        } catch (RuntimeException ignored) {
            Log.w(TAG, "Invalid elevator MQTT binding");
        }
    }

    private boolean applyElevatorFloorConfig(String parameter) {
        try {
            JsonArray floors = new JsonParser().parse(parameter).getAsJsonArray();
            List<RobotMapManager.FloorItem> previousFloors = RobotMapManager.getFloorConfigs();
            List<RobotMapManager.FloorItem> newFloors = new ArrayList<>();
            Set<String> floorIds = new HashSet<>();
            Set<String> mapNames = new HashSet<>();
            for (int i = 0; i < floors.size(); i++) {
                JsonObject floor = floors.get(i).getAsJsonObject();
                String floorId = stringValue(floor, "floorId");
                String label = stringValue(floor, "floorLabel");
                String mapName = stringValue(floor, "mapName");
                String cabin = stringValue(floor, "insideCabinPoint");
                String hall = stringValue(floor, "outsideWaitingPoint");
                if (floorId.isEmpty() || mapName.isEmpty() || cabin.isEmpty() || hall.isEmpty()
                        || !floorIds.add(floorId) || !mapNames.add(RobotMapManager.normalizeMapName(mapName))) {
                    return false;
                }
                RobotMapManager.FloorItem entry = new RobotMapManager.FloorItem(floorId,
                        label.isEmpty() ? "Tầng " + floorId : label, mapName, cabin, hall);
                for (RobotMapManager.FloorItem previous : previousFloors) {
                    if (mapName.equals(previous.mapName) && cabin.equals(previous.insideCabinPoint)) {
                        entry.elevatorX = previous.elevatorX;
                        entry.elevatorY = previous.elevatorY;
                        entry.elevatorTheta = previous.elevatorTheta;
                        break;
                    }
                }
                newFloors.add(entry);
            }
            return !newFloors.isEmpty() && RobotMapManager.saveFloorConfigs(newFloors);
        } catch (RuntimeException ignored) {
            Log.w(TAG, "Invalid elevator floor mapping");
            return false;
        }
    }

    private static String stringValue(JsonObject object, String key) {
        return object.has(key) && object.get(key).isJsonPrimitive()
                && object.getAsJsonPrimitive(key).isString() ? object.get(key).getAsString().trim() : "";
    }

    private void handleOtaUpdate(final String parameter) {
        if (mContext == null || TextUtils.isEmpty(parameter)) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    JsonObject obj = new JsonParser().parse(parameter).getAsJsonObject();
                    String url = obj.has("url") ? obj.get("url").getAsString() : "";
                    String fileName = obj.has("fileName") ? obj.get("fileName").getAsString() : "update.apk";
                    if (TextUtils.isEmpty(url)) return;

                    sendAlert("INFO", "Đang tải bản cập nhật OTA: " + fileName);
                    java.io.File cache = mContext.getExternalCacheDir();
                    if (cache == null) cache = mContext.getCacheDir();
                    java.io.File dir = new java.io.File(cache, "robot-updates");
                    if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("Cannot create APK cache");
                    java.io.File outFile = new java.io.File(dir, fileName).getCanonicalFile();
                    if (!dir.getCanonicalFile().equals(outFile.getParentFile())) {
                        throw new java.io.IOException("Invalid APK file name");
                    }

                    java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(60000);
                    conn.connect();
                    if (conn.getResponseCode() != 200) {
                        sendAlert("WARNING", "Tải OTA thất bại: HTTP " + conn.getResponseCode());
                        return;
                    }
                    try (java.io.InputStream is = conn.getInputStream();
                         java.io.FileOutputStream fos = new java.io.FileOutputStream(outFile)) {
                        byte[] buf = new byte[8192];
                        int n;
                        while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                    }

                    final java.io.File apkFile = outFile;
                    mMainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            try {
                                android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW);
                                android.net.Uri uri;
                                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                                    uri = androidx.core.content.FileProvider.getUriForFile(
                                            mContext, mContext.getPackageName() + ".fileprovider", apkFile);
                                    intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
                                } else {
                                    uri = android.net.Uri.fromFile(apkFile);
                                }
                                intent.setDataAndType(uri, "application/vnd.android.package-archive");
                                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                                mContext.startActivity(intent);
                                sendAlert("INFO", "Đã tải xong " + apkFile.getName() + ", đang mở trình cài đặt.");
                            } catch (Throwable t) {
                                Log.e(TAG, "OTA install intent error: " + t.getMessage());
                                sendAlert("WARNING", "Lỗi mở cài đặt OTA: " + t.getMessage());
                            }
                        }
                    });
                } catch (Throwable t) {
                    Log.e(TAG, "handleOtaUpdate error: " + t.getMessage());
                    sendAlert("WARNING", "Lỗi tải OTA: " + t.getMessage());
                }
            }
        }).start();
    }

    private void postConnectionState(final boolean isConnected, final String message) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                mIsConnected = isConnected;
                for (CloudStatusListener listener : mListeners) {
                    try {
                        listener.onConnectionStateChanged(isConnected, message);
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    private void postPairingResult(final boolean success, final String message) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (mPendingPairCallback != null) {
                    mPendingPairCallback.onResult(success, message);
                    mPendingPairCallback = null;
                }
                for (CloudStatusListener listener : mListeners) {
                    try {
                        listener.onPairingResult(success, message);
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    private void postCommandReceived(final String command, final String parameter) {
        mMainHandler.post(new Runnable() {
            @Override
            public void run() {
                for (CloudStatusListener listener : mListeners) {
                    try {
                        listener.onCommandReceived(command, parameter);
                    } catch (Throwable ignored) {}
                }
            }
        });
    }

    public synchronized void unpair() {
        disconnect();
        ElevatorMqttManager.getInstance().clearConfig();
        if (mPrefs != null) {
            mPrefs.edit()
                    .putBoolean(KEY_IS_PAIRED, false)
                    .remove(KEY_DEVICE_TOKEN)
                    .remove(KEY_ORG_ID)
                    .remove(KEY_ORG_NAME)
                    .remove(KEY_SITE_ID)
                    .remove(KEY_SITE_NAME)
                    .apply();
        }
        postConnectionState(false, "Đã hủy ghép nối");
        postPairingResult(false, "Đã hủy ghép nối với Cloud Server");
    }

    private void savePairingInfo(String robotId, String deviceToken, String orgId, String orgName, String siteId, String siteName) {
        if (mPrefs == null) return;
        String previousSiteId = mPrefs.getString(KEY_SITE_ID, "");
        if (!robotId.equalsIgnoreCase(getRobotId()) || !siteId.equalsIgnoreCase(previousSiteId)) {
            ElevatorMqttManager.getInstance().clearConfig();
        }
        mPrefs.edit()
                .putBoolean(KEY_IS_PAIRED, true)
                .putString(KEY_ROBOT_ID, robotId)
                .putString(KEY_DEVICE_TOKEN, deviceToken)
                .putString(KEY_ORG_ID, orgId)
                .putString(KEY_ORG_NAME, orgName)
                .putString(KEY_SITE_ID, siteId)
                .putString(KEY_SITE_NAME, siteName)
                .apply();
    }

    public void saveServerWsUrl(String wsUrl) {
        if (mPrefs != null && !TextUtils.isEmpty(wsUrl)) {
            mPrefs.edit().putString(KEY_SERVER_WS_URL, wsUrl.trim()).apply();
        }
    }

    public String getServerWsUrl() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_SERVER_WS_URL, DEFAULT_SERVER_WS);
        }
        return DEFAULT_SERVER_WS;
    }

    public void saveRobotId(String robotId) {
        if (mPrefs != null && !TextUtils.isEmpty(robotId)) {
            mPrefs.edit().putString(KEY_ROBOT_ID, robotId.trim()).apply();
        }
    }

    public String getRobotId() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_ROBOT_ID, "LH-LUCKI-01");
        }
        return "LH-LUCKI-01";
    }

    public String getRobotName() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_ROBOT_NAME, "Lucki Giao Hàng");
        }
        return "Lucki Giao Hàng";
    }

    public String getDeviceToken() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_DEVICE_TOKEN, "");
        }
        return "";
    }

    public String getOrgName() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_ORG_NAME, "Lê Hoàng Robotics");
        }
        return "Lê Hoàng Robotics";
    }

    public String getSiteName() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_SITE_NAME, "Trụ Sở Chính");
        }
        return "Trụ Sở Chính";
    }

    public boolean isPaired() {
        if (mPrefs != null) {
            return mPrefs.getBoolean(KEY_IS_PAIRED, false);
        }
        return false;
    }

    public boolean isCloudEnabled() {
        if (mPrefs != null) {
            return mPrefs.getBoolean(KEY_CLOUD_ENABLED, true);
        }
        return true;
    }

    public void setCloudEnabled(boolean enabled) {
        if (mPrefs != null) {
            mPrefs.edit().putBoolean(KEY_CLOUD_ENABLED, enabled).apply();
            if (enabled && isPaired()) {
                connect();
            } else if (!enabled) {
                disconnect();
            }
        }
    }

    public boolean isConnected() {
        return mIsConnected;
    }
}
