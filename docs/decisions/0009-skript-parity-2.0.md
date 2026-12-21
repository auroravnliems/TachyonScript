# 0009. Lấp khoảng thiếu so với Skript 2.17.2 trong bản 2.0.0-BETA

Trạng thái: xong ngày 22/12/2026.

## Yêu cầu

Người dùng muốn làm hết 4 nhóm còn thiếu cùng API mới của Minecraft 26.4 rồi mới nâng
phiên bản, một lần, thành `2.0.0-BETA`. Trong lúc làm, repo vẫn ghi 1.1.0.

## Quyết định

- Build với Paper API 26.3 để một JAR chạy trên Paper/Folia 26.3 và Paper 26.4.x.
  API chỉ có ở 26.4 gọi qua `lib/Modern`, server cũ hơn nhận lỗi ghi rõ phiên bản cần có.
- Bảng hằng số lấy từ nguồn 26.4.1 để `tys check` ngoài server biết tên mới. Trên server,
  bảng vẫn được thay bằng registry thật.
- Khai báo mới nằm trong các tệp spec 14 trở đi, mỗi tệp một area. Code dài nằm trong
  `platform/paper/lib`.
- WorldGuard, GriefPrevention và Residence đi qua `integration/regions`, nạp khi plugin bật.
- Gợi ý Tab dùng `@suggest(tham_số, biểu_thức)`. Language level giữ 2, vì số này chỉ tăng khi
  script cũ không chạy được nữa.
- Không thêm `wait`. `after 5 seconds { }` giữ vai trò đó.

## Cách khác đã cân nhắc

- Build trên 26.4: bỏ mất Folia và server 26.3, trong khi Paper 26.4 còn ALPHA.
- Phát hành từng nhóm thành 1.2, 1.3: người dùng đã chọn một bản lớn.

## Danh sách việc

- [x] Nhóm 1: gợi ý Tab, vùng, âm thanh riêng, resource pack, hạt có dữ liệu, đầu, sách,
      thuốc, cờ, độ hiếm, xếp chồng, tag, nguồn sát thương, đẩy lùi, dây dắt, border,
      người xem chat, lý do thoát, lý do đóng rương, kiểu thao tác rương
- [x] Nhóm 2: các event còn thiếu
- [x] Nhóm 3: kiểu mob, block entity
- [x] Nhóm 4: băm, cấm IP, chuyển server, loot table, dữ liệu offline, median, product, `/tys eval`
- [x] 26.4: hằng số, danh sách mod, máy hát, event giao dịch, loot table
- [x] Test, chạy thật trên Paper 26.3, Folia 26.3, Paper 26.4.1
- [x] Phiên bản, changelog, docs, wiki, HANDOFF

Nghiệm thu bằng bộ 172 script dò của phiên so sánh, đặt lại ở `tools/skript-parity/`.
