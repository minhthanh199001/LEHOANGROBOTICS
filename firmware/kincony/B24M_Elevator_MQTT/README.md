# Firmware MQTT cho KinCony B24M

Firmware dùng Ethernet W5500 và DHCP. Sau khi có địa chỉ IP và giờ UTC, B24M kết nối **MQTT 3.1.1 qua WSS** theo rule v1. ESP32 dùng xác thực TLS, QoS 1, phiên sạch, Last Will và subscription đúng từng topic. Cổng RS485 vẫn hoạt động chỉ nhận ở 115200 8N1. [Pinout B24M](https://www.kincony.com/forum/showthread.php?tid=8358) · [ESP-MQTT](https://docs.espressif.com/projects/esp-mqtt/en/latest/esp32/)

## Cập nhật firmware qua Ethernet

B24M nhận file ứng dụng qua HTTPS cổng 8443. Trình nạp kiểm tra chứng chỉ và mã bo trước khi gửi, rồi xác nhận bản vừa chạy sau khi bo khởi động lại. B24M ghi vào phân vùng ứng dụng dự phòng và giữ cấu hình NVS cùng nhật ký `lift_state`.

Firmware đang chạy phải có bộ nhận OTA. Nếu bo vẫn chạy bản cũ, cần cài bản hỗ trợ OTA trước khi chuyển sang nạp qua mạng.

1. Trên máy Windows có Git for Windows và Arduino IDE cùng core **esp32 4.0.0**, chạy trong thư mục sketch. Dùng đúng mã đã khai báo trong `kModuleId`.

   ```powershell
   .\Nap-B24M-Ethernet.ps1 -Prepare -ModuleId b24m-01
   .\Nap-B24M-Ethernet.ps1 -Build -ModuleId b24m-01 -SketchDirectory .
   ```

   Lệnh `-Build` dùng cấu hình ESP32-S3, flash 16 MB, OPI PSRAM và `partitions.csv` của dự án. Đường dẫn file `B24M_Elevator_MQTT.ino.bin` được in sau khi build. Giữ cấu hình OTA, khóa riêng và file firmware trong thư mục cục bộ của máy nạp tại `%LOCALAPPDATA%\B24M-OTA\b24m-01`. Dùng lại cùng cấu hình OTA cho các lần build sau.

2. Kết nối máy nạp và B24M vào cùng mạng LAN. Trình nạp gửi trực tiếp tới IP Ethernet hiện tại của bo. Ví dụ sau dùng địa chỉ `192.168.0.32`.

   ```powershell
   .\Nap-B24M-Ethernet.ps1 -Check -ModuleId b24m-01 -BoardIp 192.168.0.32
   .\Nap-B24M-Ethernet.ps1 -ModuleId b24m-01 -BoardIp 192.168.0.32 -FirmwareFile "C:\Firmware\B24M_Elevator_MQTT.ino.bin"
   ```

B24M giữ DO ở trạng thái tắt trong lúc nạp. Hãy tắt **Test DO** và đợi các lượt đã nhận kết thúc trước khi cập nhật. Khi chạy ở chế độ vận hành thang, bo còn kiểm tra phản hồi tại chỗ của cabin. Nếu đường truyền bị ngắt giữa lúc nạp, bo tiếp tục chạy firmware cũ. Nếu địa chỉ DHCP thay đổi, dùng địa chỉ mới khi chạy `-Check`.

## Kết nối qua cầu không dây ở cabin

Cổng Ethernet trên bo có thể vẫn báo link khi cầu không dây phía trên mất kết nối. Firmware theo dõi xác nhận MQTT QoS 1 và khởi tạo phiên mới khi broker ngừng phản hồi, với khoảng chờ tăng dần giữa các lần thử. Khi IP hoặc gateway đổi, bo cập nhật giao diện mặc định và đồng bộ UTC lại. Các điều kiện an toàn của cabin được kiểm tra lại qua luồng kết nối hiện có.

Monitor hiển thị lần xác nhận MQTT gần nhất, lý do mất phiên và thời gian còn lại trước lần thử tiếp theo. Firmware mới cho phép truyền OTA chậm hơn, có giới hạn thời gian chung và giới hạn thời gian không nhận thêm dữ liệu. Lần nạp từ firmware cũ vẫn dùng giới hạn OTA của firmware cũ.

## Monitor MQTT qua Ethernet

```powershell
.\Nap-B24M-Ethernet.ps1 -Monitor -ModuleId b24m-01 -BoardIp 192.168.0.78
```

Monitor đọc trạng thái qua HTTPS cổng 8443 bằng cấu hình xác thực OTA hiện có. Thêm `-Samples 1` để lấy một mẫu. Dùng `Ctrl+C` để dừng khi xem liên tục. `WAITING_TIME` cho biết firmware đang chờ UTC. `WAITING_BINDING` cho biết broker đã kết nối và bo đang chờ cấu hình Fleet. `ONLINE` cho biết bo đã ghép xong. `lastStateMs` là mốc tính từ lúc khởi động khi bo đưa `STATE` vào hàng gửi.

## Cấu hình trước khi nạp

1. Mở `B24M_Elevator_MQTT.ino` bằng Arduino IDE với **esp32 by Espressif Systems 4.0.0**. Chọn **ESP32S3 Dev Module**, **Flash Size → 16MB**, **PSRAM → OPI PSRAM**, **USB Mode → Hardware CDC and JTAG**, **Upload Mode → UART0 / Hardware CDC**. Giữ `partitions.csv` cạnh sketch để journal có phân vùng riêng.
2. Sửa `kModuleId` ở đầu sketch. Mỗi B24M dùng ID và thông tin đăng nhập MQTT riêng. Điền `kStoreId`, `kElevatorId`, `kBrokerUser` và `kBrokerPassword` theo binding của cloud. `kBrokerUri` mặc định là `wss://171.224.241.25:6060/mqtt`. Nếu broker dùng CA riêng, đưa chứng chỉ CA vào `kBrokerCaPem`. Với chứng chỉ cấp cho tên miền, thay IP trong URI bằng tên miền đó. Cổng TCP mở chỉ xác nhận khả năng TCP tại thời điểm đo. Máy chủ cần hỗ trợ TLS và nâng cấp WebSocket với subprotocol `mqtt` ở `/mqtt`.
3. Đặt `kTimingWebPassword` để bật trang cấu hình LAN. Sau khi cắm Ethernet, mở Serial Monitor 115200 để xem IP. Mở `http://<IP-B24M>/`, đăng nhập `admin`. Mặc định xung chọn tầng bật **1000 ms**, nghỉ **5000 ms**. Trang lưu hai giá trị vào NVS. Chỉ mở trang này trong LAN quản trị.
4. Nạp bản cấu hình mặc định để kiểm tra Ethernet, binding và RFID. Mặc định B24M báo `NOT_READY` và mọi yêu cầu DO bị khóa. `STATE.currentFloor` báo mã tầng khi đầu đọc tiếp tục nhận cùng mã hợp lệ trong hơn 2 giây. Đổi mã hoặc quá 2 giây chưa nhận mẫu mới làm mất xác nhận vị trí và `currentFloor` chuyển về `null`. `rfidDec` lưu mã đọc gần nhất. `carStopped` lấy từ phản hồi cabin và báo `null` khi chưa xác định. Khi chỉ đấu DI8 để giám sát, `doorState` báo `OPEN` khi DI8 ON, `CLOSED` khi DI8 OFF và `UNKNOWN` khi mẫu DI8 không hợp lệ.

Nếu Serial báo `Failed to verify certificate`, xuất chứng chỉ công khai từ nginx trên máy chủ. Thư mục `server/mqtt-certificate` có file CMD và PowerShell để kiểm tra SHA-256 của chứng chỉ đang cấu hình rồi xuất `B24M_MQTT_CA.pem`. Dán toàn bộ PEM vào chuỗi thô `kBrokerCaPem` theo dạng `R"PEM(...nội dung PEM...)PEM"`, gồm cả dòng `BEGIN CERTIFICATE` và `END CERTIFICATE`. Giữ xác minh TLS bật.

Khi đổi ID cabin sau khi đã nạp cấu hình thử, firmware có thể cập nhật ID trong nhật ký NVS còn trống. Nếu nhật ký cũ có lượt hoặc ACK, firmware giữ dữ liệu và báo lỗi để kỹ thuật viên đối soát. Giữ tệp `partitions.csv` trong thư mục sketch để Arduino IDE tạo phân vùng `lift_state`.

## Phản hồi cabin và ngõ ra

| Cấu hình | Tín hiệu tiếp điểm tại chỗ |
| --- | --- |
| `kInputs.stopped` | Cabin đã dừng |
| `kInputs.doorOpen` | Tiếp điểm liên động xác nhận cửa đã mở hoàn toàn. Có thể dùng DI8 khi đã xác nhận đây là tín hiệu giới hạn mở hết |
| `kInputs.doorClosed` | Cửa đã đóng hoàn toàn |
| `kInputs.thresholdClear` | Vùng ngưỡng cửa thông thoáng |
| `kInputs.cabinClear` | Xác nhận robot ở ngoài cabin |
| `kInputs.permit` | Hệ điều khiển tại chỗ cho phép B24M gửi yêu cầu |

DI8 gửi trạng thái cảm biến cửa lên Fleet qua `doorInput8`. Khai báo sáu số DI khác nhau từ 1 đến 24 theo sơ đồ liên động do nhà cung cấp thang xác nhận. DI8 chỉ có thể được gán cho `doorOpen`. Tín hiệu `doorClosed` dùng tiếp điểm riêng xác nhận cửa đóng hoàn toàn. Các tín hiệu trên được xác nhận khi tiếp điểm đóng xuống GND của ngõ vào. DO1–DO23 gửi yêu cầu chọn tầng 1–23. DO24 duy trì yêu cầu mở/giữ cửa khi tín hiệu tại chỗ cho phép. Ngõ ra MOSFET cấp điện áp DC dương. Dùng giao diện cách ly đã được nhà cung cấp thang phê duyệt để kết nối vào mạch nút nhấn. Liên động, chống kẹt, giám sát vùng cửa và hành vi khi mất nguồn/mất Ethernet do hệ thống tại chỗ đảm nhiệm. Chỉ đặt `kEnablePhysicalOutputs = true` sau khi kiểm tra thực tế các tín hiệu và hành vi đó. [Sơ đồ đấu dây B24M](https://www.kincony.com/forum/showthread.php?tid=9259)

## Gọi tầng từ Fleet

Với DO1–DO23 nối vào các tiếp điểm nút chọn tầng của tủ thang, cấu hình `kEnableManualFloorButtons = true` cung cấp thao tác gọi tầng tay qua Fleet. Mỗi lệnh hợp lệ nhấn nút tầng theo thời gian ON/OFF đã lưu trên Fleet. B24M hoàn thành xung đang bật rồi trả `PRESSED` khi RFID xác nhận mã tầng đích. Chu kỳ cũng kết thúc khi hủy lệnh, hết thời hạn gọi hoặc mất kết nối. Tủ thang tiếp nhận lệnh như thao tác nhấn nút trong cabin. Chế độ này dùng DI8 để báo cửa và RFID để báo vị trí, giữ DO24 tắt và giữ trạng thái `NOT_READY` cho chu trình robot. Fleet dùng trường `manualFloorReady` để hiển thị khả năng gọi tầng tay.

Trong trang **Thang Máy** của cabin đã ghép B24M, bấm nút tầng đã cấu hình trong mục **Gọi tầng**. B24M dùng mã tầng của cabin để chọn DO tương ứng. Khi cấu hình điều khiển tự động có đủ phản hồi từ tủ thang, thao tác gọi tầng qua Fleet dùng chu kỳ xung ON/OFF đã lưu. B24M nhả DO khi RFID xác nhận tới tầng và cabin đã dừng, khi người dùng bấm dừng yêu cầu, hoặc khi chu trình hết thời gian hay gặp lỗi. Fleet hiển thị kết quả B24M gửi về.

## Chu trình đón và trả

Trong cấu hình chỉ gọi nút tầng, B24M dùng mã tầng đón của bản tin `CALL` mới với trạng thái `WAITING` từ robot đã ghép. Lucki gửi bản tin này sau khi xác nhận vị trí tại điểm chờ. B24M bắt đầu chu kỳ gọi tầng đón và trả `PICKUP_ONLY` cho cùng mã lệnh. Mã này cho biết đã ghi nhận yêu cầu nhấn nút tầng đón. Lượt qua cửa và tầng trả chỉ thực hiện trong chế độ điều khiển tự động. Bản tin trùng cùng yêu cầu giữ nguyên kết quả và không bắt đầu thêm chu kỳ.

Ở cấu hình này, `STATE.robotPickupStatus` báo khả năng nhận lệnh gọi tầng đón. B24M báo `READY` sau khi lên MQTT và đồng bộ binding, khi bộ điều khiển hoạt động bình thường và kênh gọi tầng đang rảnh. DI8 và RFID vẫn báo dữ liệu cửa và vị trí. `controllerStatus` tiếp tục mô tả khả năng thực hiện chuyến tự động có qua cửa.

- `SYNC` xác lập phiên robot. `CALL` khai báo tầng đón và tầng trả ngay từ đầu theo rule, với tầng dưới dạng chuỗi `"1"`–`"23"`. `PING` mới là điều kiện cấp lượt FIFO. Mỗi cabin phục vụ một lượt tại một thời điểm.
- Chỉ cần lắp thẻ RFID ở các tầng phục vụ robot. Mã DEC của mỗi thẻ trùng với mã tầng đã lưu trên Fleet. Khi cabin đi giữa tầng hoặc dừng ở tầng không có thẻ, B24M tiếp tục chờ tầng đích trong thời hạn gọi. Xung chọn tầng tuân theo chu kỳ đã cài và điều kiện cho phép của tủ thang.
- B24M ngừng phát xung DO chọn tầng khi RFID xác nhận đúng tầng. Sau khi RFID phản hồi cùng mã tầng đích trong hơn 2 giây và tủ thang xác nhận cabin đã dừng, B24M yêu cầu giữ cửa qua DO24. Khoảng OFF đã cài áp dụng cho xung chọn tầng. B24M chờ cửa mở hoàn toàn và vùng ngưỡng trống để cấp `grantId`. Sau `ENTERING` và `ENTERED` đúng lượt, B24M nhả DO24 và yêu cầu tầng trả khi xác nhận robot đã vào cabin và ngưỡng thông thoáng. Ở tầng trả, B24M xử lý `EXITING` và `EXITED` rồi nhả DO24, xóa kênh đang yêu cầu về 0 và kết thúc khi vùng cửa và cabin đã trống.
- Lượt và ACK được ghi vào NVS. Firmware bỏ retained trên topic nhận lệnh và đối chiếu `msgId`, `requestId`, ID phiên, thời gian, `tripId` và `grantId`. Đích tầng vẫn có trong lịch sử lượt để trả lời SYNC. Journal có 24 vị trí lượt, 96 vị trí ACK và giữ dữ liệu liên quan tối thiểu 24 giờ sau khi kết thúc. Khi hết vị trí lưu hợp lệ, firmware từ chối yêu cầu mới.
- Khi mất đường truyền hoặc chưa xác định được vị trí robot ở lượt đang phục vụ, B24M nhả các yêu cầu và khóa lượt ở `RECOVERY`. Sau kiểm tra tại chỗ xác nhận an toàn, kỹ thuật viên có thể gửi `recover` qua USB để ghi FAILED và giải phóng cabin. Phần mềm cũng kiểm tra cabin dừng, vùng cửa trống, robot ở ngoài, permit và phiên ghi journal trước khi giải phóng. Lượt trong `RECOVERY` cần xử lý tại chỗ sau mất kết nối hoặc khởi động lại.

## Binding do server cấp

Rule v1 quy định broker ACL và danh sách binding, chưa quy định bản tin cấp danh sách cho B24M. Phần mở rộng bên dưới giữ nguyên topic và payload của robot.

Với tiền tố `B = lh/elevator/v1/stores/{storeId}/elevators/{elevatorId}`:

| Topic | Chiều | Dữ liệu chính |
| --- | --- | --- |
| `B/config/binding-request` | B24M → server | `type="BINDING_REQUEST"`, `moduleId` và các trường envelope v1 |
| `B/config/bindings` | Server → B24M | `type="BINDINGS"`, `moduleId`, `bindingRev`, `robotIds`, `controllerSessionId`, `replyTo` trùng `msgId` của yêu cầu ban đầu và các trường envelope v1 |

Hai topic dùng QoS 1, `retain=false`. Envelope gồm `v=1`, `msgId` UUID, `ts` UTC, `storeId`, `elevatorId` và `controllerSessionId` hiện tại. `bindingRev` là số nguyên dương tăng khi đổi binding, `robotIds` là danh sách đầy đủ gồm tối đa 8 ID duy nhất, hoặc `[]` để bỏ toàn bộ. Server gửi lại danh sách cho phiên mới. Snapshot cập nhật dùng phiên hiện tại và revision mới hơn. Controller sẽ đăng ký chính xác `B/robots/{robotId}/up` từng robot và chỉ báo online sau SUBACK QoS 1 ban đầu.

Broker ACL cấp quyền đúng chiều. Chỉ dịch vụ binding được publish `B/config/bindings`. Chỉ B24M đã xác thực đúng cabin được publish `B/config/binding-request`. Khi thay đổi cấu hình, cấp quyền các topic `up` và `down` cho binding mới trước khi gửi snapshot, thu hồi binding cũ trên broker theo rule. Robot tiếp tục dùng đúng bốn topic gốc `presence`, `state`, `up` và `down`.

Thư mục `server` có dịch vụ Python mẫu nhận yêu cầu binding và trả danh sách từ tệp JSON. Dịch vụ này dùng broker hiện có. Xem `server/README.md` để cấu hình tài khoản và CA riêng cho dịch vụ.
