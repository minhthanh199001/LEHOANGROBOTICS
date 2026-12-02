# Máy chủ trả lời binding tham khảo

`binding_service.py` nhận yêu cầu `BINDING_REQUEST` của từng B24M đã khai báo và trả về `BINDINGS` cho phiên kết nối của thiết bị. Máy chủ dùng MQTT 3.1.1 qua WSS tại `/mqtt`, mặc định cổng `6060`. Yêu cầu và phản hồi dùng QoS 1. Phản hồi không retain.

1. Sao chép `bindings.example.json` thành `bindings.json`. Điền `storeId`, `elevatorId`, `moduleId` và tối đa tám `robotIds` khác nhau cho từng B24M.
2. Đặt `MQTT_USER`, `MQTT_PASSWORD` và `MQTT_HOST` trong môi trường chạy. Nếu broker dùng CA riêng, đặt thêm `MQTT_CA_FILE` trỏ đến bundle PEM.
3. Kiểm tra tệp hoặc chạy máy chủ bằng các lệnh sau.

```powershell
python -m pip install -r requirements.txt
python binding_service.py --config bindings.json --check
python binding_service.py --config bindings.json
```

Mỗi mục cấu hình ánh xạ một B24M đến một cabin và danh sách robot. Cấp ACL tương ứng trên broker. Khi đổi `robotIds`, tăng `bindingRev`, khởi động lại dịch vụ và kết nối lại B24M để thiết bị gửi yêu cầu mới. Dịch vụ đọc tệp khi khởi động và trả danh sách khi nhận yêu cầu.
