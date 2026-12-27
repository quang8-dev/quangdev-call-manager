# QuangDev Call Server v0.5 — Hướng dẫn triển khai

Máy chủ quản lý tập trung cho **QuangDev Call Manager** (app Android ghi âm cuộc gọi nhân viên).
Một file chạy duy nhất, không cần cài thêm phần mềm hay cơ sở dữ liệu:

- `QuangDevCallServer.exe` — Windows
- `QuangDevCallServer-linux` — Linux / VPS

Dữ liệu nằm cạnh chương trình trong thư mục `data/`:

```
data/
  db.json            (máy/nhân viên, siêu dữ liệu bản ghi, nhật ký — mật khẩu/token chỉ lưu bản băm)
  files/NV01/2026-12/<id>.mp3     (MP3 theo mã nhân viên / tháng)
  files/NV01/2026-12/<id>.mp3.enc (bản ghi đã mã hoá AES-GCM phía app, nếu bật)
```

> ⚠️ **Sao lưu thư mục `data/` là sao lưu toàn bộ hệ thống.** Mất `data/` là mất bản ghi.

---

## 1. Chạy thử trên máy này (localhost)

1. Giải nén gói `QuangDevCallServer-v0.5.zip` vào một thư mục, ví dụ `D:\QuangDevCallServer\`.
2. Nhấn đúp `QuangDevCallServer.exe` (Windows) hoặc chạy `./QuangDevCallServer-linux` (Linux).
   Cửa sổ đen hiện dòng `nghe tại http://127.0.0.1:8765` — **đừng đóng cửa sổ này** khi đang dùng.
3. Mở trình duyệt vào <http://127.0.0.1:8765> → lần đầu máy chủ yêu cầu **đặt mật khẩu quản trị**
   (≥ 8 ký tự). Không có mật khẩu mặc định; máy chủ chỉ lưu bản băm có muối, quên là không khôi phục được.
4. Vào **Máy / Nhân viên → Tạo mã kết nối** cho từng nhân viên (mã hiện một lần, hết hạn 7 ngày).
   Nhân viên nhập địa chỉ máy chủ + mã này trong app để đăng ký máy.

Mặc định máy chủ **chỉ nghe localhost** (chỉ máy này vào được) cho an toàn. Muốn điện thoại
nhân viên kết nối được, làm tiếp mục 2 (LAN) hoặc mục 3 (VPS + HTTPS).

## 2. Chạy trong mạng LAN công ty (Wi-Fi nội bộ)

1. Chọn một máy tính làm máy chủ, đặt **IP tĩnh** cho nó (ví dụ `192.168.1.50`) trong modem/router,
   hoặc đặt IP tĩnh trong Windows (Cài đặt → Mạng → IPv4).
2. Chạy máy chủ nghe mọi địa chỉ mạng:

   ```bat
   QuangDevCallServer.exe -addr 0.0.0.0:8765
   ```

   Linux: `./QuangDevCallServer-linux -addr 0.0.0.0:8765`
3. Mở tường lửa cho cổng 8765:
   - Windows: lần đầu chạy, Windows hỏi quyền mạng → chọn **Cho phép** (mạng riêng/private).
     Nếu đã bấm chặn: Windows Defender Firewall → Cho phép ứng dụng → tick `QuangDevCallServer.exe`.
   - Linux: `sudo ufw allow 8765/tcp` (nếu dùng ufw).
4. Trên điện thoại nhân viên (cùng Wi-Fi), địa chỉ máy chủ nhập trong app là `http://192.168.1.50:8765`.
   Quản trị mở cùng địa chỉ đó trên trình duyệt.
5. Chạy tự động khi mở máy (Windows): tạo shortcut của file .exe với tham số `-addr 0.0.0.0:8765`,
   đặt shortcut vào thư mục Startup (nhấn `Win+R`, gõ `shell:startup`).

> Lưu ý LAN: dữ liệu đi qua Wi-Fi không mã hoá (HTTP). Chỉ dùng trong mạng nội bộ tin cậy.
> Nhân viên ở ngoài công ty / dùng 4G → dùng VPS + HTTPS ở mục 3. **Tuyệt đối không mở cổng
> (port-forward) HTTP thẳng ra Internet.**

