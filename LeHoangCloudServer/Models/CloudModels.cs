using System;
using System.Collections.Generic;

namespace LeHoangCloudServer.Models;

public class CloudRobotItem
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string Model { get; set; } = "OrionStar Mini";
    public string OrgId { get; set; } = string.Empty;
    public string OrgName { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string SiteName { get; set; } = string.Empty;
    public string Ip { get; set; } = string.Empty;
    public int Port { get; set; } = 8899;
    public string Status { get; set; } = "Offline"; // Online, Charging, Offline, EmergencyStop
    public string StatusColor { get; set; } = "#64748B";
    public int Battery { get; set; } = 100;
    public bool IsCharging { get; set; } = false;
    public string BatteryText { get; set; } = "100%";
    public string BatteryColor { get; set; } = "#10B981";
    public string AssignedMap { get; set; } = "default_floor";
    public List<string> AvailableMaps { get; set; } = new();
    public double PoseX { get; set; } = 0.0;
    public double PoseY { get; set; } = 0.0;
    public double PoseAngle { get; set; } = 0.0;
    public string ActiveMode { get; set; } = "Standby";
    public string AppVersion { get; set; } = string.Empty;
    public DateTime LastSeen { get; set; } = DateTime.UtcNow;
}

public class CloudOrganization
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string Code { get; set; } = string.Empty;
}

public class CloudSite
{
    public string Id { get; set; } = string.Empty;
    public string OrganizationId { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string Code { get; set; } = string.Empty;
    public string Address { get; set; } = string.Empty;
    public string Phone { get; set; } = string.Empty;
}

public class FleetSummaryDto
{
    public int TotalOrganizations { get; set; }
    public int TotalSites { get; set; }
    public int TotalRobots { get; set; }
    public int OnlineRobots { get; set; }
    public int ChargingRobots { get; set; }
    public int OfflineRobots { get; set; }
    public int AvgBattery { get; set; }
    public int ActiveOrders { get; set; }
    public DateTime ServerTime { get; set; } = DateTime.UtcNow;
}

public class RobotTelemetryPacket
{
    public string RobotId { get; set; } = string.Empty;
    public string OrgId { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string Status { get; set; } = "Online";
    public int Battery { get; set; }
    public bool IsCharging { get; set; }
    public string MapName { get; set; } = string.Empty;
    public double PoseX { get; set; }
    public double PoseY { get; set; }
    public double PoseAngle { get; set; }
    public string ActiveMode { get; set; } = "Standby";
    public string AppVersion { get; set; } = string.Empty;
    public long Timestamp { get; set; } = DateTimeOffset.UtcNow.ToUnixTimeSeconds();
}

public class CloudCommandPacket
{
    public string TargetRobotId { get; set; } = string.Empty;
    public string CommandType { get; set; } = string.Empty; // EMERGENCY_STOP, RETURN_HOME, NAVIGATE, SWITCH_MAP, REBOOT
    public string Parameter { get; set; } = string.Empty;
    public string Issuer { get; set; } = "CloudWebAdmin";
    public DateTime IssuedAt { get; set; } = DateTime.UtcNow;
}

public class FleetAlertItem
{
    public string Id { get; set; } = Guid.NewGuid().ToString("N")[..8];
    public string RobotId { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string SiteName { get; set; } = string.Empty;
    public string AlertType { get; set; } = "INFO"; // WARNING, ERROR, SUCCESS, INFO
    public string Message { get; set; } = string.Empty;
    public DateTime Timestamp { get; set; } = DateTime.UtcNow;
}

public class CloudUserAccountItem
{
    public string Id { get; set; } = string.Empty;
    public string Username { get; set; } = string.Empty;
    public string? Password { get; set; }
    public string FullName { get; set; } = string.Empty;
    public string Email { get; set; } = string.Empty;
    public string Role { get; set; } = "SuperAdmin";
    public string? OrganizationId { get; set; }
    public string? OrganizationName { get; set; }
    public string? SiteId { get; set; }
    public string? SiteName { get; set; }
    public bool IsActive { get; set; } = true;
    public string AvatarInitials => GetInitials(FullName);

