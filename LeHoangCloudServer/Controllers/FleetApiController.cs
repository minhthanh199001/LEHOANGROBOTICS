using System;
using System.Collections.Generic;
using System.Threading.Tasks;
using LeHoangCloudServer.Hubs;
using LeHoangCloudServer.Models;
using LeHoangCloudServer.Services;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Mvc;
using Microsoft.AspNetCore.SignalR;

namespace LeHoangCloudServer.Controllers;

[ApiController]
[Authorize]
[Route("api/fleet")]
public class FleetApiController : ControllerBase
{
    private readonly CloudDatabaseService _db;
    private readonly IHubContext<FleetHub> _hubContext;
    private readonly RobotWebSocketService _wsService;
    private readonly JwtTokenService _jwt;
    private readonly FleetSchedulerService _scheduler;
    private readonly MqttBrokerService _mqttBroker;
    private readonly ElevatorControllerService _elevatorCtrl;

    public FleetApiController(
        CloudDatabaseService db,
        IHubContext<FleetHub> hubContext,
        RobotWebSocketService wsService,
        JwtTokenService jwt,
        FleetSchedulerService scheduler,
        MqttBrokerService mqttBroker,
        ElevatorControllerService elevatorCtrl)
    {
        _db = db;
        _hubContext = hubContext;
        _wsService = wsService;
        _jwt = jwt;
        _scheduler = scheduler;
        _mqttBroker = mqttBroker;
        _elevatorCtrl = elevatorCtrl;
    }

    private (bool isGlobalAdmin, string orgId, string siteId) GetCallerScope()
    {
        string role = User?.FindFirst(System.Security.Claims.ClaimTypes.Role)?.Value ?? "SuperAdmin";
        string orgId = User?.FindFirst("orgId")?.Value ?? "";
        string siteId = User?.FindFirst("siteId")?.Value ?? "";
        bool isGlobal = (string.Equals(role, "SuperAdmin", StringComparison.OrdinalIgnoreCase)
            || string.Equals(role, "Admin", StringComparison.OrdinalIgnoreCase))
            && string.IsNullOrWhiteSpace(siteId)
            && string.IsNullOrWhiteSpace(orgId);
        return (isGlobal, orgId, siteId);
    }

    private (string? orgId, string? siteId) ResolveEffectiveScope(string? requestedOrgId, string? requestedSiteId)
    {
        var scope = GetCallerScope();
        if (scope.isGlobalAdmin) return (requestedOrgId, requestedSiteId);
        string? effOrg = !string.IsNullOrWhiteSpace(scope.orgId) ? scope.orgId : requestedOrgId;
        string? effSite = !string.IsNullOrWhiteSpace(scope.siteId) ? scope.siteId : requestedSiteId;
        return (effOrg, effSite);
    }

    private HashSet<string> GetAllowedRobotIds(string? orgId, string? siteId)
    {
        return new HashSet<string>(_db.GetAllRobots(orgId, siteId).Select(r => r.Id), StringComparer.OrdinalIgnoreCase);
    }

    private List<PatrolRouteItem> FilterPatrolRoutes(List<PatrolRouteItem> routes, string? orgId, string? siteId)
    {
        if (string.IsNullOrWhiteSpace(orgId) && string.IsNullOrWhiteSpace(siteId)) return routes;
        var allowedRobots = GetAllowedRobotIds(orgId, siteId);
        return routes.Where(r =>
            (!string.IsNullOrWhiteSpace(siteId) && string.Equals(r.SiteId, siteId, StringComparison.OrdinalIgnoreCase))
            || (!string.IsNullOrWhiteSpace(r.RobotId) && allowedRobots.Contains(r.RobotId))
        ).ToList();
    }

    private List<FleetScheduleItem> FilterSchedules(List<FleetScheduleItem> list, string? orgId, string? siteId)
    {
        if (string.IsNullOrWhiteSpace(orgId) && string.IsNullOrWhiteSpace(siteId)) return list;
        var allowedRobots = GetAllowedRobotIds(orgId, siteId);
        return list.Where(s => !string.IsNullOrWhiteSpace(s.RobotId) && allowedRobots.Contains(s.RobotId)).ToList();
    }

    private List<AdContextItem> FilterAdContexts(List<AdContextItem> list, string? orgId, string? siteId)
    {
        if (string.IsNullOrWhiteSpace(orgId) && string.IsNullOrWhiteSpace(siteId)) return list;
        var allowedRobots = GetAllowedRobotIds(orgId, siteId);
        return list.Where(c =>
            (!string.IsNullOrWhiteSpace(siteId) && string.Equals(c.SiteId, siteId, StringComparison.OrdinalIgnoreCase))
            || (!string.IsNullOrWhiteSpace(c.TargetRobotId) && allowedRobots.Contains(c.TargetRobotId))
        ).ToList();
    }

