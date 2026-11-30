# 📋 BÁO CÁO PHÂN TÍCH & KẾ HOẠCH PHÁT TRIỂN CHI TIẾT
# LeHoang Cloud Fleet Server – Robot Fleet Management Platform

> **Cập nhật:** 21/11/2026 | **Phiên bản:** V5.0 | **Trạng thái:** Giai đoạn 1 ✅ HOÀN THÀNH

---

## 🗂️ I. TỔNG QUAN DỰ ÁN

### Mục tiêu
Xây dựng **LeHoangCloudServer** – nền tảng quản lý đội robot (Fleet Management) tương đương hệ thống OrionStar Cloud, nhưng **100% do Lê Hoàng Robotics kiểm soát**, triển khai on-premise hoặc public cloud.

### Các thành phần dự án

```
F:\EDU\2026\LEHOANGROBOTICS\
├── 📦 LeHoangCloudServer/          .NET 8 – Cloud Fleet Backend + Web Dashboard
│   ├── Program.cs                  Entry point, cấu hình WebSocket/SignalR/REST
│   ├── Controllers/
│   │   └── FleetApiController.cs   REST API: robots, orgs, sites, users, commands
│   ├── Services/
│   │   ├── RobotWebSocketService.cs Pairing, telemetry, remote command dispatch
│   │   └── CloudDatabaseService.cs  SQLite + in-memory cache (60fps real-time)
│   ├── Hubs/
│   │   └── FleetHub.cs             SignalR real-time push to web browsers
│   ├── Models/CloudModels.cs       Data models
│   ├── wwwroot/
│   │   ├── index.html              Web Dashboard (3946 dòng, Cyber Glass UI)
│   │   ├── js/signalr.min.js       SignalR client
│   │   └── img/                    logo.png, default_map_hd.png
│   ├── KHOI_DONG_CLOUD_SERVER.cmd  Batch script khởi động (ASCII-only)
│   ├── Start-CloudServer.ps1       PowerShell Admin script
│   └── Dockerfile                  Container support (đã có, chưa dùng)
│
├── 📱 RobotSample-main/            Android App (OrionStar Lucki)
│   └── app/src/main/java/.../
│       ├── cloud/
│       │   └── CloudRobotManager.java   WebSocket client, pairing, telemetry
│       ├── fragment/
│       │   └── DeliveryFragment.java    UI: nút Cloud trên Top Bar + Drawer
│       └── bridge/
│           └── RobotTelemetryReporter.java  Gửi telemetry mỗi 250ms
│
├── 🎯 LeHoangRobot_MultiFloor_V5.0.apk   APK đã build (8.7MB)
└── 🖥️ LeHoangControlCenter/              WPF Desktop App (quản lý nội bộ)
```

---

## 🌐 II. KIẾN TRÚC HỆ THỐNG HIỆN TẠI

```mermaid
flowchart TD
    subgraph ROBOT["🤖 Robot Lucki (Android)"]
        APP["LeHoang Robot App V5.0\nCloudRobotManager.java"]
        TEL["RobotTelemetryReporter\n250ms interval"]
    end

    subgraph SERVER["☁️ LeHoang Cloud Server (.NET 8)"]
        WS["WebSocket Endpoint\n/ws/robot"]
        API["REST API\n/api/fleet/*"]
        HUB["SignalR Hub\n/fleetHub"]
        DB["CloudDatabaseService\nSQLite + In-Memory Cache"]
        WS_SVC["RobotWebSocketService\nPairing · Telemetry · Commands"]
    end

    subgraph WEB["🌍 Web Dashboard"]
        BROWSER["Browser\nindex.html\n(Cyber Glass UI)"]
    end

    subgraph NETWORK["🔌 Network"]
        LAN["LAN: 192.168.0.123:5050"]
        PUB["Internet: 171.224.241.25:5050\n(Port Forward)"]
    end

    APP -->|"ws://…/ws/robot\nPAIR / REGISTER / TELEMETRY / ALERT / PING"| WS
    TEL --> APP
    WS --> WS_SVC
    WS_SVC --> DB
    WS_SVC -->|"OnRobotUpserted\nOnTelemetryUpdated\nOnAlertReceived"| HUB
    HUB -->|SignalR push| BROWSER
    BROWSER -->|REST fetch| API
    API --> DB
    API -->|COMMAND dispatch| WS_SVC
    WS_SVC -->|COMMAND JSON| APP
    SERVER --- LAN
    SERVER --- PUB
```

