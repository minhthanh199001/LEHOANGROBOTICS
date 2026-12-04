package com.ainirobot.robotos.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.ainirobot.robotos.R;

import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallback;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.net.URI;
import java.nio.charset.Charset;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;

import static com.ainirobot.robotos.cloud.ElevatorProtocol.oneOf;
import static com.ainirobot.robotos.cloud.ElevatorProtocol.string;
import static com.ainirobot.robotos.cloud.ElevatorProtocol.timestamp;

/** One authenticated MQTT v1 session and at most one unresolved elevator trip per robot. */
public final class ElevatorMqttManager {
    public interface ElevatorEventListener {
        void onStateUpdated(String floor, String door, boolean stopped, String status);
        void onTripProgress(String phase, String stage, String targetFloor, String grantId, String reason);
        void onCanEnterCabin(String floor, String grantId);
        void onCanExitCabin(String floor, String grantId);
        void onCrossingApproved(String phase, String targetFloor, String grantId);
        void onTripCompleted();
        void onTripAborted(String stage, String reason);
        void onTripLinkLost(String reason);
    }

    private static final String TAG = "ElevatorMqtt";
    private static final String CONFIG_KEY = "binding";
    private static final String TRIP_KEY = "unresolvedTrip";
    private static final Charset UTF8 = Charset.forName("UTF-8");
    private static final int RETRY_DELAY_MS = 2000;
    private static final int RECONNECT_DELAY_MS = 4000;
    private static final int BROKER_READY_TIMEOUT_MS = 20000;
    private static final int MAX_PACKET = 4096;
    private static final int PROGRESS_INTERVAL_MS = 5000;
    private static final int TERMINAL_PROGRESS_TTL_MS = 60000;
    private static final long HISTORY_MS = 24 * 60 * 60 * 1000L;
    private static final class Holder {
        static final ElevatorMqttManager INSTANCE = new ElevatorMqttManager();
    }

    public static ElevatorMqttManager getInstance() { return Holder.INSTANCE; }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService shutdown = Executors.newSingleThreadExecutor();
    private final Runnable ticker = this::tick;
    private final Runnable reconnect = this::connect;

    private Context app;
    private SharedPreferences preferences;
    private Config config;
    private MqttAsyncClient client;
    private ElevatorEventListener listener;
    private String robotSession, controllerSession;
    private boolean subscribed;
    private String syncRejectedCode;
    private String hallPickup, hallDestination;
    private long brokerReadyDeadline, nextSyncAt, nextPingAt;
    private MissionProgress missionProgress;
    private long nextProgressAt;
    private ElevatorProtocol.State state;
    private ElevatorProtocol.Trip trip;
    private Request request;
    private boolean requestStorageHealthy = true;
    private Pending pending;
    private boolean locallyActive;
    private String notifiedGrant, approvedGrant;
    private boolean crossing;

    private ElevatorMqttManager() {}

    public void init(Context context) {
        Context application = context.getApplicationContext();
        onMain(() -> {
            if (app != null) return;
            app = application;
            preferences = app.getSharedPreferences("elevator_mqtt", Context.MODE_PRIVATE);
            request = readRequest();
            Config saved = Config.parse(preferences.getString(CONFIG_KEY, ""));
            if (saved != null) activate(saved);
            main.post(ticker);
        });
    }

    public boolean applyConfigJson(String data) {
        Config replacement = Config.parse(data);
        if (replacement == null) return false;
        onMain(() -> {
            if (preferences == null) return;
            if (!preferences.edit().putString(CONFIG_KEY, replacement.json).commit()) {
                Log.w(TAG, "Could not save the elevator MQTT binding");
                return;
            }
            activate(replacement);
        });
        return true;
    }

    public void clearConfig() {
        onMain(() -> {
            if (preferences == null) return;
            preferences.edit().remove(CONFIG_KEY).apply();
            stopConnection("Đã ngắt ghép MQTT thang máy.");
            config = null;
            missionProgress = null;
            ElevatorMqttService.stop(app);
        });
    }

    private void activate(Config replacement) {
        if (config != null && config.sameConnection(replacement)) return;
        stopConnection("Cấu hình MQTT thang máy đã thay đổi.");
        config = replacement;
        if (missionProgress != null) {
            if (missionProgress.scope == null) missionProgress.scope = replacement.scope;
            else if (!missionProgress.scope.equals(replacement.scope)) missionProgress = null;
        }
        ElevatorMqttService.start(app);
        connect();
    }