    [HttpGet("summary")]
    public ActionResult<FleetSummaryDto> GetSummary([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var scope = GetCallerScope();
        if (!scope.isGlobalAdmin)
        {
            if (!string.IsNullOrWhiteSpace(scope.orgId)) orgId = scope.orgId;
            if (!string.IsNullOrWhiteSpace(scope.siteId)) siteId = scope.siteId;
        }
        return Ok(_db.GetFleetSummary(orgId, siteId));
    }

    [HttpGet("organizations")]
    public ActionResult<List<CloudOrganization>> GetOrganizations([FromQuery] string? orgId = null)
    {
        return Ok(_db.GetOrganizations(orgId));
    }

    [HttpPost("organizations")]
    public async Task<IActionResult> SaveOrganization([FromBody] CloudOrganization org)
    {
        _db.SaveOrganization(org);
        await _hubContext.Clients.All.SendAsync("OnOrganizationsUpdated", _db.GetOrganizations());
        return Ok(new { success = true, organization = org });
    }

    [HttpDelete("organizations/{id}")]
    public async Task<IActionResult> DeleteOrganization(string id)
    {
        _db.DeleteOrganization(id);
        await _hubContext.Clients.All.SendAsync("OnOrganizationsUpdated", _db.GetOrganizations());
        return Ok(new { success = true, id });
    }

    [HttpGet("sites")]
    public ActionResult<List<CloudSite>> GetSites([FromQuery] string? orgId = null)
    {
        return Ok(_db.GetSites(orgId));
    }

    [HttpPost("sites")]
    public async Task<IActionResult> SaveSite([FromBody] CloudSite site)
    {
        _db.SaveSite(site);
        await _hubContext.Clients.All.SendAsync("OnSitesUpdated", _db.GetSites());
        return Ok(new { success = true, site });
    }

    [HttpDelete("sites/{id}")]
    public async Task<IActionResult> DeleteSite(string id)
    {
        _db.DeleteSite(id);
        await _hubContext.Clients.All.SendAsync("OnSitesUpdated", _db.GetSites());
        return Ok(new { success = true, id });
    }

    [HttpGet("robots")]
    public ActionResult<List<CloudRobotItem>> GetRobots([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var scope = GetCallerScope();
        if (!scope.isGlobalAdmin)
        {
            if (!string.IsNullOrWhiteSpace(scope.orgId)) orgId = scope.orgId;
            if (!string.IsNullOrWhiteSpace(scope.siteId)) siteId = scope.siteId;
        }
        return Ok(_db.GetAllRobots(orgId, siteId));
    }

    [HttpPost("robots")]
    public async Task<IActionResult> UpsertRobot([FromBody] CloudRobotItem robot)
    {
        _db.SaveRobot(robot);
        await _hubContext.Clients.All.SendAsync("OnRobotUpserted", robot);
        return Ok(new { success = true, robot });
    }

    [HttpDelete("robots/{id}")]
    public async Task<IActionResult> DeleteRobot(string id)
    {
        var decodedId = System.Net.WebUtility.UrlDecode(id);
        _db.DeleteRobot(decodedId);
        await _hubContext.Clients.All.SendAsync("OnRobotDeleted", decodedId);
        return Ok(new { success = true, id = decodedId });
    }

    [HttpGet("alerts")]
    public ActionResult<List<FleetAlertItem>> GetAlerts([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        return Ok(_db.GetRecentAlerts(eff.orgId, eff.siteId));
    }

    [HttpPost("telemetry")]
    public async Task<IActionResult> IngestTelemetry([FromBody] RobotTelemetryPacket packet)
    {
        _db.UpdateRobotTelemetry(packet);
        await _hubContext.Clients.All.SendAsync("OnTelemetryUpdated", packet);
        return Ok(new { success = true, receivedAt = DateTime.UtcNow });
    }

    [HttpPost("command")]
    public async Task<IActionResult> SendCommand([FromBody] CloudCommandPacket command)
    {
        // 1. Send via direct Robot WebSocket if connected
        bool deliveredViaWs = await _wsService.SendCommandToRobotAsync(command.TargetRobotId, command);

        // 2. Also broadcast to SignalR EdgeNodes
        await _hubContext.Clients.Group("EdgeNodes").SendAsync("OnCloudCommandReceived", command);
        
        _db.AddAlert(new FleetAlertItem
        {
            RobotId = command.TargetRobotId,
            AlertType = "WARNING",
            Message = $"Lệnh [{command.CommandType}] đã gửi tới robot {command.TargetRobotId}" + (deliveredViaWs ? " (qua Cloud WebSocket)" : ""),
            Timestamp = DateTime.UtcNow
        });
        return Ok(new { success = true, deliveredViaWs, message = $"Command {command.CommandType} queued for {command.TargetRobotId}" });
    }

    [HttpPost("pairing/generate")]
    public ActionResult<GeneratePairingResponse> GeneratePairingTicket([FromBody] GeneratePairingRequest request)
    {
        string host = Request.Host.Value;
        string scheme = Request.Scheme;
        string fullHost = $"{scheme}://{host}";
        var response = _wsService.GeneratePairingTicket(request, fullHost);
        return Ok(response);
    }

    [HttpGet("pairing/tickets")]
    public ActionResult<List<PairingTicket>> GetPairingTickets()
    {
        return Ok(_wsService.GetActiveTickets());
    }

    [HttpGet("users")]
    public ActionResult<List<CloudUserAccountItem>> GetUsers()
    {
        return Ok(_db.GetUserAccounts());
    }

    [HttpPost("users")]
    public async Task<IActionResult> SaveUser([FromBody] CloudUserAccountItem user)
    {
        _db.SaveUserAccount(user);
        await _hubContext.Clients.All.SendAsync("OnUsersUpdated", _db.GetUserAccounts());
        return Ok(new { success = true, user });
    }

    [HttpDelete("users/{id}")]
    public async Task<IActionResult> DeleteUser(string id)
    {
        _db.DeleteUserAccount(id);
        await _hubContext.Clients.All.SendAsync("OnUsersUpdated", _db.GetUserAccounts());
        return Ok(new { success = true, id });
    }

    [HttpGet("current-user")]
    public ActionResult<CloudUserAccountItem> GetCurrentUser()
    {
        return Ok(_db.GetCurrentUser());
    }

    [HttpPost("current-user")]
    public async Task<IActionResult> SetCurrentUser([FromBody] CloudUserAccountItem user)
    {
        _db.SetCurrentUser(user);
        await _hubContext.Clients.All.SendAsync("OnCurrentUserUpdated", user);
        return Ok(new { success = true, user });
    }

    [AllowAnonymous]
    [HttpPost("login")]
    public async Task<IActionResult> Login([FromBody] CloudLoginRequest request)
    {
        var user = _db.Authenticate(request.Username, request.Password);
        if (user != null)
        {
            string token = _jwt.GenerateToken(user, 24);
            await _hubContext.Clients.Group("Observers").SendAsync("OnCurrentUserUpdated", user);
            return Ok(new { success = true, token, expiresInHours = 24, user });
        }
        return Unauthorized(new { success = false, message = "Tài khoản hoặc mật khẩu không chính xác." });
    }

    [HttpGet("map-info")]
    public ActionResult<CloudMapInfo> GetMapInfo([FromQuery] string? mapName = null)
    {
        return Ok(_db.GetMapInfo(mapName));
    }

    [HttpPost("map-upload")]
    public async Task<IActionResult> UploadMap([FromForm] Microsoft.AspNetCore.Http.IFormFile file, [FromForm] string? mapName = null, [FromForm] double? minX = null, [FromForm] double? maxX = null, [FromForm] double? minY = null, [FromForm] double? maxY = null)
    {
        if (file == null || file.Length == 0)
            return BadRequest(new { success = false, message = "File bản đồ không hợp lệ." });

        string cleanMapName = string.IsNullOrWhiteSpace(mapName) ? "TANG2-1121134718" : mapName.Trim();
        string safeFileName = "map_" + string.Join("_", cleanMapName.Split(System.IO.Path.GetInvalidFileNameChars())) + System.IO.Path.GetExtension(file.FileName);

        string mapsDir = System.IO.Path.Combine(System.IO.Directory.GetCurrentDirectory(), "wwwroot", "maps");
        System.IO.Directory.CreateDirectory(mapsDir);
        string fullPath = System.IO.Path.Combine(mapsDir, safeFileName);

        using (var stream = new System.IO.FileStream(fullPath, System.IO.FileMode.Create))
        {
            await file.CopyToAsync(stream);
        }

        byte[] bytes = await System.IO.File.ReadAllBytesAsync(fullPath);
        RobotWebSocketService.SyncFileToRuntimes($"maps/{safeFileName}", bytes);

        var existing = _db.GetMapInfo(cleanMapName);
        var updatedMap = new CloudMapInfo
        {
            MapName = cleanMapName,
            ImageUrl = $"maps/{safeFileName}",
            MinX = minX ?? existing.MinX,
            MaxX = maxX ?? existing.MaxX,
            MinY = minY ?? existing.MinY,
            MaxY = maxY ?? existing.MaxY,
            Stations = existing.Stations
        };

        _db.SaveMapInfo(updatedMap);
        await _hubContext.Clients.All.SendAsync("OnMapUpdated", updatedMap);

        return Ok(new { success = true, mapInfo = updatedMap });
    }

    [HttpGet("stations")]
    public ActionResult<List<MapStationItem>> GetStations([FromQuery] string? mapName = null)
    {
        return Ok(_db.GetMapInfo(mapName).Stations);
    }

    [HttpPost("stations")]
    public async Task<IActionResult> SaveStations([FromBody] SaveStationsRequest request)
    {
        if (request == null || string.IsNullOrWhiteSpace(request.MapName) || request.Stations == null)
            return BadRequest(new { success = false, message = "Dữ liệu không hợp lệ." });

        string cleanMapName = request.MapName.Trim();
        var existing = _db.GetMapInfo(cleanMapName);
        existing.Stations = request.Stations;
        _db.SaveMapInfo(existing);

        await _hubContext.Clients.All.SendAsync("OnStationsUpdated", new { mapName = cleanMapName, stations = request.Stations });
        await _hubContext.Clients.All.SendAsync("OnMapUpdated", existing);

        return Ok(new { success = true, count = request.Stations.Count });
    }

    [HttpGet("ads")]
    public ActionResult<AdConfigDto> GetAds([FromQuery] string? robotId = null)
    {
        return Ok(_db.GetAdConfig(robotId));
    }

    [HttpPost("ads/config")]
    public async Task<IActionResult> UpdateAdsConfig([FromBody] AdConfigUpdateRequest request)
    {
        _db.SaveAdSettings(request.Enabled, request.IntervalSec, request.TargetRobotId);
        var cfg = _db.GetAdConfig(request.TargetRobotId);
        await _hubContext.Clients.All.SendAsync("OnAdsUpdated", cfg);
        return Ok(new { success = true, config = cfg });
    }

    [HttpPost("ads/upload")]
    [RequestSizeLimit(25 * 1024 * 1024)]
    public async Task<IActionResult> UploadAd([FromForm] Microsoft.AspNetCore.Http.IFormFile? file = null, [FromForm] List<Microsoft.AspNetCore.Http.IFormFile>? files = null, [FromForm] string? title = null, [FromForm] string? targetRobotId = null)
    {
        var uploadList = new List<Microsoft.AspNetCore.Http.IFormFile>();
        if (files != null && files.Count > 0) uploadList.AddRange(files.Where(f => f != null && f.Length > 0));
        if (file != null && file.Length > 0 && !uploadList.Contains(file)) uploadList.Add(file);

        if (uploadList.Count == 0)
            return BadRequest(new { success = false, message = "Vui lòng chọn ít nhất 1 file ảnh hợp lệ." });

        string cleanRobotId = targetRobotId?.Trim() ?? "";
        var existingAds = _db.GetAdConfig(cleanRobotId).Ads;
        if (existingAds.Count >= 5)
            return BadRequest(new { success = false, message = "Đã đạt giới hạn tối đa 5 ảnh quảng cáo cho robot này. Vui lòng xóa bớt trước khi thêm." });

        if (existingAds.Count + uploadList.Count > 5)
            return BadRequest(new { success = false, message = $"Mỗi robot chỉ lưu tối đa 5 ảnh (hiện có {existingAds.Count}/5, chỉ thêm được tối đa {5 - existingAds.Count} ảnh nữa)." });

        string adsDir = System.IO.Path.Combine(System.IO.Directory.GetCurrentDirectory(), "wwwroot", "ads");
        System.IO.Directory.CreateDirectory(adsDir);

        var addedItems = new List<AdMediaItem>();
        foreach (var f in uploadList)
        {
            string ext = System.IO.Path.GetExtension(f.FileName);
            if (string.IsNullOrWhiteSpace(ext)) ext = ".png";
            string safeFileName = $"ad_{DateTime.UtcNow:yyyyMMddHHmmss}_{Guid.NewGuid().ToString("N")[..6]}{ext}";
            string fullPath = System.IO.Path.Combine(adsDir, safeFileName);

            using (var stream = new System.IO.FileStream(fullPath, System.IO.FileMode.Create))
            {
                await f.CopyToAsync(stream);
            }

            byte[] bytes = await System.IO.File.ReadAllBytesAsync(fullPath);
            RobotWebSocketService.SyncFileToRuntimes($"ads/{safeFileName}", bytes);

            string itemTitle = !string.IsNullOrWhiteSpace(title) && uploadList.Count == 1
                ? title.Trim()
                : System.IO.Path.GetFileNameWithoutExtension(f.FileName);

            var item = new AdMediaItem
            {
                Id = "AD-" + Guid.NewGuid().ToString("N")[..8].ToUpper(),
                Title = itemTitle,
                FileName = safeFileName,
                Url = $"ads/{safeFileName}",
                TargetRobotId = cleanRobotId,
                IsEnabled = true,
                CreatedAt = DateTime.UtcNow.ToString("o")
            };
            _db.SaveAdMedia(item);
            addedItems.Add(item);
        }

        var cfg = _db.GetAdConfig(cleanRobotId);
        await _hubContext.Clients.All.SendAsync("OnAdsUpdated", cfg);
        return Ok(new { success = true, addedCount = addedItems.Count, item = addedItems.FirstOrDefault(), config = cfg });
    }

    [HttpDelete("ads/{id}")]
    public async Task<IActionResult> DeleteAd(string id)
    {
        var deleted = _db.DeleteAdMedia(id);
        if (deleted != null && !string.IsNullOrEmpty(deleted.FileName))
        {
            string[] dirs = new[]
            {
                System.IO.Path.Combine(System.IO.Directory.GetCurrentDirectory(), "wwwroot", "ads"),
                @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\wwwroot\ads",
                @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Release\net8.0\wwwroot\ads"
            };
            foreach (var d in dirs)
            {
                try
                {
                    string fp = System.IO.Path.Combine(d, deleted.FileName);
                    if (System.IO.File.Exists(fp)) System.IO.File.Delete(fp);
                }
                catch { }
            }
        }
        var cfg = _db.GetAdConfig(deleted?.TargetRobotId);
        await _hubContext.Clients.All.SendAsync("OnAdsUpdated", cfg);
        return Ok(new { success = true, config = cfg });
    }

    [HttpGet("ads/contexts")]
    public ActionResult<List<AdContextItem>> GetAdContexts([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        return Ok(FilterAdContexts(_db.GetAdContexts(), eff.orgId, eff.siteId));
    }

    [HttpPost("ads/contexts")]
    [RequestSizeLimit(25 * 1024 * 1024)]
    public async Task<IActionResult> SaveAdContext(
        [FromForm] string? id = null,
        [FromForm] string? name = null,
        [FromForm] string? targetRobotId = null,
        [FromForm] bool enabled = true,
        [FromForm] int intervalSec = 5,
        [FromForm] string? keepAdIds = null,
        [FromForm] List<Microsoft.AspNetCore.Http.IFormFile>? files = null)
    {
        string cleanId = id?.Trim() ?? "";
        var existingCtx = !string.IsNullOrEmpty(cleanId) ? _db.GetAdContextById(cleanId) : null;

        var keptAds = new List<AdMediaItem>();
        if (existingCtx != null)
        {
            if (!string.IsNullOrWhiteSpace(keepAdIds))
            {
                try
                {
                    var keepSet = System.Text.Json.JsonSerializer.Deserialize<List<string>>(keepAdIds) ?? new List<string>();
                    keptAds = existingCtx.Ads.Where(a => keepSet.Contains(a.Id)).ToList();
                }
                catch { keptAds = new List<AdMediaItem>(existingCtx.Ads); }
            }
            else
            {
                keptAds = new List<AdMediaItem>(existingCtx.Ads);
            }
        }

        var uploadList = (files ?? new List<Microsoft.AspNetCore.Http.IFormFile>())
            .Where(f => f != null && f.Length > 0)
            .ToList();

        if (keptAds.Count + uploadList.Count == 0)
            return BadRequest(new { success = false, message = "Vui lòng chọn ít nhất 1 ảnh cho ngữ cảnh." });

        if (keptAds.Count + uploadList.Count > 5)
            return BadRequest(new { success = false, message = $"Mỗi ngữ cảnh tối đa 5 ảnh (hiện có {keptAds.Count}/5, chỉ thêm được {5 - keptAds.Count} ảnh nữa)." });

        string adsDir = System.IO.Path.Combine(System.IO.Directory.GetCurrentDirectory(), "wwwroot", "ads");
        System.IO.Directory.CreateDirectory(adsDir);

        foreach (var f in uploadList)
        {
            string ext = System.IO.Path.GetExtension(f.FileName);
            if (string.IsNullOrWhiteSpace(ext)) ext = ".png";
            string safeFileName = $"ad_{DateTime.UtcNow:yyyyMMddHHmmss}_{Guid.NewGuid().ToString("N")[..6]}{ext}";
            string fullPath = System.IO.Path.Combine(adsDir, safeFileName);

            using (var stream = new System.IO.FileStream(fullPath, System.IO.FileMode.Create))
            {
                await f.CopyToAsync(stream);
            }

            byte[] bytes = await System.IO.File.ReadAllBytesAsync(fullPath);
            RobotWebSocketService.SyncFileToRuntimes($"ads/{safeFileName}", bytes);

            keptAds.Add(new AdMediaItem
            {
                Id = "AD-" + Guid.NewGuid().ToString("N")[..8].ToUpper(),
                Title = System.IO.Path.GetFileNameWithoutExtension(f.FileName),
                FileName = safeFileName,
                Url = $"ads/{safeFileName}",
                TargetRobotId = targetRobotId?.Trim() ?? "",
                IsEnabled = enabled,
                CreatedAt = DateTime.UtcNow.ToString("o")
            });
        }

        var eff = ResolveEffectiveScope(null, null);
        string cleanTargetRobot = targetRobotId?.Trim() ?? "";
        string resolvedSiteId = "";
        if (!string.IsNullOrWhiteSpace(cleanTargetRobot))
        {
            var bot = _db.GetRobotById(cleanTargetRobot);
            if (bot != null)
            {
                if ((!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)) &&
                    !GetAllowedRobotIds(eff.orgId, eff.siteId).Contains(bot.Id))
                {
                    return Forbid();
                }
                resolvedSiteId = bot.SiteId;
            }
        }
        if (string.IsNullOrWhiteSpace(resolvedSiteId) && !string.IsNullOrWhiteSpace(eff.siteId))
        {
            resolvedSiteId = eff.siteId;
        }

        var ctx = new AdContextItem
        {
            Id = existingCtx?.Id ?? "",
            Name = string.IsNullOrWhiteSpace(name) ? $"Ngữ cảnh {DateTime.Now:dd/MM HH:mm}" : name.Trim(),
            TargetRobotId = cleanTargetRobot,
            SiteId = !string.IsNullOrWhiteSpace(resolvedSiteId) ? resolvedSiteId : (existingCtx?.SiteId ?? ""),
            Enabled = enabled,
            IntervalSec = Math.Max(2, intervalSec),
            Ads = keptAds,
            CreatedAt = existingCtx?.CreatedAt ?? DateTime.UtcNow.ToString("o")
        };
        _db.SaveAdContext(ctx);
        return Ok(new { success = true, context = ctx, contexts = FilterAdContexts(_db.GetAdContexts(), eff.orgId, eff.siteId) });
    }

    [HttpDelete("ads/contexts/{id}")]
    public IActionResult DeleteAdContext(string id)
    {
        var eff = ResolveEffectiveScope(null, null);
        var existing = _db.GetAdContextById(id);
        if (existing != null && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
        {
            if (FilterAdContexts(new List<AdContextItem> { existing }, eff.orgId, eff.siteId).Count == 0)
                return Forbid();
        }
        bool ok = _db.DeleteAdContext(id);
        return Ok(new { success = ok, contexts = FilterAdContexts(_db.GetAdContexts(), eff.orgId, eff.siteId) });
    }

    [HttpPost("ads/push")]
    public async Task<IActionResult> PushAds([FromBody] PushAdsRequest? request = null)
    {
        var eff = ResolveEffectiveScope(null, null);
        string? targetRobot = request?.TargetRobotId;
        if (!string.IsNullOrWhiteSpace(targetRobot) && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
        {
            if (!GetAllowedRobotIds(eff.orgId, eff.siteId).Contains(targetRobot.Trim()))
                return Forbid();
        }
        if (!string.IsNullOrWhiteSpace(request?.ContextId))
        {
            var existingCtx = _db.GetAdContextById(request.ContextId);
            if (existingCtx != null && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
            {
                if (FilterAdContexts(new List<AdContextItem> { existingCtx }, eff.orgId, eff.siteId).Count == 0)
                    return Forbid();
            }
            var applied = _db.ApplyContextToRobot(request.ContextId, targetRobot);
            if (applied == null)
                return NotFound(new { success = false, message = "Không tìm thấy ngữ cảnh quảng cáo đã chọn." });
            targetRobot = string.IsNullOrWhiteSpace(targetRobot) ? applied.TargetRobotId : targetRobot;
            await _hubContext.Clients.All.SendAsync("OnAdsUpdated", applied);
        }

        string host = Request.Host.Value ?? "192.168.0.123:5050";
        // Prefer external port 5050 if accessed locally on 5055
        if (host.EndsWith(":5055")) host = host.Replace(":5055", ":5050");
        string baseUrl = $"{Request.Scheme}://{host}";

        int sentCount = 0;
        if (string.IsNullOrWhiteSpace(targetRobot) && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
        {
            foreach (var rid in GetAllowedRobotIds(eff.orgId, eff.siteId))
            {
                sentCount += await _wsService.PushAdsToRobotsAsync(rid, baseUrl);
            }
        }
        else
        {
            sentCount = await _wsService.PushAdsToRobotsAsync(targetRobot, baseUrl);
        }
        return Ok(new { success = true, sentCount, message = $"Đã đồng bộ danh sách quảng cáo tới {sentCount} robot." });
    }

    [HttpGet("patrol-routes")]
    public ActionResult<List<PatrolRouteItem>> GetPatrolRoutes([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        return Ok(FilterPatrolRoutes(_db.GetPatrolRoutes(), eff.orgId, eff.siteId));
    }

    [HttpPost("patrol-routes")]
    public IActionResult SavePatrolRoute([FromBody] PatrolRouteItem route)
    {
        if (route == null || route.Points == null || route.Points.Count == 0)
            return BadRequest(new { success = false, message = "Vui lòng chọn ít nhất 1 điểm dừng cho tuyến tuần tra." });

        var scope = GetCallerScope();
        if (!string.IsNullOrWhiteSpace(route.RobotId))
        {
            var bot = _db.GetRobotById(route.RobotId.Trim());
            if (bot != null)
            {
                if (!scope.isGlobalAdmin && !string.IsNullOrWhiteSpace(scope.siteId) &&
                    !string.Equals(bot.SiteId, scope.siteId, StringComparison.OrdinalIgnoreCase))
                {
                    return Forbid();
                }
                if (string.IsNullOrWhiteSpace(route.SiteId)) route.SiteId = bot.SiteId;
            }
        }
        if (string.IsNullOrWhiteSpace(route.SiteId) && !string.IsNullOrWhiteSpace(scope.siteId))
        {
            route.SiteId = scope.siteId;
        }

        _db.SavePatrolRoute(route);
        var eff = ResolveEffectiveScope(null, null);
        return Ok(new { success = true, route, routes = FilterPatrolRoutes(_db.GetPatrolRoutes(), eff.orgId, eff.siteId) });
    }

    [HttpDelete("patrol-routes/{id}")]
    public IActionResult DeletePatrolRoute(string id)
    {
        var existing = _db.GetPatrolRouteById(id);
        var eff = ResolveEffectiveScope(null, null);
        if (existing != null && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
        {
            if (FilterPatrolRoutes(new List<PatrolRouteItem> { existing }, eff.orgId, eff.siteId).Count == 0)
            {
                return Forbid();
            }
        }
        bool ok = _db.DeletePatrolRoute(id);
        return Ok(new { success = ok, routes = FilterPatrolRoutes(_db.GetPatrolRoutes(), eff.orgId, eff.siteId) });
    }

    [HttpPost("patrol-routes/{id}/start")]
    public async Task<IActionResult> StartPatrolRoute(string id, [FromBody] PatrolControlRequest? request = null)
    {
        var route = _db.GetPatrolRouteById(id);
        if (route == null)
            return NotFound(new { success = false, message = "Không tìm thấy tuyến tuần tra." });

        string robotId = !string.IsNullOrWhiteSpace(request?.RobotId) ? request.RobotId.Trim() : route.RobotId;
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Vui lòng chọn robot để chạy tuần tra." });

        var eff = ResolveEffectiveScope(null, null);
        if (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId))
        {
            var allowed = GetAllowedRobotIds(eff.orgId, eff.siteId);
            if (!allowed.Contains(robotId)) return Forbid();
        }

        string paramJson = System.Text.Json.JsonSerializer.Serialize(new
        {
            routeId = route.Id,
            routeName = route.Name,
            points = route.Points,
            loops = route.Loops,
            dwellSeconds = route.DwellSeconds,
            speed = route.Speed > 0 ? route.Speed : 0.6
        });

        bool sent = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
        {
            CommandType = "START_CRUISE",
            TargetRobotId = robotId,
            Parameter = paramJson,
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });

        if (!sent)
            return BadRequest(new { success = false, message = "Robot chưa kết nối WebSocket tới Cloud Server." });

        return Ok(new { success = true, message = $"Đã gửi lệnh chạy tuyến '{route.Name}' tới robot {robotId}." });
    }

    [HttpPost("patrol-routes/stop")]
    public async Task<IActionResult> StopPatrolRoute([FromBody] PatrolControlRequest? request = null)
    {
        string robotId = request?.RobotId?.Trim() ?? "";
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Vui lòng chọn robot cần dừng tuần tra." });

        bool sent = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
        {
            CommandType = "STOP_CRUISE",
            TargetRobotId = robotId,
            Parameter = "",
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });

        return Ok(new { success = sent, message = sent ? $"Đã gửi lệnh dừng tuần tra tới robot {robotId}." : "Robot chưa kết nối WebSocket." });
    }

    [HttpGet("schedules")]
    public ActionResult<List<FleetScheduleItem>> GetSchedules([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        return Ok(FilterSchedules(_db.GetSchedules(), eff.orgId, eff.siteId));
    }

    [HttpPost("schedules")]
    public async Task<IActionResult> SaveSchedule([FromBody] FleetScheduleItem item)
    {
        if (item == null) return BadRequest(new { success = false, message = "Dữ liệu lịch không hợp lệ." });
        var eff = ResolveEffectiveScope(null, null);
        if ((!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)) && !string.IsNullOrWhiteSpace(item.RobotId))
        {
            if (!GetAllowedRobotIds(eff.orgId, eff.siteId).Contains(item.RobotId.Trim())) return Forbid();
        }
        _db.SaveSchedule(item);
        var allList = _db.GetSchedules();
        await _hubContext.Clients.All.SendAsync("OnSchedulesUpdated", allList);
        return Ok(new { success = true, item, schedules = FilterSchedules(allList, eff.orgId, eff.siteId) });
    }

    [HttpDelete("schedules/{id}")]
    public async Task<IActionResult> DeleteSchedule(string id)
    {
        var eff = ResolveEffectiveScope(null, null);
        var existing = _db.GetScheduleById(id);
        if (existing != null && (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId)))
        {
            if (FilterSchedules(new List<FleetScheduleItem> { existing }, eff.orgId, eff.siteId).Count == 0) return Forbid();
        }
        bool ok = _db.DeleteSchedule(id);
        var allList = _db.GetSchedules();
        await _hubContext.Clients.All.SendAsync("OnSchedulesUpdated", allList);
        return Ok(new { success = ok, schedules = FilterSchedules(allList, eff.orgId, eff.siteId) });
    }

    [HttpPost("schedules/{id}/toggle")]
    public async Task<IActionResult> ToggleSchedule(string id)
    {
        var item = _db.GetScheduleById(id);
        if (item == null) return NotFound(new { success = false, message = "Không tìm thấy lịch." });
        var eff = ResolveEffectiveScope(null, null);
        if (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId))
        {
            if (FilterSchedules(new List<FleetScheduleItem> { item }, eff.orgId, eff.siteId).Count == 0) return Forbid();
        }
        item.Enabled = !item.Enabled;
        _db.SaveSchedule(item);
        var allList = _db.GetSchedules();
        await _hubContext.Clients.All.SendAsync("OnSchedulesUpdated", allList);
        return Ok(new { success = true, item, schedules = FilterSchedules(allList, eff.orgId, eff.siteId) });
    }

    [HttpPost("schedules/{id}/run-now")]
    public async Task<IActionResult> RunScheduleNow(string id)
    {
        var item = _db.GetScheduleById(id);
        if (item == null) return NotFound(new { success = false, message = "Không tìm thấy lịch." });
        var eff = ResolveEffectiveScope(null, null);
        if (!string.IsNullOrWhiteSpace(eff.orgId) || !string.IsNullOrWhiteSpace(eff.siteId))
        {
            if (FilterSchedules(new List<FleetScheduleItem> { item }, eff.orgId, eff.siteId).Count == 0) return Forbid();
        }
        var result = await _scheduler.ExecuteScheduleAsync(item, item.LastRunDate, DateTime.Now);
        return Ok(new { success = result.Success, message = result.Message, schedules = FilterSchedules(_db.GetSchedules(), eff.orgId, eff.siteId) });
    }

    [HttpGet("history")]
    public IActionResult GetTaskHistory([FromQuery] string? robotId = null, [FromQuery] string? fromDate = null, [FromQuery] string? toDate = null, [FromQuery] string? taskType = null, [FromQuery] int limit = 500, [FromQuery] string? siteId = null, [FromQuery] string? orgId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        var items = _db.GetTaskHistory(robotId, fromDate, toDate, taskType, Math.Clamp(limit, 1, 2000), eff.siteId, eff.orgId);
        var summary = _db.GetTaskHistorySummary(items);
        return Ok(new { summary, items });
    }

    [HttpGet("analytics")]
    public IActionResult GetOperationalAnalytics([FromQuery] string? siteId = null, [FromQuery] string? fromDate = null, [FromQuery] string? toDate = null, [FromQuery] string? orgId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        return Ok(_db.GetOperationalAnalytics(eff.siteId, fromDate, toDate, eff.orgId));
    }

    [HttpGet("history/export")]
    public IActionResult ExportTaskHistoryCsv([FromQuery] string? robotId = null, [FromQuery] string? fromDate = null, [FromQuery] string? toDate = null, [FromQuery] string? taskType = null, [FromQuery] string? siteId = null, [FromQuery] string? orgId = null)
    {
        var eff = ResolveEffectiveScope(orgId, siteId);
        var items = _db.GetTaskHistory(robotId, fromDate, toDate, taskType, 5000, eff.siteId, eff.orgId);
        var sb = new System.Text.StringBuilder();
        sb.AppendLine("STT,Ma Nhiem Vu,Robot ID,Ten Robot,Loai Nhiem Vu,Ten Nhiem Vu,Cac Diem / Ban,So Vong,Bat Dau,Ket Thuc,Thoi Luong (giay),Trang Thai,Nguon Lenh,Ghi Chu");

        string CsvEsc(string? val)
        {
            if (string.IsNullOrEmpty(val)) return "";
            string s = val.Replace("\"", "\"\"");
            return (s.Contains(',') || s.Contains('"') || s.Contains('\n') || s.Contains('\r')) ? $"\"{s}\"" : s;
        }

        for (int i = 0; i < items.Count; i++)
        {
            var t = items[i];
            sb.AppendLine(string.Join(",",
                (i + 1).ToString(),
                CsvEsc(t.Id),
                CsvEsc(t.RobotId),
                CsvEsc(t.RobotName),
                CsvEsc(t.TaskType),
                CsvEsc(t.TaskName),
                CsvEsc(t.PointsSummary),
                t.Loops.ToString(),
                CsvEsc(t.StartTime),
                CsvEsc(t.EndTime),
                t.DurationSeconds.ToString(),
                CsvEsc(t.Status),
                CsvEsc(t.Issuer),
                CsvEsc(t.Notes)
            ));
        }

        byte[] bom = System.Text.Encoding.UTF8.GetPreamble();
        byte[] body = System.Text.Encoding.UTF8.GetBytes(sb.ToString());
        byte[] result = new byte[bom.Length + body.Length];
        Buffer.BlockCopy(bom, 0, result, 0, bom.Length);
        Buffer.BlockCopy(body, 0, result, bom.Length, body.Length);

        string fileName = $"BaoCao_VanHanh_{DateTime.Now:yyyyMMdd_HHmm}.csv";
        return File(result, "text/csv; charset=utf-8", fileName);
    }

    [HttpDelete("history/{id}")]
    public async Task<IActionResult> DeleteTaskHistory(string id)
    {
        bool ok = _db.DeleteTaskHistoryItem(id);
        if (ok) await _hubContext.Clients.All.SendAsync("OnTaskHistoryUpdated");
        return Ok(new { success = ok });
    }

    // ==========================================
    // MULTI-STOP DELIVERY (LUCKI)
    // ==========================================
    [HttpPost("multi-delivery")]
    public async Task<IActionResult> StartMultiDelivery([FromBody] MultiDeliveryRequest req)
    {
        if (req == null || string.IsNullOrWhiteSpace(req.RobotId) || req.Stops == null || req.Stops.Count == 0)
            return BadRequest(new { success = false, message = "Vui lòng chọn robot và ít nhất 1 bàn/điểm giao." });

        string paramJson = System.Text.Json.JsonSerializer.Serialize(new
        {
            stops = req.Stops,
            returnStandby = req.ReturnStandby,
            dwellSeconds = Math.Clamp(req.DwellSeconds, 0, 120)
        });

        bool sent = await _wsService.SendCommandToRobotAsync(req.RobotId.Trim(), new CloudCommandPacket
        {
            CommandType = "MULTI_DELIVERY",
            TargetRobotId = req.RobotId.Trim(),
            Parameter = paramJson,
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });

        if (!sent)
            return BadRequest(new { success = false, message = "Robot chưa kết nối WebSocket tới Cloud Server." });

        return Ok(new { success = true, message = $"Đã gửi chuỗi giao {req.Stops.Count} điểm tới {req.RobotId}." });
    }

    // ==========================================
    // TTS QUICK PRESETS
    // ==========================================
    [HttpGet("tts-presets")]
    public IActionResult GetTtsPresets()
    {
        return Ok(_db.GetTtsPresets());
    }

    [HttpPost("tts-presets")]
    public IActionResult SaveTtsPreset([FromBody] TtsPresetItem item)
    {
        if (item == null || string.IsNullOrWhiteSpace(item.Text))
            return BadRequest(new { success = false, message = "Vui lòng nhập nội dung câu nói." });
        _db.SaveTtsPreset(item);
        return Ok(new { success = true, presets = _db.GetTtsPresets() });
    }

    [HttpDelete("tts-presets/{id}")]
    public IActionResult DeleteTtsPreset(string id)
    {
        bool ok = _db.DeleteTtsPreset(id);
        return Ok(new { success = ok, presets = _db.GetTtsPresets() });
    }

    // ==========================================
    // 1-CLICK DATABASE BACKUP
    // ==========================================
    [HttpGet("backup/db")]
    public IActionResult DownloadDatabaseBackup()
    {
        string tempPath = Path.Combine(Path.GetTempPath(), $"lucki_fleet_backup_{Guid.NewGuid():N}.db");
        try
        {
            _db.BackupDatabaseToFile(tempPath);
            byte[] bytes = System.IO.File.ReadAllBytes(tempPath);
            string fileName = $"lucki_fleet_backup_{DateTime.Now:yyyyMMdd_HHmm}.db";
            return File(bytes, "application/octet-stream", fileName);
        }
        finally
        {
            try { if (System.IO.File.Exists(tempPath)) System.IO.File.Delete(tempPath); } catch { }
        }
    }

    // ==========================================
    // OTA APK MANAGEMENT
    // ==========================================
    [HttpGet("ota/apks")]
    public IActionResult ListOtaApks()
    {
        string apkDir = Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "apk");
        if (!Directory.Exists(apkDir)) Directory.CreateDirectory(apkDir);

        var files = Directory.GetFiles(apkDir, "*.apk")
            .Select(f => new FileInfo(f))
            .OrderByDescending(fi => fi.LastWriteTimeUtc)
            .Select(fi => new
            {
                fileName = fi.Name,
                sizeBytes = fi.Length,
                sizeMb = Math.Round(fi.Length / 1024.0 / 1024.0, 2),
                updatedAt = fi.LastWriteTime.ToString("yyyy-MM-dd HH:mm:ss"),
                url = $"/apk/{Uri.EscapeDataString(fi.Name)}"
            })
            .ToList();

        return Ok(files);
    }

    [HttpPost("ota/upload")]
    [RequestSizeLimit(250_000_000)]
    public async Task<IActionResult> UploadOtaApk([FromForm] IFormFile file)
    {
        if (file == null || file.Length == 0 || !file.FileName.EndsWith(".apk", StringComparison.OrdinalIgnoreCase))
            return BadRequest(new { success = false, message = "Vui lòng chọn file .apk hợp lệ." });

        string apkDir = Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "apk");
        if (!Directory.Exists(apkDir)) Directory.CreateDirectory(apkDir);

        string safeName = Path.GetFileName(file.FileName).Replace(" ", "_");
        string destPath = Path.Combine(apkDir, safeName);
        using (var fs = new FileStream(destPath, FileMode.Create))
        {
            await file.CopyToAsync(fs);
        }

        return Ok(new { success = true, fileName = safeName, message = $"Đã tải lên {safeName} thành công." });
    }

    [HttpDelete("ota/apks/{fileName}")]
    public IActionResult DeleteOtaApk(string fileName)
    {
        if (string.IsNullOrWhiteSpace(fileName))
            return BadRequest(new { success = false, message = "Tên file không hợp lệ." });

        string safeName = Path.GetFileName(fileName);
        string apkDir = Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "apk");
        string fullPath = Path.Combine(apkDir, safeName);
        if (!System.IO.File.Exists(fullPath))
            return NotFound(new { success = false, message = $"Không tìm thấy {safeName}." });

        System.IO.File.Delete(fullPath);
        return Ok(new { success = true, message = $"Đã xóa {safeName}." });
    }

    private static readonly System.Collections.Concurrent.ConcurrentDictionary<string, DateTime> s_qrCooldown = new(StringComparer.OrdinalIgnoreCase);

    [AllowAnonymous]
    [HttpGet("qr/info")]
    public IActionResult GetQrStationInfo([FromQuery] string? station = null, [FromQuery] string? siteId = null, [FromQuery] string? robotId = null)
    {
        var allRobots = _db.GetAllRobots(null, string.IsNullOrWhiteSpace(siteId) ? null : siteId.Trim());
        var onlineRobots = allRobots
            .Where(r => !string.Equals(r.Status, "Offline", StringComparison.OrdinalIgnoreCase)
                     && !string.Equals(r.Status, "EmergencyStop", StringComparison.OrdinalIgnoreCase))
            .OrderBy(r => r.IsCharging ? 1 : 0)
            .ThenByDescending(r => r.Battery)
            .Select(r => new
            {
                id = r.Id,
                name = r.Name,
                model = r.Model,
                battery = r.Battery,
                status = r.Status,
                isCharging = r.IsCharging
            })
            .ToList();

        string siteName = "Lê Hoàng Robotics";
        if (!string.IsNullOrWhiteSpace(siteId))
        {
            var site = _db.GetSites().FirstOrDefault(s => string.Equals(s.Id, siteId.Trim(), StringComparison.OrdinalIgnoreCase));
            if (site != null) siteName = site.Name;
        }

        var preferred = !string.IsNullOrWhiteSpace(robotId)
            ? onlineRobots.FirstOrDefault(r => string.Equals(r.id, robotId.Trim(), StringComparison.OrdinalIgnoreCase))
            : null;
        preferred ??= onlineRobots.FirstOrDefault();

        return Ok(new
        {
            station = station?.Trim() ?? "",
            siteId = siteId?.Trim() ?? "",
            siteName,
            onlineCount = onlineRobots.Count,
            bestRobot = preferred,
            robots = onlineRobots
        });
    }

    [AllowAnonymous]
    [HttpPost("qr/call")]
    public async Task<IActionResult> CallRobotFromQr([FromBody] QrCallRequest req)
    {
        if (req == null || string.IsNullOrWhiteSpace(req.Station))
            return BadRequest(new { success = false, message = "Thiếu tên bàn / điểm cần gọi robot." });

        string station = req.Station.Trim();
        string action = string.IsNullOrWhiteSpace(req.Action) ? "CALL" : req.Action.Trim().ToUpperInvariant();
        string siteId = req.SiteId?.Trim() ?? "";
        string cooldownKey = $"{siteId}:{station}:{action}";

        if (s_qrCooldown.TryGetValue(cooldownKey, out var lastCall) && (DateTime.UtcNow - lastCall).TotalSeconds < 5)
        {
            return StatusCode(429, new { success = false, message = "Yêu cầu vừa được gửi, vui lòng đợi vài giây." });
        }
        s_qrCooldown[cooldownKey] = DateTime.UtcNow;

        if (action == "ASSIST")
        {
            var assistAlert = new FleetAlertItem
            {
                Id = "QR-" + Guid.NewGuid().ToString("N")[..6].ToUpper(),
                RobotId = req.RobotId ?? "",
                AlertType = "QR_ASSIST",
                Message = $"🙋 Khách tại '{station}' cần nhân viên hỗ trợ" + (!string.IsNullOrWhiteSpace(req.Note) ? $": {req.Note.Trim()}" : "!"),
                Timestamp = DateTime.UtcNow
            };
            await _hubContext.Clients.Group("Observers").SendAsync("OnAlertReceived", assistAlert);
            return Ok(new { success = true, message = $"Đã gửi yêu cầu hỗ trợ nhân viên cho {station}." });
        }

        var candidates = _db.GetAllRobots(null, string.IsNullOrWhiteSpace(siteId) ? null : siteId)
            .Where(r => !string.Equals(r.Status, "Offline", StringComparison.OrdinalIgnoreCase)
                     && !string.Equals(r.Status, "EmergencyStop", StringComparison.OrdinalIgnoreCase))
            .OrderBy(r => r.IsCharging ? 1 : 0)
            .ThenByDescending(r => r.Battery)
            .ToList();

        CloudRobotItem? target = !string.IsNullOrWhiteSpace(req.RobotId)
            ? candidates.FirstOrDefault(r => string.Equals(r.Id, req.RobotId.Trim(), StringComparison.OrdinalIgnoreCase))
            : null;
        target ??= candidates.FirstOrDefault();

        if (target == null)
            return BadRequest(new { success = false, message = "Hiện không có robot nào đang trực tuyến sẵn sàng." });

        var mapInfo = _db.GetMapInfo(target.AssignedMap);
        var st = mapInfo?.Stations?.FirstOrDefault(s => string.Equals(s.Name, station, StringComparison.OrdinalIgnoreCase));
        string navParam = st != null
            ? System.Text.Json.JsonSerializer.Serialize(new { destination = st.Name, x = st.X, y = st.Y, theta = st.Theta })
            : station;

        bool sent = await _wsService.SendCommandToRobotAsync(target.Id, new CloudCommandPacket
        {
            CommandType = "NAVIGATE",
            TargetRobotId = target.Id,
            Parameter = navParam,
            Issuer = $"QR:{station}"
        });

        if (!sent)
            return BadRequest(new { success = false, message = $"Robot {target.Name} hiện chưa sẵn sàng kết nối." });

        string speech = action == "CLEAR_TABLE"
            ? $"Robot đang di chuyển đến thu dọn bàn {station}"
            : $"Xin chào, robot đang di chuyển đến {station}";
        await _wsService.SendCommandToRobotAsync(target.Id, new CloudCommandPacket
        {
            CommandType = "SPEAK",
            TargetRobotId = target.Id,
            Parameter = speech,
            Issuer = $"QR:{station}"
        });

        var callAlert = new FleetAlertItem
        {
            Id = "QR-" + Guid.NewGuid().ToString("N")[..6].ToUpper(),
            RobotId = target.Id,
            AlertType = "QR_CALL",
            Message = $"📱 Mã QR tại '{station}' đã gọi robot {target.Name}",
            Timestamp = DateTime.UtcNow
        };
        await _hubContext.Clients.Group("Observers").SendAsync("OnAlertReceived", callAlert);

        return Ok(new
        {
            success = true,
            robotId = target.Id,
            robotName = target.Name,
            message = $"Đã gọi robot {target.Name} đến {station}!"
        });
    }

    // ==========================================
    // BLACKBOX FLIGHT RECORDER & REPLAY
    // ==========================================
    [HttpGet("blackbox")]
    public IActionResult GetBlackboxTrail([FromQuery] string robotId, [FromQuery] string? fromTime = null, [FromQuery] string? toTime = null, [FromQuery] int limit = 2500)
    {
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Vui lòng chọn robot." });

        var scope = GetCallerScope();
        if (!scope.isGlobalAdmin && !string.IsNullOrWhiteSpace(scope.siteId))
        {
            var bot = _db.GetRobotById(robotId.Trim());
            if (bot == null || !string.Equals(bot.SiteId, scope.siteId, StringComparison.OrdinalIgnoreCase))
                return Forbid();
        }

        long? fromMs = null;
        long? toMs = null;
        if (!string.IsNullOrWhiteSpace(fromTime) && DateTime.TryParse(fromTime, out var fDt))
            fromMs = new DateTimeOffset(fDt).ToUnixTimeMilliseconds();
        if (!string.IsNullOrWhiteSpace(toTime) && DateTime.TryParse(toTime, out var tDt))
            toMs = new DateTimeOffset(tDt).ToUnixTimeMilliseconds();

        var points = _db.GetBlackboxTrail(robotId.Trim(), fromMs, toMs, limit);
        return Ok(new { robotId = robotId.Trim(), count = points.Count, points });
    }

    [HttpPost("ota/push")]
    public async Task<IActionResult> PushOtaUpdate([FromBody] OtaPushRequest req)
    {
        if (req == null || string.IsNullOrWhiteSpace(req.FileName))
            return BadRequest(new { success = false, message = "Vui lòng chọn file APK cần cập nhật." });

        string safeName = Path.GetFileName(req.FileName);
        string apkDir = Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "apk");
        string fullPath = Path.Combine(apkDir, safeName);
        if (!System.IO.File.Exists(fullPath))
            return NotFound(new { success = false, message = $"Không tìm thấy file {safeName} trong /apk/." });

        string baseUrl = $"{Request.Scheme}://{Request.Host}";
        string apkUrl = $"{baseUrl}/apk/{Uri.EscapeDataString(safeName)}";
        string paramJson = System.Text.Json.JsonSerializer.Serialize(new
        {
            url = apkUrl,
            fileName = safeName,
            version = req.Version ?? "",
            notes = req.Notes ?? ""
        });

        var targets = new List<string>();
        if (!string.IsNullOrWhiteSpace(req.RobotId))
        {
            targets.Add(req.RobotId.Trim());
        }
        else
        {
            targets.AddRange(_db.GetAllRobots().Where(r => !string.Equals(r.Status, "Offline", StringComparison.OrdinalIgnoreCase)).Select(r => r.Id));
        }

        int sent = 0;
        foreach (var rid in targets)
        {
            bool ok = await _wsService.SendCommandToRobotAsync(rid, new CloudCommandPacket
            {
                CommandType = "OTA_UPDATE",
                TargetRobotId = rid,
                Parameter = paramJson,
                Issuer = User?.Identity?.Name ?? "CloudAdmin"
            });
            if (ok) sent++;
        }

        return Ok(new { success = sent > 0, sentCount = sent, message = sent > 0 ? $"Đã gửi thông báo cập nhật {safeName} tới {sent} robot." : "Không có robot nào đang online nhận lệnh." });
    }