### Luồng giao tiếp chính

| Luồng | Từ → Đến | Protocol | Dữ liệu |
|-------|----------|----------|---------|
| Ghép nối | Robot → Server | WebSocket | PAIR (pairCode, robotId, model) |
| Telemetry | Robot → Server | WebSocket 250ms | TELEMETRY (battery, pose, status) |
| Realtime push | Server → Web | SignalR | OnRobotUpserted, OnTelemetryUpdated |
| Lệnh từ xa | Web → Server → Robot | REST + WebSocket | COMMAND (commandType, parameter) |
| REST Query | Web → Server | HTTP/REST | GET robots, orgs, sites, alerts |

---

## ✅ III. TÍNH NĂNG ĐÃ HOÀN THÀNH (Giai đoạn 1)

### A. Cloud Server Backend

| Tính năng | File | Trạng thái |
|-----------|------|-----------|
| Pairing mã 6 số (15 phút TTL) | `RobotWebSocketService.cs` | ✅ |
| QR Code ghép nối | `RobotWebSocketService.cs` | ✅ |
| REGISTER – tái kết nối | `RobotWebSocketService.cs` | ✅ |
| TELEMETRY streaming (250ms) | `RobotWebSocketService.cs` | ✅ |
| ALERT handling | `RobotWebSocketService.cs` | ✅ |
| PING/PONG heartbeat | `RobotWebSocketService.cs` | ✅ |
| Remote command dispatch | `RobotWebSocketService.cs` | ✅ |
| REST API đầy đủ (12 endpoints) | `FleetApiController.cs` | ✅ |
| SQLite persistence | `CloudDatabaseService.cs` | ✅ |
| In-memory cache realtime | `CloudDatabaseService.cs` | ✅ |
| Offline detection (finally block) | `RobotWebSocketService.cs` | ✅ |
| Status normalization | `RobotWebSocketService.cs` | ✅ |
| CORS AllowAll | `Program.cs` | ✅ |
| Dynamic WebRootPath | `Program.cs` | ✅ |
| Dynamic PORT env var | `Program.cs` | ✅ |
| Multi-org/site DB seeding | `CloudDatabaseService.cs` | ✅ |

### B. Web Dashboard (index.html – 3946 dòng)

| Tính năng | Trạng thái |
|-----------|-----------|
| Cyber Glass UI (dark mode) | ✅ |
| Dashboard tổng quan (5 KPI cards) | ✅ |
| Danh sách Đội xe realtime | ✅ |
| Map robot trực tiếp (vị trí pose) | ✅ |
| Điều khiển: Về sạc, E-Stop, Xóa vệt | ✅ |
| Mật bằng (map viewer) | ✅ |
| Ghép nối robot mới (modal) | ✅ |
| QR Code hiển thị + countdown 15 phút | ✅ |
| Quản lý Tổ chức & Chi nhánh | ✅ |
| Quản lý Người dùng | ✅ |
| Nhật ký sự kiện | ✅ |
| SignalR realtime cập nhật | ✅ |
| Filter theo Org/Site | ✅ |
| CLOUD CONNECTED badge | ✅ |

### C. Android App (V5.0)

| Tính năng | File | Trạng thái |
|-----------|------|-----------|
| CloudRobotManager singleton | `CloudRobotManager.java` | ✅ |
| Auto connect khi khởi động | `CloudRobotManager.java` | ✅ |
| Auto reconnect (5s retry) | `CloudRobotManager.java` | ✅ |
| Pairing dialog (mã 6 số) | `dialog_cloud_pairing.xml` | ✅ |
| Chip chọn Internet/LAN nhanh | `dialog_cloud_pairing.xml` | ✅ |
| Nút Cloud trên Top Bar | `fragment_delivery.xml` | ✅ |
| Menu Cloud trong Drawer | `fragment_delivery.xml` | ✅ |
| Telemetry reporter 250ms | `RobotTelemetryReporter.java` | ✅ |
| Lệnh từ xa: GotoCharge, EStop | `CloudRobotManager.java` | ✅ |
| SharedPreferences lưu pairing | `CloudRobotManager.java` | ✅ |