    public void setListener(ElevatorEventListener value) { listener = value; }

    public boolean isConfigured() { return config != null; }

    public boolean isSynced() {
        return config != null && subscribed && controllerSession != null;
    }

    public String getSyncRejectedCode() { return syncRejectedCode; }

    public void setHallWait(String pickup, String destination) {
        if (pickup != null || destination != null) {
            if (!ElevatorProtocol.floor(pickup) || !ElevatorProtocol.floor(destination)
                    || pickup.equals(destination)) return;
        }
        if (android.text.TextUtils.equals(pickup, hallPickup)
                && android.text.TextUtils.equals(destination, hallDestination)) return;
        hallPickup = pickup;
        hallDestination = destination;
        // Replace only a SYNC probe. An in-flight CALL or trip keeps its original correlation ID.
        if (subscribed && !isSynced() && (pending == null || "SYNC".equals(pending.kind))) {
            pending = null;
            startSync();
        }
    }


    public void beginMissionProgress(String pickup, String destination) {
        missionProgress = new MissionProgress(config != null ? config.scope : null, pickup, destination);
        reportMissionProgress("WALKING_TO_HALL", null, null);
    }

    public void reportMissionProgress(String phase, String failedPhase, String reasonCode) {
        MissionProgress progress = missionProgress;
        if (progress == null || progress.terminalAt != 0 ||
                (phase.equals(progress.phase) && android.text.TextUtils.equals(failedPhase, progress.failedPhase)
                        && android.text.TextUtils.equals(reasonCode, progress.reasonCode))) return;
        progress.phase = phase;
        progress.failedPhase = failedPhase;
        progress.reasonCode = reasonCode;
        progress.seq++;
        long now = SystemClock.elapsedRealtime();
        if (oneOf(phase, "COMPLETED", "STOPPED")) progress.terminalAt = now;
        publishProgress(now);
        Log.i(TAG, "Mission " + phase + (reasonCode == null ? "" : " (" + reasonCode + ")"));
    }

    private void publishProgress(long now) {
        MissionProgress progress = missionProgress;
        if (progress == null || !subscribed || client == null || config == null ||
                !config.scope.equals(progress.scope)) return;
        if (progress.terminalAt != 0 && now - progress.terminalAt >= TERMINAL_PROGRESS_TTL_MS) {
            missionProgress = null;
            return;
        }
        nextProgressAt = now + PROGRESS_INTERVAL_MS;
        try {
            JSONObject data = ElevatorProtocol.message("ROBOT_PROGRESS", uuid(), System.currentTimeMillis(),
                    config.store, config.elevator, config.robot, robotSession, null)
                    .put("missionId", progress.id).put("seq", progress.seq)
                    .put("pickupFloor", progress.pickup).put("destinationFloor", progress.destination)
                    .put("phase", progress.phase);
            if (progress.failedPhase != null) data.put("failedPhase", progress.failedPhase);
            if (progress.reasonCode != null) data.put("reasonCode", progress.reasonCode);
            client.publish(config.up, data.toString().getBytes(UTF8), 1, false);
        } catch (Exception failure) {
            // Progress retries independently of safety-critical commands and their ACKs.
            logConnectionIssue("MQTT mission progress not queued", failure);
        }
    }

    public enum TripStartBlocker {
        NONE, MISSING_BINDING, CONNECTING_TO_BROKER, B24M_BENCH, WAITING_FOR_SYNC, PREVIOUS_REQUEST_PENDING
    }

    public TripStartBlocker getCallBlocker() {
        if (!isConfigured()) return TripStartBlocker.MISSING_BINDING;
        if (!subscribed) return TripStartBlocker.CONNECTING_TO_BROKER;
        if (state != null && state.benchProfile &&
                state.isFresh(state.session, System.currentTimeMillis(), SystemClock.elapsedRealtime())) {
            return TripStartBlocker.B24M_BENCH;
        }
        if (!isSynced()) return TripStartBlocker.WAITING_FOR_SYNC;
        if (!requestStorageHealthy || request != null || pending != null) {
            return TripStartBlocker.PREVIOUS_REQUEST_PENDING;
        }
        return TripStartBlocker.NONE;
    }