    // ==========================================
    // PREDICTIVE MAINTENANCE & HEALTH ENDPOINTS
    // ==========================================
    [HttpGet("maintenance")]
    public IActionResult GetPredictiveMaintenance([FromQuery] string? orgId = null, [FromQuery] string? siteId = null)
    {
        var scope = GetCallerScope();
        string? effectiveOrg = scope.isGlobalAdmin ? orgId : scope.orgId;
        string? effectiveSite = scope.isGlobalAdmin ? siteId : (!string.IsNullOrWhiteSpace(scope.siteId) ? scope.siteId : siteId);
        var report = _db.GetPredictiveMaintenanceReport(effectiveOrg, effectiveSite);
        return Ok(report);
    }

    [HttpPost("maintenance/{robotId}/complete")]
    public async Task<IActionResult> CompleteMaintenance(string robotId, [FromBody] MaintenanceCompleteRequest? req)
    {
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Thiếu RobotId." });

        bool ok = _db.RecordMaintenanceDone(robotId, req?.Note);
        if (!ok)
            return StatusCode(500, new { success = false, message = "Không thể lưu lịch sử bảo trì." });

        var robot = _db.GetRobotById(robotId);
        var alert = new FleetAlertItem
        {
            Id = "MNT-" + Guid.NewGuid().ToString("N")[..6].ToUpper(),
            RobotId = robotId,
            RobotName = robot?.Name ?? robotId,
            AlertType = "SUCCESS",
            Message = $"🩺 Đã hoàn tất bảo trì định kỳ cho {robot?.Name ?? robotId}" + (!string.IsNullOrWhiteSpace(req?.Note) ? $" ({req.Note.Trim()})" : ""),
            Timestamp = DateTime.UtcNow
        };
        _db.AddAlert(alert);
        await _hubContext.Clients.All.SendAsync("OnAlertReceived", alert);
        return Ok(new { success = true, message = $"Đã ghi nhận bảo trì cho {robot?.Name ?? robotId}." });
    }

