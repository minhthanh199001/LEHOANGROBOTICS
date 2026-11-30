using System;
using System.Collections.Concurrent;
using System.Linq;
using System.Net;
using System.Text;
using System.Text.Json;
using System.Threading.Tasks;
using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Models;
using Microsoft.AspNetCore.SignalR;
using Microsoft.Extensions.Logging;
using MQTTnet;
using MQTTnet.Protocol;
using MQTTnet.Server;

namespace LeHoangCloudServer.Services;

public class MqttBrokerService
{
    private readonly CloudDatabaseService _db;
    private readonly RobotWebSocketService _wsService;
    private readonly IHubContext<FleetHub> _hubContext;
    private readonly ILogger<MqttBrokerService> _logger;
    private MqttServer? _mqttServer;

    // Track connected client sessions for ACL lookup & instant revocation
    private sealed class MqttClientSessionInfo
    {
        public string ClientId { get; set; } = "";
        public string Role { get; set; } = ""; // "robot" | "controller" | "internal"
        public string StoreId { get; set; } = "";
        public string ElevatorId { get; set; } = "";
        public string RobotId { get; set; } = "";
    }

    private readonly ConcurrentDictionary<string, MqttClientSessionInfo> _sessions = new(StringComparer.OrdinalIgnoreCase);

    private static readonly JsonSerializerOptions s_jsonOpts = new()
    {
        PropertyNameCaseInsensitive = true
    };

    public MqttBrokerService(
        CloudDatabaseService db,
        RobotWebSocketService wsService,
        IHubContext<FleetHub> hubContext,
        ILogger<MqttBrokerService> logger)
    {
        _db = db;
        _wsService = wsService;
        _hubContext = hubContext;
        _logger = logger;
    }