### D. Network & Infrastructure

| Thành phần | Giá trị | Trạng thái |
|-----------|---------|-----------|
| LAN Address | `192.168.0.123:5050` | ✅ Hoạt động |
| IP Public | `171.224.241.25:5050` | ✅ Port forward OK |
| WebSocket path | `/ws/robot` | ✅ |
| SignalR path | `/fleetHub` | ✅ |
| Database | `cloud_fleet.db` SQLite | ✅ |
| APK mới nhất | `LeHoangRobot_MultiFloor_V5.0.apk` (8.7MB) | ✅ Build xong |

---

## ❌ IV. TÍNH NĂNG CÒN THIẾU SO VỚI ORIONSTAR

| # | Tính năng OrionStar | Độ ưu tiên | Giai đoạn |
|---|-------------------- |-----------|----------|
| 1 | Xác thực người dùng (JWT token) | 🔴 Cao | GĐ 2 |
| 2 | Gửi robot đến điểm đích cụ thể từ xa | 🔴 Cao | GĐ 2 |
| 3 | Hiển thị map realtime (live pose trên bản đồ) | 🔴 Cao | GĐ 2 |
| 4 | Điều khiển TTS / phát giọng nói từ xa | 🟠 Trung bình | GĐ 2 |
| 5 | Xem camera RTSP/WebRTC từ xa | 🔴 Cao | GĐ 3 |
| 6 | Lập lịch nhiệm vụ tự động (Scheduled Tasks) | 🟠 Trung bình | GĐ 3 |
| 7 | Multi-floor navigation từ xa | 🟠 Trung bình | GĐ 3 |
| 8 | OTA Update APK từ xa | 🟡 Thấp | GĐ 3 |
| 9 | Analytics & báo cáo (giờ hoạt động, nhiệm vụ) | 🟡 Thấp | GĐ 4 |
| 10 | Mobile App Cloud Dashboard (iOS/Android) | 🟡 Thấp | GĐ 5 |
| 11 | Bảo mật API (rate limiting, HTTPS) | 🔴 Cao | GĐ 2 |
| 12 | Multi-robot fleet management (>5 robot) | 🟠 Trung bình | GĐ 3 |
| 13 | Robot grouping (gửi lệnh cho cả nhóm) | 🟡 Thấp | GĐ 4 |
| 14 | AI anomaly detection (phát hiện bất thường) | 🟡 Thấp | GĐ 4 |
| 15 | GreetingBot Platform tích hợp | 🟡 Thấp | GĐ 5 |

---

## 🗺️ V. ROADMAP PHÁT TRIỂN CHI TIẾT

---

### 🏁 GIAI ĐOẠN 1 – KẾT NỐI ROBOT TỪ XA ✅ HOÀN THÀNH

**Mục tiêu:** Robot kết nối được với Cloud Server qua mã 6 số / QR Code từ bất kỳ đâu.

**Kết quả:**
- ✅ Robot Lucki ghép nối thành công (user xác nhận app hiện "Cloud OK")
- ✅ Web dashboard hiển thị robot ONLINE 🟢, pin 100%
- ✅ IP Public `171.224.241.25:5050` hoạt động
- ✅ APK V5.0 build thành công

---

### 🎮 GIAI ĐOẠN 2 – REMOTE COMMAND & CONTROL (Ưu tiên tiếp theo)

**Thời gian dự kiến:** 2–3 tuần

**Mục tiêu:** Điều khiển robot đầy đủ từ xa qua Web Dashboard và bảo mật API.

#### 2A. Remote Navigation Commands

**Server side – cần thêm vào `FleetApiController.cs`:**

```csharp
// Gửi robot đến điểm đích cụ thể
POST /api/fleet/command
{
  "targetRobotId": "LH-ROBOT-01",
  "commandType": "GOTO_LOCATION",
  "parameter": "{ \"locationName\": \"Tang2-Phong101\", \"mapName\": \"tang2\" }"
}

// Các lệnh cần hỗ trợ:
// GOTO_LOCATION  – Đến điểm đích
// GOTO_CHARGE    – Về trạm sạc (đã có skeleton)
// ESTOP          – Dừng khẩn cấp (đã có)
// RESUME         – Tiếp tục nhiệm vụ
// SPEAK_TTS      – Phát giọng nói
// SET_SPEED      – Đặt tốc độ
// CLEAR_TASK     – Xóa nhiệm vụ hiện tại
```

