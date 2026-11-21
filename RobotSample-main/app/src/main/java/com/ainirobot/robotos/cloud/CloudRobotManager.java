package com.ainirobot.robotos.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import java.net.URI;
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

    private WebSocketClient mWebSocketClient;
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
            saveRobotId("LH-ROBOT-" + androidId.toUpperCase());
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
                    } else if (isPaired()) {
                        // Otherwise register session
                        sendRegisterMessage();
                    }

                    postConnectionState(true, "Đã kết nối Cloud Server");
                }

                @Override
                public void onMessage(String message) {
                    handleIncomingCloudMessage(message);
                }

                @Override
                public void onClose(int code, String reason, boolean remote) {
                    mIsConnecting.set(false);
                    mIsConnected = false;
                    Log.w(TAG, "WebSocket closed by " + (remote ? "server" : "client") + ". Code: " + code + ", Reason: " + reason);
                    postConnectionState(false, "Mất kết nối Cloud: " + reason);
                    scheduleReconnect();
                }

                @Override
                public void onError(Exception ex) {
                    mIsConnecting.set(false);
                    mIsConnected = false;
                    Log.e(TAG, "WebSocket error: " + (ex != null ? ex.getMessage() : "unknown"));
                    postConnectionState(false, "Lỗi kết nối Cloud: " + (ex != null ? ex.getMessage() : ""));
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

    private void scheduleReconnect() {
        mMainHandler.removeCallbacks(mReconnectRunnable);
        if (isCloudEnabled() && isPaired()) {
            mMainHandler.postDelayed(mReconnectRunnable, 5000); // Retry every 5 seconds
        }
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
            json.addProperty("model", "OrionStar Mini");
            json.addProperty("sn", Build.SERIAL);
            json.addProperty("battery", 100);

            sendJson(json.toString());
            Log.i(TAG, "Sent PAIR request with code: " + pairCode);
        } catch (Throwable t) {
            Log.e(TAG, "Error sending pair message: " + t.getMessage());
            postPairingResult(false, "Lỗi gửi yêu cầu ghép nối: " + t.getMessage());
        }
    }

    private void sendRegisterMessage() {
        try {
            JsonObject json = new JsonObject();
            json.addProperty("type", "REGISTER");
            json.addProperty("robotId", getRobotId());
            json.addProperty("deviceToken", getDeviceToken());
            json.addProperty("name", getRobotName());
            json.addProperty("model", "OrionStar Mini");
            json.addProperty("battery", 100);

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

    private void handleIncomingCloudMessage(String jsonString) {
        try {
            JsonObject json = new JsonParser().parse(jsonString).getAsJsonObject();
            if (!json.has("type")) return;

            String type = json.get("type").getAsString().toUpperCase();
            Log.d(TAG, "Received message from Cloud: " + type);

            switch (type) {
                case "PAIR_SUCCESS": {
                    mPendingPairCode = null;
                    String deviceToken = json.has("deviceToken") ? json.get("deviceToken").getAsString() : "";
                    String robotId = json.has("robotId") ? json.get("robotId").getAsString() : getRobotId();
                    String orgId = json.has("orgId") ? json.get("orgId").getAsString() : "";
                    String orgName = json.has("orgName") ? json.get("orgName").getAsString() : "";
                    String siteId = json.has("siteId") ? json.get("siteId").getAsString() : "";
                    String siteName = json.has("siteName") ? json.get("siteName").getAsString() : "";
                    String message = json.has("message") ? json.get("message").getAsString() : "Ghép nối thành công!";

                    savePairingInfo(robotId, deviceToken, orgId, orgName, siteId, siteName);
                    postPairingResult(true, message);
                    postConnectionState(true, "Đã ghép nối & kết nối Cloud thành công");
                    break;
                }

                case "PAIR_FAILED": {
                    mPendingPairCode = null;
                    String message = json.has("message") ? json.get("message").getAsString() : "Ghép nối thất bại";
                    postPairingResult(false, message);
                    break;
                }

                case "REGISTER_SUCCESS": {
                    String message = json.has("message") ? json.get("message").getAsString() : "Xác thực phiên thành công";
                    postConnectionState(true, message);
                    break;
                }

                case "REGISTER_FAILED": {
                    Log.w(TAG, "Cloud session registration failed. Device token may be invalid.");
                    postConnectionState(false, "Phiên đăng ký bị từ chối");
                    break;
                }

                case "COMMAND": {
                    String command = json.has("command") ? json.get("command").getAsString() : "";
                    String parameter = json.has("parameter") ? json.get("parameter").getAsString() : "";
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
            return mPrefs.getString(KEY_ROBOT_ID, "LH-ROBOT-01");
        }
        return "LH-ROBOT-01";
    }

    public String getRobotName() {
        if (mPrefs != null) {
            return mPrefs.getString(KEY_ROBOT_NAME, "Lê Hoàng Robot 01");
        }
        return "Lê Hoàng Robot 01";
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