    public void ConfigureServer(MqttServer server)
    {
        _mqttServer = server;

        server.ValidatingConnectionAsync += args =>
        {
            string clientId = args.ClientId?.Trim() ?? "";
            if (string.IsNullOrWhiteSpace(clientId))
            {
                args.ReasonCode = MqttConnectReasonCode.ClientIdentifierNotValid;
                return Task.CompletedTask;
            }

            // Internal Cloud simulator / bridge
            if (clientId.StartsWith("lh-internal-", StringComparison.OrdinalIgnoreCase) &&
                (args.Endpoint?.Contains("192.168.0.123") == true || args.Endpoint?.Contains("127.0.0.1") == true || args.Endpoint?.Contains("::1") == true || string.IsNullOrEmpty(args.Endpoint)))
            {
                _sessions[clientId] = new MqttClientSessionInfo { ClientId = clientId, Role = "internal" };
                args.ReasonCode = MqttConnectReasonCode.Success;
                return Task.CompletedTask;
            }

            string user = args.UserName?.Trim() ?? "";
            string pass = args.Password ?? "";
            var auth = _db.AuthenticateMqttDevice(user, pass);
            if (!auth.ok)
            {
                _logger.LogWarning("MQTT auth rejected for client={ClientId}, user={User}", clientId, user);
                args.ReasonCode = MqttConnectReasonCode.BadUserNameOrPassword;
                return Task.CompletedTask;
            }

            _sessions[clientId] = new MqttClientSessionInfo
            {
                ClientId = clientId,
                Role = auth.role,
                StoreId = auth.storeId,
                ElevatorId = auth.elevatorId,
                RobotId = auth.robotId
            };
            args.ReasonCode = MqttConnectReasonCode.Success;
            return Task.CompletedTask;
        };

        server.ClientConnectedAsync += args =>
        {
            _logger.LogInformation("MQTT client connected: {ClientId} ({Endpoint})", args.ClientId, args.Endpoint);
            return Task.CompletedTask;
        };

        server.ClientDisconnectedAsync += args =>
        {
            _sessions.TryRemove(args.ClientId, out _);
            _logger.LogInformation("MQTT client disconnected: {ClientId}", args.ClientId);
            return Task.CompletedTask;
        };

        server.InterceptingSubscriptionAsync += args =>
        {
            string topic = args.TopicFilter?.Topic ?? "";
            if (!_sessions.TryGetValue(args.ClientId, out var session))
            {
                args.Response.ReasonCode = MqttSubscribeReasonCode.NotAuthorized;
                return Task.CompletedTask;
            }

            if (session.Role == "internal")
            {
                args.Response.ReasonCode = MqttSubscribeReasonCode.GrantedQoS1;
                return Task.CompletedTask;
            }

            // Rule Section 2 & 3: Default deny; reject '+' or '#' wildcards for robots
            if (topic.Contains('+') || topic.Contains('#'))
            {
                _logger.LogWarning("MQTT ACL denied wildcard subscribe {Topic} for {ClientId}", topic, args.ClientId);
                args.Response.ReasonCode = MqttSubscribeReasonCode.TopicFilterInvalid;
                return Task.CompletedTask;
            }

            if (!TryParseElevatorTopic(topic, out var storeId, out var elevatorId, out var subKind, out var robotId))
            {
                args.Response.ReasonCode = MqttSubscribeReasonCode.NotAuthorized;
                return Task.CompletedTask;
            }

            bool allowed = false;
            if (session.Role == "robot")
            {
                if ((subKind == "presence" || subKind == "state") &&
                    _db.IsElevatorBindingEnabled(storeId, elevatorId, session.RobotId))
                {
                    allowed = true;
                }
                else if (subKind == "down" &&
                         string.Equals(robotId, session.RobotId, StringComparison.OrdinalIgnoreCase) &&
                         _db.IsElevatorBindingEnabled(storeId, elevatorId, session.RobotId))
                {
                    allowed = true;
                }
            }
            else if (session.Role == "controller")
            {
                if (subKind == "up" &&
                    string.Equals(storeId, session.StoreId, StringComparison.OrdinalIgnoreCase) &&
                    string.Equals(elevatorId, session.ElevatorId, StringComparison.OrdinalIgnoreCase) &&
                    _db.IsElevatorBindingEnabled(storeId, elevatorId, robotId))
                {
                    allowed = true;
                }
            }

            if (!allowed)
            {
                _logger.LogWarning("MQTT ACL denied subscribe {Topic} for {ClientId} (role={Role})", topic, args.ClientId, session.Role);
                args.Response.ReasonCode = MqttSubscribeReasonCode.NotAuthorized;
                return Task.CompletedTask;
            }

            args.Response.ReasonCode = MqttSubscribeReasonCode.GrantedQoS1;
            return Task.CompletedTask;
        };

        server.InterceptingPublishAsync += async args =>
        {
            string topic = args.ApplicationMessage.Topic ?? "";
            if (string.Equals(args.ClientId, "LeHoangCloudServer", StringComparison.OrdinalIgnoreCase))
            {
                return;
            }

            var segment = args.ApplicationMessage.PayloadSegment;
            string payload = segment.Count > 0 && segment.Array != null
                ? Encoding.UTF8.GetString(segment.Array, segment.Offset, segment.Count)
                : string.Empty;

            // Legacy bridge topics (only internal / trusted)
            if (topic.StartsWith("lehoang/robot/", StringComparison.OrdinalIgnoreCase))
            {
                await HandleLegacyBridgePublishAsync(topic, payload);
                return;
            }

            if (!_sessions.TryGetValue(args.ClientId, out var session))
            {
                args.ProcessPublish = false;
                return;
            }

            if (!TryParseElevatorTopic(topic, out var storeId, out var elevatorId, out var subKind, out var robotId))
            {
                args.ProcessPublish = false;
                return;
            }

            // Rule Section 3: Retain only allowed on B/presence
            if (args.ApplicationMessage.Retain && subKind != "presence")
            {
                _logger.LogWarning("MQTT ACL blocked retain=true on {Topic} by {ClientId}", topic, args.ClientId);
                args.ProcessPublish = false;
                return;
            }

            if (session.Role != "internal")
            {
                bool allowed = false;
                if (session.Role == "robot" && subKind == "up" &&
                    string.Equals(robotId, session.RobotId, StringComparison.OrdinalIgnoreCase) &&
                    _db.IsElevatorBindingEnabled(storeId, elevatorId, session.RobotId))
                {
                    allowed = true;
                }
                else if (session.Role == "controller" &&
                         string.Equals(storeId, session.StoreId, StringComparison.OrdinalIgnoreCase) &&
                         string.Equals(elevatorId, session.ElevatorId, StringComparison.OrdinalIgnoreCase))
                {
                    if (subKind == "presence" || subKind == "state")
                        allowed = true;
                    else if (subKind == "down" && _db.IsElevatorBindingEnabled(storeId, elevatorId, robotId))
                        allowed = true;
                }

                if (!allowed)
                {
                    _logger.LogWarning("MQTT ACL blocked publish on {Topic} by {ClientId}", topic, args.ClientId);
                    args.ProcessPublish = false;
                    return;
                }
            }

            // Validate JSON v=1 & matching IDs with topic
            if (!ValidateElevatorPayload(payload, storeId, elevatorId, subKind, robotId))
            {
                _logger.LogWarning("MQTT invalid v1 payload on {Topic} by {ClientId}", topic, args.ClientId);
                args.ProcessPublish = false;
                return;
            }
        };
    }

    public static bool TryParseElevatorTopic(string topic, out string storeId, out string elevatorId, out string subKind, out string robotId)
    {
        storeId = ""; elevatorId = ""; subKind = ""; robotId = "";
        if (string.IsNullOrWhiteSpace(topic)) return false;

        // Format: lh/elevator/v1/stores/{storeId}/elevators/{elevatorId}/...
        var parts = topic.Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length < 8) return false;
        if (parts[0] != "lh" || parts[1] != "elevator" || parts[2] != "v1" || parts[3] != "stores" || parts[5] != "elevators")
            return false;

