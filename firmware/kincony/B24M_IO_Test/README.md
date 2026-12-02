# Test I/O KinCony B24M

Sketch Arduino chạy trên ESP32-S3 tích hợp của B24M. Chương trình đọc 24 đầu vào tiếp điểm khô và test 24 đầu ra MOSFET qua cổng USB-C. Sketch dùng `Wire` và `HWCDC` có sẵn trong Arduino-ESP32.

## Biên dịch và nạp bằng Arduino IDE

1. Cài **esp32 by Espressif Systems** trong Boards Manager rồi mở `B24M_IO_Test.ino`.
2. Chọn **ESP32S3 Dev Module**, **Flash Size → 16MB**, **PSRAM → OPI PSRAM**, **USB Mode → Hardware CDC and JTAG**, **Upload Mode → UART0 / Hardware CDC**. Sketch khởi tạo USB-C trực tiếp với cả hai tuỳ chọn **USB CDC On Boot**.
3. Dùng cáp USB-C có dữ liệu. Chọn **COM25** nếu Windows vẫn gán cổng này cho B24M. Đóng Serial Monitor trước khi Upload. Nếu board chưa vào chế độ nạp, giữ **Download**, nhấn rồi thả **Reset**, sau đó thả **Download** và chọn lại cổng nếu Windows đổi số COM.
4. Mở Serial Monitor ở **115200 baud**, chọn **New Line** hoặc **Both NL & CR**, gửi `status`.

Sau khi khởi động, các đầu ra chờ lệnh `pulse` hoặc `sweep`. Màn hình OLED không hiển thị trong firmware test này. Xem trạng thái I/O trong Serial Monitor.

## Lệnh test

| Lệnh | Tác dụng |
| --- | --- |
| `status` | Hiện 24 đầu vào và lệnh đầu ra gần nhất. `1` là tiếp điểm đóng xuống GND, `0` là hở. |
| `pulse 1` | Bật DO1 trong 500 ms rồi tắt. Đổi số từ 1 đến 24 để chọn kênh. |
| `pulse 24 1000` | Bật DO24 trong 1000 ms rồi tắt. |
| `sweep` | Lần lượt bật DO1 đến DO24, mỗi kênh 500 ms, cách nhau 100 ms khi tất cả đầu ra tắt. |
| `sweep 1000` | Chạy từng kênh trong 1000 ms. |
| `off` | Dừng test và gửi lệnh tắt cả 24 đầu ra. |
| `help` | Hiện danh sách lệnh. |

Thời lượng xung hợp lệ từ 100 đến 5000 ms. Khi trạng thái đầu vào đổi và ổn định qua hai lần đọc liên tiếp, Serial in sự kiện như `DI01 ON` hoặc `DI01 OFF`. Trạng thái DO trong Serial phản ánh lệnh đã được IC I²C xác nhận. Quan sát đèn trạng thái trên B24M hoặc dùng đèn thử để kiểm tra đầu ra thực tế.

## Đấu thử trên bàn

- Tách các dây điều khiển thang máy và tải vận hành khỏi B24M trước khi thử. Cấp nguồn 12–24 V DC đúng cực vào `POWER +` và `POWER −`.
- **DI**. Nối rồi nhả tiếp điểm khô hoặc dây jumper giữa `INx` và `GND` của nhóm đầu vào. Serial sẽ báo `DIxx ON` khi đóng và `DIxx OFF` khi nhả.
- **DO**. Khi đã ngắt nguồn, nối `POWER +` sang `DC+` của nhóm đầu ra đang test. Dùng đèn DC đúng điện áp nguồn, nối dây dương của đèn vào `OUTx` và dây âm về `POWER −`. Cấp nguồn rồi gửi `pulse x`. Khi bật, `OUTx` cấp điện áp dương cho đèn. [Sơ đồ đấu dây KinCony](https://www.kincony.com/forum/showthread.php?tid=9259)
- Nếu Serial báo `DO state unknown`, ngắt nguồn tải và kiểm tra I²C. Chương trình sẽ tiếp tục thử gửi lệnh tắt. Trạng thái vật lý của MOSFET còn phụ thuộc vào giao tiếp với bo mạch.

## Ánh xạ phần cứng

Bus I²C dùng SDA GPIO8 và SCL GPIO18. Cả DI và DO đều kích hoạt ở mức thấp tại PCF8575. [Pinout B24M](https://www.kincony.com/forum/showthread.php?tid=8358) · [Cấu hình I/O KinCony](https://www.kincony.com/forum/showthread.php?tid=8360)

| I²C | Byte thấp | Byte cao |
| --- | --- | --- |
| `0x22` | DI9–16 | DI1–8 |
| `0x25` | DI17–24 | DO1–8 |
| `0x24` | DO9–16 | DO17–24 |
