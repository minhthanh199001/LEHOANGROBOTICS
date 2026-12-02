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
