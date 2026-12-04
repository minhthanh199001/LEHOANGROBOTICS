# Ghép B24M trong Web App quản lý thang máy

`b24m-pairing.patch` cập nhật bản ASP.NET Core có màn hình **Quản Lý Thang Máy & MQTT Binding (v1.0)**. Bản nguồn đó có `Services/MqttBrokerService.cs` và `Services/ElevatorControllerService.cs`. Hai tệp này nhận biết bản web có broker MQTT tích hợp.

## Chuẩn bị bản cập nhật

Áp dụng bản vá vào **bản sao mã nguồn** của web app đang chạy. Mở terminal tại thư mục chứa `LeHoangCloudServer.csproj` và thay đường dẫn đến file `.patch` theo nơi bạn đã tải về.

```powershell
$patch = 'C:\Updates\b24m-pairing.patch'
git apply --check --ignore-space-change $patch
git apply --ignore-space-change $patch
dotnet build .\LeHoangCloudServer.csproj
```

Bản cập nhật bổ sung các trường nhận diện B24M và phiên bản binding cho dữ liệu cabin. Sao lưu cơ sở dữ liệu và dùng quy trình triển khai web hiện có khi đưa bản build lên server. Dịch vụ Python mẫu ở thư mục cha phục vụ broker độc lập. Với web đã có MQTT tích hợp, dùng broker của web để trả binding.

## Ghép thiết bị với cabin

1. Trong **Thang Máy**, chọn chi nhánh và cabin. Kết thúc các lượt mô phỏng, tắt **Dùng mô phỏng** trong cấu hình cabin, rồi lưu.
2. Trên thẻ cabin, mở **Ghép B24M**. Nhập chính xác ID đã khai báo ở `kModuleId`, ví dụ `b24m-01`. Một ID B24M chỉ ghép được với một cabin.
3. Dùng `storeId`, `elevatorId`, ID B24M và tài khoản controller đang hiển thị sau khi lưu cabin để điền vào sketch. Dùng chứng chỉ CA do quản trị viên broker cung cấp nếu WSS dùng CA nội bộ. Giữ thông tin xác thực ngoài phần nguồn đưa lên GitHub.
4. Khởi động lại B24M. Broker đối chiếu tài khoản cabin và MQTT Client ID với ID đã ghép. Thiết bị nhận danh sách robot được cấp binding qua MQTT và chỉ đăng ký topic của các robot đó.

Cấu hình cabin hiện tại có thể dùng nhãn như **Tầng G**. Firmware B24M đang dùng mã tầng MQTT `"1"`–`"23"` khớp RFID và DO. Kiểm tra mã tầng, RFID và bản đồ robot trước khi bật yêu cầu ngõ ra vật lý.

## Tự cập nhật trạng thái B24M

Áp dụng `b24m-status-poll.patch` từ thư mục chứa `LeHoangCloudServer.csproj` sau khi đã áp dụng `b24m-pairing.patch`. Tab **Thang Máy** tải lại trạng thái mỗi 3 giây khi đang hiển thị và giữ dữ liệu đang nhập trong biểu mẫu. Khi B24M gửi `STATE` hợp lệ, web hiển thị **B24M ONLINE**, kèm số tầng RFID nếu firmware đã xác nhận số tầng. `NOT_READY` cho biết thiết bị đang gửi trạng thái và chưa sẵn sàng nhận lệnh điều khiển vật lý.

Trên máy chủ Windows, đặt `CAP_NHAT_TRANG_THAI_B24M.cmd` và `Update-B24mStatusWeb.ps1` cạnh `LeHoangCloudServer.csproj`. Đặt `wwwroot/index.html` đã vá tại `remote-updates/b24m-status-poll-20261202/wwwroot/index.html` trong thư mục đó. Chạy `CAP_NHAT_TRANG_THAI_B24M.cmd /check` để kiểm tra các tệp, sau đó chạy CMD không kèm tham số để cập nhật. Script sao lưu hai tệp HTML và xác minh SHA-256. Tải lại trang web sau khi cập nhật. Để khôi phục bản HTML đã sao lưu, chạy `CAP_NHAT_TRANG_THAI_B24M.cmd /rollback`.

