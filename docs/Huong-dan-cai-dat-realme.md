# Hướng dẫn cài QuangDev Call Manager trên realme (realme 12 / Note 12)

Bản v0.1.1 đã đóng gói lại ký đủ v1+v2+v3 để tương thích tối đa. Nếu máy vẫn báo
"Ứng dụng chưa được cài đặt", làm đúng thứ tự sau:

## 1. Tải file đúng cách
- Tải `QuangDevCallManager-v0.1.1.apk` từ GitHub Release bằng trình duyệt Chrome,
  **không cài trực tiếp từ Zalo/Messenger** (file qua Zalo hay bị đổi tên/thiếu dữ liệu).
- Mở ứng dụng **Files / Quản lý tệp** → thư mục **Download** → bấm file APK để cài.

## 2. Cho phép cài từ nguồn này
- Khi máy hỏi, chọn **Cài đặt** → bật **Cho phép từ nguồn này** cho Files (hoặc Chrome)
  → quay lại bấm **Cài đặt**.
- Nếu không thấy hộp hỏi: Cài đặt → Bảo mật → Cài đặt ứng dụng không rõ nguồn gốc →
  chọn Files/Chrome → bật cho phép.

## 3. Gỡ bản cũ khác chữ ký (nếu đã từng cài thử)
- Cài đặt → Ứng dụng → Quản lý ứng dụng → tìm **QuangDev Call Manager** → **Gỡ cài đặt**.
- Sau đó cài lại file v0.1.1. (Cài đè bản khác chữ ký sẽ báo "chưa được cài đặt".)

## 4. Nếu bị Play Protect / quét bảo mật chặn
- Khi hiện cảnh báo, chọn **Vẫn cài đặt / Chi tiết → Cài đặt** nếu có.
- Nếu bị chặn hẳn: mở CH Play → ảnh đại diện → Play Protect → biểu tượng bánh răng →
  tắt tạm **Quét ứng dụng bằng Play Protect**, cài xong bật lại ngay.

## 5. Kiểm tra khác
- Máy cần Android 8.0 trở lên (realme 12 chạy Android 14, đủ điều kiện).
- Bộ nhớ trống ít nhất 100 MB; khởi động lại máy rồi cài lại nếu vẫn lỗi.
- Kiểm tra dung lượng file APK tải về khớp với số ghi trên trang Release;
  nếu nhỏ hơn là tải chưa xong, xoá và tải lại bằng Wi-Fi.

Cài xong mở app, đặt PIN quản trị lần đầu, cấp quyền theo hướng dẫn tích hợp trong app.

## Cập nhật v0.1.1 sửa lỗi mở app tự thoát
- Cài đè trực tiếp file v0.1.1 lên bản v0.1 (cùng chữ ký, versionCode cao hơn), dữ liệu giữ nguyên.
- Nếu cài đè vẫn lỗi: gỡ app cũ rồi cài v0.1.1, đặt lại PIN và cấp quyền lại.
- Mở app lần đầu: đặt/nhập PIN → bấm **Cấp quyền cơ bản** → cho phép Micro/Điện thoại/Nhật ký/Thông báo.
  Dịch vụ ghi âm chỉ chạy sau khi có quyền Micro (bản cũ tự chạy trước khi có quyền nên bị Android 14/realme UI đóng app).
- Nếu app vẫn gặp lỗi, app sẽ hiện màn hình báo lỗi + nút **Chia sẻ nhật ký lỗi** thay vì thoát im lặng.
