# VeloTrans — Dịch Màn Hình Thời Gian Thực Siêu Nhanh cho Android

**VeloTrans** là ứng dụng dịch màn hình trực tiếp không độ trễ cho Android (8.0–15), thiết kế tối giản theo phong cách Smart-Home Bento, hỗ trợ **240+ ngôn ngữ tương đương Google Dịch** (59 gói dịch 100% offline ML Kit + 180+ ngôn ngữ mở rộng gom lô siêu tốc) và **cập nhật trực tiếp trong ứng dụng qua GitHub Releases**.

## Tính năng nổi bật

- **Dịch thời gian thực không độ trễ & không cản trở thao tác**: Đọc trực tiếp văn bản qua `AccessibilityService` kết hợp lớp phủ xuyên chạm (`FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE`) và bộ nhớ đệm RAM LRU 10.000 mục (`< 1ms`).
- **Ghi đè trùng màu nền & đồng bộ cỡ chữ gốc**: Lấy mẫu điểm ảnh viền trực tiếp qua `MediaProjection` để khớp chính xác màu nền & màu chữ gốc, kèm vòng xoay điều chỉnh tỷ lệ cỡ chữ `80% – 120%`.
- **Hỗ trợ 240+ ngôn ngữ tương đương Google Dịch**:
  - 59 ngôn ngữ chạy 100% offline bằng Google ML Kit On-Device.
  - 180+ ngôn ngữ mở rộng (Khmer, Lào, Myanmar, Trung Phồn thể, Quảng Đông, Mông Cổ, Kazakhstan, Serbia, Nepal, Sinhala...) dịch gom lô siêu tốc.
  - Mặc định **Tự động nhận biết đầu vào**; **ngôn ngữ đầu ra** mặc định theo ngôn ngữ thiết bị khi mới cài và luôn giữ cố định trừ khi bạn chủ động thay đổi.
- **Tự động dịch theo từng App**: Chỉ kích hoạt trên các ứng dụng bạn chọn, áp dụng đúng cấu hình ngôn ngữ riêng của từng App đặt trong bánh răng cài đặt.
- **Bảo mật tuyệt đối trên App Ngân hàng**: Tự động nhận diện và từ chối/ngừng dịch lập tức trên hơn 100 ứng dụng ngân hàng, ví điện tử, VNeID, OTP, trình quản lý mật khẩu và màn hình nhập mã PIN/sinh trắc học.
- **Điều khiển nhanh ngay trên thanh Notification**: Vuốt xuống để Bật/Tắt dịch, đổi cặp ngôn ngữ `Đầu vào → Đầu ra`, tích chọn **Dịch ngược song song (`↔`)** (tự động bật trên app nhắn tin, cho phép bật/tắt thủ công) và mở thẳng Bánh răng cài đặt.
- **Giữ nguyên từ ngữ chuyên ngành**: Bảo toàn thuật ngữ IT, AI, kỹ thuật, tài chính, y khoa và hỗ trợ thêm danh sách từ riêng.
- **Bỏ qua mục "Cài đặt" của các App**: Tự động giữ nguyên ngôn ngữ gốc khi bạn mở màn hình Settings của ứng dụng khác.
- **Cập nhật trực tiếp trong ứng dụng (In-App Self-Update)**: Tự động kiểm tra bản mới từ GitHub Releases, tải file APK có thanh tiến trình và cài đặt trực tiếp không mất dữ liệu.

## Cách phát hành bản cập nhật mới cho người dùng (Auto In-App Update)

1. Tăng `versionCode` và `versionName` trong `app/build.gradle.kts` (ví dụ `1.0.1`).
2. Commit và đẩy tag mới lên GitHub:
   ```bash
   git add app/build.gradle.kts
   git commit -m "Release v1.0.1"
   git tag v1.0.1
   git push origin main --tags
   ```
3. GitHub Actions (`.github/workflows/release-apk.yml`) sẽ tự động chạy unit test, build & ký số Release APK bằng cùng chứng chỉ khóa và xuất bản GitHub Release mới.
4. Tất cả thiết bị đang cài VeloTrans sẽ tự động hiện thông báo **Có bản cập nhật mới** và cài đặt trực tiếp chỉ với 1 chạm.