## Lưu cấu hình cabin đã ghép B24M

Áp dụng `b24m-cabin-save.patch` sau `b24m-status-poll.patch`. Giao diện khóa Bộ gọi thang giả lập ở trạng thái tắt cho cabin đã ghép B24M. Nếu server từ chối lưu, thông báo hiển thị lỗi trả về và giữ nội dung đang nhập.

Trên máy chủ Windows, đặt `CAP_NHAT_LUU_CABIN_B24M.cmd` và bản mới của `Update-B24mStatusWeb.ps1` cạnh `LeHoangCloudServer.csproj`. Đặt HTML đã vá tại `remote-updates/b24m-cabin-save-20261202/wwwroot/index.html`. Chạy `CAP_NHAT_LUU_CABIN_B24M.cmd /check`, sau đó chạy CMD không kèm tham số để cập nhật. Tải lại trang web sau khi cập nhật. Dùng `/rollback` với cùng CMD để quay lại bản tự cập nhật trạng thái.

## Calib và test B24M

Áp dụng `b24m-calib-test.patch` sau `b24m-cabin-save.patch`, rồi build lại server. `GET /api/fleet/elevators/status` trả trạng thái B24M theo quyền xem chi nhánh. Tab **Thang Máy** dùng endpoint này để cập nhật định kỳ.

Với bản nguồn đang chạy trên Fleet Windows, dùng hai lệnh sau từ thư mục chứa `LeHoangCloudServer.csproj` để giữ kiểu xuống dòng của từng tệp.

```powershell
$patch = 'C:\Updates\b24m-calib-test.patch'
git -c core.autocrlf=false apply --exclude=wwwroot/index.html --whitespace=nowarn $patch
git -c core.autocrlf=true apply --include=wwwroot/index.html --whitespace=nowarn $patch
```

Trong cabin đã ghép, mở **Calib & Test B24M**. Tầng hiện tại lấy từ RFID hợp lệ đang đọc. **RFID DEC gần nhất** giữ số thập phân của frame gần nhất, kể cả mã nằm ngoài dải tầng 1–23. Theo quy ước cảm biến này, **IN8 ON** báo cửa mở, **IN8 OFF** báo cửa đóng. Giao diện báo chưa có dữ liệu khi firmware cũ hoặc mẫu IN8 mất hiệu lực.

Các nút chọn tầng và mở cửa chạy mô phỏng một xung 1 giây trên trình duyệt. Chúng dùng các tầng B24M đã cấu hình và DO24 ảo. Để thử chuyển động thật, cần nhà cung cấp thang xác nhận giao diện nút cabin và chạy thử tại chỗ với các tiếp điểm liên động đã nghiệm thu.

Gói Windows dùng `CAP_NHAT_CALIB_TEST_B24M.cmd` cạnh `LeHoangCloudServer.csproj` và payload tại `remote-updates/b24m-calib-test-20261202`. Dùng `/check` để xác minh gói. Chạy CMD bằng quyền quản trị khi robot và thang đang rảnh để cập nhật và khởi động lại dịch vụ Fleet. Sau đó tải lại web và dùng firmware mới để đọc IN8 và RFID DEC.

## Bản thử ngõ ra một xung trước đây

Áp dụng `b24m-bench-output.patch` sau `b24m-calib-test.patch` và build lại Fleet. Gói Windows dùng `CAP_NHAT_TEST_NGO_RA_B24M.cmd` cùng payload tại `remote-updates/b24m-bench-output-20261202`. CMD khởi động lại Fleet. Kiểm tra trước với `/check`.

