"""Reference publisher for the B24M controller's binding extension."""

import argparse
from dataclasses import dataclass
from datetime import datetime, timezone
import json
import logging
import os
from pathlib import Path
import re
import ssl
from uuid import uuid4


IDENTIFIER = re.compile(r"[a-z0-9][a-z0-9_-]{0,63}")
UUID = re.compile(r"[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}")
UTC_TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}(?:\.[0-9]{1,9})?Z")
MAX_REVISION = (1 << 32) - 1
MAX_ROBOTS = 8
MAX_PAYLOAD = 2047
MAX_CLOCK_DIFFERENCE_SECONDS = 10
LOG = logging.getLogger("binding_service")


@dataclass(frozen=True)
class Binding:
    store_id: str
    elevator_id: str
    module_id: str
    revision: int
    robot_ids: tuple

    @property
    def base_topic(self):
        return f"lh/elevator/v1/stores/{self.store_id}/elevators/{self.elevator_id}"

    @property
    def request_topic(self):
        return f"{self.base_topic}/config/binding-request"

    @property
    def response_topic(self):
        return f"{self.base_topic}/config/bindings"


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON key")
        result[key] = value
    return result


def matches(pattern, value):
    return isinstance(value, str) and pattern.fullmatch(value) is not None


def load_bindings(path):
    with path.open(encoding="utf-8") as source:
        records = json.load(source, object_pairs_hook=unique_object)
    if not isinstance(records, list) or not records:
        raise ValueError("configuration must contain a nonempty array")

    by_topic = {}
    module_ids = set()
    for index, record in enumerate(records, start=1):
        if not isinstance(record, dict):
            raise ValueError(f"binding {index} must be an object")
        store_id, elevator_id, module_id = (record.get(key) for key in ("storeId", "elevatorId", "moduleId"))
        if not all(matches(IDENTIFIER, value) for value in (store_id, elevator_id, module_id)):
            raise ValueError(f"binding {index} contains an invalid storeId, elevatorId or moduleId")
        revision = record.get("bindingRev")
        if type(revision) is not int or not 1 <= revision <= MAX_REVISION:
            raise ValueError(f"binding {index} has an invalid bindingRev")
        robot_ids = record.get("robotIds")
        if (not isinstance(robot_ids, list) or len(robot_ids) > MAX_ROBOTS
                or not all(matches(IDENTIFIER, item) for item in robot_ids)
                or len(set(robot_ids)) != len(robot_ids)):
            raise ValueError(f"binding {index} requires up to eight distinct robotIds")
        binding = Binding(store_id, elevator_id, module_id, revision, tuple(robot_ids))
        if binding.request_topic in by_topic or module_id in module_ids:
            raise ValueError(f"binding {index} duplicates an elevator path or moduleId")
        by_topic[binding.request_topic] = binding
        module_ids.add(module_id)
    return by_topic


def build_response(binding, payload, now):
    if len(payload) > MAX_PAYLOAD:
        return None
    try:
        request = json.loads(payload.decode("utf-8"), object_pairs_hook=unique_object)
    except (ValueError, RecursionError):
        return None
    if not isinstance(request, dict):
        return None

    fields = {
        "type": "BINDING_REQUEST",
        "storeId": binding.store_id,
        "elevatorId": binding.elevator_id,
        "moduleId": binding.module_id,
    }
    if type(request.get("v")) is not int or request["v"] != 1 or any(
        request.get(key) != value for key, value in fields.items()
    ):
        return None
    if (not matches(UUID, request.get("msgId")) or not matches(UUID, request.get("controllerSessionId"))
            or not matches(UTC_TIMESTAMP, request.get("ts"))):
        return None
    try:
        timestamp = datetime.fromisoformat(request["ts"][:-1] + "+00:00")
    except ValueError:
        return None
    if abs((now - timestamp).total_seconds()) > MAX_CLOCK_DIFFERENCE_SECONDS:
        return None

    return {
        "v": 1,
        "type": "BINDINGS",
        "storeId": binding.store_id,
        "elevatorId": binding.elevator_id,
        "moduleId": binding.module_id,
        "controllerSessionId": request["controllerSessionId"],
        "msgId": str(uuid4()),
        "ts": now.isoformat(timespec="milliseconds").replace("+00:00", "Z"),
        "replyTo": request["msgId"],
        "bindingRev": binding.revision,
        "robotIds": list(binding.robot_ids),
    }