    private static string GetInitials(string name)
    {
        if (string.IsNullOrWhiteSpace(name)) return "QH";
        var parts = name.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries);
        if (parts.Length == 1) return parts[0][..Math.Min(2, parts[0].Length)].ToUpper();
        return $"{parts[0][0]}{parts[^1][0]}".ToUpper();
    }
}

public class CloudLoginRequest
{
    public string Username { get; set; } = string.Empty;
    public string Password { get; set; } = string.Empty;
}

public class MapStationItem
{
    public string Name { get; set; } = string.Empty;
    public double X { get; set; }
    public double Y { get; set; }
    public double Theta { get; set; }
    public string Icon { get; set; } = "📍";
    public string Type { get; set; } = "delivery"; // charge, dock, elevator, standby, delivery
}

public class CloudMapInfo
{
    public string MapName { get; set; } = "tầng 2-1110154527";
    public string ImageUrl { get; set; } = "img/default_map_hd.png";
    public double MinX { get; set; } = -2.0;
    public double MaxX { get; set; } = 6.0;
    public double MinY { get; set; } = -2.0;
    public double MaxY { get; set; } = 13.0;
    public List<MapStationItem> Stations { get; set; } = new();
}

public class PairingTicket
{
    public string PairCode { get; set; } = string.Empty;
    public string OrgId { get; set; } = string.Empty;
    public string OrgName { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string SiteName { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string Model { get; set; } = "OrionStar Mini";
    public DateTime CreatedAt { get; set; } = DateTime.UtcNow;
    public DateTime ExpiresAt { get; set; } = DateTime.UtcNow.AddMinutes(15);
    public bool IsClaimed { get; set; } = false;
    public string? ClaimedByRobotId { get; set; }
}

public class GeneratePairingRequest
{
    public string OrgId { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string Model { get; set; } = "OrionStar Mini";
}

public class GeneratePairingResponse
{
    public bool Success { get; set; }
    public string PairCode { get; set; } = string.Empty;
    public string QrData { get; set; } = string.Empty;
    public string ServerWsUrl { get; set; } = string.Empty;
    public DateTime ExpiresAt { get; set; }
    public string Message { get; set; } = string.Empty;
}

public class SaveStationsRequest
{
    public string MapName { get; set; } = string.Empty;
    public List<MapStationItem> Stations { get; set; } = new();
}

public class RobotInboundMessage
{
    public string Type { get; set; } = string.Empty;
    public string? RobotId { get; set; }
    public string? DeviceToken { get; set; }
    public string? PairCode { get; set; }
    public string? Name { get; set; }
    public string? Model { get; set; }
    public string? Sn { get; set; }
    public string? Ip { get; set; }
    public int Battery { get; set; }
    public bool IsCharging { get; set; }
    public string? Status { get; set; }
    public string? ActiveMode { get; set; }
    public string? MapName { get; set; }
    public double PoseX { get; set; }
    public double PoseY { get; set; }
    public double PoseAngle { get; set; }
    public bool EmergencyStop { get; set; }
    public string? AlertType { get; set; }
    public string? Message { get; set; }
    public string? AppVersion { get; set; }
    public string? TaskType { get; set; }
    public string? Notes { get; set; }
    public string? HealthJson { get; set; }
    public string? FrameBase64 { get; set; }
    public int Width { get; set; }
    public int Height { get; set; }
    public string? CameraId { get; set; }
    public List<string>? AvailableMaps { get; set; }
}

public class RobotOutboundMessage
{
    public string Type { get; set; } = string.Empty;
    public bool Success { get; set; }
    public string? Message { get; set; }
    public string? DeviceToken { get; set; }
    public string? RobotId { get; set; }
    public string? OrgId { get; set; }
    public string? OrgName { get; set; }
    public string? SiteId { get; set; }
    public string? SiteName { get; set; }
    public string? Command { get; set; }
    public string? Parameter { get; set; }
    public string? Issuer { get; set; }
    public DateTime Timestamp { get; set; } = DateTime.UtcNow;
}

public class AdMediaItem
{
    public string Id { get; set; } = string.Empty;
    public string Title { get; set; } = string.Empty;
    public string FileName { get; set; } = string.Empty;
    public string Url { get; set; } = string.Empty;
    public string TargetRobotId { get; set; } = string.Empty;
    public bool IsEnabled { get; set; } = true;
    public string CreatedAt { get; set; } = string.Empty;
}

public class AdConfigDto
{
    public string TargetRobotId { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public bool Enabled { get; set; } = true;
    public int IntervalSec { get; set; } = 5;
    public List<AdMediaItem> Ads { get; set; } = new();
}

public class AdConfigUpdateRequest
{
    public string? TargetRobotId { get; set; }
    public bool Enabled { get; set; } = true;
    public int IntervalSec { get; set; } = 5;
}

public class PushAdsRequest
{
    public string? TargetRobotId { get; set; }
    public string? ContextId { get; set; }
}

public class AdContextItem
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string TargetRobotId { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public bool Enabled { get; set; } = true;
    public int IntervalSec { get; set; } = 5;
    public List<AdMediaItem> Ads { get; set; } = new();
    public string CreatedAt { get; set; } = string.Empty;
    public string UpdatedAt { get; set; } = string.Empty;
}

public class PatrolRouteItem
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string RobotId { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string MapName { get; set; } = string.Empty;
    public List<string> Points { get; set; } = new();
    public int Loops { get; set; } = 1; // 1, 3, or -1 (infinite)
    public int DwellSeconds { get; set; } = 3;
    public double Speed { get; set; } = 0.6; // m/s (0.2 - 1.2)
    public string CreatedAt { get; set; } = string.Empty;
    public string UpdatedAt { get; set; } = string.Empty;
}

public class PatrolControlRequest
{
    public string? RobotId { get; set; }
}

public class FleetScheduleItem
{
    public string Id { get; set; } = string.Empty;
    public string Name { get; set; } = string.Empty;
    public string TimeOfDay { get; set; } = "08:30"; // HH:mm
    public string DaysOfWeek { get; set; } = "ALL";  // "ALL" or comma-separated 0..6 (0=Sun..6=Sat)
    public string RobotId { get; set; } = string.Empty;
    public string ActionType { get; set; } = "START_CRUISE"; // START_CRUISE, STOP_CRUISE, RETURN_HOME, SWITCH_ADS, NAVIGATE, SPEAK
    public string TargetRefId { get; set; } = string.Empty;  // PatrolRouteId or AdContextId
    public string TargetParam { get; set; } = string.Empty;  // Station name or TTS text
    public bool Enabled { get; set; } = true;
    public string LastRunDate { get; set; } = string.Empty;  // yyyy-MM-dd
    public string LastRunStatus { get; set; } = string.Empty;
    public string CreatedAt { get; set; } = string.Empty;
}

public class TaskHistoryItem
{
    public string Id { get; set; } = string.Empty;
    public string RobotId { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string SiteId { get; set; } = string.Empty;
    public string TaskType { get; set; } = string.Empty; // CRUISE, NAVIGATE, CHARGE, STOP_CRUISE, ESTOP
    public string TaskName { get; set; } = string.Empty;
    public string PointsSummary { get; set; } = string.Empty;
    public int Loops { get; set; } = 0;
    public string StartTime { get; set; } = string.Empty; // yyyy-MM-dd HH:mm:ss
    public string EndTime { get; set; } = string.Empty;   // yyyy-MM-dd HH:mm:ss
    public int DurationSeconds { get; set; } = 0;
    public string Status { get; set; } = "COMPLETED";     // RUNNING, COMPLETED, STOPPED, FAILED
    public string Issuer { get; set; } = "CloudAdmin";
    public string Notes { get; set; } = string.Empty;
}

public class TaskHistorySummary
{
    public int TotalTasks { get; set; }
    public int CruiseTasks { get; set; }
    public int TotalCruiseLoops { get; set; }
    public int NavigateTasks { get; set; }
    public int ChargeCount { get; set; }
    public int CompletedTasks { get; set; }
    public int TotalActiveSeconds { get; set; }
}

public class TtsPresetItem
{
    public string Id { get; set; } = string.Empty;
    public string Label { get; set; } = string.Empty;
    public string Text { get; set; } = string.Empty;
    public string CreatedAt { get; set; } = string.Empty;
}

public class MultiDeliveryRequest
{
    public string RobotId { get; set; } = string.Empty;
    public List<string> Stops { get; set; } = new();
    public bool ReturnStandby { get; set; } = true;
    public int DwellSeconds { get; set; } = 8;
}

public class OtaPushRequest
{
    public string? RobotId { get; set; }
    public string FileName { get; set; } = string.Empty;
    public string Version { get; set; } = string.Empty;
    public string Notes { get; set; } = string.Empty;
}

public class QrCallRequest
{
    public string Station { get; set; } = string.Empty;
    public string? SiteId { get; set; }
    public string? RobotId { get; set; }
    public string Action { get; set; } = "CALL"; // CALL, CLEAR_TABLE, ASSIST
    public string? Note { get; set; }
}

public class BlackboxTrailPoint
{
    public long Id { get; set; }
    public string RobotId { get; set; } = string.Empty;
    public string Timestamp { get; set; } = string.Empty;
    public long EpochMs { get; set; }
    public double PoseX { get; set; }
    public double PoseY { get; set; }
    public double PoseAngle { get; set; }
    public int Battery { get; set; }
    public bool IsCharging { get; set; }
    public string Status { get; set; } = string.Empty;
    public string ActiveMode { get; set; } = string.Empty;
    public string MapName { get; set; } = string.Empty;
}

public class RobotHealthSnapshot
{
    public bool LidarOk { get; set; } = true;
    public string LidarStatus { get; set; } = "Chưa có dữ liệu";
    public bool SlamOk { get; set; } = true;
    public bool SlamPoseValid { get; set; }
    public string SlamMapName { get; set; } = string.Empty;
    public int SlamStationCount { get; set; }
    public bool CameraOk { get; set; } = true;
    public int CameraCount { get; set; }
    public int BatteryPercent { get; set; }
    public double BatteryTempC { get; set; }
    public int BatteryVoltageMv { get; set; }
    public string BatteryHealth { get; set; } = "Unknown";
    public bool IsCharging { get; set; }
    public bool EmergencyStop { get; set; }
    public bool CoreServiceConnected { get; set; }
    public long RamFreeMb { get; set; }
    public long RamTotalMb { get; set; }
    public double StorageFreeGb { get; set; }
    public double StorageTotalGb { get; set; }
    public int WifiRssiDbm { get; set; }
    public int WifiLinkMbps { get; set; }
    public string AndroidVersion { get; set; } = string.Empty;
    public string HardwareModel { get; set; } = string.Empty;
    public string AppVersion { get; set; } = string.Empty;
    public int SessionNavErrors { get; set; }
    public int SessionObstacleJams { get; set; }
    public string UpdatedAt { get; set; } = string.Empty;
}

public class RobotMaintenanceSummary
{
    public string RobotId { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string Model { get; set; } = string.Empty;
    public string Status { get; set; } = "Offline";
    public double TotalOperatingHours { get; set; }
    public double TotalDistanceMeters { get; set; }
    public int WeeklyNavErrors { get; set; }
    public int WeeklyObstacleJams { get; set; }
    public double? BatteryDrainRatePerHour { get; set; }
    public int HealthScore { get; set; } = 100;
    public string HealthGrade { get; set; } = "Tốt";
    public double HoursSinceLastMaintenance { get; set; }
    public double MaintenanceIntervalHours { get; set; } = 120.0;
    public string LastMaintenanceAt { get; set; } = string.Empty;
    public string LastMaintenanceNote { get; set; } = string.Empty;
    public List<string> Warnings { get; set; } = new();
    public RobotHealthSnapshot? Subsystems { get; set; }
}

public class PredictiveMaintenanceReport
{
    public int TotalRobots { get; set; }
    public double AverageHealthScore { get; set; }
    public int RobotsNeedingMaintenance { get; set; }
    public int TotalWeeklyObstacles { get; set; }
    public List<RobotMaintenanceSummary> Robots { get; set; } = new();
}

public class MaintenanceCompleteRequest
{
    public string? Note { get; set; }
}

public static class MqttIdHelper
{
    public static string Normalize(string? raw, string fallback = "default")
    {
        if (string.IsNullOrWhiteSpace(raw)) return fallback;
        var sb = new System.Text.StringBuilder();
        foreach (char ch in raw.Trim().ToLowerInvariant())
        {
            if ((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9') || ch == '_' || ch == '-')
                sb.Append(ch);
            else if (ch == ' ' || ch == '.' || ch == ':')
                sb.Append('-');
        }
        string res = sb.ToString().Trim('-', '_');
        if (string.IsNullOrEmpty(res)) res = fallback;
        if (!((res[0] >= 'a' && res[0] <= 'z') || (res[0] >= '0' && res[0] <= '9')))
            res = "id-" + res;
        return res.Length > 64 ? res[..64] : res;
    }
}

public class ElevatorFloorMapping
{
    public string FloorId { get; set; } = "1";
    public string FloorLabel { get; set; } = "Tầng 1";
    public string MapName { get; set; } = string.Empty;
    public string InsideCabinPoint { get; set; } = "TrongThangMay";
    public string OutsideWaitingPoint { get; set; } = "ChoThangMay";
}

public class ElevatorItem
{
    public string StoreId { get; set; } = string.Empty;
    public string ElevatorId { get; set; } = "lift-01";
    public string Name { get; set; } = string.Empty;
    public List<string> Floors { get; set; } = new() { "1", "2" };
    public List<ElevatorFloorMapping> FloorMappings { get; set; } = new();
    public string ControllerUsername { get; set; } = string.Empty;
    public string ControllerPassword { get; set; } = string.Empty;
    public bool Enabled { get; set; } = true;
    public bool UseSimulator { get; set; } = true;
    public string UpdatedAt { get; set; } = string.Empty;
}

public class ElevatorBindingItem
{
    public string StoreId { get; set; } = string.Empty;
    public string ElevatorId { get; set; } = string.Empty;
    public string RobotId { get; set; } = string.Empty;
    public string RawRobotId { get; set; } = string.Empty;
    public string RobotName { get; set; } = string.Empty;
    public string MqttUsername { get; set; } = string.Empty;
    public string MqttPassword { get; set; } = string.Empty;
    public bool Enabled { get; set; } = true;
    public string UpdatedAt { get; set; } = string.Empty;
}

public class ElevatorGroupBindRequest
{
    public string StoreId { get; set; } = string.Empty;
    public string ElevatorId { get; set; } = string.Empty;
    public List<string> RobotIds { get; set; } = new();
    public bool Enabled { get; set; } = true;
}


