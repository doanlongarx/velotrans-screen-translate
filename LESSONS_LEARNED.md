# LESSONS LEARNED — VeloTrans (Translate Screen Android)

> Bản hoàn chỉnh mới nhất: **`v1.0.3`** · Repo: `doanlongarx/velotrans-screen-translate`

## Kinh nghiệm kỹ thuật quan trọng (Tránh gặp lại lỗi cũ)

1. **Tự động giữ & khôi phục Trợ năng trên Huawei HarmonyOS / P60 Pro (`v1.0.3`)**:
   - Huawei HarmonyOS 4.2 (`MNA-AL00`, Android 12 / SDK 31) xóa app sideload khỏi `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` sau mỗi lần cập nhật APK.
   - Giải pháp triệt để (`AccessibilityAutoRestore.kt` + `AccessibilityAutoRestoreReceiver.kt`):
     - Khai báo `WRITE_SECURE_SETTINGS` + `RECEIVE_BOOT_COMPLETED` trong `AndroidManifest.xml`, cấp 1 lần duy nhất qua ADB (`adb shell pm grant com.velotrans.screentranslate android.permission.WRITE_SECURE_SETTINGS`) — quyền này **tự động giữ nguyên qua mọi bản cập nhật đè về sau và sau khi khởi động lại máy**.
     - Tự khôi phục qua 2 lớp: (1) `AccessibilityAutoRestoreReceiver` (`MY_PACKAGE_REPLACED` / `BOOT_COMPLETED` dùng `goAsync()` + kiểm tra 3 nhịp 400ms/1800ms/4200ms chống HarmonyOS xóa trễ), và (2) phát hiện `PackageInfo.lastUpdateTime` / `longVersionCode` thay đổi trong `VeloTransApp.onCreate()` & `MainActivity.onResume()` (đề phòng Huawei App Launch chặn broadcast nền `shouldPreventSendBroadcast`).
     - Luôn giữ nguyên các dịch vụ Trợ năng khác trong `ENABLED_ACCESSIBILITY_SERVICES` (như DUO, SteadyKey VN) khi ghi lại.
     - Trên Huawei P60 Pro, nếu muốn tự bật lại hoàn toàn chạy nền ngay cả khi không mở app sau khi cài, đặt **Pin → Khởi chạy ứng dụng → VeloTrans → Quản lý thủ công** (bật Tự khởi chạy + Chạy ngầm).
2. **Độ tin cậy khi dịch màn hình thời gian thực (`v1.0.1`)**:
   - Luôn có nút **1 chạm bật dịch ngay cho ứng dụng đang mở** (active app) để không phải vào cài đặt tìm gói thủ công.
   - Overlay hiển thị chữ dịch bắt buộc đặt `FLAG_NOT_TOUCHABLE | FLAG_NOT_FOCUSABLE` để không bao giờ cản thao tác chạm/cuộn của người dùng.
2. **An toàn tuyệt đối trên ứng dụng Ngân hàng / OTP / PIN**:
   - Luôn duy trì danh sách chặn (`banking guard`) ngừng dịch ngay lập tức khi phát hiện app ngân hàng, ví điện tử, VNeID, màn hình nhập OTP/PIN/mật khẩu và bỏ qua màn hình Settings của các app khác.
3. **Hiệu năng & Bộ nhớ đệm**:
   - Dùng bộ đệm RAM LRU 10.000 mục (`< 1ms`) kết hợp 59 gói ML Kit offline + dịch gom lô cho 180+ ngôn ngữ mở rộng.
4. **Git & Ký số cập nhật OTA**:
   - Luôn ignore thư mục cache `.kotlin/` (`commit 77b83ef`), `local.properties`, `*.jks`, `keystore`, `signing.properties`.
   - Phát hành bản mới qua GitHub Actions tag `v*` để giữ cùng 1 chứng chỉ ký số giúp cập nhật OTA trong app không mất dữ liệu.
