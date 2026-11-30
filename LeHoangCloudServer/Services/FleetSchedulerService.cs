using System;
using System.Linq;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;
using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Models;
using Microsoft.AspNetCore.SignalR;
using Microsoft.Extensions.Hosting;
using Microsoft.Extensions.Logging;

namespace LeHoangCloudServer.Services;

public class FleetSchedulerService : BackgroundService
{
    private readonly CloudDatabaseService _db;
    private readonly RobotWebSocketService _wsService;
    private readonly IHubContext<FleetHub> _hubContext;
    private readonly ILogger<FleetSchedulerService> _logger;

    public FleetSchedulerService(
        CloudDatabaseService db,
        RobotWebSocketService wsService,
        IHubContext<FleetHub> hubContext,
        ILogger<FleetSchedulerService> logger)
    {
        _db = db;
        _wsService = wsService;
        _hubContext = hubContext;
        _logger = logger;
    }

    protected override async Task ExecuteAsync(CancellationToken stoppingToken)
    {
        _logger.LogInformation("FleetSchedulerService started (checking every 15s).");
        while (!stoppingToken.IsCancellationRequested)
        {
            try
            {
                await CheckAndRunDueSchedulesAsync();
            }
            catch (Exception ex)
            {
                _logger.LogError(ex, "FleetSchedulerService loop error");
            }
            await Task.Delay(TimeSpan.FromSeconds(15), stoppingToken);
        }
    }

    private async Task CheckAndRunDueSchedulesAsync()
    {
        var now = DateTime.Now;
        string hhmm = now.ToString("HH:mm");
        string today = now.ToString("yyyy-MM-dd");
        string dow = ((int)now.DayOfWeek).ToString(); // 0=Sun .. 6=Sat

        var schedules = _db.GetSchedules();
        foreach (var s in schedules)
        {
            if (!s.Enabled) continue;
            if (!string.Equals(s.TimeOfDay, hhmm, StringComparison.Ordinal)) continue;
            if (string.Equals(s.LastRunDate, today, StringComparison.Ordinal)) continue;

            if (!string.Equals(s.DaysOfWeek, "ALL", StringComparison.OrdinalIgnoreCase))
            {
                var days = s.DaysOfWeek.Split(',', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries);
                if (!days.Contains(dow)) continue;
            }

            // Mark immediately to prevent double-trigger within the same minute
            _db.UpdateScheduleLastRun(s.Id, today, $"{now:dd/MM HH:mm} Đang chạy...");
            await ExecuteScheduleAsync(s, today, now);
        }
    }

    public async Task<(bool Success, string Message)> ExecuteScheduleAsync(FleetScheduleItem s, string? runDateOverride = null, DateTime? nowOverride = null)
    {
        var now = nowOverride ?? DateTime.Now;
        string today = runDateOverride ?? s.LastRunDate ?? "";
        bool ok = false;
        string detail = "";

        try
        {
            string action = (s.ActionType ?? "").Trim().ToUpperInvariant();
            string robotId = (s.RobotId ?? "").Trim();

            switch (action)
            {
                case "START_CRUISE":
                {
                    var route = _db.GetPatrolRouteById(s.TargetRefId);
                    if (route == null)
                    {
                        detail = "Không tìm thấy tuyến tuần tra";
                        break;
                    }
                    string targetRobot = !string.IsNullOrWhiteSpace(robotId) ? robotId : route.RobotId;
                    string paramJson = JsonSerializer.Serialize(new
                    {
                        routeId = route.Id,
                        routeName = route.Name,
                        points = route.Points,
                        loops = route.Loops,
                        dwellSeconds = route.DwellSeconds,
                        speed = route.Speed > 0 ? route.Speed : 0.6
                    });
                    ok = await _wsService.SendCommandToRobotAsync(targetRobot, new CloudCommandPacket
                    {
                        CommandType = "START_CRUISE",
                        TargetRobotId = targetRobot,
                        Parameter = paramJson,
                        Issuer = "Scheduler"
                    });
                    detail = ok ? $"Đã chạy tuyến '{route.Name}'" : $"Robot {targetRobot} offline";
                    break;
                }
                case "STOP_CRUISE":
                {
                    ok = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
                    {
                        CommandType = "STOP_CRUISE",
                        TargetRobotId = robotId,
                        Parameter = "",
                        Issuer = "Scheduler"
                    });
                    detail = ok ? "Đã dừng tuần tra" : $"Robot {robotId} offline";
                    break;
                }
                case "RETURN_HOME":
                {
                    ok = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
                    {
                        CommandType = "RETURN_HOME",
                        TargetRobotId = robotId,
                        Parameter = "START_CHARGE",
                        Issuer = "Scheduler"
                    });
                    detail = ok ? "Đã gọi về trạm sạc" : $"Robot {robotId} offline";
                    break;
                }
                case "SWITCH_ADS":
                {
                    var applied = _db.ApplyContextToRobot(s.TargetRefId, string.IsNullOrWhiteSpace(robotId) ? null : robotId);
                    if (applied == null)
                    {
                        detail = "Không tìm thấy ngữ cảnh quảng cáo";
                        break;
                    }
                    string effectiveRobot = string.IsNullOrWhiteSpace(robotId) ? applied.TargetRobotId : robotId;
                    string baseUrl = Environment.GetEnvironmentVariable("PUBLIC_BASE_URL") ?? "http://192.168.0.123:5050";
                    int sent = await _wsService.PushAdsToRobotsAsync(effectiveRobot, baseUrl);
                    await _hubContext.Clients.All.SendAsync("OnAdsUpdated", applied);
                    ok = sent > 0;
                    detail = $"Đã đẩy ngữ cảnh tới {sent} robot";
                    break;
                }
                case "NAVIGATE":
                {
                    string param = s.TargetParam ?? "";
                    ok = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
                    {
                        CommandType = "NAVIGATE",
                        TargetRobotId = robotId,
                        Parameter = param,
                        Issuer = "Scheduler"
                    });
                    detail = ok ? $"Điều hướng tới '{param}'" : $"Robot {robotId} offline";
                    break;
                }
                case "SPEAK":
                {
                    ok = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
                    {
                        CommandType = "SPEAK",
                        TargetRobotId = robotId,
                        Parameter = s.TargetParam ?? "",
                        Issuer = "Scheduler"
                    });
                    detail = ok ? "Đã phát thông báo TTS" : $"Robot {robotId} offline";
                    break;
                }
                default:
                    detail = $"Hành động không hỗ trợ: {action}";
                    break;
            }
        }
        catch (Exception ex)
        {
            detail = ex.Message;
        }

        string statusText = $"{now:dd/MM HH:mm} • {(ok ? "OK" : "Lỗi")}: {detail}";
        _db.UpdateScheduleLastRun(s.Id, today, statusText);

        var alert = new FleetAlertItem
        {
            RobotId = s.RobotId,
            RobotName = string.IsNullOrEmpty(s.RobotId) ? "Hệ thống" : s.RobotId,
            AlertType = ok ? "INFO" : "WARNING",
            Message = $"⏰ Lịch '{s.Name}': {detail}",
            Timestamp = DateTime.UtcNow
        };
        _db.AddAlert(alert);
        await _hubContext.Clients.All.SendAsync("OnAlertReceived", alert);
        await _hubContext.Clients.All.SendAsync("OnSchedulesUpdated", _db.GetSchedules());

        return (ok, detail);
    }
}
