# LESSONS LEARNED — VeloTrans (Translate Screen Android)

> Bản hoàn chỉnh mới nhất: **`v1.0.1` (`b34d396`)** · Repo: `doanlongarx/velotrans-screen-translate`

## Kinh nghiệm kỹ thuật quan trọng (Tránh gặp lại lỗi cũ)

1. **Độ tin cậy khi dịch màn hình thời gian thực (`v1.0.1`)**:
   - Luôn có nút **1 chạm bật dịch ngay cho ứng dụng đang mở** (active app) để không phải vào cài đặt tìm gói thủ công.
   - Overlay hiển thị chữ dịch bắt buộc đặt `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` để không bao giờ cản thao tác chạm/cuộn của người dùng.
2. **An toàn tuyệt đối trên ứng dụng Ngân hàng / OTP / PIN**:
   - Luôn duy trì danh sách chặn (`banking guard`) ngừng dịch ngay lập tức khi phát hiện app ngân hàng, ví điện tử, VNeID, màn hình nhập OTP/PIN/mật khẩu và bỏ qua màn hình Settings của các app khác.
3. **Hiệu năng & Bộ nhớ đệm**:
   - Dùng bộ đệm RAM LRU 10.000 mục (`< 1ms`) kết hợp 59 gói ML Kit offline + dịch gom lô cho 180+ ngôn ngữ mở rộng.
4. **Git & Ký số cập nhật OTA**:
   - Luôn ignore thư mục cache `.kotlin/` (`commit 77b83ef`), `local.properties`, `*.jks`, `keystore`, `signing.properties`.
   - Phát hành bản mới qua GitHub Actions tag `v*` để giữ cùng 1 chứng chỉ ký số giúp cập nhật OTA trong app không mất dữ liệu.