        storeId = parts[4];
        elevatorId = parts[6];

        if (parts.Length == 8 && (parts[7] == "presence" || parts[7] == "state"))
        {
            subKind = parts[7];
            return true;
        }
        if (parts.Length == 10 && parts[7] == "robots" && (parts[9] == "up" || parts[9] == "down"))
        {
            robotId = parts[8];
            subKind = parts[9];
            return true;
        }
        return false;
    }

    private static bool ValidateElevatorPayload(string payload, string storeId, string elevatorId, string subKind, string robotId)
    {
        try
        {
            using var doc = JsonDocument.Parse(payload);
            var root = doc.RootElement;
            if (!root.TryGetProperty("v", out var vEl) || vEl.GetInt32() != 1) return false;
            if (!root.TryGetProperty("type", out var tEl) || string.IsNullOrWhiteSpace(tEl.GetString())) return false;
            if (!root.TryGetProperty("msgId", out var mEl) || string.IsNullOrWhiteSpace(mEl.GetString())) return false;
            if (!root.TryGetProperty("ts", out var tsEl) || string.IsNullOrWhiteSpace(tsEl.GetString())) return false;
            if (!root.TryGetProperty("storeId", out var sEl) || sEl.GetString() != storeId) return false;
            if (!root.TryGetProperty("elevatorId", out var eEl) || eEl.GetString() != elevatorId) return false;

            if (subKind is "up" or "down")
            {
                if (!root.TryGetProperty("robotId", out var rEl) || rEl.GetString() != robotId) return false;
                if (!root.TryGetProperty("robotSessionId", out var rsEl) || string.IsNullOrWhiteSpace(rsEl.GetString())) return false;
            }
            return true;
        }
        catch
        {
            return false;
        }
    }

    public async Task RevokeRobotBindingAsync(string robotId)
    {
        if (_mqttServer == null) return;
        string norm = MqttIdHelper.Normalize(robotId);
        foreach (var kv in _sessions.Where(x => x.Value.Role == "robot" && string.Equals(x.Value.RobotId, norm, StringComparison.OrdinalIgnoreCase)).ToList())
        {
            try
            {
                await _mqttServer.DisconnectClientAsync(kv.Key, MqttDisconnectReasonCode.NotAuthorized);
                _logger.LogInformation("Disconnected MQTT robot client {ClientId} due to binding revocation", kv.Key);
            }
            catch { }
        }
    }

    public async Task PublishAsync(string topic, string payload, bool retain = false)
    {
        if (_mqttServer == null || !_mqttServer.IsStarted) return;
        var msg = new MqttApplicationMessageBuilder()
            .WithTopic(topic)
            .WithPayload(payload ?? string.Empty)
            .WithQualityOfServiceLevel(MqttQualityOfServiceLevel.AtLeastOnce)
            .WithRetainFlag(retain)
            .Build();
        await _mqttServer.InjectApplicationMessage(new InjectedMqttApplicationMessage(msg)
        {
            SenderClientId = "LeHoangCloudServer"
        });
    }

    private async Task HandleLegacyBridgePublishAsync(string topic, string payload)
    {
        var parts = topic.Split('/', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length < 4) return;
        string robotId = parts[2].Trim();
        string channel = parts[3].Trim().ToLowerInvariant();
        if (string.IsNullOrEmpty(robotId) || string.IsNullOrWhiteSpace(payload)) return;

        if (channel == "command")
        {
            using var doc = JsonDocument.Parse(payload);
            var root = doc.RootElement;
            string cmdType = root.TryGetProperty("commandType", out var ct) ? (ct.GetString() ?? "")
                : (root.TryGetProperty("command", out var c) ? (c.GetString() ?? "") : "");
            string param = root.TryGetProperty("parameter", out var p) ? (p.GetString() ?? "") : "";
            string issuer = root.TryGetProperty("issuer", out var iss) ? (iss.GetString() ?? "MQTT") : "MQTT";

            if (!string.IsNullOrWhiteSpace(cmdType))
            {
                await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
                {
                    TargetRobotId = robotId,
                    CommandType = cmdType.Trim(),
                    Parameter = param,
                    Issuer = issuer
                });
            }
        }
        else if (channel == "telemetry")
        {
            var packet = JsonSerializer.Deserialize<RobotTelemetryPacket>(payload, s_jsonOpts);
            if (packet != null)
            {
                if (string.IsNullOrWhiteSpace(packet.RobotId)) packet.RobotId = robotId;
                _db.UpdateRobotTelemetry(packet);
                var updated = _db.GetRobotById(packet.RobotId);
                if (updated != null)
                {
                    await _hubContext.Clients.All.SendAsync("OnRobotUpserted", updated);
                }
            }
        }
    }
}
