# QuangDev Call Manager

Ứng dụng Android nội bộ quản lý cuộc gọi nhân viên — v0.6.

## Tính năng

- Hồ sơ nhân viên (mã, phòng ban), gán máy cho nhân viên, báo cáo theo nhân viên.
- Theo dõi cuộc gọi: điện thoại thường, Zalo, Tammi (Viettel), Messenger, Telegram, Viber, WhatsApp.
- Ghi âm cuộc gọi thoại tự động, thông báo nổi 🔴 + tiếng bip nhắc (chỉnh khoảng cách), không ghi lén.
- Ghi hình cuộc gọi video khi bấm nút (MediaProjection, đồng ý Android mỗi phiên), nút dừng nổi.
- Quản lý bản ghi: tìm kiếm không dấu, lọc, nghe/xem lại, ghi chú, thẻ khách hàng, đánh dấu quan trọng.
- Google Drive: OAuth PKCE phạm vi `drive.file`, tự tải khi có Wi-Fi, thư mục theo nhân viên/tháng,
  giữ bản trên máy 30 ngày sau khi tải (chỉnh được), trạng thái + thử lại.
- Báo cáo ngày/tuần/tháng, biểu đồ, xuất CSV/Excel.
- AI chuyển giọng nói thành văn bản + tóm tắt (Gemini key riêng mã hoá AndroidKeyStore,
  hoặc máy chủ AI trung gian QuangDev), model mặc định `gemini-3.8-flash`.
- Khóa PIN (băm + muối), tự khóa khi rời app. Hướng dẫn chi tiết tích hợp trong app.

## Giới hạn thật

Android chặn ứng dụng thường ghi trực tiếp đường tiếng cuộc gọi; app ghi qua micro
(VOICE_COMMUNICATION) nên tiếng khách rõ nhất khi bật loa ngoài, phụ thuộc hãng máy.
Ứng dụng VoIP không mở API ghi âm; app nhận biết cuộc gọi qua thông báo.
Ghi hình cần đồng ý MediaProjection mỗi phiên. Xem `docs/Huong-dan-su-dung-QuangDevCallManager.md`.

## Cấu hình Google Drive

Cần OAuth Client ID loại Android do chủ tài khoản tự tạo trong Google Cloud
(package `com.quangdev.callmanager`, SHA-1 hiện trong app mục Drive & AI).
App không nhúng credential/PIN/key nào; mọi bí mật do người dùng nhập trong app và lưu mã hoá/băm trên máy.

## Build

```bash
./build-manual.sh   # aapt2 + kotlinc + d8 + apksigner, toolchain quangdev-kids-apk-build
```

APK ký debug dùng nội bộ; trước khi phát hành rộng cần keystore chính thức riêng.
Package `com.quangdev.callmanager`, minSdk 26, targetSdk 34.

## v0.6 — Kiểm tra & tối ưu toàn diện (2026-12-28)

- Pin/hiệu năng: cache bản ghi trong bộ nhớ (không parse JSON toàn bộ mỗi lần),
  việc nền khi mở app có giãn cách, ghi âm thoại 16 kHz, tắt ReplayGain của LAME,
  ghi hình video 720p/24fps/1,8 Mbps, heartbeat/tải máy chủ chỉ khi Wi-Fi.
- Dung lượng: MP3 thêm mức 32 kbps tiết kiệm, dọn cả MP4+MP3 quá hạn giữ,
  thùng rác tự xoá hẳn sau 30 ngày, xoá file mã hoá tạm mồ côi.
- Tin cậy ghi âm: chỉ dừng khi đúng thông báo cuộc gọi bị gỡ, chống trùng thông báo,
  bổ sung số/tên từ nhật ký hệ thống, sửa rò rỉ TelephonyCallback, nhắc mở app sau khởi động máy.
- Drive/máy chủ: timeout mạng, chống tải trùng theo mã bản ghi, cache thư mục Drive,
  hàng đợi backoff, mã hoá theo dòng chảy, gửi file theo chunk.
- Bảo mật: PIN PBKDF2 120k + khoá tạm khi nhập sai, phiên quản trị hết hạn tự dọn,
  máy chủ bắt POST+CSRF, giới hạn dò mã kết nối, không tin X-Forwarded-For mặc định,
  quyền file dữ liệu 0600/0700.