Chế độ bàn thử dành cho B24M có ngõ ra đã tách khỏi tủ thang và đang nối tải thử. Firmware bàn thử bật `kEnableBenchTests` và tắt `kEnablePhysicalOutputs`. Trên COM25, mở Serial Monitor ở 115200 baud, gửi `arm bench` với ký tự kết thúc dòng. Mã sáu chữ số vừa hiện có hiệu lực 60 giây và dùng cho một xung. Có thể gửi `disarm bench` để hủy mã và nhả ngõ ra.

Mở **Thang Máy → Calib & Test B24M**, nhập mã và chọn tầng để thử DO tương ứng hoặc chọn **Mở cửa · DO24**. Mỗi lệnh phát một xung khoảng 1 giây, rồi tự nhả. Web hiển thị xác nhận từ B24M. Quan sát đèn hoặc tải thử để xác nhận ngõ ra vật lý. Khi đưa B24M trở lại tủ thang, nạp firmware vận hành với `kEnableBenchTests = false` trước khi đấu dây.

### Nút tầng theo chu kỳ Auto

Sau bản thử một xung, áp dụng `b24m-auto-bench.patch` và nạp firmware mới. Gói Windows dùng `CAP_NHAT_TEST_TANG_AUTO_B24M.cmd` với `remote-updates/b24m-auto-bench-20261204`. Dùng `/check` để kiểm tra gói. Chạy bằng quyền quản trị khi có thể khởi động lại Fleet.

Bấm trực tiếp nút tầng trên Fleet. B24M lặp đúng thời gian ON/OFF Auto đã cài trên thiết bị và nhả DO khi hai lần đọc RFID hợp lệ xác nhận tầng đích hoặc khi nhận lệnh **Tắt**. Nếu RFID đã xác nhận đúng tầng thì bỏ qua phát xung. Nút DO24 phát một xung thử riêng. Thiết bị cũng nhả ngõ ra theo cơ chế bảo vệ khi mất MQTT hoặc lỗi I²C.

### Công tắc Test DO trên Fleet

Áp dụng `b24m-web-mode.patch` sau `b24m-auto-bench.patch` và nạp firmware mới cho B24M đã tách khỏi tủ thang. Gói Windows dùng `CAP_NHAT_CONG_TAC_TEST_DO_B24M.cmd` với `remote-updates/b24m-web-mode-20261204`. Dùng `/check` để kiểm tra gói. Chạy bằng quyền quản trị khi có thể khởi động lại Fleet.

Bật **Test DO** và đợi B24M xác nhận để dùng nút tầng hoặc DO24. Gạt công tắc về trạng thái tắt để dừng ngõ ra và đóng chế độ thử. Nút **Tắt** cạnh các nút tầng chỉ dừng lệnh hiện tại. Sau khi khởi động lại hoặc mất MQTT, B24M trở về trạng thái tắt chế độ thử. Firmware vận hành thang dùng `kEnableBenchTests = false`.

### Cài đặt chu kỳ DO từ Fleet

Áp dụng `b24m-do-timing.patch` sau `b24m-web-mode.patch` và nạp firmware mới. Gói Windows dùng `CAP_NHAT_CHU_KY_VA_MONITOR_B24M.cmd` với `remote-updates/b24m-do-timing-20261204`. Chạy bằng quyền quản trị khi có thể khởi động lại Fleet.

Trong **Calib & Test B24M**, nhập số giây bật từ 0,1 đến 5 và số giây tắt từ 0,5 đến 60. Có thể lưu khi công tắc **Test DO** đang tắt. B24M bàn thử nhận cài đặt khi rảnh và xác nhận sau khi lưu thành công vào bộ nhớ. Chu kỳ DO tầng dùng chung cài đặt với Auto. Các giá trị đã lưu còn sau khi khởi động lại.

