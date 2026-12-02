# Đọc thẻ RFID qua RS485 trên KinCony B24M

Đầu đọc chủ động gửi dữ liệu khi quét thẻ. B24M nghe liên tục qua UART1 ở **115200 baud, 8N1** và in thẻ hợp lệ ra USB-C. GPIO38 là RX và GPIO39 giữ đầu TX của UART ở mức nghỉ. Sketch chỉ gọi hàm đọc trên UART1. [Sơ đồ chân KinCony](https://www.kincony.com/forum/showthread.php?tid=8358) · [Ví dụ RS485 của KinCony](https://www.kincony.com/forum/showthread.php?tid=8364)

## Nạp và đọc thẻ

1. Mở `B24M_RFID_RS485.ino` bằng Arduino IDE. Chọn **ESP32S3 Dev Module**, **Flash Size → 16MB**, **PSRAM → OPI PSRAM**, **USB Mode → Hardware CDC and JTAG**, **Upload Mode → UART0 / Hardware CDC**.
2. Chọn cổng USB của B24M, ví dụ **COM25**, rồi nạp sketch. Đây là firmware riêng, nên thao tác Upload sẽ thay firmware test I/O nếu bo đang chạy firmware đó.
3. Mở **Serial Monitor** ở **115200 baud**. Quét thẻ trên đầu đọc. B24M sẽ in một dòng cho mỗi khung hợp lệ nhận được. Mỗi lần khởi động, sketch gửi một dòng báo đang lắng nghe qua USB-C.

## Khung dữ liệu RFID

| Byte | Nội dung |
| --- | --- |
| 0 | Bắt đầu `0xAA` |
| 1–2 | Loại thẻ theo thứ tự byte cao trước, từ `0x0000` đến `0x03FF` |
| 3–7 | Số thẻ theo thứ tự byte cao trước, từ `0x0000000000` đến `0x3FFFFFFFFF` |
| 8 | 8 bit thấp của tổng các byte 0–7 |
| 9 | Kết thúc `0xDD` |

Với khung mẫu `AA 00 01 00 00 00 00 02 AD DD`, Serial Monitor hiển thị:

```text
RFID TYPE=0x0001 CARD=0x0000000002 DEC=2
```

Chương trình ghép các byte đến rời rạc và xử lý các khung nối tiếp. Khi gặp khung sai đuôi, sai checksum hoặc vượt dải giá trị, chương trình bỏ khung đó và tìm lại đầu khung.
