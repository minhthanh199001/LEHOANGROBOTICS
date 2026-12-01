using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using LeHoangCloudServer.Models;
using Microsoft.Data.Sqlite;

namespace LeHoangCloudServer.Services;

public class CloudDatabaseService
{
    private readonly string _connectionString;
    // In-memory cache for ultra-fast 60fps real-time robot telemetry queries
    private readonly ConcurrentDictionary<string, CloudRobotItem> _robotLiveCache = new();
    private readonly ConcurrentQueue<FleetAlertItem> _recentAlerts = new();

    public CloudDatabaseService()
    {
        string? envDbPath = Environment.GetEnvironmentVariable("DATABASE_PATH");
        string dbPath = !string.IsNullOrWhiteSpace(envDbPath) ? envDbPath : Path.Combine(AppContext.BaseDirectory, "cloud_fleet.db");
        var parentDir = Path.GetDirectoryName(dbPath);
        if (!string.IsNullOrWhiteSpace(parentDir) && !Directory.Exists(parentDir))
        {
            Directory.CreateDirectory(parentDir);
        }
        _connectionString = $"Data Source={dbPath}";
        InitializeDatabase();
        LoadInitialCache();
    }

    private void InitializeDatabase()
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        string ddl = @"
            CREATE TABLE IF NOT EXISTS Organizations (
                Id TEXT PRIMARY KEY,
                Name TEXT NOT NULL,
                Code TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS Sites (
                Id TEXT PRIMARY KEY,
                OrganizationId TEXT NOT NULL,
                Name TEXT NOT NULL,
                Code TEXT NOT NULL,
                Address TEXT,
                Phone TEXT,
                FOREIGN KEY (OrganizationId) REFERENCES Organizations(Id)
            );

            CREATE TABLE IF NOT EXISTS Robots (
                Id TEXT PRIMARY KEY,
                SiteId TEXT NOT NULL,
                Name TEXT NOT NULL,
                Model TEXT DEFAULT 'OrionStar Mini',
                Ip TEXT DEFAULT '192.168.0.125',
                Port INTEGER DEFAULT 8899,
                Status TEXT DEFAULT 'Offline',
                Battery INTEGER DEFAULT 100,
                IsCharging INTEGER DEFAULT 0,
                AssignedMap TEXT DEFAULT 'tang 2-1110154527',
                PoseX REAL DEFAULT 0,
                PoseY REAL DEFAULT 0,
                PoseAngle REAL DEFAULT 0,
                AppVersion TEXT DEFAULT '',
                LastSeen TEXT,
                FOREIGN KEY (SiteId) REFERENCES Sites(Id)
            );

            CREATE TABLE IF NOT EXISTS TtsPresets (
                Id TEXT PRIMARY KEY,
                Label TEXT NOT NULL,
                Text TEXT NOT NULL,
                CreatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS FleetAlerts (
                Id TEXT PRIMARY KEY,
                RobotId TEXT,
                AlertType TEXT,
                Message TEXT,
                Timestamp TEXT
            );

            CREATE TABLE IF NOT EXISTS UserAccounts (
                Id TEXT PRIMARY KEY,
                Username TEXT UNIQUE NOT NULL,
                Password TEXT NOT NULL,
                FullName TEXT NOT NULL,
                Email TEXT,
                Role TEXT NOT NULL,
                OrganizationId TEXT,
                SiteId TEXT,
                IsActive INTEGER NOT NULL DEFAULT 1,
                CreatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS AdMedia (
                Id TEXT PRIMARY KEY,
                Title TEXT NOT NULL,
                FileName TEXT NOT NULL,
                Url TEXT NOT NULL,
                TargetRobotId TEXT NOT NULL DEFAULT '',
                IsEnabled INTEGER NOT NULL DEFAULT 1,
                CreatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS AdSettings (
                Key TEXT PRIMARY KEY,
                Value TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS AdContexts (
                Id TEXT PRIMARY KEY,
                Name TEXT NOT NULL,
                TargetRobotId TEXT NOT NULL DEFAULT '',
                Enabled INTEGER NOT NULL DEFAULT 1,
                IntervalSec INTEGER NOT NULL DEFAULT 5,
                AdsJson TEXT NOT NULL DEFAULT '[]',
                CreatedAt TEXT NOT NULL,
                UpdatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS PatrolRoutes (
                Id TEXT PRIMARY KEY,
                Name TEXT NOT NULL,
                RobotId TEXT NOT NULL DEFAULT '',
                MapName TEXT NOT NULL DEFAULT '',
                PointsJson TEXT NOT NULL DEFAULT '[]',
                Loops INTEGER NOT NULL DEFAULT 1,
                DwellSeconds INTEGER NOT NULL DEFAULT 3,
                Speed REAL NOT NULL DEFAULT 0.6,
                CreatedAt TEXT NOT NULL,
                UpdatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS FleetSchedules (
                Id TEXT PRIMARY KEY,
                Name TEXT NOT NULL,
                TimeOfDay TEXT NOT NULL,
                DaysOfWeek TEXT NOT NULL DEFAULT 'ALL',
                RobotId TEXT NOT NULL DEFAULT '',
                ActionType TEXT NOT NULL,
                TargetRefId TEXT NOT NULL DEFAULT '',
                TargetParam TEXT NOT NULL DEFAULT '',
                Enabled INTEGER NOT NULL DEFAULT 1,
                LastRunDate TEXT NOT NULL DEFAULT '',
                LastRunStatus TEXT NOT NULL DEFAULT '',
                CreatedAt TEXT NOT NULL
            );

            CREATE TABLE IF NOT EXISTS TaskHistory (
                Id TEXT PRIMARY KEY,
                RobotId TEXT NOT NULL DEFAULT '',
                RobotName TEXT NOT NULL DEFAULT '',
                SiteId TEXT NOT NULL DEFAULT '',
                TaskType TEXT NOT NULL DEFAULT '',
                TaskName TEXT NOT NULL DEFAULT '',
                PointsSummary TEXT NOT NULL DEFAULT '',
                Loops INTEGER NOT NULL DEFAULT 0,
                StartTime TEXT NOT NULL,
                EndTime TEXT NOT NULL DEFAULT '',
                DurationSeconds INTEGER NOT NULL DEFAULT 0,
                Status TEXT NOT NULL DEFAULT 'COMPLETED',
                Issuer TEXT NOT NULL DEFAULT 'CloudAdmin',
                Notes TEXT NOT NULL DEFAULT ''
            );

            CREATE INDEX IF NOT EXISTS idx_task_history_start ON TaskHistory(StartTime DESC);
            CREATE INDEX IF NOT EXISTS idx_task_history_robot ON TaskHistory(RobotId);

            CREATE TABLE IF NOT EXISTS RobotBlackboxTrail (
                Id INTEGER PRIMARY KEY AUTOINCREMENT,
                RobotId TEXT NOT NULL,
                Timestamp TEXT NOT NULL,
                EpochMs INTEGER NOT NULL,
                PoseX REAL NOT NULL,
                PoseY REAL NOT NULL,
                PoseAngle REAL NOT NULL,
                Battery INTEGER NOT NULL,
                IsCharging INTEGER NOT NULL DEFAULT 0,
                Status TEXT NOT NULL DEFAULT '',
                ActiveMode TEXT NOT NULL DEFAULT '',
                MapName TEXT NOT NULL DEFAULT ''
            );

            CREATE INDEX IF NOT EXISTS idx_blackbox_robot_time ON RobotBlackboxTrail(RobotId, EpochMs);

            CREATE TABLE IF NOT EXISTS RobotMaintenanceState (
                RobotId TEXT PRIMARY KEY,
                OperatingSeconds REAL NOT NULL DEFAULT 0,
                TotalDistanceMeters REAL NOT NULL DEFAULT 0,
                LastMaintenanceHours REAL NOT NULL DEFAULT 0,
                LastMaintenanceAt TEXT NOT NULL DEFAULT '',
                LastMaintenanceNote TEXT NOT NULL DEFAULT '',
                HealthJson TEXT NOT NULL DEFAULT '',
                HealthUpdatedAt TEXT NOT NULL DEFAULT ''
            );

            CREATE TABLE IF NOT EXISTS Elevators (
                StoreId TEXT NOT NULL,
                ElevatorId TEXT NOT NULL,
                Name TEXT NOT NULL DEFAULT '',
                FloorsJson TEXT NOT NULL DEFAULT '[""1"",""2""]',
                ControllerUsername TEXT NOT NULL DEFAULT '',
                ControllerPassword TEXT NOT NULL DEFAULT '',
                Enabled INTEGER NOT NULL DEFAULT 1,
                UseSimulator INTEGER NOT NULL DEFAULT 1,
                UpdatedAt TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (StoreId, ElevatorId)
            );

            CREATE TABLE IF NOT EXISTS ElevatorBindings (
                StoreId TEXT NOT NULL,
                ElevatorId TEXT NOT NULL,
                RobotId TEXT NOT NULL,
                RawRobotId TEXT NOT NULL DEFAULT '',
                MqttUsername TEXT NOT NULL DEFAULT '',
                MqttPassword TEXT NOT NULL DEFAULT '',
                Enabled INTEGER NOT NULL DEFAULT 1,
                UpdatedAt TEXT NOT NULL DEFAULT '',
                PRIMARY KEY (StoreId, ElevatorId, RobotId)
            );
        ";

        using var cmd = new SqliteCommand(ddl, conn);
        cmd.ExecuteNonQuery();

        // Ensure TargetRobotId column exists on AdMedia for existing databases
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE AdMedia ADD COLUMN TargetRobotId TEXT NOT NULL DEFAULT '';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }

        // Seed default admin account if UserAccounts is empty
        using var userCountCmd = new SqliteCommand("SELECT COUNT(*) FROM UserAccounts;", conn);
        long userCount = (long)(userCountCmd.ExecuteScalar() ?? 0);
        if (userCount == 0)
        {
            SeedUsers(conn);
        }

        // Hash any existing plaintext passwords in UserAccounts
        MigratePlaintextPasswordsToPbkdf2(conn);

        // Migrate existing AdMedia rows into AdContexts once if AdContexts is empty
        try
        {
            using var ctxCountCmd = new SqliteCommand("SELECT COUNT(*) FROM AdContexts;", conn);
            long ctxCount = (long)(ctxCountCmd.ExecuteScalar() ?? 0);
            if (ctxCount == 0)
            {
                MigrateLegacyAdsToContexts(conn);
            }
        }
        catch { }
    }

    private void SeedUsers(SqliteConnection conn)
    {
        string desktopDbPath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "..", "..", "..", "..", "LeHoangControlCenter", "bin", "Debug", "net8.0-windows", "lehoang_fleet.db");
        if (File.Exists(desktopDbPath))
        {
            try
            {
                using var dtConn = new SqliteConnection($"Data Source={desktopDbPath}");
                dtConn.Open();
                using var dtCmd = new SqliteCommand("SELECT Id, Username, Password, FullName, Email, Role, OrganizationId, SiteId, IsActive, CreatedAt FROM UserAccounts", dtConn);
                using var reader = dtCmd.ExecuteReader();
                while (reader.Read())
                {
                    using var insCmd = new SqliteCommand(@"
                        INSERT OR REPLACE INTO UserAccounts (Id, Username, Password, FullName, Email, Role, OrganizationId, SiteId, IsActive, CreatedAt)
                        VALUES (@Id, @Username, @Password, @FullName, @Email, @Role, @OrgId, @SiteId, @IsActive, @CreatedAt)", conn);
                    insCmd.Parameters.AddWithValue("@Id", reader.GetString(0));
                    insCmd.Parameters.AddWithValue("@Username", reader.GetString(1));
                    insCmd.Parameters.AddWithValue("@Password", reader.GetString(2));
                    insCmd.Parameters.AddWithValue("@FullName", reader.GetString(3));
                    insCmd.Parameters.AddWithValue("@Email", reader.IsDBNull(4) ? "" : reader.GetString(4));
                    insCmd.Parameters.AddWithValue("@Role", reader.GetString(5));
                    insCmd.Parameters.AddWithValue("@OrgId", reader.IsDBNull(6) ? DBNull.Value : reader.GetString(6));
                    insCmd.Parameters.AddWithValue("@SiteId", reader.IsDBNull(7) ? DBNull.Value : reader.GetString(7));
                    insCmd.Parameters.AddWithValue("@IsActive", reader.GetInt32(8));
                    insCmd.Parameters.AddWithValue("@CreatedAt", reader.GetString(9));
                    insCmd.ExecuteNonQuery();
                }
            }
            catch { }
        }

        string defaultHash = PasswordHasher.Hash("123456");
        using var seedCmd = new SqliteCommand(@"
            INSERT OR IGNORE INTO UserAccounts (Id, Username, Password, FullName, Email, Role, OrganizationId, SiteId, IsActive, CreatedAt)
            VALUES ('USR-01', 'admin', @Pwd, 'Quản trị viên LH', 'admin@lehoangrobotics.vn', 'SuperAdmin', NULL, NULL, 1, datetime('now'));", conn);
        seedCmd.Parameters.AddWithValue("@Pwd", defaultHash);
        seedCmd.ExecuteNonQuery();
    }

    private void MigratePlaintextPasswordsToPbkdf2(SqliteConnection conn)
    {
        try
        {
            var toUpgrade = new List<(string Id, string Plain)>();
            using (var cmd = new SqliteCommand("SELECT Id, Password FROM UserAccounts;", conn))
            using (var reader = cmd.ExecuteReader())
            {
                while (reader.Read())
                {
                    string id = reader.GetString(0);
                    string pwd = reader.IsDBNull(1) ? "" : reader.GetString(1);
                    if (!PasswordHasher.IsHashed(pwd) && !string.IsNullOrEmpty(pwd))
                    {
                        toUpgrade.Add((id, pwd));
                    }
                }
            }
            foreach (var item in toUpgrade)
            {
                using var up = new SqliteCommand("UPDATE UserAccounts SET Password = @Hash WHERE Id = @Id;", conn);
                up.Parameters.AddWithValue("@Hash", PasswordHasher.Hash(item.Plain));
                up.Parameters.AddWithValue("@Id", item.Id);
                up.ExecuteNonQuery();
            }
        }
        catch { }
    }

    public string GetOrCreateJwtSecret()
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using (var q = new SqliteCommand("SELECT Value FROM AdSettings WHERE Key = 'JwtSecretKey' LIMIT 1;", conn))
        {
            var existing = q.ExecuteScalar() as string;
            if (!string.IsNullOrWhiteSpace(existing)) return existing;
        }
        string secret = Convert.ToBase64String(System.Security.Cryptography.RandomNumberGenerator.GetBytes(48));
        using (var ins = new SqliteCommand(@"
            INSERT INTO AdSettings (Key, Value) VALUES ('JwtSecretKey', @Val)
            ON CONFLICT(Key) DO UPDATE SET Value = @Val;", conn))
        {
            ins.Parameters.AddWithValue("@Val", secret);
            ins.ExecuteNonQuery();
        }
        return secret;
    }

    private void LoadInitialCache()
    {
        var robots = GetAllRobotsFromDb();
        foreach (var r in robots)
        {
            // Khi server vừa khởi động, chưa có kết nối WebSocket nào -> đặt về Offline và pin 0% cho tới khi robot kết nối lại
            r.Status = "Offline";
            r.StatusColor = "#64748B";
            r.IsCharging = false;
            r.Battery = 0;
            r.BatteryText = "🔋 0%";
            r.BatteryColor = "#EF4444";
            _robotLiveCache[r.Id] = r;
        }

        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            using var cmd = new SqliteCommand("UPDATE Robots SET Status = 'Offline', IsCharging = 0, Battery = 0;", conn);
            cmd.ExecuteNonQuery();
        }
        catch { }

        // System startup alert
        _recentAlerts.Enqueue(new FleetAlertItem { RobotId = "", RobotName = "Hệ thống", SiteName = "Cloud Gateway", AlertType = "SUCCESS", Message = "Hệ thống Cloud trung tâm khởi động thành công", Timestamp = DateTime.UtcNow });
    }

    public List<CloudOrganization> GetOrganizations(string? orgId = null)
    {
        var list = new List<CloudOrganization>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        string sql = string.IsNullOrWhiteSpace(orgId)
            ? "SELECT Id, Name, Code FROM Organizations ORDER BY Name;"
            : "SELECT Id, Name, Code FROM Organizations WHERE Id = @OrgId ORDER BY Name;";
        using var cmd = new SqliteCommand(sql, conn);
        if (!string.IsNullOrWhiteSpace(orgId))
        {
            cmd.Parameters.AddWithValue("@OrgId", orgId);
        }
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new CloudOrganization
            {
                Id = reader.GetString(0),
                Name = reader.GetString(1),
                Code = reader.GetString(2)
            });
        }
        return list;
    }

    public void SaveOrganization(CloudOrganization org)
    {
        if (string.IsNullOrWhiteSpace(org.Id)) org.Id = "ORG-" + Guid.NewGuid().ToString("N")[..6].ToUpper();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO Organizations (Id, Name, Code)
            VALUES (@Id, @Name, @Code)
            ON CONFLICT(Id) DO UPDATE SET Name = @Name, Code = @Code;", conn);
        cmd.Parameters.AddWithValue("@Id", org.Id);
        cmd.Parameters.AddWithValue("@Name", org.Name);
        cmd.Parameters.AddWithValue("@Code", org.Code);
        cmd.ExecuteNonQuery();
    }

    public void DeleteOrganization(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var tran = conn.BeginTransaction();
        try
        {
            // 1. Xoá tất cả robots thuộc các sites của tổ chức này
            using var delRobots = new SqliteCommand(@"
                DELETE FROM Robots WHERE SiteId IN (SELECT Id FROM Sites WHERE OrganizationId = @Id);", conn, tran);
            delRobots.Parameters.AddWithValue("@Id", id);
            delRobots.ExecuteNonQuery();

            // 2. Hủy gán người dùng khỏi tổ chức & site này
            using var unassignUsers = new SqliteCommand(@"
                UPDATE UserAccounts SET OrganizationId = NULL, SiteId = NULL WHERE OrganizationId = @Id;", conn, tran);
            unassignUsers.Parameters.AddWithValue("@Id", id);
            unassignUsers.ExecuteNonQuery();

            // 3. Xoá các chi nhánh (Sites) thuộc tổ chức
            using var delSites = new SqliteCommand("DELETE FROM Sites WHERE OrganizationId = @Id;", conn, tran);
            delSites.Parameters.AddWithValue("@Id", id);
            delSites.ExecuteNonQuery();

            // 4. Xoá tổ chức
            using var cmd = new SqliteCommand("DELETE FROM Organizations WHERE Id = @Id;", conn, tran);
            cmd.Parameters.AddWithValue("@Id", id);
            cmd.ExecuteNonQuery();

            tran.Commit();
        }
        catch
        {
            tran.Rollback();
            throw;
        }
    }

    public List<CloudSite> GetSites(string? orgId = null)
    {
        var list = new List<CloudSite>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        string sql = string.IsNullOrEmpty(orgId)
            ? "SELECT Id, OrganizationId, Name, Code, Address, Phone FROM Sites ORDER BY Name;"
            : "SELECT Id, OrganizationId, Name, Code, Address, Phone FROM Sites WHERE OrganizationId = @orgId ORDER BY Name;";

        using var cmd = new SqliteCommand(sql, conn);
        if (!string.IsNullOrEmpty(orgId)) cmd.Parameters.AddWithValue("@orgId", orgId);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new CloudSite
            {
                Id = reader.GetString(0),
                OrganizationId = reader.GetString(1),
                Name = reader.GetString(2),
                Code = reader.GetString(3),
                Address = reader.IsDBNull(4) ? "" : reader.GetString(4),
                Phone = reader.IsDBNull(5) ? "" : reader.GetString(5)
            });
        }
        return list;
    }

    public void SaveSite(CloudSite site)
    {
        if (string.IsNullOrWhiteSpace(site.Id)) site.Id = "SITE-" + Guid.NewGuid().ToString("N")[..6].ToUpper();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO Sites (Id, OrganizationId, Name, Code, Address, Phone)
            VALUES (@Id, @OrgId, @Name, @Code, @Address, @Phone)
            ON CONFLICT(Id) DO UPDATE SET OrganizationId = @OrgId, Name = @Name, Code = @Code, Address = @Address, Phone = @Phone;", conn);
        cmd.Parameters.AddWithValue("@Id", site.Id);
        cmd.Parameters.AddWithValue("@OrgId", site.OrganizationId);
        cmd.Parameters.AddWithValue("@Name", site.Name);
        cmd.Parameters.AddWithValue("@Code", site.Code);
        cmd.Parameters.AddWithValue("@Address", site.Address ?? "");
        cmd.Parameters.AddWithValue("@Phone", site.Phone ?? "");
        cmd.ExecuteNonQuery();
    }

    public void DeleteSite(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var tran = conn.BeginTransaction();
        try
        {
            // 1. Xoá robots thuộc chi nhánh này
            using var delRobots = new SqliteCommand("DELETE FROM Robots WHERE SiteId = @Id;", conn, tran);
            delRobots.Parameters.AddWithValue("@Id", id);
            delRobots.ExecuteNonQuery();

            // 2. Hủy gán người dùng khỏi chi nhánh này
            using var unassignUsers = new SqliteCommand("UPDATE UserAccounts SET SiteId = NULL WHERE SiteId = @Id;", conn, tran);
            unassignUsers.Parameters.AddWithValue("@Id", id);
            unassignUsers.ExecuteNonQuery();

            // 3. Xoá chi nhánh
            using var cmd = new SqliteCommand("DELETE FROM Sites WHERE Id = @Id;", conn, tran);
            cmd.Parameters.AddWithValue("@Id", id);
            cmd.ExecuteNonQuery();

            tran.Commit();
        }
        catch
        {
            tran.Rollback();
            throw;
        }
    }

    public void SaveRobot(CloudRobotItem robot)
    {
        if (string.IsNullOrWhiteSpace(robot.Id)) robot.Id = "ROB-" + Guid.NewGuid().ToString("N")[..6].ToUpper();
        
        // Fill OrgName and SiteName if missing
        if (!string.IsNullOrEmpty(robot.SiteId))
        {
            var site = GetSites().FirstOrDefault(s => s.Id == robot.SiteId);
            if (site != null)
            {
                robot.SiteName = site.Name;
                robot.OrgId = site.OrganizationId;
                var org = GetOrganizations().FirstOrDefault(o => o.Id == site.OrganizationId);
                if (org != null) robot.OrgName = org.Name;
            }
        }

        // Chỉ dọn dẹp key trùng khi có cùng IP LAN thực VÀ cùng tên (tránh xóa nhầm các robot CloudClient)
        bool isRealIp = !string.IsNullOrWhiteSpace(robot.Ip)
            && !string.Equals(robot.Ip, "CloudClient", StringComparison.OrdinalIgnoreCase)
            && !string.Equals(robot.Ip, "0.0.0.0", StringComparison.OrdinalIgnoreCase)
            && !string.Equals(robot.Ip, "127.0.0.1", StringComparison.OrdinalIgnoreCase);

        var duplicateKeys = _robotLiveCache.Where(kv =>
            !string.Equals(kv.Key, robot.Id, StringComparison.OrdinalIgnoreCase) &&
            isRealIp &&
            string.Equals(kv.Value.Ip, robot.Ip, StringComparison.OrdinalIgnoreCase) &&
            string.Equals(kv.Value.Name, robot.Name, StringComparison.OrdinalIgnoreCase)
        ).Select(kv => kv.Key).ToList();

        foreach (var k in duplicateKeys)
        {
            _robotLiveCache.TryRemove(k, out _);
        }

        bool isOffline = string.Equals(robot.Status, "Offline", StringComparison.OrdinalIgnoreCase)
            || string.Equals(robot.Status, "Disconnected", StringComparison.OrdinalIgnoreCase);
        if (isOffline)
        {
            robot.Status = "Offline";
            robot.StatusColor = "#64748B";
            robot.IsCharging = false;
            robot.Battery = 0;
            robot.BatteryText = "🔋 0%";
            robot.BatteryColor = "#EF4444";
        }

        robot.LastSeen = DateTime.UtcNow;
        _robotLiveCache[robot.Id] = robot;

        // Lưu / cập nhật trực tiếp vào cơ sở dữ liệu SQLite Robots
        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            try
            {
                using var alterCmd = new SqliteCommand("ALTER TABLE Robots ADD COLUMN AvailableMapsJson TEXT DEFAULT '[]';", conn);
                alterCmd.ExecuteNonQuery();
            }
            catch { }
            string mapsJson = System.Text.Json.JsonSerializer.Serialize((robot.AvailableMaps ?? new List<string>()).Where(m => !string.IsNullOrWhiteSpace(m)).Distinct(StringComparer.OrdinalIgnoreCase).ToList());
            string sql = @"
                INSERT INTO Robots (Id, SiteId, Name, Model, Ip, Port, Status, Battery, IsCharging, AssignedMap, AvailableMapsJson, PoseX, PoseY, PoseAngle, LastSeen)
                VALUES (@Id, @SiteId, @Name, @Model, @Ip, @Port, @Status, @Battery, @IsCharging, @AssignedMap, @AvailableMapsJson, @PoseX, @PoseY, @PoseAngle, datetime('now'))
                ON CONFLICT(Id) DO UPDATE SET
                    SiteId = @SiteId,
                    Name = @Name,
                    Model = @Model,
                    Ip = @Ip,
                    Port = @Port,
                    Status = @Status,
                    Battery = @Battery,
                    IsCharging = @IsCharging,
                    AssignedMap = @AssignedMap,
                    AvailableMapsJson = CASE WHEN @HasMaps = 1 THEN @AvailableMapsJson ELSE AvailableMapsJson END,
                    LastSeen = datetime('now');
            ";
            using var cmd = new SqliteCommand(sql, conn);
            cmd.Parameters.AddWithValue("@Id", robot.Id);
            cmd.Parameters.AddWithValue("@SiteId", robot.SiteId ?? "");
            cmd.Parameters.AddWithValue("@Name", robot.Name);
            cmd.Parameters.AddWithValue("@Model", robot.Model ?? "OrionStar Lucki");
            cmd.Parameters.AddWithValue("@Ip", robot.Ip ?? "192.168.0.32");
            cmd.Parameters.AddWithValue("@Port", robot.Port > 0 ? robot.Port : 8899);
            cmd.Parameters.AddWithValue("@Status", robot.Status ?? "Online");
            cmd.Parameters.AddWithValue("@Battery", robot.Battery);
            cmd.Parameters.AddWithValue("@IsCharging", robot.IsCharging ? 1 : 0);
            cmd.Parameters.AddWithValue("@AssignedMap", robot.AssignedMap ?? "");
            cmd.Parameters.AddWithValue("@AvailableMapsJson", mapsJson);
            cmd.Parameters.AddWithValue("@HasMaps", (robot.AvailableMaps != null && robot.AvailableMaps.Count > 0) ? 1 : 0);
            cmd.Parameters.AddWithValue("@PoseX", robot.PoseX);
            cmd.Parameters.AddWithValue("@PoseY", robot.PoseY);
            cmd.Parameters.AddWithValue("@PoseAngle", robot.PoseAngle);
            cmd.ExecuteNonQuery();
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[SaveRobot] Error saving to DB: {ex.Message}");
        }
    }

    public void DeleteRobot(string id)
    {
        _robotLiveCache.TryRemove(id, out _);
        foreach (var k in _robotLiveCache.Keys.Where(k => 
            string.Equals(k, id, StringComparison.OrdinalIgnoreCase) || 
            string.Equals(_robotLiveCache[k].Name, id, StringComparison.OrdinalIgnoreCase) ||
            string.Equals(_robotLiveCache[k].Ip, id, StringComparison.OrdinalIgnoreCase)).ToList())
        {
            _robotLiveCache.TryRemove(k, out _);
        }

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM Robots WHERE Id = @Id OR Name = @Id OR Ip = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        cmd.ExecuteNonQuery();
    }

    public void SaveUserAccount(CloudUserAccountItem user)
    {
        if (string.IsNullOrWhiteSpace(user.Id)) user.Id = "USR-" + Guid.NewGuid().ToString("N")[..6].ToUpper();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        bool hasNewPassword = !string.IsNullOrWhiteSpace(user.Password);
        string hashedNew = hasNewPassword ? PasswordHasher.Hash(user.Password!.Trim()) : "";
        string fallbackDefaultHash = PasswordHasher.Hash("123456");

        string sql = @"
            INSERT INTO UserAccounts (Id, Username, Password, FullName, Email, Role, OrganizationId, SiteId, IsActive, CreatedAt)
            VALUES (@Id, @Username, @InsertPwd, @FullName, @Email, @Role, @OrgId, @SiteId, @IsActive, @CreatedAt)
            ON CONFLICT(Id) DO UPDATE SET 
                Username = @Username,
                Password = CASE WHEN @HasNewPwd = 1 THEN @UpdatePwd ELSE Password END,
                FullName = @FullName,
                Email = @Email,
                Role = @Role,
                OrganizationId = @OrgId,
                SiteId = @SiteId,
                IsActive = @IsActive;";

        using var cmd = new SqliteCommand(sql, conn);
        cmd.Parameters.AddWithValue("@Id", user.Id);
        cmd.Parameters.AddWithValue("@Username", user.Username);
        cmd.Parameters.AddWithValue("@InsertPwd", hasNewPassword ? hashedNew : fallbackDefaultHash);
        cmd.Parameters.AddWithValue("@HasNewPwd", hasNewPassword ? 1 : 0);
        cmd.Parameters.AddWithValue("@UpdatePwd", hashedNew);
        cmd.Parameters.AddWithValue("@FullName", user.FullName);
        cmd.Parameters.AddWithValue("@Email", user.Email ?? "");
        cmd.Parameters.AddWithValue("@Role", user.Role ?? "Staff");
        cmd.Parameters.AddWithValue("@OrgId", (object?)user.OrganizationId ?? DBNull.Value);
        cmd.Parameters.AddWithValue("@SiteId", (object?)user.SiteId ?? DBNull.Value);
        cmd.Parameters.AddWithValue("@IsActive", user.IsActive ? 1 : 0);
        cmd.Parameters.AddWithValue("@CreatedAt", DateTime.UtcNow.ToString("o"));
        cmd.ExecuteNonQuery();
    }

    public void DeleteUserAccount(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM UserAccounts WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        cmd.ExecuteNonQuery();
    }

    public List<CloudRobotItem> GetAllRobots(string? orgId = null, string? siteId = null)
    {
        var now = DateTime.UtcNow;
        foreach (var r in _robotLiveCache.Values)
        {
            bool currentlyOnline = !string.Equals(r.Status, "Offline", StringComparison.OrdinalIgnoreCase)
                && !string.Equals(r.Status, "Disconnected", StringComparison.OrdinalIgnoreCase);
            if (currentlyOnline && (now - r.LastSeen).TotalSeconds > 30)
            {
                r.Status = "Offline";
                r.StatusColor = "#64748B";
                r.IsCharging = false;
                r.Battery = 0;
                r.BatteryText = "🔋 0%";
                r.BatteryColor = "#EF4444";
            }
        }

        // Chống lặp thẻ: Nhóm theo Name hoặc Id chuẩn để đảm bảo chỉ có duy nhất 1 bản ghi cho mỗi Robot
        var list = _robotLiveCache.Values
            .GroupBy(r => !string.IsNullOrEmpty(r.Name) ? r.Name.Trim().ToUpperInvariant() : r.Id)
            .Select(g => g.OrderByDescending(r => !string.IsNullOrEmpty(r.Ip)).First())
            .ToList();

        if (!string.IsNullOrEmpty(siteId))
        {
            list = list.Where(r => r.SiteId == siteId).ToList();
        }
        else if (!string.IsNullOrEmpty(orgId))
        {
            list = list.Where(r => r.OrgId == orgId).ToList();
        }
        return list;
    }

    public CloudRobotItem? GetRobotById(string robotId)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return null;
        if (_robotLiveCache.TryGetValue(robotId, out var item)) return item;

        // Tìm theo Name hoặc IP nếu robotId gửi lên là Tên hoặc IP
        return _robotLiveCache.Values.FirstOrDefault(r => 
            string.Equals(r.Id, robotId, StringComparison.OrdinalIgnoreCase) ||
            string.Equals(r.Name, robotId, StringComparison.OrdinalIgnoreCase) ||
            (!string.IsNullOrEmpty(r.Ip) && string.Equals(r.Ip, robotId, StringComparison.OrdinalIgnoreCase)));
    }

    public void UpdateRobotTelemetry(RobotTelemetryPacket packet)
    {
        if (string.IsNullOrEmpty(packet.RobotId)) return;

        // Chỉ cập nhật nếu Robot thực sự tồn tại trong hệ thống (KHÔNG tự động sinh mới robot từ telemetry)
        var existing = GetRobotById(packet.RobotId);
        if (existing == null)
        {
            // Robot không tồn tại hoặc đã bị xóa -> bỏ qua, không tự động sinh robot ma
            return;
        }

        // Đảm bảo chỉ lưu 1 key chuẩn canonical Id trong LiveCache
        _robotLiveCache[existing.Id] = existing;
        if (!string.Equals(packet.RobotId, existing.Id, StringComparison.OrdinalIgnoreCase))
        {
            _robotLiveCache.TryRemove(packet.RobotId, out _);
        }

        existing.Status = string.IsNullOrEmpty(packet.Status) ? (packet.IsCharging ? "Charging" : "Online") : packet.Status;
        if (string.Equals(existing.Status, "Offline", StringComparison.OrdinalIgnoreCase)
            || string.Equals(existing.Status, "Disconnected", StringComparison.OrdinalIgnoreCase))
        {
            existing.Status = "Offline";
            existing.IsCharging = false;
            existing.Battery = 0;
        }
        else
        {
            existing.Battery = Math.Clamp(packet.Battery, 0, 100);
            existing.IsCharging = packet.IsCharging;
        }
        existing.BatteryText = (existing.IsCharging ? "⚡ " : "🔋 ") + existing.Battery + "%";
        existing.BatteryColor = existing.Battery > 50 ? "#10B981" : existing.Battery > 20 ? "#F59E0B" : "#EF4444";

        existing.StatusColor = existing.Status switch
        {
            "Online" => "#10B981",
            "Charging" => "#F59E0B",
            "EmergencyStop" => "#EF4444",
            _ => "#64748B"
        };

        if (!string.IsNullOrEmpty(packet.MapName)) existing.AssignedMap = packet.MapName;
        existing.PoseX = packet.PoseX;
        existing.PoseY = packet.PoseY;
        existing.PoseAngle = packet.PoseAngle;
        if (!string.IsNullOrEmpty(packet.ActiveMode)) existing.ActiveMode = packet.ActiveMode;
        if (!string.IsNullOrEmpty(packet.OrgId)) existing.OrgId = packet.OrgId;
        if (!string.IsNullOrEmpty(packet.SiteId)) existing.SiteId = packet.SiteId;
        if (!string.IsNullOrEmpty(packet.AppVersion)) existing.AppVersion = packet.AppVersion;
        existing.LastSeen = DateTime.UtcNow;

        // Track predictive maintenance operating hours & distance
        AccumulateMaintenanceMetrics(existing.Id, packet);

        // Async write back to DB (chỉ UPDATE bản ghi đã tồn tại)
        UpdateRobotInDb(existing);
    }

    private void UpdateRobotInDb(CloudRobotItem r)
    {
        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            string sql = @"
                UPDATE Robots SET 
                    Status = @status, 
                    Battery = @battery, 
                    IsCharging = @charging, 
                    PoseX = @x, 
                    PoseY = @y, 
                    PoseAngle = @angle, 
                    AssignedMap = CASE WHEN @map != '' THEN @map ELSE AssignedMap END,
                    AppVersion = CASE WHEN @ver != '' THEN @ver ELSE AppVersion END,
                    LastSeen = datetime('now')
                WHERE Id = @id OR Name = @id;
            ";
            using var cmd = new SqliteCommand(sql, conn);
            cmd.Parameters.AddWithValue("@id", r.Id);
            cmd.Parameters.AddWithValue("@status", r.Status);
            cmd.Parameters.AddWithValue("@battery", r.Battery);
            cmd.Parameters.AddWithValue("@charging", r.IsCharging ? 1 : 0);
            cmd.Parameters.AddWithValue("@x", r.PoseX);
            cmd.Parameters.AddWithValue("@y", r.PoseY);
            cmd.Parameters.AddWithValue("@angle", r.PoseAngle);
            cmd.Parameters.AddWithValue("@map", r.AssignedMap ?? "");
            cmd.Parameters.AddWithValue("@ver", r.AppVersion ?? "");
            cmd.ExecuteNonQuery();
        }
        catch (Exception)
        {
            // Non-critical background telemetry persist error
        }
    }

    public FleetSummaryDto GetFleetSummary(string? orgId = null, string? siteId = null)
    {
        var robots = GetAllRobots(orgId, siteId);
        int total = robots.Count;
        int online = robots.Count(r => r.Status == "Online");
        int charging = robots.Count(r => r.Status == "Charging" || r.IsCharging);
        int offline = total - online - charging;
        int avgBat = total > 0 ? (int)robots.Average(r => r.Battery) : 0;

        return new FleetSummaryDto
        {
            TotalOrganizations = GetOrganizations().Count,
            TotalSites = GetSites().Count,
            TotalRobots = total,
            OnlineRobots = online,
            ChargingRobots = charging,
            OfflineRobots = Math.Max(0, offline),
            AvgBattery = avgBat,
            ActiveOrders = online > 0 ? 12 : 0,
            ServerTime = DateTime.UtcNow
        };
    }

    public void AddAlert(FleetAlertItem alert)
    {
        _recentAlerts.Enqueue(alert);
        while (_recentAlerts.Count > 50) _recentAlerts.TryDequeue(out _);
    }

    public List<FleetAlertItem> GetRecentAlerts(string? orgId = null, string? siteId = null)
    {
        var all = _recentAlerts.Reverse();
        if (!string.IsNullOrWhiteSpace(siteId) || !string.IsNullOrWhiteSpace(orgId))
        {
            var allowedIds = new HashSet<string>(
                GetAllRobots(orgId, siteId).Select(r => r.Id),
                StringComparer.OrdinalIgnoreCase);
            all = all.Where(a => !string.IsNullOrEmpty(a.RobotId) && allowedIds.Contains(a.RobotId));
        }
        return all.Take(15).ToList();
    }

    private List<CloudRobotItem> GetAllRobotsFromDb()
    {
        var list = new List<CloudRobotItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE Robots ADD COLUMN AppVersion TEXT DEFAULT '';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }
        try
        {
            using var alterCmd2 = new SqliteCommand("ALTER TABLE Robots ADD COLUMN AvailableMapsJson TEXT DEFAULT '[]';", conn);
            alterCmd2.ExecuteNonQuery();
        }
        catch { }

        string sql = @"
            SELECT r.Id, r.Name, r.Model, r.SiteId, s.Name, s.OrganizationId, o.Name,
                   r.Ip, r.Port, r.Status, r.Battery, r.IsCharging, r.AssignedMap, r.PoseX, r.PoseY, r.PoseAngle, r.AppVersion, r.AvailableMapsJson
            FROM Robots r
            LEFT JOIN Sites s ON r.SiteId = s.Id
            LEFT JOIN Organizations o ON s.OrganizationId = o.Id;
        ";

        using var cmd = new SqliteCommand(sql, conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            int bat = reader.GetInt32(10);
            bool isChg = reader.GetInt32(11) == 1;
            string status = reader.IsDBNull(9) ? "Online" : reader.GetString(9);
            var availMaps = new List<string>();
            if (!reader.IsDBNull(17))
            {
                try { availMaps = System.Text.Json.JsonSerializer.Deserialize<List<string>>(reader.GetString(17)) ?? new List<string>(); } catch { }
            }

            list.Add(new CloudRobotItem
            {
                Id = reader.GetString(0),
                Name = reader.GetString(1),
                Model = reader.IsDBNull(2) ? "OrionStar Lucki" : reader.GetString(2),
                SiteId = reader.IsDBNull(3) ? "" : reader.GetString(3),
                SiteName = reader.IsDBNull(4) ? "Chi nhánh" : reader.GetString(4),
                OrgId = reader.IsDBNull(5) ? "" : reader.GetString(5),
                OrgName = reader.IsDBNull(6) ? "" : reader.GetString(6),
                Ip = reader.IsDBNull(7) ? "192.168.0.32" : reader.GetString(7),
                Port = reader.GetInt32(8),
                Status = status,
                StatusColor = status == "Online" ? "#10B981" : status == "Charging" ? "#F59E0B" : "#64748B",
                Battery = bat,
                IsCharging = isChg,
                BatteryText = (isChg ? "⚡ " : "🔋 ") + bat + "%",
                BatteryColor = bat > 50 ? "#10B981" : bat > 20 ? "#F59E0B" : "#EF4444",
                AssignedMap = reader.IsDBNull(12) ? "tang 2-1110154527" : reader.GetString(12),
                AvailableMaps = availMaps,
                PoseX = reader.GetDouble(13),
                PoseY = reader.GetDouble(14),
                PoseAngle = reader.GetDouble(15),
                AppVersion = reader.IsDBNull(16) ? "" : reader.GetString(16),
                LastSeen = DateTime.UtcNow
            });
        }
        return list;
    }

