package com.ainirobot.robotos.cloud;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MQTT v1 envelope and the checks required to use a cabin's crossing grant. */
final class ElevatorProtocol {
    static final long STATE_FRESH_MS = 6000;
    static final long MESSAGE_FRESH_MS = 10000;
    private static final long CLOCK_MARGIN_MS = 2000;
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,63}");
    private static final Pattern FLOOR = Pattern.compile("(?:[1-9]|1[0-9]|2[0-3])");
    private static final Pattern UUID = Pattern.compile("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}");
    private static final Pattern TIME = Pattern.compile("(\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2})(?:\\.(\\d{1,9}))?(?:Z|\\+00:00)");

    private ElevatorProtocol() {}

    static boolean id(String value) { return value != null && ID.matcher(value).matches(); }
    static boolean floor(String value) { return value != null && FLOOR.matcher(value).matches(); }
    static boolean uuid(String value) { return value != null && UUID.matcher(value).matches(); }

    static String string(JSONObject data, String key) {
        Object value = data.opt(key);
        return value instanceof String ? (String) value : null;
    }

    static long integer(JSONObject data, String key) {
        Object value = data.opt(key);
        return value instanceof Integer || value instanceof Long ? ((Number) value).longValue() : -1;
    }

    static boolean oneOf(String text, String... options) {
        for (String option : options) if (option.equals(text)) return true;
        return false;
    }

    static String utc(long millis) { return utcFormat().format(new Date(millis)); }

    static long timestamp(String text) {
        if (text == null) return -1;
        Matcher match = TIME.matcher(text);
        if (!match.matches()) return -1;
        String fraction = match.group(2);
        String millis = fraction == null ? "000" : (fraction + "000").substring(0, 3);
        Date date = utcFormat().parse(match.group(1) + "." + millis + "Z", new ParsePosition(0));
        return date == null ? -1 : date.getTime();
    }

    private static SimpleDateFormat utcFormat() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        format.setLenient(false);
        return format;
    }

    static boolean fresh(long sentAt, long now, long ageLimit) {
        return sentAt > 0 && sentAt <= now + CLOCK_MARGIN_MS && now - sentAt < ageLimit;
    }

    static boolean matches(JSONObject data, String store, String elevator) {
        return integer(data, "v") == 1 && uuid(string(data, "msgId")) &&
                store.equals(string(data, "storeId")) && elevator.equals(string(data, "elevatorId")) &&
                uuid(string(data, "controllerSessionId"));
    }

    static JSONObject message(String type, String msgId, long now, String store, String elevator,
                              String robot, String robotSession, String controllerSession) throws JSONException {
        JSONObject data = new JSONObject().put("v", 1).put("type", type).put("msgId", msgId).put("ts", utc(now))
                .put("storeId", store).put("elevatorId", elevator).put("robotId", robot)
                .put("robotSessionId", robotSession);
        if (controllerSession != null) data.put("controllerSessionId", controllerSession);
        return data;
    }

    static final class State {
        final String session, floor, door, status;
        final long sentAt, receivedAt, seq;
        final boolean stopped, doorInputOpen, benchProfile;

        private State(JSONObject data, long receivedAt) {
            session = string(data, "controllerSessionId");
            floor = string(data, "currentFloor");
            door = string(data, "doorState");
            status = string(data, "controllerStatus");
            sentAt = timestamp(string(data, "ts"));
            seq = integer(data, "stateSeq");
            stopped = Boolean.TRUE.equals(data.opt("carStopped"));
            // B24M reports DI8 separately from its protocol door state. Check both when supplied.
            doorInputOpen = !data.has("doorInput8") || Boolean.TRUE.equals(data.opt("doorInput8"));
            benchProfile = Boolean.TRUE.equals(data.opt("benchDirect")) ||
                    Boolean.TRUE.equals(data.opt("benchWebControl")) ||
                    Boolean.TRUE.equals(data.opt("benchMode"));
            this.receivedAt = receivedAt;
        }

        static State parse(JSONObject data, long now, long receivedAt) {
            State value = new State(data, receivedAt);
            if (!uuid(value.session) || value.seq <= 0 || !fresh(value.sentAt, now, STATE_FRESH_MS) ||
                    !oneOf(value.door, "OPEN", "CLOSED", "OPENING", "CLOSING", "UNKNOWN") ||
                    !oneOf(value.status, "READY", "BUSY", "NOT_READY", "ERROR", "RECOVERY") ||
                    !(data.opt("carStopped") instanceof Boolean || data.opt("carStopped") == JSONObject.NULL) ||
                    !(floor(value.floor) || data.opt("currentFloor") == JSONObject.NULL)) return null;
            return value;
        }

        boolean isFresh(String expectedSession, long now, long monotonicNow) {
            return session.equals(expectedSession) && fresh(sentAt, now, STATE_FRESH_MS) &&
                    monotonicNow >= receivedAt && monotonicNow - receivedAt < STATE_FRESH_MS;
        }

        boolean doorSafeAt(String target) {
            return target != null && target.equals(floor) && "OPEN".equals(door) && doorInputOpen &&
                    stopped && "BUSY".equals(status);
        }
    }

    static final class Trip {
        final String request, id, pickup, destination, phase, target, stage, grant, reason;
        final long rev, expires;

        private Trip(JSONObject data) {
            request = string(data, "requestId");
            id = string(data, "tripId");
            pickup = string(data, "pickupFloor");
            destination = string(data, "destinationFloor");
            phase = string(data, "phase");
            target = string(data, "targetFloor");
            stage = string(data, "stage");
            grant = string(data, "grantId");
            reason = string(data, "reason");
            rev = integer(data, "tripRev");
            expires = timestamp(string(data, "grantExpiresAt"));
        }

        static Trip parse(JSONObject data) {
            if (data == null) return null;
            Trip value = new Trip(data);
            if (!uuid(value.request) || !uuid(value.id) || value.rev <= 0 ||
                    !floor(value.pickup) || !floor(value.destination) || value.pickup.equals(value.destination) ||
                    !oneOf(value.phase, "PICKUP", "DROPOFF") ||
                    !("PICKUP".equals(value.phase) ? value.pickup : value.destination).equals(value.target) ||
                    !oneOf(value.stage, "QUEUED", "CALLING", "ARRIVED", "DOOR_OPENED", "ENTERING", "ENTERED",
                            "EXITING", "EXITED", "COMPLETED", "SKIPPED", "FAILED", "RECOVERY") ||
                    !((uuid(value.grant) && value.expires > 0) ||
                            (data.opt("grantId") == JSONObject.NULL && data.opt("grantExpiresAt") == JSONObject.NULL))) return null;
            if (oneOf(value.stage, "DOOR_OPENED", "ENTERING", "EXITING") && value.grant == null) return null;
            if ((oneOf(value.stage, "ENTERING", "ENTERED") && !"PICKUP".equals(value.phase)) ||
                    (oneOf(value.stage, "EXITING", "EXITED", "COMPLETED") && !"DROPOFF".equals(value.phase))) return null;
            return value;
        }

        boolean validGrant(String expectedPhase, String expectedFloor, String expectedGrant, long now) {
            return phase.equals(expectedPhase) && target.equals(expectedFloor) && grant != null &&
                    grant.equals(expectedGrant) && now + CLOCK_MARGIN_MS < expires;
        }

        boolean terminal() { return oneOf(stage, "COMPLETED", "SKIPPED", "FAILED"); }
    }
}
