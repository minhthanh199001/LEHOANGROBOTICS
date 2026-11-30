using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.Linq;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LeHoangCloudServer.Models;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;
using MQTTnet;
using MQTTnet.Client;
using MQTTnet.Protocol;

namespace LeHoangCloudServer.Services;

/// <summary>
/// Built-in v1 Elevator Controller (and Simulator) speaking the exact lh/elevator/v1 MQTT protocol.
/// </summary>
public class ElevatorControllerService : IHostedService
{
    private readonly CloudDatabaseService _db;
    private readonly MqttBrokerService _broker;
    private readonly ILogger<ElevatorControllerService> _logger;
    private readonly ConcurrentDictionary<string, CabinRuntime> _cabins = new(StringComparer.OrdinalIgnoreCase);
    private CancellationTokenSource? _cts;

    private static readonly JsonSerializerOptions s_jsonOpts = new()
    {
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    private sealed class TripStateData
    {
        public string RequestId { get; set; } = "";
        public string TripId { get; set; } = "";
        public int TripRev { get; set; } = 1;
        public string RobotId { get; set; } = "";
        public string RobotSessionId { get; set; } = "";
        public string PickupFloor { get; set; } = "";
        public string DestinationFloor { get; set; } = "";
        public string Phase { get; set; } = "PICKUP"; // PICKUP | DROPOFF
        public string TargetFloor { get; set; } = "";
        public string Stage { get; set; } = "QUEUED"; // QUEUED, CALLING, ARRIVED, DOOR_OPENED, ENTERING, ENTERED, EXITING, EXITED, COMPLETED, SKIPPED, FAILED, RECOVERY
        public string? GrantId { get; set; }
        public string? GrantExpiresAt { get; set; }
        public string? AcceptedGrantId { get; set; }
        public string? Reason { get; set; }
        public DateTime CreatedUtc { get; set; } = DateTime.UtcNow;
        public DateTime UpdatedUtc { get; set; } = DateTime.UtcNow;
    }

    private sealed class CabinRuntime
    {
        public string Key => $"{StoreId}/{ElevatorId}";
        public string StoreId { get; set; } = "";
        public string ElevatorId { get; set; } = "";
        public List<string> Floors { get; set; } = new() { "1", "2" };
        public string ControllerSessionId { get; set; } = Guid.NewGuid().ToString();
        public int StateSeq { get; set; } = 0;
        public string CurrentFloor { get; set; } = "1";
        public string DoorState { get; set; } = "CLOSED"; // OPEN, CLOSED, OPENING, CLOSING, UNKNOWN
        public bool CarStopped { get; set; } = true;
        public string ControllerStatus { get; set; } = "READY"; // READY, BUSY, NOT_READY, ERROR, RECOVERY
        public string? FaultCode { get; set; }

        public IMqttClient? Client { get; set; }
        public readonly object SyncLock = new();
        public readonly List<TripStateData> Queue = new();
        public TripStateData? ActiveTrip { get; set; }
        public readonly Dictionary<string, TripStateData> TripHistoryByRequestId = new(StringComparer.OrdinalIgnoreCase);
        public readonly Dictionary<string, string> AckCacheByMsgId = new(StringComparer.OrdinalIgnoreCase);
        public readonly Dictionary<string, (string sessionId, DateTime lastPingUtc)> RobotSessions = new(StringComparer.OrdinalIgnoreCase);
        public DateTime LastStepUtc { get; set; } = DateTime.UtcNow;
    }

    public ElevatorControllerService(CloudDatabaseService db, MqttBrokerService broker, ILogger<ElevatorControllerService> logger)
    {
        _db = db;
        _broker = broker;
        _logger = logger;
    }

    public Task StartAsync(CancellationToken cancellationToken)
    {
        _cts = CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        _ = Task.Run(() => RunLoopAsync(_cts.Token), _cts.Token);
        return Task.CompletedTask;
    }

    public async Task StopAsync(CancellationToken cancellationToken)
    {
        _cts?.Cancel();
        foreach (var cabin in _cabins.Values)
        {
            if (cabin.Client != null && cabin.Client.IsConnected)
            {
                try
                {
                    await PublishPresenceAsync(cabin, false);
                    await cabin.Client.DisconnectAsync(cancellationToken: cancellationToken);
                }
                catch { }
            }
        }
    }

    public object GetStatusSnapshot(string? storeId = null)
    {
        var normStore = string.IsNullOrWhiteSpace(storeId) ? null : MqttIdHelper.Normalize(storeId);
        return _cabins.Values
            .Where(c => normStore == null || string.Equals(c.StoreId, normStore, StringComparison.OrdinalIgnoreCase))
            .Select(c =>
            {
                lock (c.SyncLock)
                {
                    return new
                    {
                        storeId = c.StoreId,
                        elevatorId = c.ElevatorId,
                        controllerSessionId = c.ControllerSessionId,
                        stateSeq = c.StateSeq,
                        currentFloor = c.CurrentFloor,
                        doorState = c.DoorState,
                        carStopped = c.CarStopped,
                        controllerStatus = c.ControllerStatus,
                        queueCount = c.Queue.Count,
                        activeTrip = c.ActiveTrip == null ? null : new
                        {
                            c.ActiveTrip.TripId,
                            c.ActiveTrip.RequestId,
                            c.ActiveTrip.RobotId,
                            c.ActiveTrip.Phase,
                            c.ActiveTrip.Stage,
                            c.ActiveTrip.TargetFloor,
                            c.ActiveTrip.TripRev,
                            c.ActiveTrip.GrantId
                        }
                    };
                }
            }).ToList();
    }

    public void OnBindingRevoked(string storeId, string elevatorId, string robotId)
    {
        string key = $"{MqttIdHelper.Normalize(storeId)}/{MqttIdHelper.Normalize(elevatorId)}";
        string normRobot = MqttIdHelper.Normalize(robotId);
        if (!_cabins.TryGetValue(key, out var cabin)) return;

        lock (cabin.SyncLock)
        {
            var queued = cabin.Queue.Where(t => string.Equals(t.RobotId, normRobot, StringComparison.OrdinalIgnoreCase)).ToList();
            foreach (var q in queued)
            {
                cabin.Queue.Remove(q);
                q.Stage = "SKIPPED";
                q.Reason = "BINDING_REVOKED";
                q.GrantId = null;
                q.GrantExpiresAt = null;
                q.TripRev++;
                _ = PublishTripStateAsync(cabin, q);
            }

            if (cabin.ActiveTrip != null && string.Equals(cabin.ActiveTrip.RobotId, normRobot, StringComparison.OrdinalIgnoreCase))
            {
                var t = cabin.ActiveTrip;
                t.GrantId = null;
                t.GrantExpiresAt = null;
                if (t.Stage is "ENTERING" or "ENTERED" or "EXITING" || t.Phase == "DROPOFF")
                {
                    t.Stage = "RECOVERY";
                    t.Reason = "BINDING_REVOKED";
                    cabin.ControllerStatus = "RECOVERY";
                }
                else
                {
                    t.Stage = "SKIPPED";
                    t.Reason = "BINDING_REVOKED";
                    cabin.ActiveTrip = null;
                    cabin.ControllerStatus = "READY";
                }
                t.TripRev++;
                _ = PublishTripStateAsync(cabin, t);
            }
        }
    }

    public bool RecoverCabin(string storeId, string elevatorId, bool completeOrClear)
    {
        string key = $"{MqttIdHelper.Normalize(storeId)}/{MqttIdHelper.Normalize(elevatorId)}";
        if (!_cabins.TryGetValue(key, out var cabin)) return false;

        lock (cabin.SyncLock)
        {
            if (cabin.ActiveTrip != null)
            {
                cabin.ActiveTrip.Stage = completeOrClear ? "FAILED" : "SKIPPED";
                cabin.ActiveTrip.GrantId = null;
                cabin.ActiveTrip.GrantExpiresAt = null;
                cabin.ActiveTrip.TripRev++;
                _ = PublishTripStateAsync(cabin, cabin.ActiveTrip);
                cabin.ActiveTrip = null;
            }
            cabin.DoorState = "CLOSED";
            cabin.CarStopped = true;
            cabin.ControllerStatus = "READY";
            return true;
        }
    }

    private async Task RunLoopAsync(CancellationToken ct)
    {
        await Task.Delay(2500, ct);
        while (!ct.IsCancellationRequested)
        {
            try
            {
                var elevators = _db.GetElevators().Where(e => e.Enabled && e.UseSimulator).ToList();
                var activeKeys = new HashSet<string>(elevators.Select(e => $"{e.StoreId}/{e.ElevatorId}"), StringComparer.OrdinalIgnoreCase);

                foreach (var oldKey in _cabins.Keys.Where(k => !activeKeys.Contains(k)).ToList())
                {
                    if (_cabins.TryRemove(oldKey, out var removed) && removed.Client != null)
                    {
                        try { await PublishPresenceAsync(removed, false); await removed.Client.DisconnectAsync(cancellationToken: ct); } catch { }
                    }
                }

                foreach (var el in elevators)
                {
                    string key = $"{el.StoreId}/{el.ElevatorId}";
                    var cabin = _cabins.GetOrAdd(key, _ => new CabinRuntime
                    {
                        StoreId = el.StoreId,
                        ElevatorId = el.ElevatorId,
                        Floors = el.Floors,
                        CurrentFloor = el.Floors.FirstOrDefault() ?? "1"
                    });
                    cabin.Floors = el.Floors;

                    if (cabin.Client == null || !cabin.Client.IsConnected)
                    {
                        await ConnectCabinClientAsync(cabin, ct);
                    }

                    await StepCabinStateMachineAsync(cabin);
                    await PublishStateAsync(cabin);
                }
            }
            catch (OperationCanceledException) { break; }
            catch (Exception ex)
            {
                _logger.LogWarning(ex, "ElevatorControllerService loop error");
            }

            try { await Task.Delay(2000, ct); } catch { break; }
        }
    }

    private async Task ConnectCabinClientAsync(CabinRuntime cabin, CancellationToken ct)
    {
        try
        {
            var factory = new MqttFactory();
            var client = factory.CreateMqttClient();
            cabin.ControllerSessionId = Guid.NewGuid().ToString();
            cabin.StateSeq = 0;

            string prefix = $"lh/elevator/v1/stores/{cabin.StoreId}/elevators/{cabin.ElevatorId}";
            string willPayload = JsonSerializer.Serialize(new
            {
                v = 1,
                type = "PRESENCE",
                msgId = Guid.NewGuid().ToString(),
                ts = DateTime.UtcNow.ToString("o"),
                storeId = cabin.StoreId,
                elevatorId = cabin.ElevatorId,
                controllerSessionId = cabin.ControllerSessionId,
                online = false
            });

            int localPort = 5055;
            string urls = Environment.GetEnvironmentVariable("ASPNETCORE_URLS") ?? "";
            var m = System.Text.RegularExpressions.Regex.Match(urls, @":(\d+)");
            if (m.Success && int.TryParse(m.Groups[1].Value, out int parsedPort) && parsedPort > 0)
            {
                localPort = parsedPort;
            }
            else if (int.TryParse(Environment.GetEnvironmentVariable("PORT"), out int envPort) && envPort > 0)
            {
                localPort = envPort;
            }

            var opts = new MqttClientOptionsBuilder()
                .WithClientId($"lh-internal-ctrl-{cabin.StoreId}-{cabin.ElevatorId}")
                .WithWebSocketServer(o => o.WithUri($"ws://192.168.0.123:{localPort}/mqtt"))
                .WithCleanSession(true)
                .WithKeepAlivePeriod(TimeSpan.FromSeconds(15))
                .WithWillTopic($"{prefix}/presence")
                .WithWillPayload(willPayload)
                .WithWillQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
                .WithWillRetain(true)
                .Build();

            client.ApplicationMessageReceivedAsync += e => HandleInboundUpMessageAsync(cabin, e);

            try
            {
                await client.ConnectAsync(opts, ct);
            }
            catch
            {
                var fallbackOpts = new MqttClientOptionsBuilder()
                    .WithClientId($"lh-internal-ctrl-{cabin.StoreId}-{cabin.ElevatorId}")
                    .WithWebSocketServer(o => o.WithUri($"ws://127.0.0.1:{localPort}/mqtt"))
                    .WithCleanSession(true)
                    .WithKeepAlivePeriod(TimeSpan.FromSeconds(15))
                    .WithWillTopic($"{prefix}/presence")
                    .WithWillPayload(willPayload)
                    .WithWillQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
                    .WithWillRetain(true)
                    .Build();
                await client.ConnectAsync(fallbackOpts, ct);
            }
            await client.SubscribeAsync(new MqttTopicFilterBuilder()
                .WithTopic($"{prefix}/robots/+/up")
                .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
                .Build(), ct);

            cabin.Client = client;
            await PublishPresenceAsync(cabin, true);
            _logger.LogInformation("Elevator Simulator connected for {Key}", cabin.Key);
        }
        catch (Exception ex)
        {
            _logger.LogWarning("Failed connecting Elevator Simulator {Key}: {Msg}", cabin.Key, ex.Message);
        }
    }

    private Task HandleInboundUpMessageAsync(CabinRuntime cabin, MqttApplicationMessageReceivedEventArgs e)
    {
        try
        {
            string topic = e.ApplicationMessage.Topic ?? "";
            if (!MqttBrokerService.TryParseElevatorTopic(topic, out var sId, out var eId, out var kind, out var rId) || kind != "up")
                return Task.CompletedTask;

            string json = Encoding.UTF8.GetString(e.ApplicationMessage.PayloadSegment);
            using var doc = JsonDocument.Parse(json);
            var root = doc.RootElement;

            int v = root.TryGetProperty("v", out var vEl) ? vEl.GetInt32() : 0;
            string type = root.TryGetProperty("type", out var tEl) ? (tEl.GetString() ?? "") : "";
            string msgId = root.TryGetProperty("msgId", out var mEl) ? (mEl.GetString() ?? "") : "";
            string tsStr = root.TryGetProperty("ts", out var tsEl) ? (tsEl.GetString() ?? "") : "";
            string robotId = root.TryGetProperty("robotId", out var rEl) ? (rEl.GetString() ?? "") : "";
            string robotSessionId = root.TryGetProperty("robotSessionId", out var rsEl) ? (rsEl.GetString() ?? "") : "";
            string ctrlSessionId = root.TryGetProperty("controllerSessionId", out var csEl) ? (csEl.GetString() ?? "") : "";

            if (v != 1 || string.IsNullOrEmpty(msgId) || string.IsNullOrEmpty(robotSessionId) || robotId != rId || sId != cabin.StoreId || eId != cabin.ElevatorId)
                return Task.CompletedTask;

            if (!_db.IsElevatorBindingEnabled(cabin.StoreId, cabin.ElevatorId, robotId))
            {
                _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "NOT_BOUND", null);
                return Task.CompletedTask;
            }

            if (type == "SYNC")
            {
                string? reqId = root.TryGetProperty("requestId", out var rqEl) && rqEl.ValueKind == JsonValueKind.String ? rqEl.GetString() : null;
                TripStateData? matched = null;
                lock (cabin.SyncLock)
                {
                    cabin.RobotSessions[robotId] = (robotSessionId, DateTime.UtcNow);
                    if (!string.IsNullOrEmpty(reqId))
                    {
                        cabin.TripHistoryByRequestId.TryGetValue(reqId, out matched);
                    }
                    else
                    {
                        if (cabin.ActiveTrip != null && cabin.ActiveTrip.RobotId == robotId)
                            matched = cabin.ActiveTrip;
                        else
                            matched = cabin.Queue.FirstOrDefault(q => q.RobotId == robotId);
                    }
                }
                _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, matched);
                return Task.CompletedTask;
            }

            // All non-SYNC messages must carry current controllerSessionId & robotSessionId
            lock (cabin.SyncLock)
            {
                if (!cabin.RobotSessions.TryGetValue(robotId, out var sess) || sess.sessionId != robotSessionId || ctrlSessionId != cabin.ControllerSessionId)
                {
                    _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "NOT_SYNCED", null);
                    return Task.CompletedTask;
                }

                if (cabin.AckCacheByMsgId.TryGetValue($"{robotId}:{msgId}", out var cachedAck))
                {
                    _ = PublishDownRawAsync(cabin, robotId, cachedAck);
                    return Task.CompletedTask;
                }

                // Timestamp freshness check for action messages (>10s old or >2s future)
                if (type is "CALL" or "ROBOT_STATUS" && DateTime.TryParse(tsStr, out var msgUtc))
                {
                    var diffSec = (DateTime.UtcNow - msgUtc.ToUniversalTime()).TotalSeconds;
                    if (diffSec > 10 || diffSec < -2)
                    {
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "EXPIRED", null);
                        return Task.CompletedTask;
                    }
                }