## 3. Chạy trên VPS + HTTPS (nhân viên ở mọi nơi) — khuyến nghị khi ra ngoài LAN

1. Thuê VPS Linux rẻ (1 CPU/1 GB RAM là đủ cho đội nhỏ), trỏ tên miền phụ về VPS,
   ví dụ `call.congty.vn` → IP VPS (bản ghi DNS loại A).
2. Chép `QuangDevCallServer-linux` lên VPS, tạo dịch vụ systemd để tự chạy lại:

   ```ini
   # /etc/systemd/system/quangdev-call.service
   [Unit]
   Description=QuangDev Call Server
   After=network.target
   [Service]
   WorkingDirectory=/opt/quangdev-call
   ExecStart=/opt/quangdev-call/QuangDevCallServer-linux -addr 127.0.0.1:8765 -data /opt/quangdev-call/data
   Restart=always
   [Install]
   WantedBy=multi-user.target
   ```

   ```bash
   sudo mkdir -p /opt/quangdev-call && sudo cp QuangDevCallServer-linux /opt/quangdev-call/
   sudo systemctl daemon-reload && sudo systemctl enable --now quangdev-call
   ```
3. Cài **Caddy** làm reverse proxy HTTPS tự động (chứng chỉ Let's Encrypt miễn phí):
   file `/etc/caddy/Caddyfile` chỉ cần:

   ```
   call.congty.vn {
       reverse_proxy 127.0.0.1:8765
       request_body {
           max_size 210MB
       }
   }
   ```

   `sudo systemctl reload caddy` là xong. (Dùng Nginx cũng được: `proxy_pass http://127.0.0.1:8765;`
   kèm `client_max_body_size 210m;` và chứng chỉ Certbot.)
4. Tường lửa VPS chỉ mở 80/443 (và SSH). **Không mở 8765 ra Internet** — máy chủ chỉ nghe
   localhost, Caddy/Nginx là cửa duy nhất.
5. Địa chỉ nhập trong app và trình duyệt: `https://call.congty.vn`.

## 4. Dùng trang quản trị

| Mục | Việc làm |
|---|---|
| Tổng quan | Máy online/tổng số, bản ghi hôm nay, tổng thời lượng/dung lượng, trạng thái từng nhân viên |
| Máy / Nhân viên | Tạo mã kết nối từng máy, xem lần cuối online, phiên bản app, dung lượng trống, **thu hồi** máy |
| Bản ghi | Lọc theo nhân viên/ứng dụng/ngày/từ khoá, **nghe MP3 trực tiếp** (tua được), tải file, xoá |
| Báo cáo KPI | Theo nhân viên: hôm nay/7 ngày/tháng/tổng, thời lượng, trung bình/cuộc, theo ứng dụng |
| Nhật ký | Đăng nhập, tạo mã, đăng ký máy, tải lên, thu hồi, sao lưu… (300 mục gần nhất) |
| Cài đặt & Sao lưu | Đổi mật khẩu, sao lưu sang thư mục/ổ mạng, xuất file .zip |

Bản ghi có nhãn **🔒 Đã mã hoá AES-GCM** là file app đã mã hoá trước khi tải: máy chủ lưu nguyên
trạng, **không nghe trực tiếp trên web được**, chỉ tải file `.mp3.enc` về giải mã phía app.

## 5. Sao lưu

- **Thủ công:** Cài đặt & Sao lưu → nhập thư mục đích → *Sao lưu ngay*. Đường dẫn có thể là
  thư mục chia sẻ mạng Windows dạng `\\MAYCHU\backup\quangdev` (máy chạy server phải có quyền ghi),
  ổ đĩa `D:\SaoLuu`, hoặc thư mục đã mount trên Linux `/mnt/backup/quangdev`.
  Mỗi lần tạo thư mục `quangdev-call-backup-YYYYMMDD-HHMMSS` chứa `db.json` + toàn bộ MP3.
- **Tải .zip:** nút *Xuất sao lưu .zip* tải toàn bộ dữ liệu về máy đang mở trình duyệt.
- **Khôi phục:** tắt máy chủ, chép đè thư mục sao lưu vào `data/`, chạy lại.
- Nên sao lưu định kỳ (Task Scheduler trên Windows / cron trên Linux chép thư mục `data/`).

## 6. Bảo mật — đọc kỹ

- Không có mật khẩu/token nào trong mã nguồn hay gói cài. Mật khẩu quản trị đặt lần đầu,
  lưu băm PBKDF2 + muối; mã kết nối và token máy chỉ lưu bản băm SHA-256.
- Đăng nhập sai 5 lần → khoá 15 phút theo IP. Phiên đăng nhập 12 giờ, cookie HttpOnly.
- Mỗi máy nhân viên có **token riêng**, thu hồi được ngay ở mục Máy / Nhân viên
  (máy bị thu hồi không heartbeat/tải lên được nữa; muốn dùng lại phải tạo mã kết nối mới).
- Mã kết nối dùng **một lần**, hết hạn 7 ngày, chỉ hiện một lần khi tạo.
- File tải lên bị giới hạn dung lượng (mặc định 200 MB/file, chỉnh bằng `-max-upload-mb`)
  và kiểm tra header MP3 thật (trừ file mã hoá đã khai báo).
- Ngoài LAN bắt buộc HTTPS (mục 3). Không port-forward HTTP ra Internet.
- Chỉ cấp trang quản trị cho người có trách nhiệm: bản ghi cuộc gọi là dữ liệu nhạy cảm của
  nhân viên/khách hàng; thông báo rõ cho nhân viên việc ghi âm và lưu tập trung theo quy định nội bộ.

## 7. Tham số dòng lệnh

```
-addr 127.0.0.1:8765     địa chỉ nghe (LAN: 0.0.0.0:8765)
-data data               thư mục dữ liệu
-max-upload-mb 200       giới hạn dung lượng một file tải lên
```

## 8. API cho app Android (tóm tắt — chi tiết trong báo cáo bàn giao)

Base: địa chỉ máy chủ, ví dụ `https://call.congty.vn`. Mọi phản hồi JSON có `ok`.

1. `GET /api/v1/health` → `{ok, version, serverTime}` (kiểm tra địa chỉ đúng).
2. `POST /api/v1/enroll` `{pairCode, deviceName, model, appVersion}`
   → `{deviceId, token, employeeCode, employeeName, department}`. Lưu `token` mã hoá trên máy.
3. Các API sau gửi header `Authorization: Bearer <token>`:
   - `POST /api/v1/heartbeat` `{appVersion, model, deviceName, storageFreeBytes, storageTotalBytes, batteryPercent}`
   - `GET /api/v1/me`
   - `POST /api/v1/records` multipart: trường `metadata` (JSON) + trường `file` (MP3).
     `metadata.clientRecordId` bắt buộc — gửi lại cùng ID không tạo bản trùng.
     Mã hoá trước khi tải: `metadata.encrypted=true, metadata.encAlg="AES-GCM"`, file là dữ liệu đã mã hoá.
   - `GET /api/v1/sync?since=<epochMs>` → danh sách bản ghi máy này đã lên máy chủ.
4. Token bị thu hồi/sai → HTTP 401, app cần báo nhân viên xin mã kết nối mới.

## 9. Giới hạn đã biết (v0.5)

- Dữ liệu JSON một file: phù hợp đội nhỏ/vừa (hàng nghìn–chục nghìn bản ghi). Đội rất lớn nên
  nâng cấp SQLite/PostgreSQL ở bản sau.
- Chưa có tài khoản quản trị phụ/phân quyền nhiều cấp; một mật khẩu quản trị duy nhất.
- File mã hoá AES-GCM máy chủ không giải mã/nghe được (đúng thiết kế); quản lý khoá giải mã phía app.
- Chưa tự sao lưu theo lịch trong chương trình (dùng Task Scheduler/cron chép `data/`).
- Chưa kiểm chứng trên VPS/Windows thật của công ty; hãy chạy thử mục 1–2 trước khi triển khai toàn đội.
