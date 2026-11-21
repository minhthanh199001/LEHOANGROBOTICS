using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Net.WebSockets;
using System.Text;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Models;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.SignalR;
using Microsoft.Extensions.Logging;

namespace LeHoangCloudServer.Services;

public class RobotWebSocketService
{
    private readonly CloudDatabaseService _db;
    private readonly IHubContext<FleetHub> _hubContext;
    private readonly ILogger<RobotWebSocketService> _logger;

    // Active live WebSocket connections per RobotId
    private readonly ConcurrentDictionary<string, WebSocket> _robotSockets = new();
    
    // Active pairing tickets (PairCode -> PairingTicket)
    private readonly ConcurrentDictionary<string, PairingTicket> _pairingTickets = new();

    private static readonly JsonSerializerOptions s_jsonOptions = new()
    {
        PropertyNameCaseInsensitive = true,
        PropertyNamingPolicy = JsonNamingPolicy.CamelCase
    };

    public RobotWebSocketService(CloudDatabaseService db, IHubContext<FleetHub> hubContext, ILogger<RobotWebSocketService> logger)
    {
        _db = db;
        _hubContext = hubContext;
        _logger = logger;
    }

    /// <summary>
    /// Generate a 6-digit Pairing Code & QR Data for remote onboarding
    /// </summary>
    public GeneratePairingResponse GeneratePairingTicket(GeneratePairingRequest request, string host)
    {
        var random = new Random();
        string pairCode;
        do
        {
            pairCode = random.Next(100000, 999999).ToString();
        } while (_pairingTickets.ContainsKey(pairCode));

        var orgs = _db.GetOrganizations();
        var sites = _db.GetSites();

        var org = orgs.Find(o => o.Id == request.OrgId) ?? orgs.FirstOrDefault();
        var site = sites.Find(s => s.Id == request.SiteId) ?? sites.FirstOrDefault();

        string orgId = org?.Id ?? "ORG_DEFAULT";
        string orgName = org?.Name ?? "Lê Hoàng Robotics";
        string siteId = site?.Id ?? "SITE_DEFAULT";
        string siteName = site?.Name ?? "Trụ Sở Chính";

        var ticket = new PairingTicket
        {
            PairCode = pairCode,
            OrgId = orgId,
            OrgName = orgName,
            SiteId = siteId,
            SiteName = siteName,
            RobotName = string.IsNullOrWhiteSpace(request.RobotName) ? $"Robot-{pairCode[^3..]}" : request.RobotName.Trim(),
            Model = string.IsNullOrWhiteSpace(request.Model) ? "OrionStar Mini" : request.Model.Trim(),
            CreatedAt = DateTime.UtcNow,
            ExpiresAt = DateTime.UtcNow.AddMinutes(15)
        };

        _pairingTickets[pairCode] = ticket;

        // Auto clean up expired tickets
        CleanExpiredTickets();

        string protocol = host.StartsWith("https", StringComparison.OrdinalIgnoreCase) ? "wss" : "ws";
        string cleanHost = host.Replace("http://", "", StringComparison.OrdinalIgnoreCase).Replace("https://", "", StringComparison.OrdinalIgnoreCase);
        string serverWsUrl = $"{protocol}://{cleanHost}/ws/robot";

        var qrPayload = new
        {
            action = "LEHOANG_PAIR_ROBOT",
            version = "5.0",
            wsUrl = serverWsUrl,
            pairCode = pairCode,
            orgId = ticket.OrgId,
            siteId = ticket.SiteId,
            expires = ticket.ExpiresAt
        };

        return new GeneratePairingResponse
        {
            Success = true,
            PairCode = pairCode,
            QrData = JsonSerializer.Serialize(qrPayload),
            ServerWsUrl = serverWsUrl,
            ExpiresAt = ticket.ExpiresAt,
            Message = $"Mã ghép nối {pairCode} có hiệu lực trong 15 phút."
        };
    }

    private void CleanExpiredTickets()
    {
        var now = DateTime.UtcNow;
        foreach (var kvp in _pairingTickets)
        {
            if (kvp.Value.ExpiresAt < now || kvp.Value.IsClaimed)
            {
                _pairingTickets.TryRemove(kvp.Key, out _);
            }
        }
    }

