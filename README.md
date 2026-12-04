# 🤖 LÊ HOÀNG ROBOTICS - FLEET CONTROL & DELIVERY SYSTEM

Hệ sinh thái điều khiển, quản lý đội robot tự hành và giao diện điều hướng Kiosk giao hàng thông minh cho Robot phục vụ OrionStar.

![Lê Hoàng Robotics](LEHOANG.png)

---

## 🌟 Tổng quan kiến trúc hệ thống

Dự án bao gồm 2 phân hệ chính hoạt động kết hợp qua giao thức WebSocket thời gian thực:

### 1. 🖥️ LeHoangControlCenter (PC Fleet Management - WPF / .NET 8)
- **Map Studio & Live Telemetry:** Hiển thị bản đồ SLAM 2D thời gian thực với công nghệ dựng hình SkiaSharp, cho phép chuyển đổi giữa nền Cyber Hiện Đại và Trắng CAD Chuẩn Kỹ Thuật.
- **Quản lý đa tầng & thang máy (Elevator Multi-Floor):** Tự động lọc điểm theo từng tầng (`Tầng 1`, `Tầng 2`), cấu hình điểm chờ thang máy, điểm trong cabin thang máy và liên kết bản đồ từng tầng.
- **Quản lý điểm đến (Stations Management):** Thêm mới điểm trực tiếp từ vị trí robot hoặc click tọa độ trên bản đồ, đổi tên, lưu trữ cục bộ và đồng bộ tự động xuống robot.
- **Quản lý nhiệm vụ giao hàng 3 khay:** Tạo chuỗi nhiệm vụ giao món cho từng khay của robot, gửi lộ trình di chuyển và giám sát tiến trình trực tiếp.

### 2. 📱 LeHoangRobot Kiosk App (Android - OrionStar SDK)
- **Giao diện Kiosk tương lai (Futuristic Frosted Glassmorphism):**
  - Tông màu xanh đen vũ trụ sâu thẳm kết hợp kính mờ trong suốt (Frosted Acrylic), viền phát sáng Neon Cyan tinh tế.
  - Quản lý 3 kệ khay thức ăn (Tầng 1, Tầng 2, Tầng 3) với cơ chế chạm 1 chạm: chọn khay $\rightarrow$ chọn điểm đến $\rightarrow$ tự động gán và nhảy sang khay kế tiếp.
  - Hỗ trợ 2 chế độ giao hàng: `"Giao hàng chậm"` (chống tràn nước, súp) và `"Giao hàng nhanh"`.
- **Hệ thống chống mất vị trí & Lấy lại vị trí siêu tốc (Relocalization System v3.1):**
  - **Cách 1 - Tự động lưu & Phục hồi vị trí (Auto Pose Restore):** Định kỳ 5s tự động ghi nhận tọa độ chính xác $(X, Y, \theta)$ vào bộ nhớ Flash. Khi khởi động lại hoặc mở App, nếu SLAM chưa định vị, App tự động bơm tọa độ hạt vào bộ lọc particle filter, giúp robot nhận diện bản đồ tức thì mà không cần đẩy robot đi đâu.
  - **Cách 2 - Nút bấm 1-chạm "Lấy lại vị trí" (1-Tap Relocalization):** Khi mất vị trí, huy hiệu cảnh báo nhấp nháy `⚠️ MẤT VỊ TRÍ` trên thanh trạng thái hoặc nút menu `📍 Lấy lại vị trí` cho phép phục hồi ngay vị trí tại:
    1. Trạm Sạc (*Charging Dock*)
    2. Điểm Chờ (*Stand-by Point*)
    3. Tọa độ lưu gần nhất trước khi tắt nguồn
    4. Bất kỳ điểm Station nào trên bản đồ tầng hiện tại
    5. Kích hoạt quét Laser xoay 360° tự động tìm vị trí.
- **Menu trượt thông minh (Slide-in Drawer HUD):** Gửi robot về trạm sạc/trạm chờ (*Stand-by Point*), chuyển đổi 4 chế độ hoạt động (*Vận chuyển, Khuyến mãi, Tuần Tra, Thu hồi dĩa*), cài đặt tốc độ chi tiết.
- **Tích hợp giọng nói tiếng Việt (TTS):** Phát âm thanh thông báo tên bàn, lời chào khi đến nơi và hướng dẫn khách lấy món tại từng tầng.

---

## 🚀 Hướng dẫn cài đặt & biên dịch

### Yêu cầu môi trường:
- **PC Control Center:** Windows 10/11, .NET 8.0 SDK.
- **Android App:** Gradle 8.2 qua wrapper, JDK 17, Android SDK API 29 và Robot OrionStar OS (Android 7.1+).

### Biên dịch PC Control Center:
```powershell
cd LeHoangControlCenter
dotnet build -c Release
dotnet run
```

### Biên dịch Android APK:
```powershell
cd RobotSample-main
.\gradlew.bat :app:testDebugUnitTest :app:packageDebug
```
APK nằm tại `app/build/outputs/apk/debug/app-debug.apk`.

Cài đặt trực tiếp lên robot qua ADB:
```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Kết nối Lucki với B24M

1. Cho Lucki kết nối Fleet với đúng ID và chi nhánh. Trong **Thang Máy**, ghép B24M vào cabin và cấp MQTT binding cho Lucki khi robot đang online. Nếu trước đó binding được cấp cho một bản ứng dụng cũ, cấp lại lúc cabin rảnh để gửi cấu hình xuống bản mới.
2. Gán mã tầng vật lý `1`–`23` với bản đồ và hai điểm **chờ ngoài cửa**, **trong cabin** trên từng tầng. Có thể đặt nhãn hiển thị là **Tầng G** cho mã tầng `1`. Chọn **Đồng bộ Tầng** để gửi thiết lập xuống Lucki.
3. Lucki khởi tạo MQTT qua WSS và gửi đồng bộ phiên từ lúc mở app khi đã có binding. App duy trì kết nối bằng MQTT keepalive và tự kết nối lại khi bị ngắt. Khi thực hiện chuyến và tới điểm chờ, app gọi thang, chờ xác nhận vào cabin, đổi bản đồ ở tầng đích và chờ xác nhận ra cabin. Chuyến về gọi thang theo chiều ngược lại. **Monitor MQTT** trên Fleet ghi nhận các bản tin của robot và trạng thái B24M.

---

## 📁 Cấu trúc thư mục

```
LEHOANGROBOTICS/
├── LeHoangControlCenter/        # Ứng dụng điều khiển PC (.NET 8 WPF)
│   ├── Views/                   # Giao diện Map Studio, Dashboard, Tasks
│   ├── ViewModels/              # Xử lý logic MVVM, WebSocket Bridge
│   ├── Models/                  # Mô hình dữ liệu Map, Robot, Station
│   └── Services/                # Dịch vụ mạng, WebSocket, lưu trữ điểm
│
├── RobotSample-main/            # Ứng dụng Android Kiosk trên Robot
│   └── app/src/main/
│       ├── java/.../fragment/   # DeliveryFragment, MainFragment...
│       ├── java/.../bridge/     # RobotBridgeServer, RobotMapManager
│       └── res/layout/          # Giao diện fragment_delivery.xml...
│
├── LEHOANG.png                  # Logo thương hiệu
├── LeHoangRobot_v3.0.apk        # Bản cài đặt hoàn thiện mới nhất
└── README.md                    # Tài liệu dự án
```

---

**Phát triển bởi:** Lê Hoàng Robotics  
**Bản quyền © 2026 LE HOANG ROBOTICS. All Rights Reserved.**