Tab **Monitor MQTT** hiển thị thông tin các bản tin đã nhận trong phiên kết nối B24M hiện tại. Chiều robot gửi lên gồm tầng đón, tầng đến và trạng thái robot tự báo. Chiều B24M gửi về gồm tầng đã nhận, tầng đang phục vụ và trạng thái lượt. Tầng hiện tại và DI8 lấy từ bản tin `STATE` mới nhất. DO24 hiển thị trạng thái lệnh mở cửa mà B24M đã ghi ra ngõ, còn DI8 hiển thị phản hồi cảm biến cửa. Nhật ký ngắn lưu các lần đổi trạng thái để thấy cả những xung DO24 ngắn giữa hai lần web cập nhật.

### Tab Monitor và lịch sử MQTT

Áp dụng `b24m-mqtt-tabs.patch` sau `b24m-do-timing.patch`. Trên Windows, đặt `CAP_NHAT_TAB_MQTT_B24M.cmd` cạnh `LeHoangCloudServer.csproj`. Thư mục `remote-updates/b24m-monitor-tabs-20261204` chứa `Update-B24mStatusWeb.ps1` và `wwwroot/index.html` mới. Chạy `/check` để xác minh, sau đó chạy CMD và tải lại Fleet.

**Monitor MQTT** liệt kê các biến theo hai chiều cho từng robot đã binding. Dấu `-` chỉ giá trị chưa có và `OFF` là trạng thái đã đọc. **Lịch sử MQTT** hiển thị các sự kiện mới nhất trước. Gói này cập nhật hai tệp HTML và có hỗ trợ `/rollback`.

### Danh sách mã tầng 1–23

Áp dụng `b24m-floor-select.patch` sau `b24m-mqtt-tabs.patch`. Gói Windows dùng `CAP_NHAT_CHON_MA_TANG_B24M.cmd` và thư mục `remote-updates/b24m-floor-select-20261204` với `Update-B24mStatusWeb.ps1` và `wwwroot/index.html`. Chạy `/check` để xác minh gói, sau đó chạy CMD và tải lại Fleet.

Chọn mã tầng từ danh sách số **1–23**. Nút **Thêm Tầng** chọn sẵn mã kế tiếp còn dùng được. Với tầng đã lưu bằng mã chữ, chọn số tương ứng tín hiệu RFID và DO của cabin rồi lưu. Tên hiển thị, bản đồ và điểm chờ, điểm cabin tiếp tục dùng các cấu hình đã lưu.

### Chọn điểm chờ và điểm trong cabin theo bản đồ

Áp dụng `b24m-floor-points.patch` sau `b24m-floor-select.patch`. Gói Windows gồm `CAP_NHAT_CHON_DIEM_THANG_B24M.cmd` và thư mục `remote-updates/b24m-floor-points-20261204`. Giải nén cả hai cạnh `LeHoangCloudServer.csproj`. Chạy CMD với `/check` để kiểm tra bản đang có. Sau đó chạy CMD và tải lại Fleet. Có thể khôi phục bản trước bằng `/rollback`.

Trong cấu hình từng tầng, chọn bản đồ của robot rồi chọn điểm chờ ngoài cửa và điểm đợi trong cabin. Dùng **Lấy điểm từ robot** khi cần tải lại danh sách cho bản đồ đã chọn. Khi đổi bản đồ, chọn lại hai điểm theo danh sách của bản đồ mới rồi lưu cabin.
### Giữ bản đồ đã lưu khi tải lại Fleet

Áp dụng `b24m-floor-reload.patch` sau `b24m-floor-points.patch`. Gói `FloorPointsReload` đưa cả hai bản vá lên Fleet đang chạy bản chọn mã tầng. Đặt `CAP_NHAT_DIEM_THANG_VA_GIU_BAN_DO.cmd` cạnh `LeHoangCloudServer.csproj` với payload tại `remote-updates/b24m-floor-points-reload-20261204`. Chạy `/check` để đối chiếu hai index trước khi cập nhật.