    public boolean callElevator(String pickupFloor, String destinationFloor) {
        if (getCallBlocker() != TripStartBlocker.NONE || !ElevatorProtocol.floor(pickupFloor) ||
                !ElevatorProtocol.floor(destinationFloor) || pickupFloor.equals(destinationFloor)) return false;
        Request call = new Request(config.scope, uuid(), pickupFloor, destinationFloor, System.currentTimeMillis());
        if (!saveRequest(call)) return false;
        locallyActive = true;
        trip = null;
        try {
            Pending outgoing = createPending("CALL", "CALL", null, null);
            send(outgoing, outgoing.data.put("requestId", call.id).put("pickupFloor", pickupFloor)
                    .put("destinationFloor", destinationFloor).put("status", "WAITING"));
            sendPing(SystemClock.elapsedRealtime());
        } catch (JSONException e) {
            if (saveRequest(null)) locallyActive = false;
            return false;
        }
        return locallyActive;
    }

    public boolean requestEntering() { return requestStart("PICKUP", "ENTERING"); }
    public boolean requestExiting() { return requestStart("DROPOFF", "EXITING"); }
    public boolean confirmEntered() { return confirm("PICKUP", "ENTERED"); }
    public boolean confirmExited() { return confirm("DROPOFF", "EXITED"); }

    private boolean requestStart(String phase, String status) {
        return locallyActive && pending == null && trip != null && "DOOR_OPENED".equals(trip.stage) &&
                validStart(phase, trip.target, trip.grant) && sendStatus(status, phase, trip.grant);
    }

    public boolean canStartCrossing(String phase, String floor, String grantId) {
        return !crossing && approvedGrant != null && approvedGrant.equals(grantId) &&
                trip != null && ("PICKUP".equals(phase) ? "ENTERING" : "EXITING").equals(trip.stage) &&
                validStart(phase, floor, grantId);
    }

    public boolean beginCrossing(String phase, String floor, String grantId) {
        if (!canStartCrossing(phase, floor, grantId)) return false;
        crossing = true;
        return true;
    }

    private boolean validStart(String phase, String floor, String grant) {
        return locallyActive && isSynced() && request != null && trip != null && freshState() &&
                !state.benchProfile && state.doorSafeAt(floor) &&
                trip.validGrant(phase, floor, grant, System.currentTimeMillis());
    }

    private boolean confirm(String phase, String status) {
        if (!locallyActive || !isSynced() || pending != null || !crossing || trip == null ||
                !phase.equals(trip.phase) || !oneOf(trip.stage, "ENTERING", "EXITING") ||
                approvedGrant == null || !approvedGrant.equals(trip.grant)) return false;
        String grant = approvedGrant;
        crossing = false;
        approvedGrant = null;
        return sendStatus(status, phase, grant);
    }

    public void abandonTrip() {
        if (!locallyActive) return;
        boolean unansweredCall = trip == null && pending != null && "CALL".equals(pending.kind);
        disarmTrip();
        if (unansweredCall) {
            controllerSession = null;
            nextSyncAt = SystemClock.elapsedRealtime() + RETRY_DELAY_MS;
        }
    }

    private void disarmTrip() {
        locallyActive = false;
        crossing = false;
        notifiedGrant = null;
        approvedGrant = null;
        if (pending != null && !"SYNC".equals(pending.kind)) pending = null;
    }

    private boolean sendStatus(String status, String phase, String grant) {
        try {
            Pending outgoing = createPending("ROBOT_STATUS", status, phase, grant);
            send(outgoing, outgoing.data.put("requestId", request.id).put("tripId", trip.id)
                    .put("phase", phase).put("status", status).put("grantId", grant));
            return locallyActive;
        } catch (JSONException e) {
            loseTrip("Không tạo được bản tin trạng thái thang.");
            return false;
        }
    }