**Android side – thêm vào `CloudRobotManager.java`:**
```java
// Nhận command từ server và điều phối sang OrionStar SDK
case "GOTO_LOCATION":
    RobotBridgeManager.getInstance().gotoLocation(locationName, mapName);
    break;
case "SPEAK_TTS":
    TTSPlayer.getInstance().speak(parameter);
    break;
```

#### 2B. Live Map View (Realtime Pose trên bản đồ)

**Vấn đề hiện tại:** Web dashboard có map view nhưng robot position chưa render realtime.

**Giải pháp:**
- Robot gửi `poseX`, `poseY`, `poseAngle` trong mỗi TELEMETRY packet (đã có)
- Web nhận `OnTelemetryUpdated` từ SignalR → cập nhật vị trí icon robot trên canvas map
- Cần vẽ robot icon theo `poseAngle` (rotation)

**Code cần thêm vào `index.html`:**
```javascript
// Trong handler OnTelemetryUpdated
connection.on("OnTelemetryUpdated", (packet) => {
    updateRobotPoseOnMap(packet.robotId, packet.poseX, packet.poseY, packet.poseAngle);
});

function updateRobotPoseOnMap(robotId, x, y, angle) {
    // Scale pose coordinates to canvas pixels
    // Rotate robot icon SVG
    // Animate smooth movement
}
```

#### 2C. Xác thực & Bảo mật (JWT Authentication)

> [!IMPORTANT]
> Hiện tại API không có xác thực – **bất kỳ ai** biết địa chỉ IP đều có thể gọi API và gửi lệnh cho robot. Cần fix trước khi mở rộng.

**Kế hoạch:**
1. Thêm JWT middleware vào `Program.cs`
2. Endpoint login `/api/fleet/login` → trả về JWT token (đã có skeleton)
3. Web dashboard: lưu token, gắn vào mọi request `Authorization: Bearer <token>`
4. Android app: gắn token vào WebSocket handshake header

**Packages cần thêm vào `.csproj`:**
```xml
<PackageReference Include="Microsoft.AspNetCore.Authentication.JwtBearer" Version="8.*" />
```

#### 2D. HTTPS & WSS (Bảo mật kết nối)

