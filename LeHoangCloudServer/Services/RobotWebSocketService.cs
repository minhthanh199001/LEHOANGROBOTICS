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
    private readonly ConcurrentDictionary<string, bool> _lastChargingState = new(StringComparer.OrdinalIgnoreCase);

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
        if (cleanHost.EndsWith(":5055"))
        {
            cleanHost = cleanHost[..^5] + ":5050";
        }
        else if (!cleanHost.Contains(':'))
        {
            cleanHost += ":5050";
        }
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
                        if (string.IsNullOrEmpty(boundRobotId) && !string.IsNullOrWhiteSpace(inbound.RobotId))
                        {
                            boundRobotId = inbound.RobotId.Trim();
                        }
                        await HandleTelemetryAsync(webSocket, inbound);
                        break;

                    case "ALERT":
                        await HandleAlertAsync(inbound);
                        break;

                    case "MAP_DATA":
                        await HandleMapDataAsync(inbound, jsonString);
                        break;

                    case "MAP_LIST":
                        if (!string.IsNullOrWhiteSpace(inbound.RobotId) && inbound.AvailableMaps != null)
                        {
                            _db.UpdateRobotAvailableMaps(inbound.RobotId.Trim(), inbound.AvailableMaps);
                            var updatedBot = _db.GetRobotById(inbound.RobotId.Trim());
                            if (updatedBot != null) await _hubContext.Clients.All.SendAsync("OnRobotUpserted", updatedBot);
                        }
                        break;

                    case "STATIONS_UPDATE":
                    case "MAP_STATIONS":
                        await HandleStationsUpdateAsync(inbound, jsonString);
                        break;

                    case "PING":
                        await SendOutboundMessageAsync(webSocket, new RobotOutboundMessage { Type = "PONG" });
                        break;

                    case "TASK_COMPLETED":
                        await HandleTaskCompletedAsync(inbound);
                        break;

                    case "HEALTH_REPORT":
                        if (!string.IsNullOrWhiteSpace(inbound.RobotId) && !string.IsNullOrWhiteSpace(inbound.HealthJson))
                        {
                            _db.SaveRobotHealthSnapshot(inbound.RobotId.Trim(), inbound.HealthJson);
                            await _hubContext.Clients.All.SendAsync("OnHealthReportUpdated", new
                            {
                                robotId = inbound.RobotId.Trim(),
                                updatedAt = DateTime.UtcNow
                            });
                        }
                        break;

                    case "CAMERA_FRAME":
                        if (!string.IsNullOrWhiteSpace(inbound.RobotId) && !string.IsNullOrWhiteSpace(inbound.FrameBase64))
                        {
                            await _hubContext.Clients.All.SendAsync("OnCameraFrame", new
                            {
                                robotId = inbound.RobotId.Trim(),
                                frameBase64 = inbound.FrameBase64,
                                width = inbound.Width,
                                height = inbound.Height,
                                cameraId = inbound.CameraId ?? "0",
                                timestamp = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds()
                            });
                        }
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
                // Only remove and mark Offline if THIS exact WebSocket is still the active one for boundRobotId.
                // Prevents an older stale/closed socket from evicting a newer reconnected socket!
                bool removed = _robotSockets.TryRemove(new KeyValuePair<string, WebSocket>(boundRobotId, webSocket));
                if (removed)
                {
                    var robot = _db.GetRobotById(boundRobotId);
                    if (robot != null)
                    {
                        robot.Status = "Offline";
                        robot.StatusColor = "#64748B";
                        robot.IsCharging = false;
                        robot.Battery = 0;
                        robot.BatteryText = "🔋 0%";
                        robot.BatteryColor = "#EF4444";
                        _db.SaveRobot(robot);
                        await _hubContext.Clients.All.SendAsync("OnRobotUpserted", robot);
                    }
                    _logger.LogInformation("Robot {RobotId} marked OFFLINE", boundRobotId);
                }
                else
                {
                    _logger.LogInformation("Stale WebSocket closed for Robot {RobotId}; newer active socket preserved", boundRobotId);
                }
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
        if (inbound.AvailableMaps != null && inbound.AvailableMaps.Count > 0) robot.AvailableMaps = inbound.AvailableMaps;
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

    private async Task HandleTelemetryAsync(WebSocket webSocket, RobotInboundMessage inbound)
    {
        if (string.IsNullOrEmpty(inbound.RobotId)) return;

        string rid = inbound.RobotId.Trim();
        if (webSocket.State == WebSocketState.Open &&
            (!_robotSockets.TryGetValue(rid, out var existingSocket) || existingSocket.State != WebSocketState.Open))
        {
            _robotSockets[rid] = webSocket;
            _logger.LogInformation("Self-healed WebSocket registration for Robot {RobotId} from TELEMETRY", rid);
        }

        string normStatus = "Online";
        if (inbound.EmergencyStop || string.Equals(inbound.Status, "EmergencyStop", StringComparison.OrdinalIgnoreCase) || string.Equals(inbound.Status, "EMERGENCY", StringComparison.OrdinalIgnoreCase))
        {
            normStatus = "EmergencyStop";
        }
        else if (inbound.IsCharging || string.Equals(inbound.Status, "Charging", StringComparison.OrdinalIgnoreCase))
        {
            normStatus = "Charging";
        }
        else if (string.Equals(inbound.Status, "Offline", StringComparison.OrdinalIgnoreCase))
        {
            normStatus = "Offline";
        }
        else
        {
            normStatus = "Online";
        }

        var packet = new RobotTelemetryPacket
        {
            RobotId = inbound.RobotId,
            Status = normStatus,
            Battery = inbound.Battery,
            IsCharging = inbound.IsCharging,
            MapName = inbound.MapName ?? string.Empty,
            PoseX = inbound.PoseX,
            PoseY = inbound.PoseY,
            PoseAngle = inbound.PoseAngle,
            ActiveMode = !string.IsNullOrEmpty(inbound.ActiveMode) ? inbound.ActiveMode : (!string.IsNullOrEmpty(inbound.Status) ? inbound.Status : "Standby"),
            AppVersion = inbound.AppVersion ?? string.Empty,
            Timestamp = DateTimeOffset.UtcNow.ToUnixTimeSeconds()
        };

        _db.UpdateRobotTelemetry(packet);
        _db.RecordBlackboxPoint(packet);

        bool isNowCharging = inbound.IsCharging || string.Equals(normStatus, "Charging", StringComparison.OrdinalIgnoreCase);
        bool hadPrev = _lastChargingState.TryGetValue(inbound.RobotId, out bool wasCharging);
        _lastChargingState[inbound.RobotId] = isNowCharging;
        if (isNowCharging && (!hadPrev || !wasCharging))
        {
            if (!_db.HasRecentRunningTask(inbound.RobotId, "CHARGE", 3))
            {
                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = inbound.RobotId,
                    TaskType = "CHARGE",
                    TaskName = "Sạc pin tại trạm",
                    PointsSummary = "Charging Point",
                    Status = "RUNNING",
                    Issuer = "Robot",
                    Notes = $"Pin {inbound.Battery}%"
                }, closePreviousRunning: true);
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
        }
        else if (!isNowCharging && hadPrev && wasCharging)
        {
            _db.CompleteRunningTasks(inbound.RobotId, "CHARGE", "COMPLETED", $"Pin sau sạc {inbound.Battery}%");
            await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
        }

        // Broadcast to web dashboards
        await _hubContext.Clients.Group("Observers").SendAsync("OnTelemetryUpdated", packet);
    }

    private async Task HandleTaskCompletedAsync(RobotInboundMessage inbound)
    {
        if (string.IsNullOrWhiteSpace(inbound.RobotId)) return;
        string endStatus = string.IsNullOrWhiteSpace(inbound.Status) ? "COMPLETED" : inbound.Status.Trim().ToUpperInvariant();
        string? taskType = string.IsNullOrWhiteSpace(inbound.TaskType) ? null : inbound.TaskType.Trim().ToUpperInvariant();
        string? notes = !string.IsNullOrWhiteSpace(inbound.Notes) ? inbound.Notes : inbound.Message;

        _db.CompleteRunningTasks(inbound.RobotId, taskType, endStatus, notes);
        await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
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

    private async Task HandleMapDataAsync(RobotInboundMessage inbound, string jsonString)
    {
        try
        {
            using var doc = JsonDocument.Parse(jsonString);
            var root = doc.RootElement;

            string robotId = inbound.RobotId ?? (root.TryGetProperty("robotId", out var rIdProp) ? rIdProp.GetString() ?? "" : "");
            string mapName = inbound.MapName 
                          ?? (root.TryGetProperty("mapName", out var mNameProp) ? mNameProp.GetString() : null)
                          ?? (root.TryGetProperty("currentMap", out var cMapProp) ? cMapProp.GetString() : "TANG2-1121134718");

            _logger.LogInformation("Processing MAP_DATA from Robot {RobotId} for map '{MapName}'", robotId, mapName);

            string imageBase64 = root.TryGetProperty("imageBase64", out var imgProp) ? imgProp.GetString() ?? "" : "";
            double originX = root.TryGetProperty("originX", out var oxProp) ? oxProp.GetDouble() : -5.0;
            double originY = root.TryGetProperty("originY", out var oyProp) ? oyProp.GetDouble() : -6.0;
            double resolution = root.TryGetProperty("resolution", out var resProp) ? resProp.GetDouble() : 0.05;
            int pgmWidth = root.TryGetProperty("pgmWidth", out var pwProp) ? pwProp.GetInt32() : (root.TryGetProperty("width", out var wProp) ? wProp.GetInt32() : 0);
            int pgmHeight = root.TryGetProperty("pgmHeight", out var phProp) ? phProp.GetInt32() : (root.TryGetProperty("height", out var hProp) ? hProp.GetInt32() : 0);

            string relativeImagePath = "img/default_map_hd.png";
            if (!string.IsNullOrEmpty(imageBase64))
            {
                byte[] imageBytes = Convert.FromBase64String(imageBase64);
                string safeMapName = string.Join("_", mapName.Split(Path.GetInvalidFileNameChars()));
                string fileName = $"map_{safeMapName}.png";

                string mapsDir = Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps");
                Directory.CreateDirectory(mapsDir);
                string fullPath = Path.Combine(mapsDir, fileName);
                await File.WriteAllBytesAsync(fullPath, imageBytes);
                relativeImagePath = $"maps/{fileName}";

                SyncFileToRuntimes(relativeImagePath, imageBytes);
            }

            double minX = originX;
            double maxX = pgmWidth > 0 && resolution > 0 ? originX + (pgmWidth * resolution) : originX + 15.0;
            double minY = originY;
            double maxY = pgmHeight > 0 && resolution > 0 ? originY + (pgmHeight * resolution) : originY + 15.0;

            var stations = new List<MapStationItem>();
            if (root.TryGetProperty("places", out var placesProp) && placesProp.ValueKind == JsonValueKind.Array)
            {
                foreach (var p in placesProp.EnumerateArray())
                {
                    string name = p.TryGetProperty("name", out var n) ? n.GetString() ?? "" : "";
                    double x = p.TryGetProperty("x", out var xProp) ? xProp.GetDouble() : 0.0;
                    double y = p.TryGetProperty("y", out var yProp) ? yProp.GetDouble() : 0.0;
                    double theta = p.TryGetProperty("theta", out var thProp) ? thProp.GetDouble() : 0.0;

                    string type = "delivery";
                    string icon = "📍";
                    string lower = name.ToLowerInvariant();
                    if (lower.Contains("charge") || lower.Contains("sạc")) { type = "charge"; icon = "⚡"; }
                    else if (lower.Contains("dock") || lower.Contains("pole")) { type = "dock"; icon = "🔌"; }
                    else if (lower.Contains("standby") || lower.Contains("stand-by") || lower.Contains("chờ")) { type = "standby"; icon = "🅿️"; }
                    else if (lower.Contains("thang") || lower.Contains("tm")) { type = "elevator"; icon = "🛗"; }
                    else if (lower.Contains("cafe") || lower.Contains("cà phê")) { type = "cafe"; icon = "☕"; }
                    else if (lower.Contains("họp")) { type = "meeting"; icon = "🏢"; }
                    else if (lower.Contains("tivi")) { type = "screen"; icon = "📺"; }

                    stations.Add(new MapStationItem
                    {
                        Name = name,
                        X = x,
                        Y = y,
                        Theta = theta,
                        Type = type,
                        Icon = icon
                    });
                }
            }

            var mapInfo = new CloudMapInfo
            {
                MapName = mapName,
                ImageUrl = relativeImagePath,
                MinX = minX,
                MaxX = maxX,
                MinY = minY,
                MaxY = maxY,
                Stations = stations
            };

            _db.SaveMapInfo(mapInfo);

            if (!string.IsNullOrEmpty(robotId))
            {
                var robot = _db.GetRobotById(robotId);
                if (robot != null)
                {
                    robot.AssignedMap = mapName;
                    _db.SaveRobot(robot);
                }
            }

            await _hubContext.Clients.All.SendAsync("OnMapUpdated", mapInfo);
            await _hubContext.Clients.All.SendAsync("OnStationsUpdated", stations);

            _logger.LogInformation("Successfully saved and broadcasted map '{MapName}': bounds [{MinX}, {MaxX}, {MinY}, {MaxY}], {Count} stations",
                mapName, minX, maxX, minY, maxY, stations.Count);
        }
        catch (Exception ex)
        {
            _logger.LogError(ex, "Failed to handle MAP_DATA from robot");
        }
    }

    private async Task HandleStationsUpdateAsync(RobotInboundMessage inbound, string jsonString)
    {
        try
        {
            using var doc = System.Text.Json.JsonDocument.Parse(jsonString);
            var root = doc.RootElement;
            string mapName = inbound.MapName 
                          ?? (root.TryGetProperty("mapName", out var mNameProp) ? mNameProp.GetString() : null)
                          ?? "TANG2-1121134718";

            var stations = new List<MapStationItem>();
            if (root.TryGetProperty("places", out var placesProp) && placesProp.ValueKind == System.Text.Json.JsonValueKind.Array)
            {
                foreach (var p in placesProp.EnumerateArray())
                {
                    string name = p.TryGetProperty("name", out var n) ? n.GetString() ?? "" : "";
                    if (string.IsNullOrWhiteSpace(name)) continue;
                    double x = p.TryGetProperty("x", out var xProp) ? xProp.GetDouble() : 0.0;
                    double y = p.TryGetProperty("y", out var yProp) ? yProp.GetDouble() : 0.0;
                    double theta = p.TryGetProperty("theta", out var thProp) ? thProp.GetDouble() : 0.0;

                    string type = "delivery";
                    string icon = "📍";
                    string lower = name.ToLowerInvariant();
                    if (lower.Contains("charge") || lower.Contains("sạc")) { type = "charge"; icon = "⚡"; }
                    else if (lower.Contains("dock") || lower.Contains("pole")) { type = "dock"; icon = "🔌"; }
                    else if (lower.Contains("standby") || lower.Contains("stand-by") || lower.Contains("chờ")) { type = "standby"; icon = "🅿️"; }
                    else if (lower.Contains("thang") || lower.Contains("tm")) { type = "elevator"; icon = "🛗"; }
                    else if (lower.Contains("cafe") || lower.Contains("cà phê")) { type = "cafe"; icon = "☕"; }
                    else if (lower.Contains("họp")) { type = "meeting"; icon = "🏢"; }
                    else if (lower.Contains("tivi")) { type = "screen"; icon = "📺"; }

                    stations.Add(new MapStationItem
                    {
                        Name = name,
                        X = x,
                        Y = y,
                        Theta = theta,
                        Type = type,
                        Icon = icon
                    });
                }
            }

            var mapInfo = _db.GetMapInfo(mapName);
            if (stations.Count > 0)
            {
                mapInfo.Stations = stations;
                _db.SaveMapInfo(mapInfo);
            }

            await _hubContext.Clients.All.SendAsync("OnStationsUpdated", new { mapName, stations = mapInfo.Stations });
            await _hubContext.Clients.All.SendAsync("OnMapUpdated", mapInfo);

            _logger.LogInformation("Successfully updated {Count} stations for map '{MapName}' via STATIONS_UPDATE",
                mapInfo.Stations.Count, mapName);
        }
        catch (Exception ex)
        {
            _logger.LogError(ex, "Failed to handle STATIONS_UPDATE from robot");
        }
    }

    public static void SyncFileToRuntimes(string relativePath, byte[] content)
    {
        string[] runtimes = new[]
        {
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\wwwroot",
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Release\net8.0\wwwroot",
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Debug\net8.0\wwwroot",
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\greeting-platform-v1.6.3\runtime\wwwroot"
        };
        foreach (var r in runtimes)
        {
            try
            {
                string target = Path.Combine(r, relativePath.Replace('/', Path.DirectorySeparatorChar));
                string dir = Path.GetDirectoryName(target)!;
                if (!Directory.Exists(dir)) Directory.CreateDirectory(dir);
                File.WriteAllBytes(target, content);
            }
            catch { }
        }
    }

    /// <summary>
    /// Send remote command to an active robot over its WebSocket connection
    /// </summary>
    public async Task<bool> SendCommandToRobotAsync(string robotId, CloudCommandPacket command)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return false;

        var outbound = new RobotOutboundMessage
        {
            Type = "COMMAND",
            Command = command.CommandType,
            Parameter = command.Parameter,
            Issuer = command.Issuer,
            Timestamp = DateTime.UtcNow
        };

        if (_robotSockets.TryGetValue(robotId, out var socket) && socket.State == WebSocketState.Open)
        {
            await SendOutboundMessageAsync(socket, outbound);
            _logger.LogInformation("Sent command {Command} to Robot {RobotId} via WebSocket", command.CommandType, robotId);
            await LogDispatchedTaskAsync(robotId, command);
            return true;
        }

        // Case-insensitive or fuzzy match (e.g. "LH-CARRY-872TQ8" vs "872TQ8")
        foreach (var kvp in _robotSockets)
        {
            if (string.Equals(kvp.Key, robotId, StringComparison.OrdinalIgnoreCase) ||
                kvp.Key.IndexOf(robotId, StringComparison.OrdinalIgnoreCase) >= 0 ||
                robotId.IndexOf(kvp.Key, StringComparison.OrdinalIgnoreCase) >= 0)
            {
                if (kvp.Value.State == WebSocketState.Open)
                {
                    await SendOutboundMessageAsync(kvp.Value, outbound);
                    _logger.LogInformation("Sent command {Command} to Robot {RobotId} (matched socket key {Key}) via WebSocket", command.CommandType, robotId, kvp.Key);
                    await LogDispatchedTaskAsync(kvp.Key, command);
                    return true;
                }
            }
        }

        _logger.LogWarning("Cannot send command to Robot {RobotId}: WebSocket not connected or closed. Active sockets count: {Count}", robotId, _robotSockets.Count);
        return false;
    }

    private async Task LogDispatchedTaskAsync(string robotId, CloudCommandPacket command)
    {
        try
        {
            string cmd = (command.CommandType ?? "").Trim().ToUpperInvariant();
            string param = command.Parameter ?? "";
            string issuer = string.IsNullOrWhiteSpace(command.Issuer) ? "CloudAdmin" : command.Issuer;

            if (cmd is "NAVIGATE" or "GOTO")
            {
                string dest = param;
                try
                {
                    if (param.TrimStart().StartsWith("{"))
                    {
                        using var doc = JsonDocument.Parse(param);
                        if (doc.RootElement.TryGetProperty("destination", out var d) && !string.IsNullOrWhiteSpace(d.GetString()))
                            dest = d.GetString()!;
                        else if (doc.RootElement.TryGetProperty("name", out var n) && !string.IsNullOrWhiteSpace(n.GetString()))
                            dest = n.GetString()!;
                    }
                }
                catch { }

                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = robotId,
                    TaskType = "NAVIGATE",
                    TaskName = $"Đi tới {dest}",
                    PointsSummary = dest,
                    Loops = 0,
                    Status = "RUNNING",
                    Issuer = issuer
                });
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
            else if (cmd is "START_CRUISE" or "START_PATROL")
            {
                string routeName = "Tuyến tuần tra";
                string ptsSummary = "";
                int loops = 1;
                string notes = "";
                try
                {
                    using var doc = JsonDocument.Parse(param);
                    if (doc.RootElement.TryGetProperty("routeName", out var rn)) routeName = rn.GetString() ?? routeName;
                    if (doc.RootElement.TryGetProperty("loops", out var lp)) loops = lp.GetInt32();
                    if (doc.RootElement.TryGetProperty("speed", out var sp)) notes = $"Tốc độ {sp.GetDouble():0.0} m/s";
                    if (doc.RootElement.TryGetProperty("points", out var ptsEl) && ptsEl.ValueKind == JsonValueKind.Array)
                    {
                        var pts = new List<string>();
                        foreach (var p in ptsEl.EnumerateArray())
                        {
                            var s = p.GetString();
                            if (!string.IsNullOrWhiteSpace(s)) pts.Add(s);
                        }
                        ptsSummary = string.Join(" → ", pts);
                    }
                }
                catch { }

                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = robotId,
                    TaskType = "CRUISE",
                    TaskName = routeName,
                    PointsSummary = ptsSummary,
                    Loops = loops,
                    Status = "RUNNING",
                    Issuer = issuer,
                    Notes = notes
                });
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
            else if (cmd is "STOP_CRUISE" or "STOP_PATROL")
            {
                _db.CompleteRunningTasks(robotId, "CRUISE", "STOPPED", "Dừng tuần tra");
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
            else if (cmd is "RETURN_HOME" or "START_CHARGE" or "CHARGE" or "GOTO_CHARGE")
            {
                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = robotId,
                    TaskType = "CHARGE",
                    TaskName = "Quay về trạm sạc",
                    PointsSummary = "Charging Point",
                    Loops = 0,
                    Status = "RUNNING",
                    Issuer = issuer
                });
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
            else if (cmd is "MULTI_DELIVERY")
            {
                string ptsSummary = "";
                try
                {
                    using var doc = JsonDocument.Parse(param);
                    if (doc.RootElement.TryGetProperty("stops", out var stopsEl) && stopsEl.ValueKind == JsonValueKind.Array)
                    {
                        var pts = new List<string>();
                        foreach (var p in stopsEl.EnumerateArray())
                        {
                            var s = p.GetString();
                            if (!string.IsNullOrWhiteSpace(s)) pts.Add(s);
                        }
                        ptsSummary = string.Join(" → ", pts);
                    }
                }
                catch { }
                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = robotId,
                    TaskType = "NAVIGATE",
                    TaskName = "Giao hàng đa điểm",
                    PointsSummary = ptsSummary,
                    Loops = 1,
                    Status = "RUNNING",
                    Issuer = issuer
                });
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
            else if (cmd is "EMERGENCY_STOP" or "STOP")
            {
                _db.CompleteRunningTasks(robotId, null, "STOPPED", "Dừng khẩn cấp (E-Stop)");
                _db.LogTaskStart(new TaskHistoryItem
                {
                    RobotId = robotId,
                    TaskType = "ESTOP",
                    TaskName = "Dừng khẩn cấp (E-Stop)",
                    PointsSummary = "",
                    Loops = 0,
                    EndTime = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"),
                    DurationSeconds = 0,
                    Status = "COMPLETED",
                    Issuer = issuer
                }, closePreviousRunning: false);
                await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
            }
        }
        catch (Exception ex)
        {
            _logger.LogWarning(ex, "LogDispatchedTaskAsync error for {RobotId}", robotId);
        }
    }

    /// <summary>
    /// Push active advertisement playlist and configuration to target robot(s) over WebSocket
    /// </summary>
    public async Task<int> PushAdsToRobotsAsync(string? targetRobotId, string baseUrl)
    {
        var cfg = _db.GetAdConfig(targetRobotId);
        var adsPayload = new
        {
            enabled = cfg.Enabled,
            intervalSec = cfg.IntervalSec,
            ads = cfg.Ads.Where(a => a.IsEnabled).Select(a => new
            {
                id = a.Id,
                title = a.Title,
                fileName = a.FileName,
                url = a.Url.StartsWith("http", StringComparison.OrdinalIgnoreCase)
                    ? a.Url
                    : $"{baseUrl.TrimEnd('/')}/{a.Url.TrimStart('/')}"
            }).ToList()
        };

        string paramJson = System.Text.Json.JsonSerializer.Serialize(adsPayload);
        int sentCount = 0;

        if (!string.IsNullOrWhiteSpace(targetRobotId))
        {
            bool ok = await SendCommandToRobotAsync(targetRobotId, new CloudCommandPacket
            {
                CommandType = "SYNC_ADS",
                TargetRobotId = targetRobotId,
                Parameter = paramJson,
                Issuer = "CloudAdsManager"
            });
            if (ok) sentCount = 1;
        }
        else
        {
            foreach (var kvp in _robotSockets)
            {
                if (kvp.Value.State == WebSocketState.Open)
                {
                    await SendOutboundMessageAsync(kvp.Value, new RobotOutboundMessage
                    {
                        Type = "COMMAND",
                        Command = "SYNC_ADS",
                        Parameter = paramJson,
                        Issuer = "CloudAdsManager",
                        Timestamp = DateTime.UtcNow
                    });
                    sentCount++;
                }
            }
        }

        _logger.LogInformation("Pushed {Count} ads (enabled={Enabled}) to {Sent} robot(s)", cfg.Ads.Count, cfg.Enabled, sentCount);
        return sentCount;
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