    [HttpPost("maintenance/{robotId}/refresh")]
    public async Task<IActionResult> RefreshRobotHealth(string robotId)
    {
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Thiếu RobotId." });

        bool sent = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
        {
            CommandType = "REQUEST_HEALTH",
            TargetRobotId = robotId,
            Parameter = "",
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });
        return Ok(new
        {
            success = sent,
            message = sent ? "Đã gửi yêu cầu quét thông số phần cứng tới robot." : "Robot hiện chưa kết nối WebSocket."
        });
    }

    // ==========================================
    // LIVE CAMERA STREAMING ENDPOINTS
    // ==========================================
    [HttpPost("camera/{robotId}/start")]
    public async Task<IActionResult> StartLiveCamera(string robotId, [FromQuery] int cameraIndex = -1)
    {
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Thiếu RobotId." });

        bool sent = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
        {
            CommandType = "START_LIVE_CAMERA",
            TargetRobotId = robotId,
            Parameter = cameraIndex >= 0 ? cameraIndex.ToString() : "",
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });
        return Ok(new
        {
            success = sent,
            message = sent ? "Đã bật luồng Live Camera từ robot." : "Robot hiện chưa kết nối WebSocket."
        });
    }

    [HttpPost("camera/{robotId}/stop")]
    public async Task<IActionResult> StopLiveCamera(string robotId)
    {
        if (string.IsNullOrWhiteSpace(robotId))
            return BadRequest(new { success = false, message = "Thiếu RobotId." });

        bool sent = await _wsService.SendCommandToRobotAsync(robotId, new CloudCommandPacket
        {
            CommandType = "STOP_LIVE_CAMERA",
            TargetRobotId = robotId,
            Parameter = "",
            Issuer = User?.Identity?.Name ?? "CloudAdmin"
        });
        return Ok(new { success = sent });
    }

    // ==========================================
    // ELEVATOR & MQTT BINDING ENDPOINTS (RULE v1.0)
    // ==========================================
    [HttpGet("elevators")]
    public IActionResult GetElevators([FromQuery] string? siteId = null)
    {
        var eff = ResolveEffectiveScope(null, siteId);
        return Ok(new
        {
            elevators = _db.GetElevators(eff.siteId),
            bindings = _db.GetElevatorBindings(eff.siteId),
            runtime = _elevatorCtrl.GetStatusSnapshot(eff.siteId),
            maps = _db.GetAvailableMapNames()
        });
    }

    [HttpPost("elevators")]
    public async Task<IActionResult> SaveElevator([FromBody] ElevatorItem item)
    {
        if (item == null || string.IsNullOrWhiteSpace(item.ElevatorId))
            return BadRequest(new { success = false, message = "Thiếu ElevatorId." });
        var eff = ResolveEffectiveScope(null, item.StoreId);
        if (!string.IsNullOrWhiteSpace(eff.siteId)) item.StoreId = eff.siteId;
        var saved = _db.SaveElevator(item);
        await PushElevatorFloorsToBoundRobotsAsync(saved);
        return Ok(new { success = true, elevator = saved });
    }

    [HttpPost("elevators/{storeId}/{elevatorId}/sync-floors")]
    public async Task<IActionResult> SyncElevatorFloorsToRobots(string storeId, string elevatorId)
    {
        var el = _db.GetElevators(storeId).FirstOrDefault(x => string.Equals(x.ElevatorId, MqttIdHelper.Normalize(elevatorId), StringComparison.OrdinalIgnoreCase));
        if (el == null)
            return NotFound(new { success = false, message = "Không tìm thấy cabin thang máy." });
        int sent = await PushElevatorFloorsToBoundRobotsAsync(el);
        return Ok(new { success = true, sentCount = sent, message = $"Đã đồng bộ cấu hình {el.FloorMappings.Count} tầng tới {sent} robot." });
    }

    private async Task<int> PushElevatorFloorsToBoundRobotsAsync(ElevatorItem el)
    {
        if (el.FloorMappings == null || el.FloorMappings.Count == 0) return 0;
        var bindings = _db.GetElevatorBindings(el.StoreId, el.ElevatorId).Where(b => b.Enabled).ToList();
        if (bindings.Count == 0) return 0;

        string floorsJson = System.Text.Json.JsonSerializer.Serialize(el.FloorMappings, new System.Text.Json.JsonSerializerOptions
        {
            PropertyNamingPolicy = System.Text.Json.JsonNamingPolicy.CamelCase
        });
        int sent = 0;
        foreach (var b in bindings)
        {
            string targetId = !string.IsNullOrWhiteSpace(b.RawRobotId) ? b.RawRobotId : b.RobotId;
            bool ok = await _wsService.SendCommandToRobotAsync(targetId, new CloudCommandPacket
            {
                CommandType = "ELEVATOR_FLOOR_CONFIG",
                TargetRobotId = targetId,
                Parameter = floorsJson,
                Issuer = User?.Identity?.Name ?? "CloudAdmin"
            });
            if (ok) sent++;
        }
        return sent;
    }

    [HttpDelete("elevators/{storeId}/{elevatorId}")]
    public IActionResult DeleteElevator(string storeId, string elevatorId)
    {
        var eff = ResolveEffectiveScope(null, storeId);
        if (!string.IsNullOrWhiteSpace(eff.siteId) &&
            !string.Equals(MqttIdHelper.Normalize(eff.siteId), MqttIdHelper.Normalize(storeId), StringComparison.OrdinalIgnoreCase))
        {
            return Forbid();
        }
        bool ok = _db.DeleteElevator(storeId, elevatorId);
        return Ok(new { success = ok });
    }

    [HttpPost("elevators/sync-robot-maps")]
    public async Task<IActionResult> SyncRobotMaps([FromBody] ElevatorGroupBindRequest? req)
    {
        var bots = _db.GetAllRobots();
        if (req != null && req.RobotIds != null && req.RobotIds.Count > 0)
        {
            var idSet = new HashSet<string>(req.RobotIds, StringComparer.OrdinalIgnoreCase);
            bots = bots.Where(b => idSet.Contains(b.Id)).ToList();
        }
        else if (req != null && !string.IsNullOrWhiteSpace(req.StoreId))
        {
            bots = bots.Where(b => string.Equals(b.SiteId, req.StoreId, StringComparison.OrdinalIgnoreCase)).ToList();
        }

        int sent = 0;
        foreach (var b in bots)
        {
            bool ok = await _wsService.SendCommandToRobotAsync(b.Id, new CloudCommandPacket
            {
                CommandType = "GET_MAP_LIST",
                TargetRobotId = b.Id,
                Parameter = "",
                Issuer = User?.Identity?.Name ?? "CloudAdmin"
            });
            if (ok) sent++;
        }
        return Ok(new { success = true, sent, maps = _db.GetAvailableMapNames() });
    }

    [HttpPost("elevators/bindings")]
    public async Task<IActionResult> SaveElevatorBindings([FromBody] ElevatorGroupBindRequest req)
    {
        if (req == null || string.IsNullOrWhiteSpace(req.ElevatorId))
            return BadRequest(new { success = false, message = "Thiếu thông tin thang máy." });

        var eff = ResolveEffectiveScope(null, req.StoreId);
        string storeId = !string.IsNullOrWhiteSpace(eff.siteId) ? eff.siteId : req.StoreId;
        var saved = new List<ElevatorBindingItem>();

        foreach (var rid in (req.RobotIds ?? new List<string>()).Distinct(StringComparer.OrdinalIgnoreCase))
        {
            var binding = _db.SaveElevatorBinding(new ElevatorBindingItem
            {
                StoreId = storeId,
                ElevatorId = req.ElevatorId,
                RobotId = rid,
                RawRobotId = rid,
                Enabled = req.Enabled
            });
            saved.Add(binding);

            if (!req.Enabled)
            {
                _elevatorCtrl.OnBindingRevoked(storeId, req.ElevatorId, rid);
                await _mqttBroker.RevokeRobotBindingAsync(rid);
            }
            else
            {
                // Push MQTT binding config to connected robot via WebSocket (prefer public IP 171.224.241.25 per Rule v1.0)
                string publicHost = Environment.GetEnvironmentVariable("PUBLIC_MQTT_HOST") ?? "171.224.241.25";
                string reqHost = Request.Host.Host;
                string mqttHost = (!string.IsNullOrWhiteSpace(reqHost) && reqHost != "localhost" && reqHost != "127.0.0.1" && !reqHost.StartsWith("192.168.") && !reqHost.StartsWith("10."))
                    ? reqHost
                    : publicHost;
                string cfgJson = System.Text.Json.JsonSerializer.Serialize(new
                {
                    mqttHost,
                    port = 6060,
                    path = "/mqtt",
                    tls = true,
                    storeId = binding.StoreId,
                    elevatorId = binding.ElevatorId,
                    robotId = binding.RobotId,
                    username = binding.MqttUsername,
                    password = binding.MqttPassword
                });
                await _wsService.SendCommandToRobotAsync(rid, new CloudCommandPacket
                {
                    CommandType = "ELEVATOR_MQTT_CONFIG",
                    TargetRobotId = rid,
                    Parameter = cfgJson,
                    Issuer = User?.Identity?.Name ?? "CloudAdmin"
                });
            }
        }

        return Ok(new { success = true, bindings = saved });
    }

    [HttpPost("elevators/{storeId}/{elevatorId}/recover")]
    public IActionResult RecoverElevator(string storeId, string elevatorId, [FromQuery] bool failed = false)
    {
        bool ok = _elevatorCtrl.RecoverCabin(storeId, elevatorId, failed);
        return Ok(new { success = ok, message = ok ? "Đã giải phóng trạng thái RECOVERY cho cabin." : "Không tìm thấy cabin." });
    }
}