**Kế hoạch:**
- Thêm SSL certificate (Let's Encrypt hoặc self-signed)
- Chuyển từ `http://` → `https://` và `ws://` → `wss://`
- Cập nhật `dialog_cloud_pairing.xml` để mặc định dùng `wss://`

---

### 🏢 GIAI ĐOẠN 3 – MULTI-SITE FLEET MANAGEMENT

**Thời gian dự kiến:** 1 tháng

**Mục tiêu:** Quản lý nhiều robot tại nhiều địa điểm, lập lịch, OTA update.

#### 3A. Camera Stream (RTSP → WebRTC)

```
Robot Camera (RTSP) → MediaMTX/Janus Server → WebRTC → Web Browser
```

- Cần thêm RTSP server hoặc WebRTC gateway
- Hiển thị video stream trong dashboard panel của từng robot
- **Yêu cầu phần cứng:** Camera RTSP trên robot Lucki

#### 3B. Scheduled Tasks (Lập lịch nhiệm vụ)

**DB table cần thêm:**
```sql
CREATE TABLE ScheduledTasks (
    Id TEXT PRIMARY KEY,
    RobotId TEXT,
    TaskType TEXT,  -- GOTO, SPEAK, CHARGE, SURVEY
    Parameter TEXT, -- JSON payload
    CronExpression TEXT, -- "0 8 * * 1-5" = Mon-Fri 8AM
    IsActive INTEGER DEFAULT 1,
    LastRun TEXT,
    NextRun TEXT
)
```

**Backend:** Background service chạy mỗi phút, kiểm tra `NextRun`, dispatch command.

#### 3C. OTA Update APK từ xa

**Cơ chế hiện có (đã có skeleton):**
- `LeHoangCloudServer/remote-updates/` – thư mục chứa APK mới
- Endpoint download APK: `GET /api/fleet/updates/latest`
- Robot poll mỗi 24h, so sánh version, tự download + cài đặt

**Cần hoàn thiện:**
- API endpoint `GET /api/fleet/ota/check?version=5.0`
- API endpoint `GET /api/fleet/ota/download`
- Android: `OtaUpdateManager.java` – download + install APK silently

#### 3D. Multi-floor Navigation Cloud Commands

```json
{
  "commandType": "MULTIFLOOR_GOTO",
  "parameter": {
    "destinationFloor": 3,
    "destinationLocation": "Phong-301",
    "elevatorId": "E1"
  }
}
```

---

### 📊 GIAI ĐOẠN 4 – ANALYTICS & AI INSIGHTS

**Thời gian dự kiến:** 1–2 tháng

**Mục tiêu:** Báo cáo hoạt động, phát hiện bất thường bằng AI.

#### 4A. Analytics Database

```sql
CREATE TABLE RobotActivityLog (
    Id TEXT PRIMARY KEY,
    RobotId TEXT,
    EventType TEXT,  -- TASK_COMPLETED, LOW_BATTERY, ERROR, IDLE
    Duration INTEGER, -- seconds
    Details TEXT,
    Timestamp TEXT
);
```

**Dashboard Charts (Chart.js):**
- Biểu đồ giờ hoạt động mỗi ngày
- Tỷ lệ hoàn thành nhiệm vụ
- Tiêu thụ pin trung bình
- Thời gian idle vs active

#### 4B. AI Anomaly Detection

- Phát hiện robot bất thường: pin tụt nhanh, kẹt lâu, nhiệt độ cao
- Alert tự động qua email/Zalo khi phát hiện sự cố
- Dự đoán thời điểm cần bảo trì (predictive maintenance)

#### 4C. Export Báo cáo

- Export Excel (NPOI đã có trong dự án)
- Export PDF báo cáo hàng tuần/tháng
- API: `GET /api/fleet/reports/weekly?from=2026-11-01&to=2026-11-21`

---

### 📱 GIAI ĐOẠN 5 – MOBILE CLOUD DASHBOARD

**Thời gian dự kiến:** 1–2 tháng

**Mục tiêu:** App quản lý fleet cho điện thoại của kỹ thuật viên.

**Tech stack đề xuất:**
- Flutter (iOS + Android cùng 1 codebase)
- Kết nối SignalR để nhận realtime updates
- Notifications: push notification khi robot gặp sự cố

**Tính năng:**
- Dashboard fleet overview
- Xem trạng thái từng robot
- Gửi lệnh cơ bản (Về sạc, Dừng khẩn cấp)
- Xem nhật ký sự kiện
- Nhận push notifications (Low battery, Error)

---

## 🔧 VI. VẤN ĐỀ KỸ THUẬT CẦN GIẢI QUYẾT NGAY

### Vấn đề 1: Web Dashboard hiển thị 0 robot (tab Đội xe = 0)

Từ hình chụp màn hình: "ĐỘI XE (0)" dù robot Lucki đã paired thành công.

**Root cause có thể:**
1. `selectedOrgId` / `selectedSiteId` filter đang lọc sai
2. Robot `LH-ROBOT-01` được lưu với `SiteId = "872TQB"` (pairing site code) không match với site trong DB

**Fix cần làm:**
```javascript
// Trong hàm renderRobots() của index.html:
// Kiểm tra nếu không có org/site filter, hiển thị tất cả
let filtered = fleetData.robots;
if (selectedOrgId) filtered = filtered.filter(r => r.orgId === selectedOrgId);
if (selectedSiteId) filtered = filtered.filter(r => r.siteId === selectedSiteId);
```

Và phía server: khi robot PAIR với code `872TQB`, cần map đúng SiteId từ DB.

### Vấn đề 2: wwwroot không được serve đúng

Log server: `The WebRootPath was not found: ...\bin\Release\net8.0\wwwroot`

**Fix đã có** trong `Program.cs` (dynamic WebRootPath), nhưng cần đảm bảo `wwwroot/` được copy sang `bin/Release/net8.0/wwwroot/` khi build.

**Fix trong `LeHoangCloudServer.csproj`:**
```xml
<ItemGroup>
  <Content Include="wwwroot\**">
    <CopyToOutputDirectory>PreserveNewest</CopyToOutputDirectory>
  </Content>
</ItemGroup>
```

### Vấn đề 3: Robot OFFLINE sau khi disconnect

Hiện tại robot chỉ bị mark Offline khi WebSocket `finally` block chạy. Nếu mất mạng đột ngột, có thể delay vài phút.

**Cải thiện:** Thêm heartbeat timeout (15s keepalive đã có, cần thêm logic check last PING time).

---

## 🚀 VII. BƯỚC TIẾP THEO NGAY LẬP TỨC

> [!IMPORTANT]
> **Việc cần làm ngay hôm nay:**

### ✅ Checklist ưu tiên

| # | Việc cần làm | Mức độ | Thời gian |
|---|-------------|-------|----------|
| 1 | 🔴 **Fix "Đội xe (0)"** – debug tại sao robot paired không hiển thị trong tab | Khẩn cấp | 30 phút |
| 2 | 🔴 **Cài APK V5.0** lên robot thực tế (đã build xong) | Khẩn cấp | 5 phút |
| 3 | 🟠 **Fix wwwroot copy** vào `.csproj` để không bao giờ bị mất sau build | Cao | 15 phút |
| 4 | 🟠 **Remote GOTO command** – thêm handler Android nhận lệnh GOTO_LOCATION | Cao | 2 giờ |
| 5 | 🟠 **Realtime pose** trên map canvas | Cao | 3 giờ |
| 6 | 🟡 **JWT Authentication** | Trung bình | 4 giờ |
| 7 | 🟡 **HTTPS/WSS** | Trung bình | 2 giờ |
| 8 | 🟡 **Camera stream** | Thấp | 1 ngày |

---

## 🗄️ VIII. API REFERENCE

### REST Endpoints hiện có

| Method | Endpoint | Mô tả |
|--------|---------|-------|
| `GET` | `/api/fleet/robots` | Danh sách tất cả robot |
| `POST` | `/api/fleet/robots` | Thêm/cập nhật robot |
| `DELETE` | `/api/fleet/robots/{id}` | Xóa robot |
| `GET` | `/api/fleet/summary` | KPI tổng quan đội xe |
| `GET` | `/api/fleet/organizations` | Danh sách tổ chức |
| `POST` | `/api/fleet/organizations` | Tạo/cập nhật tổ chức |
| `DELETE` | `/api/fleet/organizations/{id}` | Xóa tổ chức |
| `GET` | `/api/fleet/sites` | Danh sách chi nhánh |
| `POST` | `/api/fleet/sites` | Tạo/cập nhật chi nhánh |
| `GET` | `/api/fleet/alerts` | Nhật ký cảnh báo |
| `POST` | `/api/fleet/command` | Gửi lệnh đến robot |
| `POST` | `/api/fleet/pairing/generate` | Tạo mã ghép nối 6 số + QR |
| `GET` | `/api/fleet/pairing/tickets` | Danh sách mã đang chờ |
| `GET` | `/api/fleet/users` | Danh sách người dùng |
| `POST` | `/api/fleet/login` | Đăng nhập (skeleton) |
| `GET` | `/api/fleet/map-info` | Thông tin bản đồ |
| `GET` | `/api/fleet/stations` | Danh sách trạm |

### WebSocket Messages (Robot ↔ Server)

**Inbound (Robot → Server):**
```json
// Ghép nối mới
{ "type": "PAIR", "pairCode": "123456", "robotId": "LH-ROBOT-01", "name": "Lucki", "model": "OrionStar Mini" }

// Đăng ký lại (sau reconnect)
{ "type": "REGISTER", "robotId": "LH-ROBOT-01", "battery": 85 }

// Telemetry (250ms)
{ "type": "TELEMETRY", "robotId": "LH-ROBOT-01", "battery": 85, "isCharging": false,
  "status": "AVAILABLE", "poseX": 2.8, "poseY": 3.1, "poseAngle": 1.57,
  "mapName": "tang2", "activeMode": "Delivery" }

// Cảnh báo
{ "type": "ALERT", "robotId": "LH-ROBOT-01", "alertType": "WARNING", "message": "Pin thấp!" }

// Heartbeat
{ "type": "PING" }
```

**Outbound (Server → Robot):**
```json
{ "type": "PAIR_SUCCESS", "deviceToken": "TK_xxx", "robotId": "...", "orgId": "...", "siteId": "..." }
{ "type": "PAIR_FAILED", "message": "Mã ghép nối không hợp lệ hoặc đã hết hạn." }
{ "type": "REGISTER_SUCCESS", "robotId": "..." }
{ "type": "COMMAND", "command": "GOTO_CHARGE", "parameter": null }
{ "type": "PONG" }
```

### SignalR Hub Events

| Event | Payload | Mô tả |
|-------|---------|-------|
| `OnRobotUpserted` | `CloudRobotItem` | Robot mới/cập nhật |
| `OnRobotDeleted` | `robotId (string)` | Robot bị xóa |
| `OnTelemetryUpdated` | `RobotTelemetryPacket` | Telemetry mới (250ms) |
| `OnAlertReceived` | `FleetAlertItem` | Cảnh báo mới |
| `OnPairingSuccess` | `{robotId, robotName, siteName, pairCode}` | Ghép nối thành công |
| `OnOrganizationsUpdated` | `List<CloudOrganization>` | Org thay đổi |
| `OnSitesUpdated` | `List<CloudSite>` | Site thay đổi |
| `OnUsersUpdated` | `List<CloudUser>` | User thay đổi |

---

## 📌 IX. THÔNG TIN VẬN HÀNH

### Khởi động Server

```batch
:: Chạy với quyền Admin:
F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\KHOI_DONG_CLOUD_SERVER.cmd
```

Hoặc PowerShell:
```powershell
F:\EDU\2026\LEHOANGROBOTICS\Start-CloudServer.ps1
```

### Địa chỉ truy cập

| Mục đích | Địa chỉ |
|---------|---------|
| Web Dashboard (LAN) | `http://192.168.0.123:5050` |
| Web Dashboard (Internet) | `http://171.224.241.25:5050` |
| REST API | `http://192.168.0.123:5050/api/fleet/robots` |
| WebSocket Robot | `ws://192.168.0.123:5050/ws/robot` |
| WebSocket Internet | `ws://171.224.241.25:5050/ws/robot` |
| SignalR Hub | `http://192.168.0.123:5050/fleetHub` |

### Tài khoản mặc định

| Username | Password | Role |
|---------|---------|------|
| `admin` | `123456` | SuperAdmin |
| `vinpearl_admin` | `123456` | OrgAdmin |
| `vlm81_manager` | `123456` | SiteManager |
| `operator` | `123456` | Operator |

### Database

- **File:** `F:\EDU\2026\LEHOANGROBOTICS\LeHoangCloudServer\bin\Release\net8.0\cloud_fleet.db`
- **Tool xem:** DB Browser for SQLite
- **Backup:** Copy file `.db` trước khi update

---

## 📝 X. GHI CHÚ KỸ THUẬT QUAN TRỌNG

> [!NOTE]
> Robot OrionStar Lucki gửi status = `"AVAILABLE"` (không phải `"Online"`). Server đã được fix để normalize AVAILABLE → Online. Web đã có hàm `isRobotOnline(status)` chấp nhận mọi trạng thái trừ Offline/DISCONNECTED.

> [!WARNING]
> Chưa có HTTPS/JWT authentication. **Không expose IP Public** cho môi trường production khi chưa có bảo mật.

> [!TIP]
> Khi robot disconnect đột ngột (mất điện), server chờ hết WebSocket keepalive (15s) mới mark Offline. Có thể giảm xuống 5s để phát hiện nhanh hơn trong `Program.cs`.

> [!CAUTION]
> File `wwwroot/index.html` cần được copy sang `bin/Release/net8.0/wwwroot/` sau mỗi lần build. Nếu quên, server sẽ serve file cũ.

---

*Tài liệu này phản ánh trạng thái dự án tại 21/11/2026 | LeHoang Robotics Corp.*