def serve(args, bindings, user, password):
    from paho.mqtt import client as mqtt

    tls = ssl.create_default_context(cafile=args.ca_file)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, clean_session=True,
                         protocol=mqtt.MQTTv311, transport="websockets")
    client.username_pw_set(user, password)
    client.ws_set_options(path="/mqtt")
    client.tls_set_context(tls)
    client.reconnect_delay_set(min_delay=1, max_delay=30)
    client.max_queued_messages_set(64)
    topics = [(topic, 1) for topic in bindings]
    subscription_ready = False

    def on_connect(client, _userdata, _flags, reason, _properties):
        nonlocal subscription_ready
        subscription_ready = False
        if reason.is_failure:
            LOG.error("Broker rejected connection (%s)", reason)
            return
        result, _ = client.subscribe(topics)
        if result != mqtt.MQTT_ERR_SUCCESS:
            LOG.error("Could not submit subscriptions (%s)", result)
            client.disconnect()

    def on_subscribe(client, _userdata, _mid, reasons, _properties):
        nonlocal subscription_ready
        subscription_ready = len(reasons) == len(topics) and all(reason.value == 1 for reason in reasons)
        if not subscription_ready:
            LOG.error("Broker did not grant QoS 1 for every configured binding request topic")
            client.disconnect()
            return
        LOG.info("Listening for binding requests from %d controllers", len(topics))

    def on_message(client, _userdata, message):
        binding = bindings.get(message.topic)
        if not subscription_ready or binding is None or message.retain or message.qos != 1:
            return
        reply = build_response(binding, message.payload, datetime.now(timezone.utc))
        if reply is None:
            LOG.warning("Ignored invalid request on %s", message.topic)
            return
        result = client.publish(binding.response_topic, json.dumps(reply, separators=(",", ":")),
                                qos=1, retain=False)
        if result.rc != mqtt.MQTT_ERR_SUCCESS:
            LOG.error("Could not queue a binding response on %s (%s)", binding.response_topic, result.rc)

    client.on_connect = on_connect
    client.on_subscribe = on_subscribe
    client.on_message = on_message
    client.connect_async(args.host, args.port, keepalive=30)
    try:
        result = client.loop_forever(retry_first_connection=True)
    except KeyboardInterrupt:
        client.disconnect()
        return 0
    return 0 if result == mqtt.MQTT_ERR_SUCCESS and subscription_ready else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--config", type=Path, required=True, help="path to the controller-to-robot mapping JSON")
    parser.add_argument("--host", default=os.environ.get("MQTT_HOST"), help="broker hostname or MQTT_HOST")
    parser.add_argument("--port", type=int, default=6060, help="secure websocket port (default 6060)")
    parser.add_argument("--ca-file", default=os.environ.get("MQTT_CA_FILE"), help="optional PEM CA bundle")
    parser.add_argument("--check", action="store_true", help="validate the mapping and exit before connecting")
    args = parser.parse_args()
    try:
        bindings = load_bindings(args.config)
    except (OSError, ValueError) as error:
        parser.error(str(error))
    if args.check:
        print(f"Validated {len(bindings)} binding(s).")
        return 0
    if not args.host or "/" in args.host or not 1 <= args.port <= 65535:
        parser.error("provide a broker hostname and port between 1 and 65535")
    user, password = os.environ.get("MQTT_USER"), os.environ.get("MQTT_PASSWORD")
    if not user or not password:
        parser.error("set MQTT_USER and MQTT_PASSWORD in the environment")
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    try:
        return serve(args, bindings, user, password)
    except ImportError:
        parser.error("install dependencies from requirements.txt")
    except (OSError, ValueError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    raise SystemExit(main())
