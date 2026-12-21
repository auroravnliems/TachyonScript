# So với Skript

`parity.tys` viết lại bằng TachyonScript 150 việc Skript 2.17.2 làm được, mỗi việc một hàm hoặc một
handler. Test `DocumentationExamplesTest` biên dịch tệp này, nên hàm nào đổi tên hay mất đi thì
build báo ngay.

Các thứ có trong bộ dò ban đầu mà bản 2.0 chủ ý không làm:

- `wait`: một handler không dừng giữa chừng, dùng `after 5 seconds { }`.
- `do … while`, nhãn cho `break`, `enum`, khối `test`, `at 18:00 in world`: đây là cú pháp ngôn ngữ
  mới, không phải chức năng Minecraft còn thiếu.
- Gọi hàm theo tên dạng chuỗi, tự khai báo event, bắt event bằng tên lớp Java: trình biên dịch không
  kiểm tra kiểu được. Addon Java khai báo event mới cho script.
- Kho đồ của người chơi đang offline và cửa sổ dialog: Paper chưa có API ổn định cho kho đồ offline,
  còn dialog cần một bộ kiểu riêng.