    private void connect() {
        if (config == null || client != null) return;
        try {
            Config selected = config;
            MqttAsyncClient opened = new MqttAsyncClient(selected.server.toString(), selected.clientId, new MemoryPersistence());
            client = opened;
            brokerReadyDeadline = SystemClock.elapsedRealtime() + BROKER_READY_TIMEOUT_MS;
            opened.setCallback(new MqttCallback() {
                @Override public void connectionLost(Throwable failure) {
                    main.post(() -> {
                        if (opened != client) return;
                        logConnectionIssue("MQTT connection lost", failure);
                        disconnected(opened, "Mất kết nối MQTT thang máy.");
                    });
                }

                @Override public void messageArrived(String topic, MqttMessage message) {
                    byte[] bytes = message.getPayload();
                    if (bytes.length > MAX_PACKET || message.getQos() != 1) return;
                    String json = new String(bytes, UTF8);
                    boolean retained = message.isRetained();
                    main.post(() -> {
                        if (opened == client && subscribed) receive(topic, json, retained);
                    });
                }

                @Override public void deliveryComplete(IMqttDeliveryToken token) {
                    // The MQTT PUBACK only confirms delivery to the broker.
                }
            });
            MqttConnectOptions options = new MqttConnectOptions();
            options.setMqttVersion(MqttConnectOptions.MQTT_VERSION_3_1_1);
            options.setCleanSession(true);
            options.setAutomaticReconnect(false);
            options.setKeepAliveInterval(15);
            options.setConnectionTimeout(6);
            options.setUserName(selected.username);
            options.setPassword(selected.password.toCharArray());
            options.setHttpsHostnameVerificationEnabled(Build.VERSION.SDK_INT >= 24);
            if (Build.VERSION.SDK_INT < 24) options.setSSLHostnameVerifier(HttpsURLConnection.getDefaultHostnameVerifier());
            if (oneOf(selected.server.getHost(), "171.224.241.25", "192.168.0.123")) {
                options.setSocketFactory(deploymentTls().getSocketFactory());
            }
            opened.connect(options, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) { main.post(() -> subscribe(opened, selected)); }
                @Override public void onFailure(IMqttToken token, Throwable failure) {
                    main.post(() -> {
                        if (opened != client) return;
                        logConnectionIssue("MQTT connection failed", failure);
                        disconnected(opened, "Không kết nối được MQTT TLS thang máy.");
                    });
                }
            });
        } catch (Exception failure) {
            if (client != null) disconnected(client, "Không mở được kết nối MQTT TLS thang máy.");
            else scheduleReconnect();
        }
    }

    private static void logConnectionIssue(String message, Throwable failure) {
        if (failure instanceof org.eclipse.paho.client.mqttv3.MqttException) {
            int code = ((org.eclipse.paho.client.mqttv3.MqttException) failure).getReasonCode();
            Log.w(TAG, message + " (Paho " + code + ")");
        } else {
            Log.w(TAG, message + (failure == null ? "" : " (" + failure.getClass().getSimpleName() + ")"));
        }
    }

    private SSLContext deploymentTls() throws Exception {
        Certificate certificate;
        try (InputStream stream = app.getResources().openRawResource(R.raw.b24m_mqtt_ca)) {
            certificate = CertificateFactory.getInstance("X.509").generateCertificate(stream);
        }
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setCertificateEntry("b24m-broker", certificate);
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(store);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, managers.getTrustManagers(), null);
        return ssl;
    }

    private void subscribe(MqttAsyncClient opened, Config selected) {
        if (opened != client) return;
        try {
            String[] topics = { selected.presence, selected.state, selected.down };
            opened.subscribe(topics, new int[] {1, 1, 1}, null, new IMqttActionListener() {
                @Override public void onSuccess(IMqttToken token) {
                    int[] grants = token.getGrantedQos();
                    main.post(() -> {
                        if (opened != client) return;
                        if (grants == null || grants.length != 3 || grants[0] != 1 || grants[1] != 1 || grants[2] != 1) {
                            disconnected(opened, "Broker từ chối đăng ký MQTT của cabin.");
                            return;
                        }
                        subscribed = true;
                        Log.i(TAG, "MQTT connected; subscribed to elevator topics");
                        robotSession = uuid();
                        nextSyncAt = 0;
                        startSync();
                        publishProgress(SystemClock.elapsedRealtime());
                    });
                }
                @Override public void onFailure(IMqttToken token, Throwable failure) {
                    main.post(() -> disconnected(opened, "Broker từ chối đăng ký MQTT của cabin."));
                }
            });
        } catch (Exception failure) {
            disconnected(opened, "Không đăng ký được bản tin MQTT của cabin.");
        }
    }

    private void scheduleReconnect() {
        main.removeCallbacks(reconnect);
        if (config != null) main.postDelayed(reconnect, RECONNECT_DELAY_MS);
    }

    private void disconnected(MqttAsyncClient source, String reason) {
        if (source != client) return;
        stopConnection(reason);
        scheduleReconnect();
    }

    private void stopConnection(String reason) {
        main.removeCallbacks(reconnect);
        MqttAsyncClient old = client;
        client = null;
        subscribed = false;
        syncRejectedCode = null;
        controllerSession = null;
        robotSession = null;
        state = null;
        trip = null;
        pending = null;
        loseTrip(reason);
        if (old != null) shutdown.execute(() -> {
            try {
                old.close(true);
            } catch (Exception notClosed) {
                try {
                    // Paho requires a disconnect when close is called during connect or subscribe.
                    old.disconnectForcibly(0, 0, false);
                    old.close(true);
                } catch (Exception ignored) {
                    // Callbacks from this client are ignored after it is replaced.
                }
            }
        });
    }

    private void loseTrip(String reason) {
        if (!locallyActive) return;
        abandonTrip();
        if (listener != null) listener.onTripLinkLost(reason);
    }

    private void onMain(Runnable action) {
        if (Looper.myLooper() == Looper.getMainLooper()) action.run();
        else main.post(action);
    }

    private static String uuid() { return UUID.randomUUID().toString(); }

    private void receive(String topic, String json, boolean retained) {
        try {
            JSONObject packet = new JSONObject(json);
            if (!ElevatorProtocol.matches(packet, config.store, config.elevator)) return;
            String type = string(packet, "type");
            String session = string(packet, "controllerSessionId");
            long now = System.currentTimeMillis();
            if (config.presence.equals(topic) && "PRESENCE".equals(type)) {
                handlePresence(packet, session);
            } else if (!retained && config.state.equals(topic) && "STATE".equals(type)) {
                handleState(ElevatorProtocol.State.parse(packet, now, SystemClock.elapsedRealtime()));
            } else if (!retained && config.down.equals(topic) && config.robot.equals(string(packet, "robotId")) &&
                    robotSession.equals(string(packet, "robotSessionId")) &&
                    ElevatorProtocol.fresh(timestamp(string(packet, "ts")), now, ElevatorProtocol.MESSAGE_FRESH_MS)) {
                if ("ACK".equals(type)) handleAck(packet, session);
                else if ("TRIP_STATE".equals(type) && isSynced() && controllerSession.equals(session)) {
                    ElevatorProtocol.Trip update = ElevatorProtocol.Trip.parse(packet.optJSONObject("trip"));
                    if (matchesRequest(update)) updateTrip(update);
                }
            }
        } catch (JSONException ignored) {
            // Invalid wire data never changes the current session.
        }
    }

    private void handlePresence(JSONObject packet, String session) {
        if (Boolean.FALSE.equals(packet.opt("online")) && session.equals(controllerSession)) {
            invalidateController("B24M đã ngắt khỏi MQTT.");
        } else if (Boolean.TRUE.equals(packet.opt("online")) && controllerSession == null && pending == null) {
            startSync();
        }
    }

    private void handleState(ElevatorProtocol.State update) {
        if (update == null) return;
        if (state != null && (update.session.equals(state.session) ? update.seq <= state.seq : update.sentAt <= state.sentAt)) return;
        if (controllerSession != null && !controllerSession.equals(update.session)) {
            invalidateController("Phiên MQTT của B24M đã đổi.");
        }
        if (update.benchProfile && (state == null || !state.benchProfile || !update.session.equals(state.session))) {
            Log.i(TAG, "B24M STATE: bench profile; elevator trips unavailable");
        }
        state = update;
        if (!isSynced()) {
            if (pending == null) startSync();
            return;
        }
        if (listener != null) listener.onStateUpdated(update.floor, update.door, update.stopped, update.status);
        checkSupervision();
        announceGrant();
    }

    private void invalidateController(String reason) {
        controllerSession = null;
        state = null;
        trip = null;
        pending = null;
        loseTrip(reason);
        nextSyncAt = 0;
    }

    private boolean freshState() {
        return state != null && state.isFresh(controllerSession, System.currentTimeMillis(), SystemClock.elapsedRealtime());
    }

    private void tick() {
        long now = SystemClock.elapsedRealtime();
        if (client != null && !subscribed && now >= brokerReadyDeadline) {
            disconnected(client, "Quá thời gian kết nối và đăng ký MQTT thang máy.");
        }
        if (subscribed) {
            checkSupervision();
            if (pending != null && now >= pending.nextSend) {
                if (pending.attempts < 3) {
                    publishPending(pending, now);
                } else {
                    if ("SYNC".equals(pending.kind)) {
                        // A current STATE still explains readiness while the SYNC ACK is missing.
                        pending = null;
                    } else {
                        invalidateController("B24M chưa xác nhận bản tin MQTT. Đang đối soát lượt.");
                    }
                    nextSyncAt = now + RETRY_DELAY_MS;
                }
            }
            if (pending == null && !isSynced() && now >= nextSyncAt) startSync();
            if (locallyActive && isSynced() && now >= nextPingAt) sendPing(now);
            if (missionProgress != null && now >= nextProgressAt) publishProgress(now);
            announceGrant();
        }
        main.postDelayed(ticker, 250);
    }

    private void checkSupervision() {
        if (!locallyActive) return;
        // Let B24M decide whether to accept the initial CALL. No crossing can start without a trip.
        if (trip == null && pending != null && "CALL".equals(pending.kind)) return;
        if (!freshState() || state.benchProfile || oneOf(state.status, "ERROR", "RECOVERY", "NOT_READY")) {
            loseTrip("Mất trạng thái mới hoặc B24M chưa sẵn sàng.");
        } else if (approvedGrant != null && !state.doorSafeAt(trip != null ? trip.target : null)) {
            loseTrip("B24M không còn xác nhận cửa mở và cabin dừng đúng tầng.");
        } else if (approvedGrant != null && !crossing && trip != null &&
                !trip.validGrant(trip.phase, trip.target, approvedGrant, System.currentTimeMillis())) {
            loseTrip("Quyền qua cửa đã hết hạn.");
        }
    }

    private Pending createPending(String wireType, String kind, String phase, String grant) throws JSONException {
        String id = uuid();
        JSONObject data = ElevatorProtocol.message(wireType, id, System.currentTimeMillis(), config.store,
                config.elevator, config.robot, robotSession, "SYNC".equals(wireType) ? null : controllerSession);
        return new Pending(kind, id, phase, grant, data);
    }

    private void send(Pending item, JSONObject data) {
        item.json = data.toString();
        pending = item;
        publishPending(item, SystemClock.elapsedRealtime());
    }

    private void publishPending(Pending item, long now) {
        item.attempts++;
        item.nextSend = now + RETRY_DELAY_MS;
        publish(item.json);
    }

    private void publish(String json) {
        try {
            MqttAsyncClient target = client;
            if (target != null) target.publish(config.up, json.getBytes(UTF8), 1, false);
        } catch (Exception failure) {
            if (client != null) disconnected(client, "Không gửi được bản tin MQTT thang máy.");
        }
    }

    private void startSync() {
        if (!subscribed || pending != null) return;
        nextSyncAt = SystemClock.elapsedRealtime() + RECONNECT_DELAY_MS;
        try {
            Pending outgoing = createPending("SYNC", "SYNC", null, null);
            outgoing.data.put("requestId", requestInScope() ? request.id : JSONObject.NULL);
            if (hallPickup != null && hallDestination != null) {
                outgoing.data.put("hallWait", new JSONObject()
                        .put("pickupFloor", hallPickup).put("destinationFloor", hallDestination));
            }
            send(outgoing, outgoing.data);
        } catch (JSONException ignored) {
            // The next tick retries the synchronization.
        }
    }

    private void sendPing(long now) {
        nextPingAt = now + RETRY_DELAY_MS;
        try {
            JSONObject message = ElevatorProtocol.message("PING", uuid(), System.currentTimeMillis(), config.store,
                    config.elevator, config.robot, robotSession, controllerSession);
            publish(message.toString());
        } catch (JSONException ignored) {
            // A failed heartbeat cannot extend the controller's active lease.
        }
    }

    private boolean requestInScope() { return request != null && config != null && request.scope.equals(config.scope); }

    private boolean matchesRequest(ElevatorProtocol.Trip update) {
        return update != null && requestInScope() && request.id.equals(update.request) &&
                request.pickup.equals(update.pickup) && request.destination.equals(update.destination) &&
                (trip == null || trip.id.equals(update.id));
    }

    private void handleAck(JSONObject packet, String session) {
        Pending expected = pending;
        if (expected == null || !expected.id.equals(string(packet, "replyTo"))) return;
        boolean sync = "SYNC".equals(expected.kind);
        if (!sync && !session.equals(controllerSession)) return;
        String result = string(packet, "result");
        if (!oneOf(result, "OK", "REJECTED")) return;
        Object rawTrip = packet.opt("trip");
        ElevatorProtocol.Trip snapshot = ElevatorProtocol.Trip.parse(packet.optJSONObject("trip"));
        if (snapshot == null && rawTrip != JSONObject.NULL) return;
        if ("REJECTED".equals(result)) {
            String code = string(packet, "code");
            if (code != null) rejected(expected, code);
            return;
        }
        if (packet.opt("code") != JSONObject.NULL) return;
        if (sync) {
            if (snapshot != null && requestInScope() && !matchesRequest(snapshot)) return;
            pending = null;
            acceptSync(session, snapshot);
            return;
        }
        if (!matchesRequest(snapshot)) return;
        if (!"CALL".equals(expected.kind) && (!expected.phase.equals(snapshot.phase) ||
                !expected.kind.equals(snapshot.stage) || !expected.grant.equals(snapshot.grant))) return;

        pending = null;
        if (oneOf(expected.kind, "ENTERED", "EXITED")) approvedGrant = null;
        updateTrip(snapshot);
        if (oneOf(expected.kind, "ENTERING", "EXITING") && trip != null && snapshot.rev == trip.rev && locallyActive) {
            if (!validStart(expected.phase, snapshot.target, expected.grant)) {
                loseTrip("Quyền qua cửa không còn hợp lệ sau xác nhận MQTT.");
                return;
            }
            approvedGrant = expected.grant;
            if (listener != null) listener.onCrossingApproved(expected.phase, snapshot.target, expected.grant);
        }
        announceGrant();
    }

    private void rejected(Pending expected, String code) {
        pending = null;
        if ("SYNC".equals(expected.kind)) {
            syncRejectedCode = code;
            Log.w(TAG, "B24M rejected MQTT synchronization: " + code);
            nextSyncAt = SystemClock.elapsedRealtime() + RECONNECT_DELAY_MS;
            return;
        }
        if ("CALL".equals(expected.kind) && trip == null && !oneOf(code, "NOT_SYNCED", "ROBOT_BUSY", "ID_CONFLICT")) {
            disarmTrip();
            saveRequest(null);
            if (listener != null) listener.onTripAborted("REJECTED", code);
        } else {
            invalidateController("B24M từ chối bản tin MQTT (" + code + "). Đang đối soát lượt.");
        }
    }

    private void acceptSync(String session, ElevatorProtocol.Trip snapshot) {
        controllerSession = session;
        syncRejectedCode = null;
        Log.i(TAG, "MQTT synchronization acknowledged by B24M");
        if (state != null && !session.equals(state.session)) state = null;
        if (snapshot == null) {
            trip = null;
            // A missing record after its minimum retention window needs local reconciliation.
            if (requestInScope() && !locallyActive) {
                long age = System.currentTimeMillis() - request.createdAt;
                if (age >= 0 && age < HISTORY_MS) saveRequest(null);
            }
            return;
        }
        if (request == null && !snapshot.terminal() &&
                !saveRequest(new Request(config.scope, snapshot.request, snapshot.pickup, snapshot.destination,
                        System.currentTimeMillis()))) return;
        if (matchesRequest(snapshot)) updateTrip(snapshot);
    }

    private void updateTrip(ElevatorProtocol.Trip next) {
        if (trip != null && next.rev <= trip.rev) return;
        trip = next;
        if (locallyActive && listener != null) {
            listener.onTripProgress(next.phase, next.stage, next.target, next.grant, next.reason);
        }
        if (next.terminal()) {
            boolean notify = locallyActive;
            disarmTrip();
            saveRequest(null);
            trip = null;
            if (notify && listener != null) {
                if ("COMPLETED".equals(next.stage)) listener.onTripCompleted();
                else listener.onTripAborted(next.stage, next.reason);
            }
        } else if (locallyActive && "RECOVERY".equals(next.stage)) {
            disarmTrip();
            if (listener != null) listener.onTripAborted(next.stage, next.reason);
        } else {
            announceGrant();
        }
    }

    private void announceGrant() {
        if (listener == null || pending != null || !locallyActive || trip == null || !"DOOR_OPENED".equals(trip.stage) ||
                trip.grant == null || trip.grant.equals(notifiedGrant) || !validStart(trip.phase, trip.target, trip.grant)) return;
        notifiedGrant = trip.grant;
        if ("PICKUP".equals(trip.phase)) listener.onCanEnterCabin(trip.target, trip.grant);
        else listener.onCanExitCabin(trip.target, trip.grant);
    }

    private Request readRequest() {
        String saved = preferences.getString(TRIP_KEY, "");
        if (saved.isEmpty()) return null;
        try {
            JSONObject data = new JSONObject(saved);
            String scope = string(data, "scope"), id = string(data, "id"), pickup = string(data, "pickup");
            String destination = string(data, "destination");
            long createdAt = ElevatorProtocol.integer(data, "createdAt");
            if (scope != null && ElevatorProtocol.uuid(id) && ElevatorProtocol.floor(pickup) &&
                    ElevatorProtocol.floor(destination) && createdAt > 0) return new Request(scope, id, pickup, destination, createdAt);
        } catch (JSONException ignored) {
            // An unreadable request must still block a new call.
        }
        requestStorageHealthy = false;
        return null;
    }

    private boolean saveRequest(Request value) {
        if (!requestStorageHealthy) return false;
        try {
            SharedPreferences.Editor editor = preferences.edit();
            if (value == null) editor.remove(TRIP_KEY);
            else editor.putString(TRIP_KEY, new JSONObject().put("scope", value.scope).put("id", value.id)
                    .put("pickup", value.pickup).put("destination", value.destination).put("createdAt", value.createdAt).toString());
            if (!editor.commit()) return false;
            request = value;
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    private static final class Request {
        final String scope, id, pickup, destination;
        final long createdAt;

        Request(String scope, String id, String pickup, String destination, long createdAt) {
            this.scope = scope;
            this.id = id;
            this.pickup = pickup;
            this.destination = destination;
            this.createdAt = createdAt;
        }
    }

    private static final class Pending {
        final String kind, id, phase, grant;
        final JSONObject data;
        String json;
        int attempts;
        long nextSend;

        Pending(String kind, String id, String phase, String grant, JSONObject data) {
            this.kind = kind;
            this.id = id;
            this.phase = phase;
            this.grant = grant;
            this.data = data;
        }
    }

    private static final class MissionProgress {
        final String id = uuid();
        final String pickup, destination;
        String scope, phase, failedPhase, reasonCode;
        int seq;
        long terminalAt;

        MissionProgress(String scope, String pickup, String destination) {
            this.scope = scope;
            this.pickup = pickup;
            this.destination = destination;
        }
    }

    private static final class Config {
        final URI server;
        final String json, store, elevator, robot, username, password, clientId, scope, presence, state, up, down;

        private Config(URI server, JSONObject data, String store, String elevator, String robot,
                       String username, String password) {
            this.server = server;
            json = data.toString();
            this.store = store;
            this.elevator = elevator;
            this.robot = robot;
            this.username = username;
            this.password = password;
            clientId = "lr-" + UUID.nameUUIDFromBytes(("luckibot:" + robot).getBytes(UTF8))
                    .toString().replace("-", "").substring(0, 20);
            scope = server + "/" + store + "/" + elevator + "/" + robot;
            String prefix = "lh/elevator/v1/stores/" + store + "/elevators/" + elevator;
            presence = prefix + "/presence";
            state = prefix + "/state";
            up = prefix + "/robots/" + robot + "/up";
            down = prefix + "/robots/" + robot + "/down";
        }

        boolean sameConnection(Config other) {
            return scope.equals(other.scope) && username.equals(other.username) && password.equals(other.password);
        }

        static Config parse(String json) {
            if (json == null || json.length() > MAX_PACKET) return null;
            try {
                JSONObject data = new JSONObject(json);
                String host = string(data, "mqttHost"), path = string(data, "path");
                long port = ElevatorProtocol.integer(data, "port");
                String store = string(data, "storeId"), elevator = string(data, "elevatorId"), robot = string(data, "robotId");
                String username = string(data, "username"), password = string(data, "password");
                if (!Boolean.TRUE.equals(data.opt("tls")) || host == null || host.length() > 253 ||
                        !"/mqtt".equals(path) || port < 1 || port > 65535 || !ElevatorProtocol.id(store) ||
                        !ElevatorProtocol.id(elevator) || !ElevatorProtocol.id(robot) || username == null ||
                        username.isEmpty() || username.length() > 128 || password == null || password.isEmpty() ||
                        password.length() > 256) return null;
                URI server = new URI("wss", null, host, (int) port, path, null, null);
                if (server.getHost() == null) return null;
                return new Config(server, data, store, elevator, robot, username, password);
            } catch (Exception ignored) {
                return null;
            }
        }
    }
}