                if (type == "PING")
                {
                    cabin.RobotSessions[robotId] = (robotSessionId, DateTime.UtcNow);
                    return Task.CompletedTask;
                }

                cabin.RobotSessions[robotId] = (robotSessionId, DateTime.UtcNow);

                if (type == "CALL")
                {
                    string reqId = root.TryGetProperty("requestId", out var rq) ? (rq.GetString() ?? "") : "";
                    string pickup = root.TryGetProperty("pickupFloor", out var pf) ? (pf.GetString() ?? "") : "";
                    string dest = root.TryGetProperty("destinationFloor", out var df) ? (df.GetString() ?? "") : "";

                    if (string.IsNullOrEmpty(reqId) || string.IsNullOrEmpty(pickup) || string.IsNullOrEmpty(dest) ||
                        pickup == dest || !cabin.Floors.Contains(pickup) || !cabin.Floors.Contains(dest))
                    {
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "INVALID_FLOOR", null, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (cabin.TripHistoryByRequestId.TryGetValue(reqId, out var existingTrip))
                    {
                        if (existingTrip.PickupFloor != pickup || existingTrip.DestinationFloor != dest)
                        {
                            _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "ID_CONFLICT", null, cacheMsgId: msgId);
                            return Task.CompletedTask;
                        }
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, existingTrip, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if ((cabin.ActiveTrip != null && cabin.ActiveTrip.RobotId == robotId) ||
                        cabin.Queue.Any(q => q.RobotId == robotId))
                    {
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "ROBOT_BUSY", null, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (cabin.ControllerStatus is "NOT_READY" or "ERROR" or "RECOVERY")
                    {
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "NOT_READY", null, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    var newTrip = new TripStateData
                    {
                        RequestId = reqId,
                        TripId = Guid.NewGuid().ToString(),
                        TripRev = 1,
                        RobotId = robotId,
                        RobotSessionId = robotSessionId,
                        PickupFloor = pickup,
                        DestinationFloor = dest,
                        Phase = "PICKUP",
                        TargetFloor = pickup,
                        Stage = "QUEUED"
                    };
                    cabin.Queue.Add(newTrip);
                    cabin.TripHistoryByRequestId[reqId] = newTrip;
                    _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, newTrip, cacheMsgId: msgId);
                    return Task.CompletedTask;
                }

                if (type == "ROBOT_STATUS")
                {
                    string reqId = root.TryGetProperty("requestId", out var rq) ? (rq.GetString() ?? "") : "";
                    string tripId = root.TryGetProperty("tripId", out var ti) ? (ti.GetString() ?? "") : "";
                    string phase = root.TryGetProperty("phase", out var ph) ? (ph.GetString() ?? "") : "";
                    string status = root.TryGetProperty("status", out var st) ? (st.GetString() ?? "") : "";
                    string? grantId = root.TryGetProperty("grantId", out var gr) && gr.ValueKind == JsonValueKind.String ? gr.GetString() : null;

                    var t = cabin.ActiveTrip;
                    if (t == null || t.TripId != tripId || t.RequestId != reqId || t.RobotId != robotId)
                    {
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "UNKNOWN_TRIP", null, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (status == "CANNOT_ENTER" && t.Phase == "PICKUP" && t.Stage is "CALLING" or "ARRIVED" or "DOOR_OPENED" or "ENTERING")
                    {
                        t.Stage = "SKIPPED";
                        t.Reason = "CANNOT_ENTER";
                        t.GrantId = null;
                        t.GrantExpiresAt = null;
                        t.TripRev++;
                        cabin.ActiveTrip = null;
                        cabin.DoorState = "CLOSED";
                        cabin.ControllerStatus = "READY";
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, t, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (status == "ENTERING" && t.Phase == "PICKUP" && t.Stage == "DOOR_OPENED")
                    {
                        if (string.IsNullOrEmpty(grantId) || grantId != t.GrantId)
                        {
                            _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "OUT_OF_ORDER", t, cacheMsgId: msgId);
                            return Task.CompletedTask;
                        }
                        if (DateTime.TryParse(t.GrantExpiresAt, out var exp) && DateTime.UtcNow > exp.ToUniversalTime())
                        {
                            _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "GRANT_EXPIRED", t, cacheMsgId: msgId);
                            return Task.CompletedTask;
                        }
                        t.AcceptedGrantId = grantId;
                        t.Stage = "ENTERING";
                        t.TripRev++;
                        t.UpdatedUtc = DateTime.UtcNow;
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, t, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (status == "ENTERED" && t.Phase == "PICKUP" && t.Stage == "ENTERING" && grantId == t.AcceptedGrantId)
                    {
                        t.Stage = "ENTERED";
                        t.GrantId = null;
                        t.GrantExpiresAt = null;
                        t.TripRev++;
                        t.UpdatedUtc = DateTime.UtcNow;
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, t, cacheMsgId: msgId);

                        // Move to DROPOFF/CALLING
                        t.Phase = "DROPOFF";
                        t.TargetFloor = t.DestinationFloor;
                        t.Stage = "CALLING";
                        t.TripRev++;
                        cabin.DoorState = "CLOSED";
                        cabin.CarStopped = false;
                        cabin.LastStepUtc = DateTime.UtcNow;
                        _ = PublishTripStateAsync(cabin, t);
                        return Task.CompletedTask;
                    }

                    if (status == "EXITING" && t.Phase == "DROPOFF" && t.Stage == "DOOR_OPENED")
                    {
                        if (string.IsNullOrEmpty(grantId) || grantId != t.GrantId)
                        {
                            _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "OUT_OF_ORDER", t, cacheMsgId: msgId);
                            return Task.CompletedTask;
                        }
                        if (DateTime.TryParse(t.GrantExpiresAt, out var exp) && DateTime.UtcNow > exp.ToUniversalTime())
                        {
                            _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "GRANT_EXPIRED", t, cacheMsgId: msgId);
                            return Task.CompletedTask;
                        }
                        t.AcceptedGrantId = grantId;
                        t.Stage = "EXITING";
                        t.TripRev++;
                        t.UpdatedUtc = DateTime.UtcNow;
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, t, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    if (status == "EXITED" && t.Phase == "DROPOFF" && t.Stage == "EXITING" && grantId == t.AcceptedGrantId)
                    {
                        t.Stage = "COMPLETED";
                        t.GrantId = null;
                        t.GrantExpiresAt = null;
                        t.TripRev++;
                        t.UpdatedUtc = DateTime.UtcNow;
                        cabin.ActiveTrip = null;
                        cabin.DoorState = "CLOSED";
                        cabin.ControllerStatus = "READY";
                        _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "OK", null, t, cacheMsgId: msgId);
                        return Task.CompletedTask;
                    }

                    _ = SendAckAsync(cabin, robotId, robotSessionId, msgId, "REJECTED", "OUT_OF_ORDER", t, cacheMsgId: msgId);
                }
            }
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "HandleInboundUpMessageAsync error");
        }
        return Task.CompletedTask;
    }

    private async Task StepCabinStateMachineAsync(CabinRuntime cabin)
    {
        List<TripStateData> toNotify = new();
        lock (cabin.SyncLock)
        {
            var now = DateTime.UtcNow;

            // 1. Check QUEUED trips for PING timeout (> 6s)
            foreach (var q in cabin.Queue.ToList())
            {
                bool hasFreshPing = cabin.RobotSessions.TryGetValue(q.RobotId, out var sess)
                    && (now - sess.lastPingUtc).TotalSeconds <= 6.0;
                if (!hasFreshPing && (now - q.CreatedUtc).TotalSeconds > 6.0)
                {
                    cabin.Queue.Remove(q);
                    q.Stage = "SKIPPED";
                    q.Reason = "ROBOT_LINK_LOST";
                    q.TripRev++;
                    toNotify.Add(q);
                }
            }

            // 2. Pop next from FIFO queue if cabin READY
            if (cabin.ActiveTrip == null && cabin.ControllerStatus == "READY" && cabin.Queue.Count > 0)
            {
                var next = cabin.Queue[0];
                cabin.Queue.RemoveAt(0);
                cabin.ActiveTrip = next;
                cabin.ControllerStatus = "BUSY";
                next.Phase = "PICKUP";
                next.TargetFloor = next.PickupFloor;
                next.Stage = "CALLING";
                next.TripRev++;
                next.UpdatedUtc = now;
                cabin.DoorState = "CLOSED";
                cabin.CarStopped = (cabin.CurrentFloor == next.TargetFloor);
                cabin.LastStepUtc = now;
                toNotify.Add(next);
            }

            // 3. Advance simulated cabin movement & door opening
            if (cabin.ActiveTrip != null)
            {
                var t = cabin.ActiveTrip;
                double elapsed = (now - cabin.LastStepUtc).TotalSeconds;
                if (t.Stage == "CALLING" && elapsed >= 2.0)
                {
                    cabin.CurrentFloor = t.TargetFloor;
                    cabin.CarStopped = true;
                    t.Stage = "ARRIVED";
                    t.TripRev++;
                    cabin.LastStepUtc = now;
                    toNotify.Add(t);
                }
                else if (t.Stage == "ARRIVED" && elapsed >= 1.5)
                {
                    cabin.DoorState = "OPEN";
                    cabin.CarStopped = true;
                    t.Stage = "DOOR_OPENED";
                    t.GrantId = Guid.NewGuid().ToString();
                    t.GrantExpiresAt = now.AddSeconds(25).ToString("o");
                    t.TripRev++;
                    cabin.LastStepUtc = now;
                    toNotify.Add(t);
                }
                else if (t.Stage == "DOOR_OPENED" && !string.IsNullOrEmpty(t.GrantExpiresAt) &&
                         DateTime.TryParse(t.GrantExpiresAt, out var exp) && now > exp.ToUniversalTime())
                {
                    // Grant expired before robot started crossing
                    t.GrantId = null;
                    t.GrantExpiresAt = null;
                    t.Stage = "SKIPPED";
                    t.Reason = "PICKUP_TIMEOUT";
                    t.TripRev++;
                    cabin.ActiveTrip = null;
                    cabin.DoorState = "CLOSED";
                    cabin.ControllerStatus = "READY";
                    toNotify.Add(t);
                }
            }
        }

        foreach (var item in toNotify)
        {
            await PublishTripStateAsync(cabin, item);
        }
    }

    private Task PublishPresenceAsync(CabinRuntime cabin, bool online)
    {
        if (cabin.Client == null || !cabin.Client.IsConnected) return Task.CompletedTask;
        string topic = $"lh/elevator/v1/stores/{cabin.StoreId}/elevators/{cabin.ElevatorId}/presence";
        string payload = JsonSerializer.Serialize(new
        {
            v = 1,
            type = "PRESENCE",
            msgId = Guid.NewGuid().ToString(),
            ts = DateTime.UtcNow.ToString("o"),
            storeId = cabin.StoreId,
            elevatorId = cabin.ElevatorId,
            controllerSessionId = cabin.ControllerSessionId,
            online
        });
        return cabin.Client.PublishAsync(new MqttApplicationMessageBuilder()
            .WithTopic(topic)
            .WithPayload(payload)
            .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
            .WithRetainFlag(true)
            .Build());
    }

    private Task PublishStateAsync(CabinRuntime cabin)
    {
        if (cabin.Client == null || !cabin.Client.IsConnected) return Task.CompletedTask;
        int seq;
        string floor, door, ctrlStatus;
        bool stopped;
        string? fault;
        lock (cabin.SyncLock)
        {
            seq = ++cabin.StateSeq;
            floor = cabin.CurrentFloor;
            door = cabin.DoorState;
            stopped = cabin.CarStopped;
            ctrlStatus = cabin.ControllerStatus;
            fault = cabin.FaultCode;
        }
        string topic = $"lh/elevator/v1/stores/{cabin.StoreId}/elevators/{cabin.ElevatorId}/state";
        string payload = JsonSerializer.Serialize(new
        {
            v = 1,
            type = "STATE",
            msgId = Guid.NewGuid().ToString(),
            ts = DateTime.UtcNow.ToString("o"),
            storeId = cabin.StoreId,
            elevatorId = cabin.ElevatorId,
            controllerSessionId = cabin.ControllerSessionId,
            stateSeq = seq,
            currentFloor = floor,
            doorState = door,
            carStopped = stopped,
            controllerStatus = ctrlStatus,
            faultCode = fault
        });
        return cabin.Client.PublishAsync(new MqttApplicationMessageBuilder()
            .WithTopic(topic)
            .WithPayload(payload)
            .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
            .WithRetainFlag(false)
            .Build());
    }

    private Task PublishTripStateAsync(CabinRuntime cabin, TripStateData t)
    {
        if (cabin.Client == null || !cabin.Client.IsConnected) return Task.CompletedTask;
        string payload = JsonSerializer.Serialize(new
        {
            v = 1,
            type = "TRIP_STATE",
            msgId = Guid.NewGuid().ToString(),
            ts = DateTime.UtcNow.ToString("o"),
            storeId = cabin.StoreId,
            elevatorId = cabin.ElevatorId,
            robotId = t.RobotId,
            robotSessionId = t.RobotSessionId,
            controllerSessionId = cabin.ControllerSessionId,
            trip = ToTripDto(t)
        });
        return PublishDownRawAsync(cabin, t.RobotId, payload);
    }

    private Task SendAckAsync(CabinRuntime cabin, string robotId, string robotSessionId, string replyTo, string result, string? code, TripStateData? trip, string? cacheMsgId = null)
    {
        string payload = JsonSerializer.Serialize(new
        {
            v = 1,
            type = "ACK",
            msgId = Guid.NewGuid().ToString(),
            ts = DateTime.UtcNow.ToString("o"),
            storeId = cabin.StoreId,
            elevatorId = cabin.ElevatorId,
            robotId,
            robotSessionId,
            controllerSessionId = cabin.ControllerSessionId,
            replyTo,
            result,
            code,
            trip = trip == null ? null : ToTripDto(trip)
        });
        if (!string.IsNullOrEmpty(cacheMsgId))
        {
            cabin.AckCacheByMsgId[$"{robotId}:{cacheMsgId}"] = payload;
        }
        return PublishDownRawAsync(cabin, robotId, payload);
    }

    private Task PublishDownRawAsync(CabinRuntime cabin, string robotId, string payload)
    {
        if (cabin.Client == null || !cabin.Client.IsConnected) return Task.CompletedTask;
        string topic = $"lh/elevator/v1/stores/{cabin.StoreId}/elevators/{cabin.ElevatorId}/robots/{robotId}/down";
        return cabin.Client.PublishAsync(new MqttApplicationMessageBuilder()
            .WithTopic(topic)
            .WithPayload(payload)
            .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
            .WithRetainFlag(false)
            .Build());
    }

    private static object ToTripDto(TripStateData t) => new
    {
        requestId = t.RequestId,
        tripId = t.TripId,
        tripRev = t.TripRev,
        pickupFloor = t.PickupFloor,
        destinationFloor = t.DestinationFloor,
        phase = t.Phase,
        targetFloor = t.TargetFloor,
        stage = t.Stage,
        grantId = t.GrantId,
        grantExpiresAt = t.GrantExpiresAt,
        reason = t.Reason
    };
}