    private CloudUserAccountItem _currentUser = new CloudUserAccountItem
    {
        Id = "USR-01",
        Username = "admin",
        FullName = "Quản trị viên LH",
        Email = "admin@lehoangrobotics.vn",
        Role = "SuperAdmin",
        OrganizationName = "Lê Hoàng Robotics Corp",
        SiteName = "Toàn hệ thống",
        IsActive = true
    };

    public CloudUserAccountItem GetCurrentUser() => _currentUser;

    public void SetCurrentUser(CloudUserAccountItem user)
    {
        if (user != null) _currentUser = user;
    }

    public List<CloudUserAccountItem> GetUserAccounts()
    {
        var list = new List<CloudUserAccountItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        string sql = @"
            SELECT u.Id, u.Username, u.FullName, u.Email, u.Role,
                   u.OrganizationId, o.Name AS OrgName,
                   u.SiteId, s.Name AS SiteName, u.IsActive
            FROM UserAccounts u
            LEFT JOIN Organizations o ON u.OrganizationId = o.Id
            LEFT JOIN Sites s ON u.SiteId = s.Id
            ORDER BY u.Username ASC;";
        using var cmd = new SqliteCommand(sql, conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new CloudUserAccountItem
            {
                Id = reader.GetString(0),
                Username = reader.GetString(1),
                FullName = reader.GetString(2),
                Email = reader.IsDBNull(3) ? "" : reader.GetString(3),
                Role = reader.GetString(4),
                OrganizationId = reader.IsDBNull(5) ? null : reader.GetString(5),
                OrganizationName = reader.IsDBNull(6) ? "Lê Hoàng Robotics Corp" : reader.GetString(6),
                SiteId = reader.IsDBNull(7) ? null : reader.GetString(7),
                SiteName = reader.IsDBNull(8) ? "Toàn hệ thống" : reader.GetString(8),
                IsActive = reader.GetInt32(9) == 1
            });
        }
        return list;
    }

    public CloudUserAccountItem? Authenticate(string username, string password)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        string sql = @"
            SELECT u.Id, u.Username, u.FullName, u.Email, u.Role,
                   u.OrganizationId, o.Name AS OrgName,
                   u.SiteId, s.Name AS SiteName, u.IsActive, u.Password
            FROM UserAccounts u
            LEFT JOIN Organizations o ON u.OrganizationId = o.Id
            LEFT JOIN Sites s ON u.SiteId = s.Id
            WHERE LOWER(u.Username) = LOWER(@Username) AND u.IsActive = 1
            LIMIT 1;";
        using var cmd = new SqliteCommand(sql, conn);
        cmd.Parameters.AddWithValue("@Username", username.Trim());
        using var reader = cmd.ExecuteReader();
        if (reader.Read())
        {
            string storedPwd = reader.IsDBNull(10) ? "" : reader.GetString(10);
            if (!PasswordHasher.Verify(password.Trim(), storedPwd))
                return null;

            string userId = reader.GetString(0);
            var user = new CloudUserAccountItem
            {
                Id = userId,
                Username = reader.GetString(1),
                FullName = reader.GetString(2),
                Email = reader.IsDBNull(3) ? "" : reader.GetString(3),
                Role = reader.GetString(4),
                OrganizationId = reader.IsDBNull(5) ? null : reader.GetString(5),
                OrganizationName = reader.IsDBNull(6) ? "Lê Hoàng Robotics Corp" : reader.GetString(6),
                SiteId = reader.IsDBNull(7) ? null : reader.GetString(7),
                SiteName = reader.IsDBNull(8) ? "Toàn hệ thống" : reader.GetString(8),
                IsActive = reader.GetInt32(9) == 1
            };

            if (!PasswordHasher.IsHashed(storedPwd))
            {
                reader.Close();
                using var up = new SqliteCommand("UPDATE UserAccounts SET Password = @Hash WHERE Id = @Id;", conn);
                up.Parameters.AddWithValue("@Hash", PasswordHasher.Hash(password.Trim()));
                up.Parameters.AddWithValue("@Id", userId);
                up.ExecuteNonQuery();
            }

            _currentUser = user;
            return user;
        }
        return null;
    }

    private readonly System.Collections.Concurrent.ConcurrentDictionary<string, CloudMapInfo> _mapCache = new(StringComparer.OrdinalIgnoreCase);

    public void SaveMapInfo(CloudMapInfo mapInfo)
    {
        if (mapInfo == null || string.IsNullOrWhiteSpace(mapInfo.MapName)) return;
        _mapCache[mapInfo.MapName] = mapInfo;

        try
        {
            string safeMapName = string.Join("_", mapInfo.MapName.Split(Path.GetInvalidFileNameChars()));
            string json = System.Text.Json.JsonSerializer.Serialize(mapInfo, new System.Text.Json.JsonSerializerOptions { WriteIndented = true });

            string[] mapDirs = new[]
            {
                Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps"),
                Path.Combine(AppContext.BaseDirectory, "wwwroot", "maps"),
                @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\wwwroot\maps",
                @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Release\net8.0\wwwroot\maps",
                @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Debug\net8.0\wwwroot\maps"
            };

            foreach (var md in mapDirs)
            {
                try
                {
                    Directory.CreateDirectory(md);
                    File.WriteAllText(Path.Combine(md, $"{safeMapName}.json"), json);
                }
                catch { }
            }

            // Sync to saved_stations.json
            UpdateSavedStationsFile(mapInfo.MapName, mapInfo.Stations);
        }
        catch { }
    }

    public static void UpdateSavedStationsFile(string mapName, List<MapStationItem> stations)
    {
        if (string.IsNullOrWhiteSpace(mapName) || stations == null) return;
        string[] targetFiles = new[]
        {
            Path.Combine(AppContext.BaseDirectory, "saved_stations.json"),
            Path.Combine(Directory.GetCurrentDirectory(), "saved_stations.json"),
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\saved_stations.json",
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangControlCenter\saved_stations.json",
            @"F:\EDU\2026\LEHOANGROBOTICS\saved_stations.json"
        };

        var stationObjects = stations.Select(s => new
        {
            Name = s.Name,
            X = s.X,
            Y = s.Y,
            Theta = s.Theta
        }).ToList();

        foreach (var file in targetFiles)
        {
            try
            {
                var dir = Path.GetDirectoryName(file);
                if (!string.IsNullOrEmpty(dir) && !Directory.Exists(dir)) continue;

                var dict = new Dictionary<string, object>(StringComparer.OrdinalIgnoreCase);
                if (File.Exists(file))
                {
                    try
                    {
                        var existing = System.Text.Json.JsonSerializer.Deserialize<Dictionary<string, object>>(File.ReadAllText(file));
                        if (existing != null) dict = existing;
                    }
                    catch { }
                }
                dict[mapName] = stationObjects;
                var updatedJson = System.Text.Json.JsonSerializer.Serialize(dict, new System.Text.Json.JsonSerializerOptions { WriteIndented = true });
                File.WriteAllText(file, updatedJson);
            }
            catch { }
        }
    }

    public CloudMapInfo GetMapInfo(string? mapName = null)
    {
        string targetMap = string.IsNullOrWhiteSpace(mapName) ? "TANG2-1121134718" : mapName.Trim();

        // 1. In-memory cache
        if (_mapCache.TryGetValue(targetMap, out var cached))
        {
            return cached;
        }

        // 2. Persistent map json in wwwroot/maps/{safeMapName}.json
        string safeMapName = string.Join("_", targetMap.Split(Path.GetInvalidFileNameChars()));
        string[] jsonSearchPaths = new[]
        {
            Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps", $"{safeMapName}.json"),
            Path.Combine(AppContext.BaseDirectory, "wwwroot", "maps", $"{safeMapName}.json"),
            Path.Combine(Directory.GetCurrentDirectory(), "maps", $"{safeMapName}.json")
        };
        foreach (var jp in jsonSearchPaths)
        {
            if (File.Exists(jp))
            {
                try
                {
                    var parsed = System.Text.Json.JsonSerializer.Deserialize<CloudMapInfo>(File.ReadAllText(jp));
                    if (parsed != null)
                    {
                        _mapCache[targetMap] = parsed;
                        return parsed;
                    }
                }
                catch { }
            }
        }

        // 3. Check if image file exists in wwwroot/maps/
        string imageRel = "img/default_map_hd.png";
        string[] imageCandidates = new[]
        {
            Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps", $"map_{safeMapName}.png"),
            Path.Combine(AppContext.BaseDirectory, "wwwroot", "maps", $"map_{safeMapName}.png"),
            Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps", $"{safeMapName}.png")
        };
        foreach (var ic in imageCandidates)
        {
            if (File.Exists(ic))
            {
                imageRel = $"maps/{Path.GetFileName(ic)}";
                break;
            }
        }

        var info = new CloudMapInfo
        {
            MapName = targetMap,
            ImageUrl = imageRel,
            MinX = -5.0,
            MaxX = 8.0,
            MinY = -6.0,
            MaxY = 13.0,
            Stations = new List<MapStationItem>()
        };

        string[] candidatePaths = new[]
        {
            Path.Combine(AppContext.BaseDirectory, "saved_stations.json"),
            Path.Combine(Directory.GetCurrentDirectory(), "saved_stations.json"),
            Path.Combine(Directory.GetCurrentDirectory(), "..", "LeHoangControlCenter", "saved_stations.json"),
            @"F:\EDU\2026\LEHOANGROBOTICS\LeHoangControlCenter\saved_stations.json"
        };

        foreach (var path in candidatePaths)
        {
            if (File.Exists(path))
            {
                try
                {
                    var json = File.ReadAllText(path);
                    using var doc = System.Text.Json.JsonDocument.Parse(json);
                    System.Text.Json.JsonElement floorElement = default;
                    if (doc.RootElement.TryGetProperty(info.MapName, out var found))
                    {
                        floorElement = found;
                    }
                    else if (string.IsNullOrWhiteSpace(mapName))
                    {
                        foreach (var prop in doc.RootElement.EnumerateObject())
                        {
                            floorElement = prop.Value;
                            info.MapName = prop.Name;
                            break;
                        }
                    }

                    if (floorElement.ValueKind == System.Text.Json.JsonValueKind.Array)
                    {
                        foreach (var item in floorElement.EnumerateArray())
                        {
                            string name = item.TryGetProperty("Name", out var n) ? n.GetString() ?? "" : "";
                            double x = item.TryGetProperty("X", out var xProp) ? xProp.GetDouble() : 0.0;
                            double y = item.TryGetProperty("Y", out var yProp) ? yProp.GetDouble() : 0.0;
                            double th = item.TryGetProperty("Theta", out var thProp) ? thProp.GetDouble() : 0.0;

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

                            info.Stations.Add(new MapStationItem
                            {
                                Name = name,
                                X = x,
                                Y = y,
                                Theta = th,
                                Icon = icon,
                                Type = type
                            });
                        }
                        if (info.Stations.Count > 0) return info;
                    }
                }
                catch { }
            }
        }

        // Fallback default stations only if no map name specified
        if (string.IsNullOrWhiteSpace(mapName))
        {
            info.Stations = new List<MapStationItem>
            {
                new() { Name = "Charging Point", X = 3.12, Y = 3.55, Icon = "⚡", Type = "charge" },
                new() { Name = "Charging Pole", X = 3.12, Y = 3.55, Icon = "🔌", Type = "dock" }
            };
        }
        else
        {
            info.Stations = new List<MapStationItem>();
        }
        return info;
    }

    public AdConfigDto GetAdConfig(string? robotId = null)
    {
        string targetRobot = robotId?.Trim() ?? "";
        var dto = new AdConfigDto { TargetRobotId = targetRobot, Enabled = true, IntervalSec = 5 };
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        string enKey = string.IsNullOrEmpty(targetRobot) ? "Enabled" : $"Enabled_{targetRobot}";
        string intKey = string.IsNullOrEmpty(targetRobot) ? "IntervalSec" : $"IntervalSec_{targetRobot}";

        using (var setCmd = new SqliteCommand("SELECT Key, Value FROM AdSettings WHERE Key IN (@EnKey, @IntKey, 'Enabled', 'IntervalSec');", conn))
        {
            setCmd.Parameters.AddWithValue("@EnKey", enKey);
            setCmd.Parameters.AddWithValue("@IntKey", intKey);
            using var reader = setCmd.ExecuteReader();
            var map = new Dictionary<string, string>();
            while (reader.Read())
            {
                map[reader.GetString(0)] = reader.GetString(1);
            }
            if (map.TryGetValue(enKey, out var ev) && bool.TryParse(ev, out var b1)) dto.Enabled = b1;
            else if (map.TryGetValue("Enabled", out var ev0) && bool.TryParse(ev0, out var b0)) dto.Enabled = b0;

            if (map.TryGetValue(intKey, out var iv) && int.TryParse(iv, out var s1)) dto.IntervalSec = Math.Max(2, s1);
            else if (map.TryGetValue("IntervalSec", out var iv0) && int.TryParse(iv0, out var s0)) dto.IntervalSec = Math.Max(2, s0);
        }

        string sql = string.IsNullOrEmpty(targetRobot)
            ? "SELECT Id, Title, FileName, Url, TargetRobotId, IsEnabled, CreatedAt FROM AdMedia WHERE TargetRobotId = '' ORDER BY CreatedAt DESC;"
            : "SELECT Id, Title, FileName, Url, TargetRobotId, IsEnabled, CreatedAt FROM AdMedia WHERE TargetRobotId = @RobotId ORDER BY CreatedAt DESC;";

        using (var cmd = new SqliteCommand(sql, conn))
        {
            if (!string.IsNullOrEmpty(targetRobot))
                cmd.Parameters.AddWithValue("@RobotId", targetRobot);
            using var reader = cmd.ExecuteReader();
            while (reader.Read())
            {
                dto.Ads.Add(new AdMediaItem
                {
                    Id = reader.GetString(0),
                    Title = reader.GetString(1),
                    FileName = reader.GetString(2),
                    Url = reader.GetString(3),
                    TargetRobotId = reader.IsDBNull(4) ? "" : reader.GetString(4),
                    IsEnabled = reader.GetInt32(5) == 1,
                    CreatedAt = reader.GetString(6)
                });
            }
        }
        return dto;
    }

    public void SaveAdSettings(bool enabled, int intervalSec, string? robotId = null)
    {
        string targetRobot = robotId?.Trim() ?? "";
        string enKey = string.IsNullOrEmpty(targetRobot) ? "Enabled" : $"Enabled_{targetRobot}";
        string intKey = string.IsNullOrEmpty(targetRobot) ? "IntervalSec" : $"IntervalSec_{targetRobot}";

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO AdSettings (Key, Value) VALUES (@EnKey, @Enabled)
            ON CONFLICT(Key) DO UPDATE SET Value = @Enabled;
            INSERT INTO AdSettings (Key, Value) VALUES (@IntKey, @IntervalSec)
            ON CONFLICT(Key) DO UPDATE SET Value = @IntervalSec;", conn);
        cmd.Parameters.AddWithValue("@EnKey", enKey);
        cmd.Parameters.AddWithValue("@IntKey", intKey);
        cmd.Parameters.AddWithValue("@Enabled", enabled.ToString());
        cmd.Parameters.AddWithValue("@IntervalSec", Math.Max(2, intervalSec).ToString());
        cmd.ExecuteNonQuery();
    }

    public void SaveAdMedia(AdMediaItem item)
    {
        if (string.IsNullOrWhiteSpace(item.Id)) item.Id = "AD-" + Guid.NewGuid().ToString("N")[..8].ToUpper();
        if (string.IsNullOrWhiteSpace(item.CreatedAt)) item.CreatedAt = DateTime.UtcNow.ToString("o");
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO AdMedia (Id, Title, FileName, Url, TargetRobotId, IsEnabled, CreatedAt)
            VALUES (@Id, @Title, @FileName, @Url, @TargetRobotId, @IsEnabled, @CreatedAt)
            ON CONFLICT(Id) DO UPDATE SET Title = @Title, TargetRobotId = @TargetRobotId, IsEnabled = @IsEnabled;", conn);
        cmd.Parameters.AddWithValue("@Id", item.Id);
        cmd.Parameters.AddWithValue("@Title", item.Title);
        cmd.Parameters.AddWithValue("@FileName", item.FileName);
        cmd.Parameters.AddWithValue("@Url", item.Url);
        cmd.Parameters.AddWithValue("@TargetRobotId", item.TargetRobotId ?? "");
        cmd.Parameters.AddWithValue("@IsEnabled", item.IsEnabled ? 1 : 0);
        cmd.Parameters.AddWithValue("@CreatedAt", item.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    public AdMediaItem? DeleteAdMedia(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        AdMediaItem? found = null;
        using (var q = new SqliteCommand("SELECT Id, Title, FileName, Url, TargetRobotId, IsEnabled, CreatedAt FROM AdMedia WHERE Id = @Id;", conn))
        {
            q.Parameters.AddWithValue("@Id", id);
            using var r = q.ExecuteReader();
            if (r.Read())
            {
                found = new AdMediaItem
                {
                    Id = r.GetString(0),
                    Title = r.GetString(1),
                    FileName = r.GetString(2),
                    Url = r.GetString(3),
                    TargetRobotId = r.IsDBNull(4) ? "" : r.GetString(4),
                    IsEnabled = r.GetInt32(5) == 1,
                    CreatedAt = r.GetString(6)
                };
            }
        }
        using var cmd = new SqliteCommand("DELETE FROM AdMedia WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        cmd.ExecuteNonQuery();
        return found;
    }

    private void MigrateLegacyAdsToContexts(SqliteConnection conn)
    {
        var grouped = new Dictionary<string, List<AdMediaItem>>();
        using (var cmd = new SqliteCommand("SELECT Id, Title, FileName, Url, TargetRobotId, IsEnabled, CreatedAt FROM AdMedia ORDER BY CreatedAt ASC;", conn))
        using (var reader = cmd.ExecuteReader())
        {
            while (reader.Read())
            {
                var item = new AdMediaItem
                {
                    Id = reader.GetString(0),
                    Title = reader.GetString(1),
                    FileName = reader.GetString(2),
                    Url = reader.GetString(3),
                    TargetRobotId = reader.IsDBNull(4) ? "" : reader.GetString(4),
                    IsEnabled = reader.GetInt32(5) == 1,
                    CreatedAt = reader.GetString(6)
                };
                if (!grouped.TryGetValue(item.TargetRobotId, out var list))
                {
                    list = new List<AdMediaItem>();
                    grouped[item.TargetRobotId] = list;
                }
                if (list.Count < 5) list.Add(item);
            }
        }

        foreach (var kv in grouped)
        {
            var cfg = GetAdConfig(kv.Key);
            string ctxName = string.IsNullOrEmpty(kv.Key) ? "Ngữ cảnh Mặc định (Dùng chung)" : $"Ngữ cảnh Mặc định ({kv.Key})";
            string now = DateTime.UtcNow.ToString("o");
            using var ins = new SqliteCommand(@"
                INSERT INTO AdContexts (Id, Name, TargetRobotId, Enabled, IntervalSec, AdsJson, CreatedAt, UpdatedAt)
                VALUES (@Id, @Name, @TargetRobotId, @Enabled, @IntervalSec, @AdsJson, @CreatedAt, @UpdatedAt);", conn);
            ins.Parameters.AddWithValue("@Id", "CTX-" + Guid.NewGuid().ToString("N")[..8].ToUpper());
            ins.Parameters.AddWithValue("@Name", ctxName);
            ins.Parameters.AddWithValue("@TargetRobotId", kv.Key);
            ins.Parameters.AddWithValue("@Enabled", cfg.Enabled ? 1 : 0);
            ins.Parameters.AddWithValue("@IntervalSec", cfg.IntervalSec);
            ins.Parameters.AddWithValue("@AdsJson", System.Text.Json.JsonSerializer.Serialize(kv.Value));
            ins.Parameters.AddWithValue("@CreatedAt", now);
            ins.Parameters.AddWithValue("@UpdatedAt", now);
            ins.ExecuteNonQuery();
        }
    }

    public List<AdContextItem> GetAdContexts()
    {
        var list = new List<AdContextItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE AdContexts ADD COLUMN SiteId TEXT NOT NULL DEFAULT '';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }
        using var cmd = new SqliteCommand("SELECT Id, Name, TargetRobotId, Enabled, IntervalSec, AdsJson, CreatedAt, UpdatedAt, SiteId FROM AdContexts ORDER BY UpdatedAt DESC;", conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            var ads = new List<AdMediaItem>();
            try
            {
                string json = reader.IsDBNull(5) ? "[]" : reader.GetString(5);
                ads = System.Text.Json.JsonSerializer.Deserialize<List<AdMediaItem>>(json) ?? new List<AdMediaItem>();
            }
            catch { }

            list.Add(new AdContextItem
            {
                Id = reader.GetString(0),
                Name = reader.GetString(1),
                TargetRobotId = reader.IsDBNull(2) ? "" : reader.GetString(2),
                Enabled = reader.GetInt32(3) == 1,
                IntervalSec = Math.Max(2, reader.GetInt32(4)),
                Ads = ads,
                CreatedAt = reader.GetString(6),
                UpdatedAt = reader.GetString(7),
                SiteId = reader.IsDBNull(8) ? "" : reader.GetString(8)
            });
        }
        return list;
    }

    public AdContextItem? GetAdContextById(string id)
    {
        return GetAdContexts().FirstOrDefault(c => string.Equals(c.Id, id, StringComparison.OrdinalIgnoreCase));
    }

    public void SaveAdContext(AdContextItem ctx)
    {
        if (string.IsNullOrWhiteSpace(ctx.Id)) ctx.Id = "CTX-" + Guid.NewGuid().ToString("N")[..8].ToUpper();
        string now = DateTime.UtcNow.ToString("o");
        if (string.IsNullOrWhiteSpace(ctx.CreatedAt)) ctx.CreatedAt = now;
        ctx.UpdatedAt = now;

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE AdContexts ADD COLUMN SiteId TEXT NOT NULL DEFAULT '';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }
        using var cmd = new SqliteCommand(@"
            INSERT INTO AdContexts (Id, Name, TargetRobotId, SiteId, Enabled, IntervalSec, AdsJson, CreatedAt, UpdatedAt)
            VALUES (@Id, @Name, @TargetRobotId, @SiteId, @Enabled, @IntervalSec, @AdsJson, @CreatedAt, @UpdatedAt)
            ON CONFLICT(Id) DO UPDATE SET
                Name = @Name,
                TargetRobotId = @TargetRobotId,
                SiteId = @SiteId,
                Enabled = @Enabled,
                IntervalSec = @IntervalSec,
                AdsJson = @AdsJson,
                UpdatedAt = @UpdatedAt;", conn);
        cmd.Parameters.AddWithValue("@Id", ctx.Id);
        cmd.Parameters.AddWithValue("@Name", ctx.Name ?? "Ngữ cảnh mới");
        cmd.Parameters.AddWithValue("@TargetRobotId", ctx.TargetRobotId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@SiteId", ctx.SiteId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@Enabled", ctx.Enabled ? 1 : 0);
        cmd.Parameters.AddWithValue("@IntervalSec", Math.Max(2, ctx.IntervalSec));
        cmd.Parameters.AddWithValue("@AdsJson", System.Text.Json.JsonSerializer.Serialize(ctx.Ads ?? new List<AdMediaItem>()));
        cmd.Parameters.AddWithValue("@CreatedAt", ctx.CreatedAt);
        cmd.Parameters.AddWithValue("@UpdatedAt", ctx.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    public bool DeleteAdContext(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM AdContexts WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        return cmd.ExecuteNonQuery() > 0;
    }

    public AdConfigDto? ApplyContextToRobot(string contextId, string? targetRobotOverride = null)
    {
        var ctx = GetAdContextById(contextId);
        if (ctx == null) return null;

        string targetRobot = (targetRobotOverride != null ? targetRobotOverride : ctx.TargetRobotId)?.Trim() ?? "";
        SaveAdSettings(ctx.Enabled, ctx.IntervalSec, targetRobot);

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using (var del = new SqliteCommand("DELETE FROM AdMedia WHERE TargetRobotId = @RobotId;", conn))
        {
            del.Parameters.AddWithValue("@RobotId", targetRobot);
            del.ExecuteNonQuery();
        }

        foreach (var ad in ctx.Ads.Take(5))
        {
            var copy = new AdMediaItem
            {
                Id = "AD-" + Guid.NewGuid().ToString("N")[..8].ToUpper(),
                Title = ad.Title,
                FileName = ad.FileName,
                Url = ad.Url,
                TargetRobotId = targetRobot,
                IsEnabled = ctx.Enabled,
                CreatedAt = string.IsNullOrEmpty(ad.CreatedAt) ? DateTime.UtcNow.ToString("o") : ad.CreatedAt
            };
            SaveAdMedia(copy);
        }

        return GetAdConfig(targetRobot);
    }

    public List<PatrolRouteItem> GetPatrolRoutes()
    {
        var list = new List<PatrolRouteItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE PatrolRoutes ADD COLUMN Speed REAL NOT NULL DEFAULT 0.6;", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }
        try
        {
            using var alterSiteCmd = new SqliteCommand("ALTER TABLE PatrolRoutes ADD COLUMN SiteId TEXT NOT NULL DEFAULT '';", conn);
            alterSiteCmd.ExecuteNonQuery();
        }
        catch { }

        using var cmd = new SqliteCommand("SELECT Id, Name, RobotId, MapName, PointsJson, Loops, DwellSeconds, Speed, CreatedAt, UpdatedAt, SiteId FROM PatrolRoutes ORDER BY UpdatedAt DESC;", conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            var pts = new List<string>();
            try
            {
                string json = reader.IsDBNull(4) ? "[]" : reader.GetString(4);
                pts = System.Text.Json.JsonSerializer.Deserialize<List<string>>(json) ?? new List<string>();
            }
            catch { }

            double speed = reader.IsDBNull(7) ? 0.6 : reader.GetDouble(7);
            if (speed <= 0) speed = 0.6;

            list.Add(new PatrolRouteItem
            {
                Id = reader.GetString(0),
                Name = reader.GetString(1),
                RobotId = reader.IsDBNull(2) ? "" : reader.GetString(2),
                MapName = reader.IsDBNull(3) ? "" : reader.GetString(3),
                Points = pts,
                Loops = reader.GetInt32(5),
                DwellSeconds = Math.Max(0, reader.GetInt32(6)),
                Speed = Math.Clamp(speed, 0.2, 1.2),
                CreatedAt = reader.GetString(8),
                UpdatedAt = reader.GetString(9),
                SiteId = reader.IsDBNull(10) ? "" : reader.GetString(10)
            });
        }
        return list;
    }

    public PatrolRouteItem? GetPatrolRouteById(string id)
    {
        return GetPatrolRoutes().FirstOrDefault(r => string.Equals(r.Id, id, StringComparison.OrdinalIgnoreCase));
    }

    public void SavePatrolRoute(PatrolRouteItem route)
    {
        if (string.IsNullOrWhiteSpace(route.Id)) route.Id = "PTR-" + Guid.NewGuid().ToString("N")[..8].ToUpper();
        string now = DateTime.UtcNow.ToString("o");
        if (string.IsNullOrWhiteSpace(route.CreatedAt)) route.CreatedAt = now;
        route.UpdatedAt = now;
        double safeSpeed = Math.Clamp(route.Speed <= 0 ? 0.6 : route.Speed, 0.2, 1.2);
        route.Speed = safeSpeed;

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE PatrolRoutes ADD COLUMN Speed REAL NOT NULL DEFAULT 0.6;", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }
        try
        {
            using var alterSiteCmd = new SqliteCommand("ALTER TABLE PatrolRoutes ADD COLUMN SiteId TEXT NOT NULL DEFAULT '';", conn);
            alterSiteCmd.ExecuteNonQuery();
        }
        catch { }

        using var cmd = new SqliteCommand(@"
            INSERT INTO PatrolRoutes (Id, Name, RobotId, SiteId, MapName, PointsJson, Loops, DwellSeconds, Speed, CreatedAt, UpdatedAt)
            VALUES (@Id, @Name, @RobotId, @SiteId, @MapName, @PointsJson, @Loops, @DwellSeconds, @Speed, @CreatedAt, @UpdatedAt)
            ON CONFLICT(Id) DO UPDATE SET
                Name = @Name,
                RobotId = @RobotId,
                SiteId = @SiteId,
                MapName = @MapName,
                PointsJson = @PointsJson,
                Loops = @Loops,
                DwellSeconds = @DwellSeconds,
                Speed = @Speed,
                UpdatedAt = @UpdatedAt;", conn);
        cmd.Parameters.AddWithValue("@Id", route.Id);
        cmd.Parameters.AddWithValue("@Name", string.IsNullOrWhiteSpace(route.Name) ? "Tuyến Tuần Tra" : route.Name.Trim());
        cmd.Parameters.AddWithValue("@RobotId", route.RobotId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@SiteId", route.SiteId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@MapName", route.MapName?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@PointsJson", System.Text.Json.JsonSerializer.Serialize(route.Points ?? new List<string>()));
        cmd.Parameters.AddWithValue("@Loops", route.Loops == 0 ? 1 : route.Loops);
        cmd.Parameters.AddWithValue("@DwellSeconds", Math.Max(0, route.DwellSeconds));
        cmd.Parameters.AddWithValue("@Speed", safeSpeed);
        cmd.Parameters.AddWithValue("@CreatedAt", route.CreatedAt);
        cmd.Parameters.AddWithValue("@UpdatedAt", route.UpdatedAt);
        cmd.ExecuteNonQuery();
    }

    public bool DeletePatrolRoute(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM PatrolRoutes WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        return cmd.ExecuteNonQuery() > 0;
    }

    public List<FleetScheduleItem> GetSchedules()
    {
        var list = new List<FleetScheduleItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            SELECT Id, Name, TimeOfDay, DaysOfWeek, RobotId, ActionType, TargetRefId, TargetParam, Enabled, LastRunDate, LastRunStatus, CreatedAt
            FROM FleetSchedules
            ORDER BY TimeOfDay ASC, Name ASC;", conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new FleetScheduleItem
            {
                Id = reader.GetString(0),
                Name = reader.GetString(1),
                TimeOfDay = reader.GetString(2),
                DaysOfWeek = reader.IsDBNull(3) ? "ALL" : reader.GetString(3),
                RobotId = reader.IsDBNull(4) ? "" : reader.GetString(4),
                ActionType = reader.GetString(5),
                TargetRefId = reader.IsDBNull(6) ? "" : reader.GetString(6),
                TargetParam = reader.IsDBNull(7) ? "" : reader.GetString(7),
                Enabled = reader.GetInt32(8) == 1,
                LastRunDate = reader.IsDBNull(9) ? "" : reader.GetString(9),
                LastRunStatus = reader.IsDBNull(10) ? "" : reader.GetString(10),
                CreatedAt = reader.IsDBNull(11) ? "" : reader.GetString(11)
            });
        }
        return list;
    }

    public FleetScheduleItem? GetScheduleById(string id)
    {
        return GetSchedules().FirstOrDefault(s => string.Equals(s.Id, id, StringComparison.OrdinalIgnoreCase));
    }

    public void SaveSchedule(FleetScheduleItem item)
    {
        if (string.IsNullOrWhiteSpace(item.Id)) item.Id = "SCH-" + Guid.NewGuid().ToString("N")[..8].ToUpper();
        if (string.IsNullOrWhiteSpace(item.CreatedAt)) item.CreatedAt = DateTime.UtcNow.ToString("o");

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO FleetSchedules (Id, Name, TimeOfDay, DaysOfWeek, RobotId, ActionType, TargetRefId, TargetParam, Enabled, LastRunDate, LastRunStatus, CreatedAt)
            VALUES (@Id, @Name, @TimeOfDay, @DaysOfWeek, @RobotId, @ActionType, @TargetRefId, @TargetParam, @Enabled, @LastRunDate, @LastRunStatus, @CreatedAt)
            ON CONFLICT(Id) DO UPDATE SET
                Name = @Name,
                TimeOfDay = @TimeOfDay,
                DaysOfWeek = @DaysOfWeek,
                RobotId = @RobotId,
                ActionType = @ActionType,
                TargetRefId = @TargetRefId,
                TargetParam = @TargetParam,
                Enabled = @Enabled;", conn);
        cmd.Parameters.AddWithValue("@Id", item.Id);
        cmd.Parameters.AddWithValue("@Name", string.IsNullOrWhiteSpace(item.Name) ? $"Lịch {item.TimeOfDay}" : item.Name.Trim());
        cmd.Parameters.AddWithValue("@TimeOfDay", string.IsNullOrWhiteSpace(item.TimeOfDay) ? "08:30" : item.TimeOfDay.Trim());
        cmd.Parameters.AddWithValue("@DaysOfWeek", string.IsNullOrWhiteSpace(item.DaysOfWeek) ? "ALL" : item.DaysOfWeek.Trim());
        cmd.Parameters.AddWithValue("@RobotId", item.RobotId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@ActionType", string.IsNullOrWhiteSpace(item.ActionType) ? "START_CRUISE" : item.ActionType.Trim());
        cmd.Parameters.AddWithValue("@TargetRefId", item.TargetRefId?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@TargetParam", item.TargetParam?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@Enabled", item.Enabled ? 1 : 0);
        cmd.Parameters.AddWithValue("@LastRunDate", item.LastRunDate ?? "");
        cmd.Parameters.AddWithValue("@LastRunStatus", item.LastRunStatus ?? "");
        cmd.Parameters.AddWithValue("@CreatedAt", item.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    public bool DeleteSchedule(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM FleetSchedules WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        return cmd.ExecuteNonQuery() > 0;
    }

    public void UpdateScheduleLastRun(string id, string lastRunDate, string lastRunStatus)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("UPDATE FleetSchedules SET LastRunDate = @Date, LastRunStatus = @Status WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        cmd.Parameters.AddWithValue("@Date", lastRunDate ?? "");
        cmd.Parameters.AddWithValue("@Status", lastRunStatus ?? "");
        cmd.ExecuteNonQuery();
    }

    // ==========================================
    // TASK HISTORY & OPERATIONAL REPORTING
    // ==========================================

    public void LogTaskStart(TaskHistoryItem item, bool closePreviousRunning = true)
    {
        if (string.IsNullOrWhiteSpace(item.Id)) item.Id = "TSK-" + Guid.NewGuid().ToString("N")[..8].ToUpper();
        string nowStr = DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss");
        if (string.IsNullOrWhiteSpace(item.StartTime)) item.StartTime = nowStr;

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        if (closePreviousRunning && !string.IsNullOrWhiteSpace(item.RobotId))
        {
            CompleteRunningTasksInternal(conn, item.RobotId, null, "COMPLETED", nowStr);
        }

        if (string.IsNullOrWhiteSpace(item.RobotName) && !string.IsNullOrWhiteSpace(item.RobotId))
        {
            using var rCmd = new SqliteCommand("SELECT Name, SiteId FROM Robots WHERE Id = @Id LIMIT 1;", conn);
            rCmd.Parameters.AddWithValue("@Id", item.RobotId);
            using var rReader = rCmd.ExecuteReader();
            if (rReader.Read())
            {
                item.RobotName = rReader.IsDBNull(0) ? item.RobotId : rReader.GetString(0);
                if (string.IsNullOrWhiteSpace(item.SiteId) && !rReader.IsDBNull(1))
                    item.SiteId = rReader.GetString(1);
            }
        }
        if (string.IsNullOrWhiteSpace(item.RobotName)) item.RobotName = item.RobotId;

        using var cmd = new SqliteCommand(@"
            INSERT INTO TaskHistory (Id, RobotId, RobotName, SiteId, TaskType, TaskName, PointsSummary, Loops, StartTime, EndTime, DurationSeconds, Status, Issuer, Notes)
            VALUES (@Id, @RobotId, @RobotName, @SiteId, @TaskType, @TaskName, @PointsSummary, @Loops, @StartTime, @EndTime, @DurationSeconds, @Status, @Issuer, @Notes);", conn);
        cmd.Parameters.AddWithValue("@Id", item.Id);
        cmd.Parameters.AddWithValue("@RobotId", item.RobotId ?? "");
        cmd.Parameters.AddWithValue("@RobotName", item.RobotName ?? "");
        cmd.Parameters.AddWithValue("@SiteId", item.SiteId ?? "");
        cmd.Parameters.AddWithValue("@TaskType", item.TaskType ?? "");
        cmd.Parameters.AddWithValue("@TaskName", item.TaskName ?? "");
        cmd.Parameters.AddWithValue("@PointsSummary", item.PointsSummary ?? "");
        cmd.Parameters.AddWithValue("@Loops", item.Loops);
        cmd.Parameters.AddWithValue("@StartTime", item.StartTime);
        cmd.Parameters.AddWithValue("@EndTime", item.EndTime ?? "");
        cmd.Parameters.AddWithValue("@DurationSeconds", Math.Max(0, item.DurationSeconds));
        cmd.Parameters.AddWithValue("@Status", string.IsNullOrWhiteSpace(item.Status) ? "COMPLETED" : item.Status);
        cmd.Parameters.AddWithValue("@Issuer", string.IsNullOrWhiteSpace(item.Issuer) ? "CloudAdmin" : item.Issuer);
        cmd.Parameters.AddWithValue("@Notes", item.Notes ?? "");
        cmd.ExecuteNonQuery();
    }

    public void CompleteRunningTasks(string robotId, string? taskType, string endStatus, string? notes = null)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return;
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        CompleteRunningTasksInternal(conn, robotId, taskType, endStatus, DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"), notes);
    }

    private static void CompleteRunningTasksInternal(SqliteConnection conn, string robotId, string? taskType, string endStatus, string endTimeStr, string? notes = null)
    {
        var toClose = new List<(string id, string startTime)>();
        string selectSql = string.IsNullOrWhiteSpace(taskType)
            ? "SELECT Id, StartTime FROM TaskHistory WHERE RobotId = @RobotId AND Status = 'RUNNING';"
            : "SELECT Id, StartTime FROM TaskHistory WHERE RobotId = @RobotId AND Status = 'RUNNING' AND TaskType = @TaskType;";
        using (var sel = new SqliteCommand(selectSql, conn))
        {
            sel.Parameters.AddWithValue("@RobotId", robotId);
            if (!string.IsNullOrWhiteSpace(taskType)) sel.Parameters.AddWithValue("@TaskType", taskType);
            using var reader = sel.ExecuteReader();
            while (reader.Read())
            {
                toClose.Add((reader.GetString(0), reader.IsDBNull(1) ? "" : reader.GetString(1)));
            }
        }

        DateTime.TryParse(endTimeStr, out var endDt);
        foreach (var (id, startTime) in toClose)
        {
            int dur = 0;
            if (DateTime.TryParse(startTime, out var startDt) && endDt >= startDt)
            {
                dur = (int)Math.Round((endDt - startDt).TotalSeconds);
            }
            string updSql = notes == null
                ? "UPDATE TaskHistory SET Status = @Status, EndTime = @EndTime, DurationSeconds = @Dur WHERE Id = @Id;"
                : "UPDATE TaskHistory SET Status = @Status, EndTime = @EndTime, DurationSeconds = @Dur, Notes = @Notes WHERE Id = @Id;";
            using var upd = new SqliteCommand(updSql, conn);
            upd.Parameters.AddWithValue("@Status", endStatus);
            upd.Parameters.AddWithValue("@EndTime", endTimeStr);
            upd.Parameters.AddWithValue("@Dur", Math.Max(0, dur));
            if (notes != null) upd.Parameters.AddWithValue("@Notes", notes);
            upd.Parameters.AddWithValue("@Id", id);
            upd.ExecuteNonQuery();
        }
    }

    public bool HasRecentRunningTask(string robotId, string taskType, int withinMinutes)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return false;
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("SELECT StartTime FROM TaskHistory WHERE RobotId = @RobotId AND TaskType = @TaskType AND Status = 'RUNNING' ORDER BY StartTime DESC LIMIT 1;", conn);
        cmd.Parameters.AddWithValue("@RobotId", robotId);
        cmd.Parameters.AddWithValue("@TaskType", taskType);
        var val = cmd.ExecuteScalar()?.ToString();
        if (string.IsNullOrWhiteSpace(val)) return false;
        if (DateTime.TryParse(val, out var dt))
        {
            return (DateTime.Now - dt).TotalMinutes <= withinMinutes;
        }
        return true;
    }

    public List<TaskHistoryItem> GetTaskHistory(string? robotId = null, string? fromDate = null, string? toDate = null, string? taskType = null, int limit = 500, string? siteId = null, string? orgId = null)
    {
        var list = new List<TaskHistoryItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        var clauses = new List<string>();
        using var cmd = new SqliteCommand { Connection = conn };
        if (!string.IsNullOrWhiteSpace(siteId))
        {
            clauses.Add("(SiteId = @SiteId OR (SiteId = '' AND RobotId IN (SELECT Id FROM Robots WHERE SiteId = @SiteId)))");
            cmd.Parameters.AddWithValue("@SiteId", siteId.Trim());
        }
        else if (!string.IsNullOrWhiteSpace(orgId))
        {
            clauses.Add("(SiteId IN (SELECT Id FROM Sites WHERE OrganizationId = @OrgId) OR RobotId IN (SELECT r.Id FROM Robots r INNER JOIN Sites s ON r.SiteId = s.Id WHERE s.OrganizationId = @OrgId))");
            cmd.Parameters.AddWithValue("@OrgId", orgId.Trim());
        }
        if (!string.IsNullOrWhiteSpace(robotId))
        {
            clauses.Add("RobotId = @RobotId");
            cmd.Parameters.AddWithValue("@RobotId", robotId.Trim());
        }
        if (!string.IsNullOrWhiteSpace(taskType))
        {
            clauses.Add("TaskType = @TaskType");
            cmd.Parameters.AddWithValue("@TaskType", taskType.Trim().ToUpperInvariant());
        }
        if (!string.IsNullOrWhiteSpace(fromDate))
        {
            clauses.Add("StartTime >= @FromDate");
            cmd.Parameters.AddWithValue("@FromDate", fromDate.Trim() + " 00:00:00");
        }
        if (!string.IsNullOrWhiteSpace(toDate))
        {
            clauses.Add("StartTime <= @ToDate");
            cmd.Parameters.AddWithValue("@ToDate", toDate.Trim() + " 23:59:59");
        }

        string where = clauses.Count > 0 ? ("WHERE " + string.Join(" AND ", clauses)) : "";
        cmd.CommandText = $"SELECT Id, RobotId, RobotName, SiteId, TaskType, TaskName, PointsSummary, Loops, StartTime, EndTime, DurationSeconds, Status, Issuer, Notes FROM TaskHistory {where} ORDER BY StartTime DESC LIMIT @Limit;";
        cmd.Parameters.AddWithValue("@Limit", Math.Clamp(limit, 1, 5000));

        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new TaskHistoryItem
            {
                Id = reader.GetString(0),
                RobotId = reader.IsDBNull(1) ? "" : reader.GetString(1),
                RobotName = reader.IsDBNull(2) ? "" : reader.GetString(2),
                SiteId = reader.IsDBNull(3) ? "" : reader.GetString(3),
                TaskType = reader.IsDBNull(4) ? "" : reader.GetString(4),
                TaskName = reader.IsDBNull(5) ? "" : reader.GetString(5),
                PointsSummary = reader.IsDBNull(6) ? "" : reader.GetString(6),
                Loops = reader.IsDBNull(7) ? 0 : reader.GetInt32(7),
                StartTime = reader.IsDBNull(8) ? "" : reader.GetString(8),
                EndTime = reader.IsDBNull(9) ? "" : reader.GetString(9),
                DurationSeconds = reader.IsDBNull(10) ? 0 : reader.GetInt32(10),
                Status = reader.IsDBNull(11) ? "" : reader.GetString(11),
                Issuer = reader.IsDBNull(12) ? "" : reader.GetString(12),
                Notes = reader.IsDBNull(13) ? "" : reader.GetString(13)
            });
        }
        return list;
    }

    public TaskHistorySummary GetTaskHistorySummary(List<TaskHistoryItem> items)
    {
        return new TaskHistorySummary
        {
            TotalTasks = items.Count,
            CruiseTasks = items.Count(t => string.Equals(t.TaskType, "CRUISE", StringComparison.OrdinalIgnoreCase)),
            TotalCruiseLoops = items.Where(t => string.Equals(t.TaskType, "CRUISE", StringComparison.OrdinalIgnoreCase) && t.Loops > 0).Sum(t => t.Loops),
            NavigateTasks = items.Count(t => string.Equals(t.TaskType, "NAVIGATE", StringComparison.OrdinalIgnoreCase)),
            ChargeCount = items.Count(t => string.Equals(t.TaskType, "CHARGE", StringComparison.OrdinalIgnoreCase)),
            CompletedTasks = items.Count(t => string.Equals(t.Status, "COMPLETED", StringComparison.OrdinalIgnoreCase)),
            TotalActiveSeconds = items.Sum(t => Math.Max(0, t.DurationSeconds))
        };
    }

    public bool DeleteTaskHistoryItem(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM TaskHistory WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        return cmd.ExecuteNonQuery() > 0;
    }

    // ==========================================
    // TTS QUICK PRESETS & DB BACKUP
    // ==========================================

    public List<TtsPresetItem> GetTtsPresets()
    {
        var list = new List<TtsPresetItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        using (var cntCmd = new SqliteCommand("SELECT COUNT(*) FROM TtsPresets;", conn))
        {
            long count = Convert.ToInt64(cntCmd.ExecuteScalar() ?? 0);
            if (count == 0)
            {
                var defaults = new (string label, string text)[]
                {
                    ("Nhường đường", "Xin nhường đường, robot đang di chuyển!"),
                    ("Mời nhận đồ", "Mời quý khách nhận đồ trên khay của robot!"),
                    ("Chúc ngon miệng", "Chúc quý khách ngon miệng!"),
                    ("Cảm ơn", "Cảm ơn quý khách, hẹn gặp lại!"),
                    ("Chào đón", "Kính chào quý khách đến với Lê Hoàng Robotics!"),
                    ("Về sạc pin", "Robot đang quay về trạm sạc, xin phép nhường đường!")
                };
                string now = DateTime.UtcNow.ToString("o");
                foreach (var (label, text) in defaults)
                {
                    using var ins = new SqliteCommand("INSERT INTO TtsPresets (Id, Label, Text, CreatedAt) VALUES (@Id, @Label, @Text, @CreatedAt);", conn);
                    ins.Parameters.AddWithValue("@Id", "TTS-" + Guid.NewGuid().ToString("N")[..6].ToUpper());
                    ins.Parameters.AddWithValue("@Label", label);
                    ins.Parameters.AddWithValue("@Text", text);
                    ins.Parameters.AddWithValue("@CreatedAt", now);
                    ins.ExecuteNonQuery();
                }
            }
        }

        using var cmd = new SqliteCommand("SELECT Id, Label, Text, CreatedAt FROM TtsPresets ORDER BY CreatedAt ASC;", conn);
        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new TtsPresetItem
            {
                Id = reader.GetString(0),
                Label = reader.GetString(1),
                Text = reader.GetString(2),
                CreatedAt = reader.IsDBNull(3) ? "" : reader.GetString(3)
            });
        }
        return list;
    }

    public void SaveTtsPreset(TtsPresetItem item)
    {
        if (string.IsNullOrWhiteSpace(item.Id)) item.Id = "TTS-" + Guid.NewGuid().ToString("N")[..6].ToUpper();
        if (string.IsNullOrWhiteSpace(item.CreatedAt)) item.CreatedAt = DateTime.UtcNow.ToString("o");

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO TtsPresets (Id, Label, Text, CreatedAt)
            VALUES (@Id, @Label, @Text, @CreatedAt)
            ON CONFLICT(Id) DO UPDATE SET Label = @Label, Text = @Text;", conn);
        cmd.Parameters.AddWithValue("@Id", item.Id);
        cmd.Parameters.AddWithValue("@Label", string.IsNullOrWhiteSpace(item.Label) ? "Câu nhanh" : item.Label.Trim());
        cmd.Parameters.AddWithValue("@Text", item.Text?.Trim() ?? "");
        cmd.Parameters.AddWithValue("@CreatedAt", item.CreatedAt);
        cmd.ExecuteNonQuery();
    }

    public bool DeleteTtsPreset(string id)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand("DELETE FROM TtsPresets WHERE Id = @Id;", conn);
        cmd.Parameters.AddWithValue("@Id", id);
        return cmd.ExecuteNonQuery() > 0;
    }

    public void BackupDatabaseToFile(string destPath)
    {
        if (File.Exists(destPath)) File.Delete(destPath);
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        string escaped = destPath.Replace("'", "''");
        using var cmd = new SqliteCommand($"VACUUM INTO '{escaped}';", conn);
        cmd.ExecuteNonQuery();
    }

    public object GetOperationalAnalytics(string? siteId = null, string? fromDate = null, string? toDate = null, string? orgId = null)
    {
        var items = GetTaskHistory(null, fromDate, toDate, null, 5000, siteId, orgId);
        var hourlyCounts = new int[24];
        foreach (var t in items)
        {
            if (string.Equals(t.TaskType, "CRUISE", StringComparison.OrdinalIgnoreCase)
                || string.Equals(t.TaskType, "NAVIGATE", StringComparison.OrdinalIgnoreCase))
            {
                if (DateTime.TryParse(t.StartTime, out var dt))
                {
                    hourlyCounts[dt.Hour]++;
                }
            }
        }

        int peakHour = 0;
        int peakCount = 0;
        for (int h = 0; h < 24; h++)
        {
            if (hourlyCounts[h] > peakCount)
            {
                peakCount = hourlyCounts[h];
                peakHour = h;
            }
        }

        var sites = GetSites();
        var robots = GetAllRobots();
        var siteNameById = sites.ToDictionary(s => s.Id, s => s.Name, StringComparer.OrdinalIgnoreCase);
        var siteIdByRobot = robots.ToDictionary(r => r.Id, r => r.SiteId, StringComparer.OrdinalIgnoreCase);

        var siteBuckets = new Dictionary<string, (string siteName, int serviceSec, int chargeSec, int total, int cruise, int nav, int chargeCnt)>(StringComparer.OrdinalIgnoreCase);
        foreach (var t in items)
        {
            string sid = !string.IsNullOrWhiteSpace(t.SiteId)
                ? t.SiteId
                : (siteIdByRobot.TryGetValue(t.RobotId, out var rSid) ? rSid : "SITE_DEFAULT");
            if (string.IsNullOrWhiteSpace(sid)) sid = "SITE_DEFAULT";
            string sName = siteNameById.TryGetValue(sid, out var foundName) ? foundName : sid;

            siteBuckets.TryGetValue(sid, out var cur);
            cur.siteName = sName;
            cur.total++;
            int dur = Math.Max(0, t.DurationSeconds);
            if (string.Equals(t.TaskType, "CHARGE", StringComparison.OrdinalIgnoreCase))
            {
                cur.chargeCnt++;
                cur.chargeSec += dur;
            }
            else if (string.Equals(t.TaskType, "CRUISE", StringComparison.OrdinalIgnoreCase))
            {
                cur.cruise++;
                cur.serviceSec += dur;
            }
            else if (string.Equals(t.TaskType, "NAVIGATE", StringComparison.OrdinalIgnoreCase))
            {
                cur.nav++;
                cur.serviceSec += dur;
            }
            siteBuckets[sid] = cur;
        }

        var siteStats = siteBuckets.Select(kvp => new
        {
            siteId = kvp.Key,
            siteName = kvp.Value.siteName,
            serviceSeconds = kvp.Value.serviceSec,
            chargeSeconds = kvp.Value.chargeSec,
            totalTasks = kvp.Value.total,
            cruiseTasks = kvp.Value.cruise,
            navigateTasks = kvp.Value.nav,
            chargeCount = kvp.Value.chargeCnt
        }).OrderByDescending(x => x.totalTasks).ToList();

        return new
        {
            hourlyCounts,
            peakHour,
            peakCount,
            siteStats
        };
    }

    // ==========================================
    // BLACKBOX FLIGHT RECORDER & TRAJECTORY REPLAY
    // ==========================================
    private readonly ConcurrentDictionary<string, (long epochMs, double x, double y, string status)> _lastBlackboxSample = new(StringComparer.OrdinalIgnoreCase);
    private int _blackboxInsertCounter = 0;

    public void RecordBlackboxPoint(RobotTelemetryPacket packet)
    {
        if (string.IsNullOrWhiteSpace(packet.RobotId)) return;
        long nowMs = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
        string normStatus = packet.Status ?? "";

        if (_lastBlackboxSample.TryGetValue(packet.RobotId, out var prev))
        {
            long dtMs = nowMs - prev.epochMs;
            double dist = Math.Sqrt(Math.Pow(packet.PoseX - prev.x, 2) + Math.Pow(packet.PoseY - prev.y, 2));
            bool statusChanged = !string.Equals(normStatus, prev.status, StringComparison.OrdinalIgnoreCase);

            if (dtMs < 1800 && !statusChanged) return;
            if (dist < 0.05 && !statusChanged && dtMs < 15000) return;
        }

        _lastBlackboxSample[packet.RobotId] = (nowMs, packet.PoseX, packet.PoseY, normStatus);

        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            using var cmd = new SqliteCommand(@"
                INSERT INTO RobotBlackboxTrail (RobotId, Timestamp, EpochMs, PoseX, PoseY, PoseAngle, Battery, IsCharging, Status, ActiveMode, MapName)
                VALUES (@RobotId, @Timestamp, @EpochMs, @PoseX, @PoseY, @PoseAngle, @Battery, @IsCharging, @Status, @ActiveMode, @MapName);", conn);
            cmd.Parameters.AddWithValue("@RobotId", packet.RobotId);
            cmd.Parameters.AddWithValue("@Timestamp", DateTime.Now.ToString("yyyy-MM-dd HH:mm:ss"));
            cmd.Parameters.AddWithValue("@EpochMs", nowMs);
            cmd.Parameters.AddWithValue("@PoseX", packet.PoseX);
            cmd.Parameters.AddWithValue("@PoseY", packet.PoseY);
            cmd.Parameters.AddWithValue("@PoseAngle", packet.PoseAngle);
            cmd.Parameters.AddWithValue("@Battery", packet.Battery);
            cmd.Parameters.AddWithValue("@IsCharging", packet.IsCharging ? 1 : 0);
            cmd.Parameters.AddWithValue("@Status", normStatus);
            cmd.Parameters.AddWithValue("@ActiveMode", packet.ActiveMode ?? "");
            cmd.Parameters.AddWithValue("@MapName", packet.MapName ?? "");
            cmd.ExecuteNonQuery();

            if (System.Threading.Interlocked.Increment(ref _blackboxInsertCounter) % 500 == 0)
            {
                long cutoffMs = nowMs - (72L * 3600L * 1000L);
                using var prune = new SqliteCommand("DELETE FROM RobotBlackboxTrail WHERE EpochMs < @Cutoff;", conn);
                prune.Parameters.AddWithValue("@Cutoff", cutoffMs);
                prune.ExecuteNonQuery();
            }
        }
        catch { }
    }

    public List<BlackboxTrailPoint> GetBlackboxTrail(string robotId, long? fromEpochMs = null, long? toEpochMs = null, int limit = 2500)
    {
        var list = new List<BlackboxTrailPoint>();
        if (string.IsNullOrWhiteSpace(robotId)) return list;

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand { Connection = conn };
        var clauses = new List<string> { "RobotId = @RobotId" };
        cmd.Parameters.AddWithValue("@RobotId", robotId.Trim());

        if (fromEpochMs.HasValue)
        {
            clauses.Add("EpochMs >= @FromMs");
            cmd.Parameters.AddWithValue("@FromMs", fromEpochMs.Value);
        }
        if (toEpochMs.HasValue)
        {
            clauses.Add("EpochMs <= @ToMs");
            cmd.Parameters.AddWithValue("@ToMs", toEpochMs.Value);
        }

        cmd.CommandText = $"SELECT Id, RobotId, Timestamp, EpochMs, PoseX, PoseY, PoseAngle, Battery, IsCharging, Status, ActiveMode, MapName FROM RobotBlackboxTrail WHERE {string.Join(" AND ", clauses)} ORDER BY EpochMs ASC LIMIT @Limit;";
        cmd.Parameters.AddWithValue("@Limit", Math.Clamp(limit, 1, 5000));

        using var reader = cmd.ExecuteReader();
        while (reader.Read())
        {
            list.Add(new BlackboxTrailPoint
            {
                Id = reader.GetInt64(0),
                RobotId = reader.GetString(1),
                Timestamp = reader.GetString(2),
                EpochMs = reader.GetInt64(3),
                PoseX = reader.GetDouble(4),
                PoseY = reader.GetDouble(5),
                PoseAngle = reader.GetDouble(6),
                Battery = reader.GetInt32(7),
                IsCharging = reader.GetInt32(8) == 1,
                Status = reader.GetString(9),
                ActiveMode = reader.GetString(10),
                MapName = reader.GetString(11)
            });
        }
        return list;
    }

    private sealed class MaintenanceAccumulator
    {
        public DateTime LastTickUtc { get; set; }
        public double LastX { get; set; }
        public double LastY { get; set; }
        public bool HasPose { get; set; }
        public double PendingSeconds { get; set; }
        public double PendingMeters { get; set; }
        public DateTime LastFlushUtc { get; set; }
    }

    private readonly ConcurrentDictionary<string, MaintenanceAccumulator> _maintAccum = new(StringComparer.OrdinalIgnoreCase);

    private void AccumulateMaintenanceMetrics(string robotId, RobotTelemetryPacket packet)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return;
        if (string.Equals(packet.Status, "Offline", StringComparison.OrdinalIgnoreCase)) return;

        var now = DateTime.UtcNow;
        var acc = _maintAccum.GetOrAdd(robotId, _ => new MaintenanceAccumulator
        {
            LastTickUtc = now,
            LastX = packet.PoseX,
            LastY = packet.PoseY,
            HasPose = true,
            LastFlushUtc = now
        });

        double dt = (now - acc.LastTickUtc).TotalSeconds;
        acc.LastTickUtc = now;
        if (dt > 0 && dt <= 30 && !packet.IsCharging)
        {
            acc.PendingSeconds += dt;
        }

        if (acc.HasPose)
        {
            double dist = Math.Sqrt(Math.Pow(packet.PoseX - acc.LastX, 2) + Math.Pow(packet.PoseY - acc.LastY, 2));
            if (dist >= 0.02 && dist <= 2.5)
            {
                acc.PendingMeters += dist;
            }
        }
        acc.LastX = packet.PoseX;
        acc.LastY = packet.PoseY;
        acc.HasPose = true;

        if ((now - acc.LastFlushUtc).TotalSeconds >= 10 && (acc.PendingSeconds > 0 || acc.PendingMeters > 0))
        {
            double addSec = acc.PendingSeconds;
            double addMeters = acc.PendingMeters;
            acc.PendingSeconds = 0;
            acc.PendingMeters = 0;
            acc.LastFlushUtc = now;

            try
            {
                using var conn = new SqliteConnection(_connectionString);
                conn.Open();
                using var cmd = new SqliteCommand(@"
                    INSERT INTO RobotMaintenanceState (RobotId, OperatingSeconds, TotalDistanceMeters)
                    VALUES (@RobotId, @AddSec, @AddMeters)
                    ON CONFLICT(RobotId) DO UPDATE SET
                        OperatingSeconds = OperatingSeconds + @AddSec,
                        TotalDistanceMeters = TotalDistanceMeters + @AddMeters;", conn);
                cmd.Parameters.AddWithValue("@RobotId", robotId);
                cmd.Parameters.AddWithValue("@AddSec", addSec);
                cmd.Parameters.AddWithValue("@AddMeters", addMeters);
                cmd.ExecuteNonQuery();
            }
            catch { }
        }
    }

    public void SaveRobotHealthSnapshot(string robotId, string healthJson)
    {
        if (string.IsNullOrWhiteSpace(robotId) || string.IsNullOrWhiteSpace(healthJson)) return;
        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            string nowIso = DateTime.UtcNow.ToString("o");
            using var cmd = new SqliteCommand(@"
                INSERT INTO RobotMaintenanceState (RobotId, HealthJson, HealthUpdatedAt)
                VALUES (@RobotId, @HealthJson, @UpdatedAt)
                ON CONFLICT(RobotId) DO UPDATE SET
                    HealthJson = @HealthJson,
                    HealthUpdatedAt = @UpdatedAt;", conn);
            cmd.Parameters.AddWithValue("@RobotId", robotId.Trim());
            cmd.Parameters.AddWithValue("@HealthJson", healthJson);
            cmd.Parameters.AddWithValue("@UpdatedAt", nowIso);
            cmd.ExecuteNonQuery();
        }
        catch { }
    }

    public bool RecordMaintenanceDone(string robotId, string? note)
    {
        if (string.IsNullOrWhiteSpace(robotId)) return false;
        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            double opSec = 0;
            using (var sel = new SqliteCommand("SELECT OperatingSeconds FROM RobotMaintenanceState WHERE RobotId = @RobotId;", conn))
            {
                sel.Parameters.AddWithValue("@RobotId", robotId.Trim());
                var res = sel.ExecuteScalar();
                if (res != null && res != DBNull.Value) opSec = Convert.ToDouble(res);
            }
            double opHours = opSec / 3600.0;
            string nowIso = DateTime.UtcNow.ToString("o");
            string cleanNote = string.IsNullOrWhiteSpace(note) ? "Đã vệ sinh LiDAR, kiểm tra bánh dẫn hướng & pin" : note.Trim();

            using var cmd = new SqliteCommand(@"
                INSERT INTO RobotMaintenanceState (RobotId, OperatingSeconds, LastMaintenanceHours, LastMaintenanceAt, LastMaintenanceNote)
                VALUES (@RobotId, @OpSec, @LastH, @At, @Note)
                ON CONFLICT(RobotId) DO UPDATE SET
                    LastMaintenanceHours = @LastH,
                    LastMaintenanceAt = @At,
                    LastMaintenanceNote = @Note;", conn);
            cmd.Parameters.AddWithValue("@RobotId", robotId.Trim());
            cmd.Parameters.AddWithValue("@OpSec", opSec);
            cmd.Parameters.AddWithValue("@LastH", opHours);
            cmd.Parameters.AddWithValue("@At", nowIso);
            cmd.Parameters.AddWithValue("@Note", cleanNote);
            cmd.ExecuteNonQuery();
            return true;
        }
        catch
        {
            return false;
        }
    }

    public PredictiveMaintenanceReport GetPredictiveMaintenanceReport(string? orgId = null, string? siteId = null)
    {
        var robots = GetAllRobots(orgId, siteId);
        var report = new PredictiveMaintenanceReport { TotalRobots = robots.Count };
        if (robots.Count == 0) return report;

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        // 1. Load maintenance state per robot
        var stateMap = new Dictionary<string, (double opSec, double distM, double lastMaintH, string lastAt, string lastNote, string healthJson, string healthAt)>(StringComparer.OrdinalIgnoreCase);
        using (var cmd = new SqliteCommand("SELECT RobotId, OperatingSeconds, TotalDistanceMeters, LastMaintenanceHours, LastMaintenanceAt, LastMaintenanceNote, HealthJson, HealthUpdatedAt FROM RobotMaintenanceState;", conn))
        using (var r = cmd.ExecuteReader())
        {
            while (r.Read())
            {
                stateMap[r.GetString(0)] = (
                    r.IsDBNull(1) ? 0 : r.GetDouble(1),
                    r.IsDBNull(2) ? 0 : r.GetDouble(2),
                    r.IsDBNull(3) ? 0 : r.GetDouble(3),
                    r.IsDBNull(4) ? "" : r.GetString(4),
                    r.IsDBNull(5) ? "" : r.GetString(5),
                    r.IsDBNull(6) ? "" : r.GetString(6),
                    r.IsDBNull(7) ? "" : r.GetString(7)
                );
            }
        }

        // 2. Weekly navigation errors & obstacle jams from TaskHistory + FleetAlerts (last 7 days)
        string weekCutoffIso = DateTime.UtcNow.AddDays(-7).ToString("o");
        var weeklyErrors = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);
        var weeklyObstacles = new Dictionary<string, int>(StringComparer.OrdinalIgnoreCase);

        using (var cmd = new SqliteCommand("SELECT RobotId, Status, Notes FROM TaskHistory WHERE StartTime >= @Cutoff;", conn))
        {
            cmd.Parameters.AddWithValue("@Cutoff", weekCutoffIso);
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                string rid = r.IsDBNull(0) ? "" : r.GetString(0);
                string st = r.IsDBNull(1) ? "" : r.GetString(1);
                string notes = r.IsDBNull(2) ? "" : r.GetString(2);
                if (string.IsNullOrEmpty(rid)) continue;
                bool isErr = st.Equals("FAILED", StringComparison.OrdinalIgnoreCase) || st.Equals("ERROR", StringComparison.OrdinalIgnoreCase);
                bool isObs = notes.Contains("vật cản", StringComparison.OrdinalIgnoreCase)
                             || notes.Contains("obstacle", StringComparison.OrdinalIgnoreCase)
                             || notes.Contains("kẹt", StringComparison.OrdinalIgnoreCase)
                             || notes.Contains("stuck", StringComparison.OrdinalIgnoreCase);
                if (isErr || isObs) weeklyErrors[rid] = weeklyErrors.GetValueOrDefault(rid) + 1;
                if (isObs) weeklyObstacles[rid] = weeklyObstacles.GetValueOrDefault(rid) + 1;
            }
        }

        using (var cmd = new SqliteCommand("SELECT RobotId, AlertType, Message FROM FleetAlerts WHERE Timestamp >= @Cutoff;", conn))
        {
            cmd.Parameters.AddWithValue("@Cutoff", weekCutoffIso);
            using var r = cmd.ExecuteReader();
            while (r.Read())
            {
                string rid = r.IsDBNull(0) ? "" : r.GetString(0);
                string at = r.IsDBNull(1) ? "" : r.GetString(1);
                string msg = r.IsDBNull(2) ? "" : r.GetString(2);
                if (string.IsNullOrEmpty(rid)) continue;
                bool isObs = msg.Contains("vật cản", StringComparison.OrdinalIgnoreCase)
                             || msg.Contains("obstacle", StringComparison.OrdinalIgnoreCase)
                             || msg.Contains("kẹt", StringComparison.OrdinalIgnoreCase)
                             || msg.Contains("LiDAR", StringComparison.OrdinalIgnoreCase);
                bool isNavErr = (at.Equals("ERROR", StringComparison.OrdinalIgnoreCase) || at.Equals("WARNING", StringComparison.OrdinalIgnoreCase))
                                && (msg.Contains("điều hướng", StringComparison.OrdinalIgnoreCase)
                                    || msg.Contains("navigation", StringComparison.OrdinalIgnoreCase)
                                    || isObs);
                if (isNavErr) weeklyErrors[rid] = weeklyErrors.GetValueOrDefault(rid) + 1;
                if (isObs) weeklyObstacles[rid] = weeklyObstacles.GetValueOrDefault(rid) + 1;
            }
        }

        // 3. Compute battery drain rate (%/hour) from RobotBlackboxTrail non-charging segments (last 72h)
        long cutoffMs = DateTimeOffset.UtcNow.AddHours(-72).ToUnixTimeMilliseconds();
        var drainRates = new Dictionary<string, double?>();
        foreach (var bot in robots)
        {
            try
            {
                using var cmd = new SqliteCommand(@"
                    SELECT EpochMs, Battery, IsCharging FROM RobotBlackboxTrail
                    WHERE RobotId = @RobotId AND EpochMs >= @Cutoff
                    ORDER BY EpochMs ASC LIMIT 1500;", conn);
                cmd.Parameters.AddWithValue("@RobotId", bot.Id);
                cmd.Parameters.AddWithValue("@Cutoff", cutoffMs);
                using var r = cmd.ExecuteReader();
                long? segStartMs = null;
                int segStartBat = 0;
                long prevMs = 0;
                int prevBat = 0;
                double totalDrop = 0;
                double totalHours = 0;

                while (r.Read())
                {
                    long ms = r.GetInt64(0);
                    int bat = r.GetInt32(1);
                    bool chg = r.GetInt32(2) == 1;

                    if (chg || (segStartMs.HasValue && (ms - prevMs) > 120_000))
                    {
                        if (segStartMs.HasValue && prevMs > segStartMs.Value && segStartBat > prevBat)
                        {
                            double h = (prevMs - segStartMs.Value) / 3600000.0;
                            if (h >= 0.05) { totalDrop += (segStartBat - prevBat); totalHours += h; }
                        }
                        segStartMs = null;
                    }
                    if (!chg)
                    {
                        if (!segStartMs.HasValue) { segStartMs = ms; segStartBat = bat; }
                        prevMs = ms;
                        prevBat = bat;
                    }
                }
                if (segStartMs.HasValue && prevMs > segStartMs.Value && segStartBat > prevBat)
                {
                    double h = (prevMs - segStartMs.Value) / 3600000.0;
                    if (h >= 0.05) { totalDrop += (segStartBat - prevBat); totalHours += h; }
                }
                drainRates[bot.Id] = totalHours >= 0.08 ? Math.Round(totalDrop / totalHours, 1) : null;
            }
            catch { drainRates[bot.Id] = null; }
        }

        // 4. Assemble per-robot maintenance summary
        const double MaintenanceIntervalHours = 120.0;
        var summaries = new List<RobotMaintenanceSummary>();
        foreach (var bot in robots)
        {
            stateMap.TryGetValue(bot.Id, out var st);
            double opHours = Math.Round(st.opSec / 3600.0, 1);
            double distM = Math.Round(st.distM, 1);
            double hoursSince = Math.Max(0, Math.Round(opHours - st.lastMaintH, 1));
            int errCount = weeklyErrors.GetValueOrDefault(bot.Id);
            int obsCount = weeklyObstacles.GetValueOrDefault(bot.Id);
            double? drainRate = drainRates.GetValueOrDefault(bot.Id);

            RobotHealthSnapshot? snap = null;
            if (!string.IsNullOrWhiteSpace(st.healthJson))
            {
                try
                {
                    snap = System.Text.Json.JsonSerializer.Deserialize<RobotHealthSnapshot>(st.healthJson, new System.Text.Json.JsonSerializerOptions { PropertyNameCaseInsensitive = true });
                    if (snap != null && string.IsNullOrEmpty(snap.UpdatedAt)) snap.UpdatedAt = st.healthAt;
                }
                catch { }
            }

            int score = 100;
            var warnings = new List<string>();

            if (hoursSince >= MaintenanceIntervalHours)
            {
                score -= 25;
                warnings.Add($"{bot.Name} đã chạy {hoursSince:0.#} giờ kể từ lần bảo trì cuối — cần lau LiDAR và kiểm tra bánh dẫn hướng.");
            }
            else if (hoursSince >= MaintenanceIntervalHours * 0.85)
            {
                score -= 10;
                warnings.Add($"{bot.Name} sắp đạt mốc {MaintenanceIntervalHours:0} giờ vận hành ({hoursSince:0.#}h) — lên lịch vệ sinh cảm biến.");
            }

            if (obsCount >= 5)
            {
                score -= 20;
                warnings.Add($"Gặp {obsCount} lần kẹt vật cản trong tuần — kiểm tra bụi bám trên LiDAR/Camera.");
            }
            else if (errCount >= 3)
            {
                score -= 10;
                warnings.Add($"Phát hiện {errCount} lỗi điều hướng trong tuần — kiểm tra hiệu chuẩn SLAM/bản đồ.");
            }

            if (drainRate.HasValue && drainRate.Value >= 18.0)
            {
                score -= 20;
                warnings.Add($"Tốc độ tụt pin cao ({drainRate.Value:0.1}%/giờ) — kiểm tra độ chai cell pin.");
            }

            if (snap != null)
            {
                if (!snap.LidarOk) { score -= 25; warnings.Add("Cảnh báo LiDAR/Radar không phản hồi — cần kiểm tra phần cứng."); }
                if (!snap.SlamPoseValid) { score -= 10; warnings.Add("SLAM chưa xác định được vị trí (Pose invalid) — cần relocalize."); }
                if (!snap.CameraOk) { score -= 10; warnings.Add("Camera thị giác không khả dụng."); }
                if (snap.BatteryTempC >= 45.0) { score -= 15; warnings.Add($"Nhiệt độ pin cao ({snap.BatteryTempC:0.1}°C) — kiểm tra tản nhiệt/sạc."); }
                if (snap.StorageTotalGb > 0 && snap.StorageFreeGb < 1.0) { score -= 10; warnings.Add($"Bộ nhớ trong sắp đầy (còn {snap.StorageFreeGb:0.2} GB)."); }
            }

            score = Math.Clamp(score, 0, 100);
            string grade = score >= 80 ? "Tốt" : score >= 55 ? "Cần chú ý" : "Cần bảo trì";

            summaries.Add(new RobotMaintenanceSummary
            {
                RobotId = bot.Id,
                RobotName = bot.Name,
                Model = bot.Model,
                Status = bot.Status,
                TotalOperatingHours = opHours,
                TotalDistanceMeters = distM,
                WeeklyNavErrors = errCount,
                WeeklyObstacleJams = obsCount,
                BatteryDrainRatePerHour = drainRate,
                HealthScore = score,
                HealthGrade = grade,
                HoursSinceLastMaintenance = hoursSince,
                MaintenanceIntervalHours = MaintenanceIntervalHours,
                LastMaintenanceAt = st.lastAt,
                LastMaintenanceNote = st.lastNote,
                Warnings = warnings,
                Subsystems = snap
            });
        }

        report.Robots = summaries;
        report.AverageHealthScore = Math.Round(summaries.Average(x => x.HealthScore), 0);
        report.RobotsNeedingMaintenance = summaries.Count(x => x.Warnings.Count > 0 || x.HealthScore < 80);
        report.TotalWeeklyObstacles = summaries.Sum(x => x.WeeklyObstacleJams);
        return report;
    }

    // ==========================================
    // ELEVATOR & MQTT BINDING MANAGEMENT
    // ==========================================
    public void UpdateRobotAvailableMaps(string robotId, List<string> maps)
    {
        if (string.IsNullOrWhiteSpace(robotId) || maps == null) return;
        var clean = maps.Where(m => !string.IsNullOrWhiteSpace(m)).Select(m => m.Trim()).Distinct(StringComparer.OrdinalIgnoreCase).ToList();
        var mem = GetRobotById(robotId);
        if (mem != null) mem.AvailableMaps = clean;
        try
        {
            using var conn = new SqliteConnection(_connectionString);
            conn.Open();
            try
            {
                using var alterCmd = new SqliteCommand("ALTER TABLE Robots ADD COLUMN AvailableMapsJson TEXT DEFAULT '[]';", conn);
                alterCmd.ExecuteNonQuery();
            }
            catch { }
            using var cmd = new SqliteCommand("UPDATE Robots SET AvailableMapsJson = @Maps WHERE Id = @Id;", conn);
            cmd.Parameters.AddWithValue("@Id", robotId.Trim());
            cmd.Parameters.AddWithValue("@Maps", System.Text.Json.JsonSerializer.Serialize(clean));
            cmd.ExecuteNonQuery();
        }
        catch { }
    }

    public List<string> GetAvailableMapNames()
    {
        var set = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
        foreach (var r in GetAllRobots())
        {
            if (r.AvailableMaps != null)
            {
                foreach (var m in r.AvailableMaps)
                {
                    if (!string.IsNullOrWhiteSpace(m) && !m.Contains("Mặc định")) set.Add(m.Trim());
                }
            }
            if (!string.IsNullOrWhiteSpace(r.AssignedMap) && !r.AssignedMap.Contains("Mặc định"))
                set.Add(r.AssignedMap.Trim());
        }
        foreach (var k in _mapCache.Keys)
        {
            if (!string.IsNullOrWhiteSpace(k)) set.Add(k.Trim());
        }
        string[] dirs = new[]
        {
            Path.Combine(Directory.GetCurrentDirectory(), "wwwroot", "maps"),
            Path.Combine(AppContext.BaseDirectory, "wwwroot", "maps")
        };
        foreach (var d in dirs)
        {
            if (!Directory.Exists(d)) continue;
            foreach (var f in Directory.GetFiles(d, "*.json"))
            {
                string name = Path.GetFileNameWithoutExtension(f);
                if (!string.IsNullOrWhiteSpace(name)) set.Add(name);
            }
        }
        return set.OrderBy(x => x, StringComparer.OrdinalIgnoreCase).ToList();
    }

    public List<ElevatorItem> GetElevators(string? storeId = null)
    {
        var list = new List<ElevatorItem>();
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE Elevators ADD COLUMN FloorMappingsJson TEXT NOT NULL DEFAULT '[]';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }

        using var cmd = new SqliteCommand { Connection = conn };
        if (!string.IsNullOrWhiteSpace(storeId))
        {
            string normStore = MqttIdHelper.Normalize(storeId);
            cmd.CommandText = "SELECT StoreId, ElevatorId, Name, FloorsJson, ControllerUsername, ControllerPassword, Enabled, UseSimulator, UpdatedAt, FloorMappingsJson FROM Elevators WHERE lower(StoreId) = lower(@StoreId) OR lower(StoreId) = lower(@RawStore) ORDER BY StoreId, ElevatorId;";
            cmd.Parameters.AddWithValue("@StoreId", normStore);
            cmd.Parameters.AddWithValue("@RawStore", storeId.Trim());
        }
        else
        {
            cmd.CommandText = "SELECT StoreId, ElevatorId, Name, FloorsJson, ControllerUsername, ControllerPassword, Enabled, UseSimulator, UpdatedAt, FloorMappingsJson FROM Elevators ORDER BY StoreId, ElevatorId;";
        }

        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            var floors = new List<string>();
            var mappings = new List<ElevatorFloorMapping>();
            try
            {
                floors = System.Text.Json.JsonSerializer.Deserialize<List<string>>(r.IsDBNull(3) ? "[]" : r.GetString(3)) ?? new List<string>();
            }
            catch { }
            try
            {
                mappings = System.Text.Json.JsonSerializer.Deserialize<List<ElevatorFloorMapping>>(r.IsDBNull(9) ? "[]" : r.GetString(9)) ?? new List<ElevatorFloorMapping>();
            }
            catch { }
            if (mappings.Count == 0 && floors.Count > 0)
            {
                mappings = floors.Select(f => new ElevatorFloorMapping
                {
                    FloorId = f,
                    FloorLabel = $"Tầng {f}",
                    MapName = "",
                    InsideCabinPoint = "TrongThangMay",
                    OutsideWaitingPoint = "ChoThangMay"
                }).ToList();
            }
            list.Add(new ElevatorItem
            {
                StoreId = r.GetString(0),
                ElevatorId = r.GetString(1),
                Name = r.IsDBNull(2) ? "" : r.GetString(2),
                Floors = floors,
                FloorMappings = mappings,
                ControllerUsername = r.IsDBNull(4) ? "" : r.GetString(4),
                ControllerPassword = r.IsDBNull(5) ? "" : r.GetString(5),
                Enabled = r.GetInt32(6) == 1,
                UseSimulator = r.GetInt32(7) == 1,
                UpdatedAt = r.IsDBNull(8) ? "" : r.GetString(8)
            });
        }
        return list;
    }

    public ElevatorItem SaveElevator(ElevatorItem item)
    {
        string storeId = MqttIdHelper.Normalize(item.StoreId, "site-default");
        string elevatorId = MqttIdHelper.Normalize(item.ElevatorId, "lift-01");
        string ctrlUser = string.IsNullOrWhiteSpace(item.ControllerUsername) ? $"ctrl_{storeId}_{elevatorId}" : item.ControllerUsername.Trim();
        string ctrlPass = string.IsNullOrWhiteSpace(item.ControllerPassword) ? Guid.NewGuid().ToString("N")[..12] : item.ControllerPassword.Trim();

        var mappings = (item.FloorMappings ?? new List<ElevatorFloorMapping>())
            .Where(m => !string.IsNullOrWhiteSpace(m.FloorId))
            .Select(m => new ElevatorFloorMapping
            {
                FloorId = m.FloorId.Trim(),
                FloorLabel = string.IsNullOrWhiteSpace(m.FloorLabel) ? $"Tầng {m.FloorId.Trim()}" : m.FloorLabel.Trim(),
                MapName = m.MapName?.Trim() ?? "",
                InsideCabinPoint = string.IsNullOrWhiteSpace(m.InsideCabinPoint) ? "TrongThangMay" : m.InsideCabinPoint.Trim(),
                OutsideWaitingPoint = string.IsNullOrWhiteSpace(m.OutsideWaitingPoint) ? "ChoThangMay" : m.OutsideWaitingPoint.Trim()
            })
            .ToList();

        var floors = mappings.Count > 0
            ? mappings.Select(m => m.FloorId).Distinct().ToList()
            : (item.Floors ?? new List<string> { "1", "2" })
                .Where(f => !string.IsNullOrWhiteSpace(f))
                .Select(f => f.Trim())
                .Distinct()
                .ToList();
        if (floors.Count == 0) floors = new List<string> { "1", "2" };
        if (mappings.Count == 0)
        {
            mappings = floors.Select(f => new ElevatorFloorMapping
            {
                FloorId = f,
                FloorLabel = $"Tầng {f}",
                MapName = "",
                InsideCabinPoint = "TrongThangMay",
                OutsideWaitingPoint = "ChoThangMay"
            }).ToList();
        }
        string now = DateTime.UtcNow.ToString("o");

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        try
        {
            using var alterCmd = new SqliteCommand("ALTER TABLE Elevators ADD COLUMN FloorMappingsJson TEXT NOT NULL DEFAULT '[]';", conn);
            alterCmd.ExecuteNonQuery();
        }
        catch { }

        using var cmd = new SqliteCommand(@"
            INSERT INTO Elevators (StoreId, ElevatorId, Name, FloorsJson, ControllerUsername, ControllerPassword, Enabled, UseSimulator, UpdatedAt, FloorMappingsJson)
            VALUES (@StoreId, @ElevatorId, @Name, @FloorsJson, @CtrlUser, @CtrlPass, @Enabled, @UseSim, @UpdatedAt, @FloorMappingsJson)
            ON CONFLICT(StoreId, ElevatorId) DO UPDATE SET
                Name = @Name,
                FloorsJson = @FloorsJson,
                ControllerUsername = @CtrlUser,
                ControllerPassword = @CtrlPass,
                Enabled = @Enabled,
                UseSimulator = @UseSim,
                UpdatedAt = @UpdatedAt,
                FloorMappingsJson = @FloorMappingsJson;", conn);
        cmd.Parameters.AddWithValue("@StoreId", storeId);
        cmd.Parameters.AddWithValue("@ElevatorId", elevatorId);
        cmd.Parameters.AddWithValue("@Name", string.IsNullOrWhiteSpace(item.Name) ? elevatorId : item.Name.Trim());
        cmd.Parameters.AddWithValue("@FloorsJson", System.Text.Json.JsonSerializer.Serialize(floors));
        cmd.Parameters.AddWithValue("@CtrlUser", ctrlUser);
        cmd.Parameters.AddWithValue("@CtrlPass", ctrlPass);
        cmd.Parameters.AddWithValue("@Enabled", item.Enabled ? 1 : 0);
        cmd.Parameters.AddWithValue("@UseSim", item.UseSimulator ? 1 : 0);
        cmd.Parameters.AddWithValue("@UpdatedAt", now);
        cmd.Parameters.AddWithValue("@FloorMappingsJson", System.Text.Json.JsonSerializer.Serialize(mappings));
        cmd.ExecuteNonQuery();

        item.StoreId = storeId;
        item.ElevatorId = elevatorId;
        item.Floors = floors;
        item.FloorMappings = mappings;
        item.ControllerUsername = ctrlUser;
        item.ControllerPassword = ctrlPass;
        item.UpdatedAt = now;
        return item;
    }

    public bool DeleteElevator(string storeId, string elevatorId)
    {
        string s = MqttIdHelper.Normalize(storeId);
        string e = MqttIdHelper.Normalize(elevatorId);
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using (var delB = new SqliteCommand("DELETE FROM ElevatorBindings WHERE StoreId = @S AND ElevatorId = @E;", conn))
        {
            delB.Parameters.AddWithValue("@S", s);
            delB.Parameters.AddWithValue("@E", e);
            delB.ExecuteNonQuery();
        }
        using var cmd = new SqliteCommand("DELETE FROM Elevators WHERE StoreId = @S AND ElevatorId = @E;", conn);
        cmd.Parameters.AddWithValue("@S", s);
        cmd.Parameters.AddWithValue("@E", e);
        return cmd.ExecuteNonQuery() > 0;
    }

    public List<ElevatorBindingItem> GetElevatorBindings(string? storeId = null, string? elevatorId = null)
    {
        var list = new List<ElevatorBindingItem>();
        var robotsById = GetAllRobots().ToDictionary(r => r.Id, r => r.Name, StringComparer.OrdinalIgnoreCase);

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        var clauses = new List<string>();
        using var cmd = new SqliteCommand { Connection = conn };
        if (!string.IsNullOrWhiteSpace(storeId))
        {
            clauses.Add("StoreId = @S");
            cmd.Parameters.AddWithValue("@S", MqttIdHelper.Normalize(storeId));
        }
        if (!string.IsNullOrWhiteSpace(elevatorId))
        {
            clauses.Add("ElevatorId = @E");
            cmd.Parameters.AddWithValue("@E", MqttIdHelper.Normalize(elevatorId));
        }
        string where = clauses.Count > 0 ? "WHERE " + string.Join(" AND ", clauses) : "";
        cmd.CommandText = $"SELECT StoreId, ElevatorId, RobotId, RawRobotId, MqttUsername, MqttPassword, Enabled, UpdatedAt FROM ElevatorBindings {where} ORDER BY StoreId, ElevatorId, RobotId;";

        using var r = cmd.ExecuteReader();
        while (r.Read())
        {
            string rawRid = r.IsDBNull(3) ? "" : r.GetString(3);
            string rid = r.GetString(2);
            list.Add(new ElevatorBindingItem
            {
                StoreId = r.GetString(0),
                ElevatorId = r.GetString(1),
                RobotId = rid,
                RawRobotId = rawRid,
                RobotName = robotsById.TryGetValue(rawRid, out var rn) ? rn : rid,
                MqttUsername = r.IsDBNull(4) ? "" : r.GetString(4),
                MqttPassword = r.IsDBNull(5) ? "" : r.GetString(5),
                Enabled = r.GetInt32(6) == 1,
                UpdatedAt = r.IsDBNull(7) ? "" : r.GetString(7)
            });
        }
        return list;
    }

    public ElevatorBindingItem SaveElevatorBinding(ElevatorBindingItem b)
    {
        string storeId = MqttIdHelper.Normalize(b.StoreId, "site-default");
        string elevatorId = MqttIdHelper.Normalize(b.ElevatorId, "lift-01");
        string rawRobotId = !string.IsNullOrWhiteSpace(b.RawRobotId) ? b.RawRobotId.Trim() : b.RobotId.Trim();
        string robotId = MqttIdHelper.Normalize(b.RobotId, "robot");
        string user = string.IsNullOrWhiteSpace(b.MqttUsername) ? $"bot_{robotId}" : b.MqttUsername.Trim();
        string pass = string.IsNullOrWhiteSpace(b.MqttPassword) ? Guid.NewGuid().ToString("N")[..12] : b.MqttPassword.Trim();
        string now = DateTime.UtcNow.ToString("o");

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            INSERT INTO ElevatorBindings (StoreId, ElevatorId, RobotId, RawRobotId, MqttUsername, MqttPassword, Enabled, UpdatedAt)
            VALUES (@S, @E, @R, @RawR, @U, @P, @En, @At)
            ON CONFLICT(StoreId, ElevatorId, RobotId) DO UPDATE SET
                RawRobotId = @RawR,
                MqttUsername = @U,
                MqttPassword = @P,
                Enabled = @En,
                UpdatedAt = @At;", conn);
        cmd.Parameters.AddWithValue("@S", storeId);
        cmd.Parameters.AddWithValue("@E", elevatorId);
        cmd.Parameters.AddWithValue("@R", robotId);
        cmd.Parameters.AddWithValue("@RawR", rawRobotId);
        cmd.Parameters.AddWithValue("@U", user);
        cmd.Parameters.AddWithValue("@P", pass);
        cmd.Parameters.AddWithValue("@En", b.Enabled ? 1 : 0);
        cmd.Parameters.AddWithValue("@At", now);
        cmd.ExecuteNonQuery();

        b.StoreId = storeId;
        b.ElevatorId = elevatorId;
        b.RobotId = robotId;
        b.RawRobotId = rawRobotId;
        b.MqttUsername = user;
        b.MqttPassword = pass;
        b.UpdatedAt = now;
        return b;
    }

    public bool IsElevatorBindingEnabled(string storeId, string elevatorId, string robotId)
    {
        using var conn = new SqliteConnection(_connectionString);
        conn.Open();
        using var cmd = new SqliteCommand(@"
            SELECT b.Enabled, e.Enabled
            FROM ElevatorBindings b
            INNER JOIN Elevators e ON b.StoreId = e.StoreId AND b.ElevatorId = e.ElevatorId
            WHERE b.StoreId = @S AND b.ElevatorId = @E AND b.RobotId = @R
            LIMIT 1;", conn);
        cmd.Parameters.AddWithValue("@S", MqttIdHelper.Normalize(storeId));
        cmd.Parameters.AddWithValue("@E", MqttIdHelper.Normalize(elevatorId));
        cmd.Parameters.AddWithValue("@R", MqttIdHelper.Normalize(robotId));
        using var r = cmd.ExecuteReader();
        if (!r.Read()) return false;
        return r.GetInt32(0) == 1 && r.GetInt32(1) == 1;
    }

    public (bool ok, string role, string storeId, string elevatorId, string robotId) AuthenticateMqttDevice(string username, string password)
    {
        if (string.IsNullOrWhiteSpace(username)) return (false, "", "", "", "");
        string u = username.Trim();
        string p = password ?? "";

        using var conn = new SqliteConnection(_connectionString);
        conn.Open();

        // 1. Check Elevator Controller credentials
        using (var cmd = new SqliteCommand("SELECT StoreId, ElevatorId, ControllerPassword, Enabled FROM Elevators WHERE ControllerUsername = @U LIMIT 1;", conn))
        {
            cmd.Parameters.AddWithValue("@U", u);
            using var r = cmd.ExecuteReader();
            if (r.Read())
            {
                bool enabled = r.GetInt32(3) == 1;
                string expected = r.IsDBNull(2) ? "" : r.GetString(2);
                if (enabled && string.Equals(expected, p, StringComparison.Ordinal))
                {
                    return (true, "controller", r.GetString(0), r.GetString(1), "");
                }
                return (false, "", "", "", "");
            }
        }

        // 2. Check Robot Binding credentials
        using (var cmd = new SqliteCommand("SELECT StoreId, RobotId, MqttPassword, Enabled FROM ElevatorBindings WHERE MqttUsername = @U AND Enabled = 1 LIMIT 1;", conn))
        {
            cmd.Parameters.AddWithValue("@U", u);
            using var r = cmd.ExecuteReader();
            if (r.Read())
            {
                string expected = r.IsDBNull(2) ? "" : r.GetString(2);
                if (string.Equals(expected, p, StringComparison.Ordinal))
                {
                    return (true, "robot", r.GetString(0), "", r.GetString(1));
                }
            }
        }

        return (false, "", "", "", "");
    }
}


