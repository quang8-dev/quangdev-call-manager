package com.quangdev.callmanager

data class GuideSection(val title: String, val body: String)

object Guide {
    val sections = listOf(
        GuideSection("1. Giới thiệu & nguyên tắc ghi âm", """
QuangDev Call Manager giúp doanh nghiệp quản lý cuộc gọi của nhân viên trên điện thoại Android: ghi âm cuộc gọi thoại tự động, ghi hình cuộc gọi video khi bấm nút, lưu danh sách, báo cáo theo nhân viên và tự tải bản ghi lên Google Drive khi có Wi-Fi.

NGUYÊN TẮC BẮT BUỘC:
• App KHÔNG ghi lén. Khi đang ghi âm luôn có thông báo nổi "🔴 Đang ghi âm" và tiếng bip nhắc lúc bắt đầu + định kỳ (chỉnh trong Tổng quan).
• Chỉ dùng trên máy của công ty/nhân viên đã được thông báo và đồng ý. Nên thông báo cho khách hàng cuộc gọi được ghi âm để chăm sóc/chất lượng dịch vụ, đúng quy định pháp luật và chính sách công ty.
• Cuộc gọi video chỉ ghi khi người dùng bấm nút ghi và đồng ý hộp thoại Android mỗi phiên.
""".trimIndent()),
        GuideSection("2. Cài đặt & đặt PIN lần đầu", """
1) Cài file QuangDevCallManager-v0.1.apk (cho phép cài ứng dụng không rõ nguồn gốc nếu Android hỏi).
2) Mở app lần đầu: đặt mã PIN quản trị 4–8 số, nhập lại để xác nhận. PIN lưu dạng băm kèm muối trên máy, không ai đọc ngược được.
3) Mỗi lần rời app, app tự khóa; mở lại phải nhập PIN. Đổi PIN trong mục Tổng quan → Đổi PIN.
4) Quên PIN: không có cách khôi phục (để bảo vệ bản ghi). Quản trị phải xóa dữ liệu app trong Cài đặt Android và cài đặt lại từ đầu; bản ghi đã tải lên Drive vẫn còn trên Drive.
""".trimIndent()),
        GuideSection("3. Cấp quyền từng bước (quan trọng nhất)", """
Vào Tổng quan → Cấp quyền, bấm từng mục:
• Micro: bắt buộc để ghi âm.
• Điện thoại + Nhật ký cuộc gọi: nhận biết cuộc gọi thường bắt đầu/kết thúc, lấy số và đồng bộ báo cáo.
• Thông báo: hiện thông báo đang ghi âm.
• Đọc thông báo (Notification access): nhận biết cuộc gọi Zalo/Tammi/Messenger/Telegram/Viber/WhatsApp qua thông báo cuộc gọi của ứng dụng đó. Bấm mở cài đặt hệ thống, bật cho QuangDev Call Manager.
• Hiển thị trên ứng dụng khác: hiện nút ⏹ Dừng ghi hình nổi khi ghi video.
• Tối ưu pin: chọn "Không tối ưu/Không hạn chế" cho app để Android không tắt dịch vụ theo dõi. Máy Xiaomi/Oppo/Vivo/Samsung thường cần thêm: Cài đặt → Ứng dụng → QuangDev Call Manager → Tự khởi động BẬT, pin Không hạn chế.

Thiếu quyền nào, tính năng tương ứng sẽ không chạy và app ghi rõ trong mục Cấp quyền.
""".trimIndent()),
        GuideSection("4. Nhân viên & gán máy", """
Mục Nhân viên → Thêm nhân viên: mã nhân viên, họ tên, phòng ban, số điện thoại.
• Chọn "Máy này của nhân viên" để mọi bản ghi trên máy tự gắn đúng người.
• Quản trị sửa/xóa nhân viên; bản ghi cũ vẫn giữ tên nhân viên tại thời điểm ghi.
• Báo cáo lọc theo từng nhân viên.
Mỗi điện thoại cài một bản app và gán một nhân viên; báo cáo tổng hợp nhiều máy bằng cách xuất CSV/Excel từng máy hoặc xem thư mục Drive theo nhân viên.
""".trimIndent()),
        GuideSection("5. Ghi âm cuộc gọi thoại tự động", """
Bật trong Tổng quan:
• Ghi âm tự động cuộc gọi điện thoại thường.
• Ghi âm tự động cuộc gọi ứng dụng (Zalo/Tammi/Messenger/Telegram/Viber/WhatsApp) — nhận biết qua thông báo cuộc gọi.
• Tiếng bip nhắc: bật/tắt, khoảng cách bip (giây, 0 = chỉ bip lúc bắt đầu).

Khi cuộc gọi bắt đầu, app ghi âm, hiện thông báo 🔴 và phát bip. Kết thúc cuộc gọi, bản ghi tự lưu vào mục Bản ghi và xếp hàng tải Drive.
Nút "Ghi âm thử ngay" để kiểm tra micro trước khi giao máy cho nhân viên.
""".trimIndent()),
        GuideSection("6. Ghi hình cuộc gọi video", """
Cuộc gọi video KHÔNG tự ghi. Khi đang gọi video Zalo/Messenger/Telegram/Viber/WhatsApp/Tammi:
1) Mở app (hoặc bấm thông báo theo dõi) → Tổng quan → 🎥 Ghi hình cuộc gọi video.
2) Chọn ứng dụng đang gọi, nhập tên khách nếu muốn.
3) Android hiện hộp thoại đồng ý ghi màn hình → bấm Bắt đầu ngay.
4) Quay lại cuộc gọi; nút ⏹ Dừng ghi hình nổi (nếu đã cấp quyền hiển thị trên ứng dụng khác) hoặc mở app bấm Dừng, hoặc kéo thanh thông báo bấm Dừng ghi hình.
File video MP4 gồm cả hình và tiếng micro, lưu vào Bản ghi và tải Drive như bản ghi âm.
Lưu ý: tiếng đầu bên kia trong video phụ thuộc ứng dụng gọi có cho ghi âm hệ thống hay không; nhiều ứng dụng chặn, khi đó chỉ rõ tiếng người cầm máy.
""".trimIndent()),
        GuideSection("7. Quản lý bản ghi", """
Mục Bản ghi: tìm kiếm theo tên khách, số, thẻ, ghi chú, nội dung văn bản/tóm tắt (gõ không dấu cũng ra). Lọc theo ứng dụng/nhân viên/trạng thái Drive.
Bấm một bản ghi để: nghe/xem lại, sửa tên khách/số/thẻ khách hàng/ghi chú, đánh dấu ⭐ quan trọng, xem văn bản + tóm tắt AI, tải Drive ngay, chia sẻ file, xóa (có xác nhận).
Dung lượng từng file và tổng dung lượng hiện trong Tổng quan.
""".trimIndent()),
        GuideSection("8. Google Drive: tạo OAuth Client (làm một lần)", """
App tải MP3 lên Drive bằng tài khoản Google của Phùng/công ty (Phùng tự đăng nhập trong app, app không nhúng credential/token), phạm vi drive.file (chỉ chạm file do app tạo). Cần tạo OAuth Client ID loại Android một lần:
1) Vào console.cloud.google.com bằng tài khoản Google công ty → tạo project "QuangDev Call Manager".
2) APIs & Services → Library → bật Google Drive API.
3) OAuth consent screen: chọn Internal (nếu Google Workspace) hoặc External + thêm email nhân viên vào Test users; điền tên app.
4) Credentials → Create credentials → OAuth client ID → Application type: Android.
5) Package name: com.quangdev.callmanager. SHA-1: lấy trong mục Drive & AI của app (app hiện sẵn SHA-1 của bản cài này) dán vào.
6) Tạo xong, sao chép Client ID (dạng ...apps.googleusercontent.com) dán vào app mục Drive & AI → Lưu → Đăng nhập Google → chọn tài khoản công ty → đồng ý.
Không gửi Client ID/mật khẩu cho ai qua chat; Client ID không phải mật khẩu nhưng vẫn chỉ nhập trong app.
""".trimIndent()),
        GuideSection("9. Tải Drive tự động & giữ 30 ngày", """
• Bật "Tự tải lên khi có Wi-Fi": app xếp hàng và tải khi có Wi-Fi/mạng không giới hạn, kể cả khi app đóng (việc nền hệ thống).
• Thư mục Drive: QuangDev Call Manager/<Tên nhân viên>/<yyyy-MM>/, tên file: NhanVien_UngDung_KhachHang_yyyyMMdd-HHmmss.mp3. Video cuộc gọi tự chuyển tiếng sang MP3 và tự tải MP3 lên Drive khi có Wi-Fi; MP4 hình giữ trên điện thoại theo thời gian lưu, chỉ tải MP4 khi quản trị bật riêng trong Drive & AI.
• Trạng thái từng bản ghi: Chờ tải / Đang tải / Đã tải / Lỗi (kèm lý do, bấm Thử lại).
• Giữ trên điện thoại: mặc định 30 ngày sau khi đã tải lên Drive thì tự xóa bản trên máy (chỉnh số ngày trong Drive & AI; 0 = giữ mãi). Bản chưa tải thành công KHÔNG bao giờ bị xóa tự động.
• Nút "Tải ngay" tải thủ công kể cả 4G.
""".trimIndent()),
        GuideSection("10. Chuyển văn bản & AI tóm tắt", """
Mở một bản ghi → 🤖 Chuyển văn bản & tóm tắt. Hai cách cấu hình trong Drive & AI:
• Key Gemini riêng: tự tạo tại aistudio.google.com/apikey, dán vào app (lưu mã hoá AndroidKeyStore, không hiện lại). Model mặc định gemini-3.8-flash.
• Máy chủ AI trung gian QuangDev: nhập địa chỉ máy chủ + mã lớp do quản trị cấp; key nằm trên máy chủ, nhân viên không thấy key.
Kết quả gồm toàn văn hội thoại + tóm tắt + điểm AI chấm cuộc gọi 0-10 theo tiêu chí bán hàng, điểm mạnh/yếu, từ cấm đã dùng, nhu cầu khách và việc cần làm tiếp; gắn với bản ghi và tìm kiếm được. Danh sách từ cấm sửa trong Drive & AI → Quản trị.
Ngoài ra nút 🎙 Đọc ghi chú bằng giọng nói dùng nhận dạng giọng nói của máy để nhập ghi chú nhanh.
Chi phí AI tính theo tài khoản/key của công ty; file trên 18 MB cần cắt ngắn hoặc dùng máy chủ trung gian.
""".trimIndent()),
        GuideSection("11. Báo cáo & xuất Excel", """
Mục Báo cáo: chọn kỳ Hôm nay / 7 ngày / 30 ngày / Tất cả.
• Tổng cuộc gọi, tổng thời lượng, thời lượng trung bình.
• Biểu đồ 14 ngày gần nhất; bảng theo nhân viên và theo ứng dụng.
• Xuất CSV hoặc Excel (.xlsx) rồi chia sẻ qua Zalo/email/Drive.
Báo cáo gồm cả cuộc gọi chỉ có nhật ký (không ghi được âm) để số liệu không thiếu.
""".trimIndent()),
        GuideSection("12. Giới hạn thật của Android (đọc kỹ)", """
• Android không cho ứng dụng thường ghi trực tiếp đường tiếng cuộc gọi (VOICE_CALL bị chặn từ Android 10). Từ v0.2 app ghi PCM qua micro rồi mã hoá MP3 thật (64/128 kbps), tự chọn nguồn VOICE_COMMUNICATION/MIC/VOICE_RECOGNITION, đo mức tín hiệu và cảnh báo nếu im lặng. Tiếng khách rõ khi bật loa ngoài, có thể nhỏ/mất khi áp tai nghe hoặc dùng tai nghe Bluetooth, tùy hãng máy.
• Một số hãng (Xiaomi, Samsung, Oppo...) có sẵn ghi âm cuộc gọi hệ thống; nếu máy đã có, có thể dùng song song nhưng tránh hai app cùng ghi gây xung đột micro.
• Ứng dụng VoIP (Zalo/Messenger/Telegram/Viber/WhatsApp/Tammi) không mở API ghi âm cho app khác. App nhận biết cuộc gọi qua thông báo; nếu nhân viên tắt thông báo của ứng dụng gọi, app không biết có cuộc gọi. Tammi là ứng dụng mới của Viettel, app nhận diện theo tên gói chứa "tammi" và thông báo cuộc gọi; cần kiểm chứng trên máy thật.
• Ghi hình video cần đồng ý MediaProjection mỗi phiên theo quy định Android, không bỏ qua được.
• App không lên được CH Play với tính năng ghi âm cuộc gọi theo chính sách Google; cài nội bộ bằng file APK.
• Kiểm chứng bắt buộc: thử trên đúng mẫu điện thoại sẽ giao cho nhân viên, từng ứng dụng gọi, loa ngoài/tai nghe, trước khi triển khai toàn đội.
""".trimIndent()),
        GuideSection("14. CRM, cảnh báo & máy chủ tập trung", """CRM, hẹn gọi lại, kịch bản, KPI (v0.3)
• Mục CRM khách: thêm khách với nhiều số điện thoại + Zalo/Messenger/Telegram của cùng một khách, trạng thái Mới/Đang chăm sóc/Tiềm năng/Đã chốt/Từ chối/Hẹn gọi lại, thẻ và ghi chú nhu cầu.
• Đồng bộ danh bạ máy gộp khách theo số điện thoại. Bản ghi tự gắn khách theo số hoặc tên/tài khoản ứng dụng.
• Hẹn gọi lại: chọn giờ, app nhắc bằng thông báo; việc quá hạn hiện đỏ trong CRM.
• Kịch bản cuộc gọi + checklist tick từng mục, lưu kết quả vào ghi chú bản ghi mới nhất; tự thêm/sửa kịch bản.
• Tìm kiếm thông minh trong Bản ghi: theo nội dung văn bản AI, số, tên, thẻ và lọc cảm xúc Tích cực/Trung tính/Tiêu cực.
• Báo cáo: KPI/xếp hạng nhân viên, giờ vàng gọi khách, xuất KPI CSV, báo cáo PDF và Excel.

15. Cảnh báo quản trị & chống tắt ghi âm (v0.4)
• Đặt PIN quản trị riêng trong Drive & AI → Quản trị: tắt theo dõi/ghi âm, xoá bản ghi, đổi cài đặt nhạy cảm phải nhập PIN này.
• Xoá bản ghi vào thùng rác 30 ngày, khôi phục được; xoá hẳn cần PIN quản trị. Mọi thao tác nhạy cảm ghi nhật ký thao tác.
• Cảnh báo Telegram/email khi lâu không gọi, gọi nhỡ chưa gọi lại, sắp hết dung lượng, chưa tải Drive quá 24 giờ, dịch vụ ghi âm bị tắt. Telegram: tạo bot với @BotFather lấy token, lấy chat ID; email Gmail dùng mật khẩu ứng dụng. Token/mật khẩu lưu mã hoá trên máy.

16. Máy chủ quản lý tập trung (v0.5)
• Chạy QuangDev Call Server trên laptop/VPS theo README kèm gói máy chủ, đặt mật khẩu quản trị lần đầu trên web.
• Trên web quản trị tạo mã kết nối cho từng máy/nhân viên, nhập địa chỉ máy chủ + mã vào app mục Drive & AI → Máy chủ tập trung.
• App tự báo máy đang hoạt động và tải MP3 lên máy chủ; quản trị xem bản ghi/báo cáo toàn đội, nghe MP3 trên web, thu hồi máy khi nhân viên nghỉ.
• Mã hoá bản ghi trước khi tải (tuỳ chọn): tạo khoá một lần, mọi máy dùng cùng khoá, quản trị lưu giữ khoá; mất khoá không giải mã được.
• Sao lưu: nút Sao lưu toàn bộ bản ghi MP3 tạo zip chia sẻ sang thư mục mạng/Drive; máy chủ cũng sao lưu sang thư mục/UNC và xuất zip trên web.
""".trimIndent()),
        GuideSection("13. Xử lý lỗi thường gặp", """
• Không ghi âm cuộc gọi thường: kiểm tra quyền Micro + Điện thoại, tắt tối ưu pin, bật Tự khởi động; thử nút Ghi âm thử.
• Không nhận cuộc gọi Zalo/...: bật quyền Đọc thông báo cho app; bật thông báo cuộc gọi trong ứng dụng gọi; không bật chế độ Không làm phiền chặn thông báo.
• File ghi âm chỉ có tiếng nhân viên/im lặng: bật loa ngoài khi gọi; bỏ tai nghe Bluetooth; vào Tổng quan → Kiểm tra micro ghi thử 5 giây, bấm Tự dò nguồn tốt nhất hoặc chọn nguồn MIC rồi ghi thử lại. Bản ghi cũ .m4a chuyển sang MP3 bằng nút Chuyển tất cả bản ghi cũ sang MP3.
• Không tải được Drive: kiểm tra đã đăng nhập Google, có Wi-Fi, Client ID đúng package/SHA-1; xem lý do lỗi ở từng bản ghi rồi Thử lại.
• AI báo lỗi key/hết hạn mức: kiểm tra key Gemini còn hạn mức, hoặc mã lớp máy chủ AI còn lượt.
• App bị tắt sau vài giờ: đặt pin Không hạn chế, khóa app trong danh sách gần đây (một số hãng), bật Tự khởi động.
""".trimIndent())
    )
}