    /// <summary>
    /// Handle direct persistent WebSocket connection from Android Robot
    /// </summary>
    public async Task HandleRobotConnectionAsync(WebSocket webSocket, HttpContext context)
    {
        string? boundRobotId = null;
        var buffer = new byte[1024 * 64]; // 64KB buffer for telemetries/maps

        _logger.LogInformation("New raw robot WebSocket incoming from IP: {Ip}", context.Connection.RemoteIpAddress);

        try
        {
            while (webSocket.State == WebSocketState.Open)
            {
                using var ms = new MemoryStream();
                WebSocketReceiveResult result;
                do
                {
                    result = await webSocket.ReceiveAsync(new ArraySegment<byte>(buffer), CancellationToken.None);
                    if (result.MessageType == WebSocketMessageType.Close)
                    {
                        await webSocket.CloseAsync(WebSocketCloseStatus.NormalClosure, "Closing", CancellationToken.None);
                        return;
                    }
                    ms.Write(buffer, 0, result.Count);
                } while (!result.EndOfMessage);

                ms.Seek(0, SeekOrigin.Begin);
                string jsonString = Encoding.UTF8.GetString(ms.ToArray());
                if (string.IsNullOrWhiteSpace(jsonString)) continue;

                var inbound = JsonSerializer.Deserialize<RobotInboundMessage>(jsonString, s_jsonOptions);
                if (inbound == null || string.IsNullOrEmpty(inbound.Type)) continue;

                switch (inbound.Type.ToUpperInvariant())
                {
                    case "PAIR":
                        boundRobotId = await HandlePairingRequestAsync(webSocket, inbound);
                        break;

                    case "REGISTER":
                        boundRobotId = await HandleRegisterRequestAsync(webSocket, inbound, context);
                        break;

                    case "TELEMETRY":
                        await HandleTelemetryAsync(inbound);
                        break;

                    case "ALERT":
                        await HandleAlertAsync(inbound);
                        break;

                    case "PING":
                        await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage { Type = "PONG" });
                        break;
                }
            }
        }
        catch (Exception ex)
        {
            _logger.LogWarning("WebSocket connection ended for Robot {RobotId}: {Error}", boundRobotId ?? "Unknown", ex.Message);
        }
        finally
        {
            if (!string.IsNullOrEmpty(boundRobotId))
            {
                _robotSockets.TryRemove(boundRobotId, out _);
                var robot = _db.GetRobotById(boundRobotId);
                if (robot != null)
                {
                    robot.Status = "Offline";
                    robot.StatusColor = "#64748B";
                    _db.SaveRobot(robot);
                    await _hubContext.Clients.All.SendAsync("OnRobotUpserted", robot);
                }
                _logger.LogInformation("Robot {RobotId} marked OFFLINE", boundRobotId);
            }
        }
    }

    private async Task<string?> HandlePairingRequestAsync(WebSocket webSocket, RobotInboundMessage inbound)
    {
        string pairCode = inbound.PairCode?.Trim() ?? string.Empty;
        if (!_pairingTickets.TryGetValue(pairCode, out var ticket) || ticket.ExpiresAt < DateTime.UtcNow)
        {
            await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage
            {
                Type = "PAIR_FAILED",
                Success = false,
                Message = "Mã ghép nối không hợp lệ hoặc đã hết hạn."
            });
            return null;
        }

        string robotId = !string.IsNullOrWhiteSpace(inbound.RobotId) ? inbound.RobotId.Trim() 
                       : (!string.IsNullOrWhiteSpace(inbound.Sn) ? $"ROBOT_{inbound.Sn}" : $"ROBOT_{Guid.NewGuid():N}"[..12]);
        string robotName = !string.IsNullOrWhiteSpace(ticket.RobotName) ? ticket.RobotName 
                         : (!string.IsNullOrWhiteSpace(inbound.Name) ? inbound.Name : "Lê Hoàng Robot");
        string deviceToken = $"TK_{Guid.NewGuid():N}";

        var robot = new CloudRobotItem
        {
            Id = robotId,
            Name = robotName,
            Model = !string.IsNullOrWhiteSpace(inbound.Model) ? inbound.Model : ticket.Model,
            OrgId = ticket.OrgId,
            OrgName = ticket.OrgName,
            SiteId = ticket.SiteId,
            SiteName = ticket.SiteName,
            Ip = inbound.Ip ?? "CloudClient",
            Port = 8899,
            Status = "Online",
            StatusColor = "#10B981",
            Battery = inbound.Battery > 0 ? inbound.Battery : 100,
            IsCharging = inbound.IsCharging,
            AssignedMap = inbound.MapName ?? "tang 2-1110154527",
            PoseX = inbound.PoseX,
            PoseY = inbound.PoseY,
            PoseAngle = inbound.PoseAngle,
            ActiveMode = inbound.ActiveMode ?? "Standby",
            LastSeen = DateTime.UtcNow
        };

        _db.SaveRobot(robot);
        ticket.IsClaimed = true;
        ticket.ClaimedByRobotId = robotId;
        _robotSockets[robotId] = webSocket;

        await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage
        {
            Type = "PAIR_SUCCESS",
            Success = true,
            DeviceToken = deviceToken,
            RobotId = robot.Id,
            OrgId = robot.OrgId,
            OrgName = robot.OrgName,
            SiteId = robot.SiteId,
            SiteName = robot.SiteName,
            Message = "Ghép nối đám mây thành công!"
        });

        // Notify Web observers in real time
        await _hubContext.Clients.All.SendAsync("OnRobotUpserted", robot);
        await _hubContext.Clients.All.SendAsync("OnPairingSuccess", new
        {
            robotId = robot.Id,
            robotName = robot.Name,
            siteName = robot.SiteName,
            pairCode = pairCode
        });

        _logger.LogInformation("Successfully paired new Robot {RobotId} ({RobotName}) at {SiteName}", robot.Id, robot.Name, robot.SiteName);
        return robotId;
    }

    private async Task<string?> HandleRegisterRequestAsync(WebSocket webSocket, RobotInboundMessage inbound, HttpContext context)
    {
        string robotId = inbound.RobotId?.Trim() ?? string.Empty;
        if (string.IsNullOrEmpty(robotId))
        {
            await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage
            {
                Type = "REGISTER_FAILED",
                Success = false,
                Message = "Thiếu RobotId."
            });
            return null;
        }

        var robot = _db.GetRobotById(robotId);
        if (robot == null)
        {
            robot = new CloudRobotItem
            {
                Id = robotId,
                Name = inbound.Name ?? robotId,
                Model = inbound.Model ?? "OrionStar Mini",
                Status = "Online",
                StatusColor = "#10B981",
                LastSeen = DateTime.UtcNow
            };
        }

        robot.Status = "Online";
        robot.StatusColor = "#10B981";
        if (inbound.Battery > 0) robot.Battery = inbound.Battery;
        robot.IsCharging = inbound.IsCharging;
        if (!string.IsNullOrEmpty(inbound.MapName)) robot.AssignedMap = inbound.MapName;
        robot.LastSeen = DateTime.UtcNow;

        _db.SaveRobot(robot);
        _robotSockets[robotId] = webSocket;

        await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage
        {
            Type = "REGISTER_SUCCESS",
            Success = true,
            RobotId = robot.Id,
            OrgId = robot.OrgId,
            OrgName = robot.OrgName,
            SiteId = robot.SiteId,
            SiteName = robot.SiteName,
            Message = "Đăng ký phiên kết nối Cloud thành công."
        });

        await _hubContext.Clients.All.SendAsync("OnRobotUpserted", robot);
        _logger.LogInformation("Robot {RobotId} registered ONLINE via WebSocket", robotId);
        return robotId;
    }

    private async Task HandleTelemetryAsync(RobotInboundMessage inbound)
    {
        if (string.IsNullOrEmpty(inbound.RobotId)) return;

        var packet = new RobotTelemetryPacket
        {
            RobotId = inbound.RobotId,
            Status = string.IsNullOrEmpty(inbound.Status) ? "Online" : inbound.Status,
            Battery = inbound.Battery,
            IsCharging = inbound.IsCharging,
            MapName = inbound.MapName ?? string.Empty,
            PoseX = inbound.PoseX,
            PoseY = inbound.PoseY,
            PoseAngle = inbound.PoseAngle,
            ActiveMode = inbound.ActiveMode ?? "Standby",
            Timestamp = DateTimeOffset.UtcNow.ToUnixTimeSeconds()
        };

        _db.UpdateRobotTelemetry(packet);

        // Broadcast to web dashboards
        await _hubContext.Clients.Group("Observers").SendAsync("OnTelemetryUpdated", packet);
    }

    private async Task HandleAlertAsync(RobotInboundMessage inbound)
    {
        if (string.IsNullOrEmpty(inbound.RobotId) || string.IsNullOrEmpty(inbound.Message)) return;

        var robot = _db.GetRobotById(inbound.RobotId);
        var alert = new FleetAlertItem
        {
            RobotId = inbound.RobotId,
            RobotName = robot?.Name ?? inbound.RobotId,
            SiteName = robot?.SiteName ?? "Chi nhánh",
            AlertType = inbound.AlertType ?? "INFO",
            Message = inbound.Message,
            Timestamp = DateTime.UtcNow
        };
        _db.AddAlert(alert);
        await _hubContext.Clients.Group("Observers").SendAsync("OnAlertReceived", alert);
    }

    /// <summary>
    /// Send remote command to an active robot over its WebSocket connection
    /// </summary>
    public async Task<bool> SendCommandToRobotAsync(string robotId, CloudCommandPacket command)
    {
        if (_robotSockets.TryGetValue(robotId, out var socket) && socket.State == WebSocketState.Open)
        {
            var outbound = new RobotOutboundMessage
            {
                Type = "COMMAND",
                Command = command.CommandType,
                Parameter = command.Parameter,
                Issuer = command.Issuer,
                Timestamp = DateTime.UtcNow
            };
            await SendOutboundMessageAsync(socket, outbound);
            _logger.LogInformation("Sent command {Command} to Robot {RobotId} via WebSocket", command.CommandType, robotId);
            return true;
        }

        _logger.LogWarning("Cannot send command to Robot {RobotId}: WebSocket not connected or closed", robotId);
        return false;
    }

    private static async Task SendOutboundMessageAsync(WebSocket socket, RobotOutboundMessage msg)
    {
        if (socket.State != WebSocketState.Open) return;
        string json = JsonSerializer.Serialize(msg, s_jsonOptions);
        byte[] bytes = Encoding.UTF8.GetBytes(json);
        await socket.SendAsync(new ArraySegment<byte>(bytes), WebSocketMessageType.Text, true, CancellationToken.None);
    }

    public List<PairingTicket> GetActiveTickets()
    {
        CleanExpiredTickets();
        return new List<PairingTicket>(_pairingTickets.Values);
    }
}
