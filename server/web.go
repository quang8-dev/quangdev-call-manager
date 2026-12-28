package main

import (
	"fmt"
	"html"
	"net/http"
	"os"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

const css = `<style>
*{box-sizing:border-box}body{margin:0;font-family:Segoe UI,system-ui,Arial,sans-serif;background:#eef2f8;color:#12233f}
header{background:#0b1f3f;color:#fff;padding:14px 22px;display:flex;gap:18px;align-items:center;flex-wrap:wrap}
header b{font-size:19px}header nav a{color:#cfe0ff;text-decoration:none;margin-right:14px}header nav a:hover{color:#fff}
main{max-width:1180px;margin:22px auto;padding:0 16px 40px}
.card{background:#fff;border:1px solid #d7e1f0;border-radius:12px;padding:18px;margin-bottom:16px;box-shadow:0 1px 4px rgba(11,31,63,.06)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(190px,1fr));gap:14px}
.num{font-size:30px;font-weight:700;color:#0b1f3f}.lbl{color:#5a6d8a;font-size:13px}
table{width:100%;border-collapse:collapse;font-size:14px}th,td{padding:8px 6px;border-bottom:1px solid #e3ebf6;text-align:left;vertical-align:top}
th{color:#33507e}input,select{padding:8px 10px;border:1px solid #b9c9e2;border-radius:8px;margin:2px 4px 2px 0}
button,.btn{background:#123a73;color:#fff;border:0;border-radius:8px;padding:9px 16px;cursor:pointer;text-decoration:none;display:inline-block;font-size:14px}
button.danger{background:#b3261e}button.ghost,.btn.ghost{background:#e3ebf6;color:#123a73}
.warn{background:#fff4d6;border:1px solid #e6c65c;padding:12px 16px;border-radius:10px;margin-bottom:14px}
.ok{background:#e2f4e5;border:1px solid #8fce9b;padding:12px 16px;border-radius:10px;margin-bottom:14px}
.err{background:#fde4e2;border:1px solid #e8a09c;padding:12px 16px;border-radius:10px;margin-bottom:14px}
code{background:#eef2f8;padding:2px 6px;border-radius:6px}.big-code{font-size:26px;letter-spacing:2px;font-weight:700;color:#0b1f3f}
.badge{padding:2px 8px;border-radius:99px;font-size:12px;background:#e3ebf6}.on{background:#cdeed3}.off{background:#f3d9d7}.enc{background:#ffe1b3}
small{color:#5a6d8a}audio{width:220px;height:34px}
</style>`

func esc(s string) string { return html.EscapeString(s) }
func fmtTime(ms int64) string {
	if ms == 0 {
		return "—"
	}
	return time.UnixMilli(ms).Format("02/01/2006 15:04")
}
func fmtDur(sec int64) string {
	if sec < 60 {
		return fmt.Sprintf("%d giây", sec)
	}
	return fmt.Sprintf("%d phút %02d giây", sec/60, sec%60)
}
func fmtBytes(n int64) string {
	switch {
	case n >= 1<<30:
		return fmt.Sprintf("%.1f GB", float64(n)/(1<<30))
	case n >= 1<<20:
		return fmt.Sprintf("%.1f MB", float64(n)/(1<<20))
	case n >= 1<<10:
		return fmt.Sprintf("%.0f KB", float64(n)/(1<<10))
	default:
		return fmt.Sprintf("%d B", n)
	}
}
func onlineBadge(d *Device) string {
	if d.Revoked {
		return `<span class="badge off">Đã thu hồi</span>`
	}
	if !d.Enrolled {
		return `<span class="badge">Chờ đăng ký</span>`
	}
	if time.Since(time.UnixMilli(d.LastSeenAt)) < 5*time.Minute {
		return `<span class="badge on">Đang online</span>`
	}
	return `<span class="badge off">Offline</span>`
}

func (s *Server) registerWeb(mux *http.ServeMux) {
	mux.HandleFunc("/", s.webDashboard)
	mux.HandleFunc("/login", s.webLogin)
	mux.HandleFunc("/setup", s.webSetup)
	mux.HandleFunc("/logout", s.webLogout)
	mux.HandleFunc("/devices", s.webDevices)
	mux.HandleFunc("/devices/create", s.webDeviceCreate)
	mux.HandleFunc("/devices/revoke", s.webDeviceRevoke)
	mux.HandleFunc("/records", s.webRecords)
	mux.HandleFunc("/records/audio", s.webRecordAudio)
	mux.HandleFunc("/records/delete", s.webRecordDelete)
	mux.HandleFunc("/reports", s.webReports)
	mux.HandleFunc("/audit", s.webAudit)
	mux.HandleFunc("/settings", s.webSettings)
	mux.HandleFunc("/settings/password", s.webChangePassword)
	mux.HandleFunc("/settings/backup", s.webBackup)
	mux.HandleFunc("/settings/backup.zip", s.webBackupZip)
}

func page(w http.ResponseWriter, title, body string, loggedIn bool) {
	nav := ""
	if loggedIn {
		nav = `<nav><a href="/">Tổng quan</a><a href="/devices">Máy / Nhân viên</a><a href="/records">Bản ghi</a><a href="/reports">Báo cáo KPI</a><a href="/audit">Nhật ký</a><a href="/settings">Cài đặt &amp; Sao lưu</a><a href="/logout">Đăng xuất</a></nav>`
	}
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	fmt.Fprintf(w, `<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>%s · QuangDev Call Server</title>%s</head><body><header><b>📞 QuangDev Call Server</b>%s</header><main>%s</main></body></html>`, esc(title), css, nav, body)
}

// --- Phiên đăng nhập quản trị ---
func (s *Server) currentSession(r *http.Request) *session {
	c, err := r.Cookie("qd_session")
	if err != nil {
		return nil
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	sess := s.sessions[c.Value]
	if sess == nil || time.Now().After(sess.expires) {
		delete(s.sessions, c.Value)
		return nil
	}
	return sess
}
func (s *Server) requireAdmin(w http.ResponseWriter, r *http.Request) *session {
	s.mu.Lock()
	needSetup := s.db.Admin.Hash == ""
	s.mu.Unlock()
	if needSetup {
		http.Redirect(w, r, "/setup", http.StatusSeeOther)
		return nil
	}
	sess := s.currentSession(r)
	if sess == nil {
		http.Redirect(w, r, "/login", http.StatusSeeOther)
		return nil
	}
	return sess
}
func (s *Server) checkCSRF(w http.ResponseWriter, r *http.Request, sess *session) bool {
	// Thao tác thay đổi trạng thái bắt buộc POST + CSRF (chặn CSRF qua GET).
	if r.Method != http.MethodPost {
		http.Error(w, "Chỉ dùng POST cho thao tác này.", http.StatusMethodNotAllowed)
		return false
	}
	if r.FormValue("csrf") != sess.csrf {
		http.Error(w, "Phiên không hợp lệ (CSRF). Tải lại trang rồi thử lại.", http.StatusForbidden)
		return false
	}
	return true
}
func csrfField(sess *session) string {
	return `<input type="hidden" name="csrf" value="` + sess.csrf + `">`
}
func (s *Server) startSession(w http.ResponseWriter) {
	tok := randHex(32)
	s.mu.Lock()
	for k, v := range s.sessions {
		if time.Now().After(v.expires) {
			delete(s.sessions, k)
		}
	}
	s.sessions[tok] = &session{expires: time.Now().Add(12 * time.Hour), csrf: randHex(16)}
	s.mu.Unlock()
	http.SetCookie(w, &http.Cookie{Name: "qd_session", Value: tok, Path: "/", HttpOnly: true, SameSite: http.SameSiteLaxMode, MaxAge: 12 * 3600})
}

func (s *Server) webSetup(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	already := s.db.Admin.Hash != ""
	s.mu.Unlock()
	if already {
		http.Redirect(w, r, "/login", http.StatusSeeOther)
		return
	}
	msg := ""
	if r.Method == http.MethodPost {
		r.Body = http.MaxBytesReader(w, r.Body, 64<<10)
		pw, pw2 := r.FormValue("password"), r.FormValue("password2")
		if len(pw) < 8 {
			msg = `<div class="err">Mật khẩu quản trị cần ít nhất 8 ký tự.</div>`
		} else if pw != pw2 {
			msg = `<div class="err">Hai lần nhập mật khẩu không khớp.</div>`
		} else {
			salt, hash := hashPassword(pw)
			s.mu.Lock()
			if s.db.Admin.Hash != "" { // request đồng thời đã đặt mật khẩu trước
				s.mu.Unlock()
				http.Redirect(w, r, "/login", http.StatusSeeOther)
				return
			}
			s.db.Admin = Admin{Salt: salt, Hash: hash, SetAt: nowMs()}
			s.auditLocked("admin", "setup_password", "Đặt mật khẩu quản trị lần đầu", clientIP(r))
			_ = s.saveLocked()
			s.mu.Unlock()
			s.startSession(w)
			http.Redirect(w, r, "/?msg=setup-ok", http.StatusSeeOther)
			return
		}
	}
	page(w, "Đặt mật khẩu lần đầu", `<div class="card"><h2>Đặt mật khẩu quản trị (lần đầu)</h2>
	<div class="warn">⚠️ Máy chủ chưa có mật khẩu. Hãy đặt ngay mật khẩu mạnh, ghi nhớ/cất nơi an toàn — máy chủ chỉ lưu bản băm có muối, <b>không khôi phục được mật khẩu gốc</b>. Đổi mật khẩu bất cứ lúc nào ở mục Cài đặt.</div>`+msg+`
	<form method="post"><p><input type="password" name="password" placeholder="Mật khẩu quản trị (≥8 ký tự)" required style="width:320px"></p>
	<p><input type="password" name="password2" placeholder="Nhập lại mật khẩu" required style="width:320px"></p>
	<button>Đặt mật khẩu &amp; vào quản trị</button></form></div>`, false)
}

func (s *Server) webLogin(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	needSetup := s.db.Admin.Hash == ""
	s.mu.Unlock()
	if needSetup {
		http.Redirect(w, r, "/setup", http.StatusSeeOther)
		return
	}
	msg := ""
	if r.Method == http.MethodPost {
		r.Body = http.MaxBytesReader(w, r.Body, 64<<10)
		ip := clientIP(r)
		s.mu.Lock()
		fi := s.loginFail[ip]
		locked := fi != nil && time.Now().Before(fi.lockedTil)
		s.mu.Unlock()
		if locked {
			msg = `<div class="err">Đăng nhập sai quá nhiều lần. Thử lại sau ít phút.</div>`
		} else {
			s.mu.Lock()
			ok := checkPassword(r.FormValue("password"), s.db.Admin.Salt, s.db.Admin.Hash)
			if ok {
				delete(s.loginFail, ip)
				s.auditLocked("admin", "login", "Đăng nhập quản trị", ip)
			} else {
				if s.loginFail[ip] == nil {
					s.loginFail[ip] = &failInfo{}
				}
				s.loginFail[ip].count++
				if s.loginFail[ip].count >= 5 {
					s.loginFail[ip].lockedTil = time.Now().Add(15 * time.Minute)
					s.loginFail[ip].count = 0
				}
				s.auditLocked("admin", "login_fail", "Đăng nhập sai", ip)
			}
			_ = s.saveLocked()
			s.mu.Unlock()
			if ok {
				s.startSession(w)
				http.Redirect(w, r, "/", http.StatusSeeOther)
				return
			}
			msg = `<div class="err">Mật khẩu không đúng.</div>`
		}
	}
	page(w, "Đăng nhập", `<div class="card"><h2>Đăng nhập quản trị</h2>`+msg+`
	<form method="post"><p><input type="password" name="password" placeholder="Mật khẩu quản trị" required style="width:320px"></p>
	<button>Đăng nhập</button></form><p><small>Sai 5 lần sẽ bị khoá đăng nhập 15 phút (theo địa chỉ IP).</small></p></div>`, false)
}

func (s *Server) webLogout(w http.ResponseWriter, r *http.Request) {
	if c, err := r.Cookie("qd_session"); err == nil {
		s.mu.Lock()
		delete(s.sessions, c.Value)
		s.mu.Unlock()
	}
	http.SetCookie(w, &http.Cookie{Name: "qd_session", Value: "", Path: "/", MaxAge: -1})
	http.Redirect(w, r, "/login", http.StatusSeeOther)
}

// --- Trang quản trị ---
func (s *Server) webDashboard(w http.ResponseWriter, r *http.Request) {
	if r.URL.Path != "/" {
		http.NotFound(w, r)
		return
	}
	if s.requireAdmin(w, r) == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	today := time.Now().Format("2006-01-02")
	var online, enrolled, todayRecs int
	var totalSize, totalDur int64
	for _, d := range s.db.Devices {
		if d.Enrolled && !d.Revoked {
			enrolled++
			if time.Since(time.UnixMilli(d.LastSeenAt)) < 5*time.Minute {
				online++
			}
		}
	}
	for _, rec := range s.db.Records {
		totalSize += rec.FileSize
		totalDur += rec.DurationSec
		if time.UnixMilli(rec.StartedAt).Format("2006-01-02") == today {
			todayRecs++
		}
	}
	msg := ""
	if r.URL.Query().Get("msg") == "setup-ok" {
		msg = `<div class="ok">✅ Đã đặt mật khẩu quản trị. Bước tiếp: vào <b>Máy / Nhân viên</b> tạo mã kết nối cho từng máy nhân viên.</div>`
	}
	var rows strings.Builder
	devs := append([]*Device{}, s.db.Devices...)
	sort.Slice(devs, func(i, j int) bool { return devs[i].LastSeenAt > devs[j].LastSeenAt })
	for _, d := range devs {
		rows.WriteString(fmt.Sprintf("<tr><td><b>%s</b><br><small>%s · %s</small></td><td>%s</td><td>%s</td><td>%s</td></tr>",
			esc(d.EmployeeName), esc(d.EmployeeCode), esc(d.Department), onlineBadge(d), esc(d.AppVersion), fmtTime(d.LastSeenAt)))
	}
	if len(devs) == 0 {
		rows.WriteString(`<tr><td colspan="4">Chưa có máy nào. Vào <a href="/devices">Máy / Nhân viên</a> để tạo mã kết nối đầu tiên.</td></tr>`)
	}
	page(w, "Tổng quan", msg+fmt.Sprintf(`<div class="grid">
	<div class="card"><div class="num">%d/%d</div><div class="lbl">Máy đang online / đã đăng ký</div></div>
	<div class="card"><div class="num">%d</div><div class="lbl">Bản ghi hôm nay</div></div>
	<div class="card"><div class="num">%d</div><div class="lbl">Tổng bản ghi toàn đội</div></div>
	<div class="card"><div class="num">%s</div><div class="lbl">Tổng thời lượng · %s dung lượng</div></div></div>
	<div class="card"><h3>Đội nhân viên</h3><table><tr><th>Nhân viên</th><th>Trạng thái</th><th>Phiên bản app</th><th>Lần cuối online</th></tr>%s</table></div>`,
		online, enrolled, todayRecs, len(s.db.Records), fmtDur(totalDur), fmtBytes(totalSize), rows.String()), true)
}

func (s *Server) webDevices(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	var rows strings.Builder
	for _, d := range s.db.Devices {
		storage := "—"
		if d.StorageTotal > 0 {
			storage = fmt.Sprintf("trống %s / %s", fmtBytes(d.StorageFree), fmtBytes(d.StorageTotal))
		}
		action := ""
		if !d.Revoked {
			action = fmt.Sprintf(`<form method="post" action="/devices/revoke" onsubmit="return confirm('Thu hồi máy này? App sẽ không tải bản ghi lên được nữa.')"><input type="hidden" name="id" value="%s">%s<button class="danger">Thu hồi</button></form>`, d.ID, csrfField(sess))
		}
		rows.WriteString(fmt.Sprintf("<tr><td><b>%s</b><br><small>%s · %s</small></td><td>%s<br><small>%s</small></td><td>%s</td><td>%s</td><td>%s<br><small>%s</small></td><td>%s</td></tr>",
			esc(d.EmployeeName), esc(d.EmployeeCode), esc(d.Department),
			esc(d.DeviceName), esc(d.Model), onlineBadge(d), esc(d.AppVersion),
			fmtTime(d.LastSeenAt), esc(storage), action))
	}
	if len(s.db.Devices) == 0 {
		rows.WriteString(`<tr><td colspan="6">Chưa có máy nào.</td></tr>`)
	}
	page(w, "Máy / Nhân viên", `<div class="card"><h3>Tạo mã kết nối cho máy nhân viên mới</h3>
	<p><small>Mã chỉ hiện <b>một lần</b>, dùng một lần, hết hạn sau 7 ngày. Nhân viên nhập mã này trong app để đăng ký máy; máy chủ chỉ lưu bản băm của mã.</small></p>
	<form method="post" action="/devices/create">`+csrfField(sess)+`
	<input name="employeeCode" placeholder="Mã nhân viên (vd NV01)" required>
	<input name="employeeName" placeholder="Họ tên nhân viên" required>
	<input name="department" placeholder="Phòng ban">
	<button>Tạo mã kết nối</button></form></div>
	<div class="card"><h3>Danh sách máy</h3><table><tr><th>Nhân viên</th><th>Máy</th><th>Trạng thái</th><th>App</th><th>Lần cuối online / Dung lượng</th><th></th></tr>`+rows.String()+`</table></div>`, true)
}

func (s *Server) webDeviceCreate(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil || !s.checkCSRF(w, r, sess) {
		return
	}
	code, name := strings.TrimSpace(r.FormValue("employeeCode")), strings.TrimSpace(r.FormValue("employeeName"))
	if code == "" || name == "" {
		http.Error(w, "Thiếu mã/tên nhân viên", 400)
		return
	}
	raw := strings.ToUpper(randHex(6)) // 12 ký tự hex
	display := raw[:4] + "-" + raw[4:8] + "-" + raw[8:]
	dev := &Device{ID: randHex(8), EmployeeCode: code, EmployeeName: name,
		Department: strings.TrimSpace(r.FormValue("department")),
		PairHash:   hashToken(raw), PairExpiresAt: nowMs() + 7*24*3600*1000, CreatedAt: nowMs()}
	s.mu.Lock()
	s.db.Devices = append(s.db.Devices, dev)
	s.auditLocked("admin", "pair_code_create", "Tạo mã kết nối cho "+name+" ("+code+")", clientIP(r))
	_ = s.saveLocked()
	s.mu.Unlock()
	page(w, "Mã kết nối", fmt.Sprintf(`<div class="card"><h3>Mã kết nối cho %s (%s)</h3>
	<div class="warn">⚠️ Mã này chỉ hiện <b>một lần duy nhất</b> tại đây. Hãy gửi cho nhân viên nhập vào app ngay; hết hạn sau 7 ngày hoặc sau lần đăng ký đầu tiên.</div>
	<p class="big-code">%s</p><p><a class="btn" href="/devices">Về danh sách máy</a></p></div>`, esc(name), esc(code), display), true)
}

func (s *Server) webDeviceRevoke(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil || !s.checkCSRF(w, r, sess) {
		return
	}
	s.mu.Lock()
	for _, d := range s.db.Devices {
		if d.ID == r.FormValue("id") {
			d.Revoked = true
			d.TokenHash = ""
			d.PairHash = ""
			s.auditLocked("admin", "device_revoke", "Thu hồi máy của "+d.EmployeeName+" ("+d.EmployeeCode+")", clientIP(r))
		}
	}
	_ = s.saveLocked()
	s.mu.Unlock()
	http.Redirect(w, r, "/devices", http.StatusSeeOther)
}

func (s *Server) webRecords(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil {
		return
	}
	q := r.URL.Query()
	fEmp, fApp, fFrom, fTo, fQ := q.Get("employee"), q.Get("app"), q.Get("from"), q.Get("to"), strings.ToLower(q.Get("q"))
	s.mu.Lock()
	defer s.mu.Unlock()
	empSet, appSet := map[string]bool{}, map[string]bool{}
	for _, rec := range s.db.Records {
		empSet[rec.EmployeeCode+" · "+rec.EmployeeName] = true
		appSet[rec.App] = true
	}
	opts := func(set map[string]bool, cur string) string {
		keys := make([]string, 0, len(set))
		for k := range set {
			keys = append(keys, k)
		}
		sort.Strings(keys)
		var b strings.Builder
		b.WriteString(`<option value="">— Tất cả —</option>`)
		for _, k := range keys {
			sel := ""
			if k == cur {
				sel = " selected"
			}
			b.WriteString(fmt.Sprintf(`<option%s>%s</option>`, sel, esc(k)))
		}
		return b.String()
	}
	recs := append([]*Record{}, s.db.Records...)
	sort.Slice(recs, func(i, j int) bool { return recs[i].StartedAt > recs[j].StartedAt })
	var rows strings.Builder
	shown := 0
	for _, rec := range recs {
		if fEmp != "" && rec.EmployeeCode+" · "+rec.EmployeeName != fEmp {
			continue
		}
		if fApp != "" && rec.App != fApp {
			continue
		}
		day := time.UnixMilli(rec.StartedAt).Format("2006-01-02")
		if fFrom != "" && day < fFrom {
			continue
		}
		if fTo != "" && day > fTo {
			continue
		}
		if fQ != "" && !strings.Contains(strings.ToLower(rec.Contact+" "+rec.Number+" "+rec.Note+" "+rec.Tag), fQ) {
			continue
		}
		shown++
		if shown > 300 {
			break
		}
		player := "—"
		if rec.Encrypted {
			player = `<span class="badge enc">🔒 Đã mã hoá AES-GCM</span><br><small>Không nghe trực tiếp trên web được; tải file .enc về giải mã phía app.</small>`
		} else if rec.FileRel != "" {
			player = fmt.Sprintf(`<audio controls preload="none" src="/records/audio?id=%s"></audio>`, rec.ID)
		}
		dl := ""
		if rec.FileRel != "" {
			dl = fmt.Sprintf(`<a href="/records/audio?id=%s&download=1">Tải file</a> · `, rec.ID)
		}
		star := ""
		if rec.Important {
			star = " ⭐"
		}
		rows.WriteString(fmt.Sprintf(`<tr><td>%s<br><small>%s</small></td><td><b>%s</b>%s<br><small>%s · %s</small></td><td>%s<br><small>%s</small></td><td>%s<br><small>%s</small></td><td>%s</td><td>%s<form method="post" action="/records/delete" style="display:inline" onsubmit="return confirm('Xoá bản ghi này khỏi máy chủ?')"><input type="hidden" name="id" value="%s">%s<button class="ghost">Xoá</button></form></td></tr>`,
			fmtTime(rec.StartedAt), esc(rec.App), esc(rec.Contact), star, esc(rec.Number), esc(rec.Direction),
			esc(rec.EmployeeName), esc(rec.EmployeeCode), fmtDur(rec.DurationSec), fmtBytes(rec.FileSize),
			player, dl, rec.ID, csrfField(sess)))
	}
	if shown == 0 {
		rows.WriteString(`<tr><td colspan="6">Không có bản ghi nào khớp bộ lọc.</td></tr>`)
	}
	page(w, "Bản ghi toàn đội", fmt.Sprintf(`<div class="card"><h3>Bản ghi toàn đội (%d hiển thị, tối đa 300)</h3>
	<form method="get"><select name="employee">%s</select><select name="app">%s</select>
	<input type="date" name="from" value="%s"><input type="date" name="to" value="%s">
	<input name="q" placeholder="Tìm khách/số/ghi chú" value="%s"><button>Lọc</button></form>
	<table><tr><th>Thời gian</th><th>Khách hàng</th><th>Nhân viên</th><th>Thời lượng</th><th>Nghe trực tiếp</th><th></th></tr>%s</table></div>`,
		shown, opts(empSet, fEmp), opts(appSet, fApp), esc(fFrom), esc(fTo), esc(q.Get("q")), rows.String()), true)
}

func (s *Server) webRecordAudio(w http.ResponseWriter, r *http.Request) {
	if s.requireAdmin(w, r) == nil {
		return
	}
	id := r.URL.Query().Get("id")
	s.mu.Lock()
	var rec *Record
	for _, x := range s.db.Records {
		if x.ID == id {
			rec = x
		}
	}
	s.mu.Unlock()
	if rec == nil || rec.FileRel == "" {
		http.NotFound(w, r)
		return
	}
	abs := filepath.Join(s.dataDir, "files", filepath.FromSlash(rec.FileRel))
	f, err := os.Open(abs)
	if err != nil {
		http.Error(w, "File không còn trên máy chủ", 410)
		return
	}
	defer f.Close()
	st, _ := f.Stat()
	name := safeName(rec.EmployeeCode+"_"+rec.App+"_"+rec.Contact, "ban-ghi") + "_" + time.UnixMilli(rec.StartedAt).Format("20060102-150405")
	if rec.Encrypted {
		if r.URL.Query().Get("download") != "1" {
			http.Error(w, "Bản ghi đã mã hoá AES-GCM phía app: không nghe trực tiếp được. Hãy tải file .enc về giải mã.", http.StatusConflict)
			return
		}
		w.Header().Set("Content-Type", "application/octet-stream")
		w.Header().Set("Content-Disposition", "attachment; filename="+name+".mp3.enc")
	} else {
		w.Header().Set("Content-Type", "audio/mpeg")
		if r.URL.Query().Get("download") == "1" {
			w.Header().Set("Content-Disposition", "attachment; filename="+name+".mp3")
		}
	}
	http.ServeContent(w, r, name, st.ModTime(), f) // hỗ trợ Range để tua khi nghe
}

func (s *Server) webRecordDelete(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil || !s.checkCSRF(w, r, sess) {
		return
	}
	s.mu.Lock()
	for i, rec := range s.db.Records {
		if rec.ID == r.FormValue("id") {
			if rec.FileRel != "" {
				_ = os.Remove(filepath.Join(s.dataDir, "files", filepath.FromSlash(rec.FileRel)))
			}
			s.auditLocked("admin", "record_delete", "Xoá bản ghi "+rec.ID+" của "+rec.EmployeeName, clientIP(r))
			s.db.Records = append(s.db.Records[:i], s.db.Records[i+1:]...)
			break
		}
	}
	_ = s.saveLocked()
	s.mu.Unlock()
	http.Redirect(w, r, "/records", http.StatusSeeOther)
}

func (s *Server) webReports(w http.ResponseWriter, r *http.Request) {
	if s.requireAdmin(w, r) == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	type kpi struct {
		name, code         string
		total, today, week int
		month, important   int
		dur, size          int64
		apps               map[string]int
	}
	now := time.Now()
	byEmp := map[string]*kpi{}
	for _, rec := range s.db.Records {
		k := byEmp[rec.EmployeeCode]
		if k == nil {
			k = &kpi{name: rec.EmployeeName, code: rec.EmployeeCode, apps: map[string]int{}}
			byEmp[rec.EmployeeCode] = k
		}
		k.total++
		k.dur += rec.DurationSec
		k.size += rec.FileSize
		k.apps[rec.App]++
		if rec.Important {
			k.important++
		}
		t := time.UnixMilli(rec.StartedAt)
		if t.Format("2006-01-02") == now.Format("2006-01-02") {
			k.today++
		}
		if now.Sub(t) <= 7*24*time.Hour && !t.After(now) {
			k.week++
		}
		if t.Year() == now.Year() && t.Month() == now.Month() {
			k.month++
		}
	}
	keys := make([]string, 0, len(byEmp))
	for k := range byEmp {
		keys = append(keys, k)
	}
	sort.Strings(keys)
	var rows strings.Builder
	for _, key := range keys {
		k := byEmp[key]
		var apps []string
		for a, n := range k.apps {
			apps = append(apps, fmt.Sprintf("%s: %d", a, n))
		}
		sort.Strings(apps)
		avg := int64(0)
		if k.total > 0 {
			avg = k.dur / int64(k.total)
		}
		rows.WriteString(fmt.Sprintf("<tr><td><b>%s</b><br><small>%s</small></td><td>%d</td><td>%d</td><td>%d</td><td>%d</td><td>%s<br><small>TB %s/cuộc</small></td><td>%d ⭐</td><td>%s</td><td><small>%s</small></td></tr>",
			esc(k.name), esc(k.code), k.today, k.week, k.month, k.total, fmtDur(k.dur), fmtDur(avg), k.important, fmtBytes(k.size), esc(strings.Join(apps, " · "))))
	}
	if len(keys) == 0 {
		rows.WriteString(`<tr><td colspan="9">Chưa có bản ghi nào để báo cáo.</td></tr>`)
	}
	page(w, "Báo cáo KPI", `<div class="card"><h3>Báo cáo / KPI theo nhân viên</h3>
	<table><tr><th>Nhân viên</th><th>Hôm nay</th><th>7 ngày</th><th>Tháng này</th><th>Tổng cuộc</th><th>Tổng thời lượng</th><th>Quan trọng</th><th>Dung lượng</th><th>Theo ứng dụng</th></tr>`+rows.String()+`</table></div>`, true)
}

func (s *Server) webAudit(w http.ResponseWriter, r *http.Request) {
	if s.requireAdmin(w, r) == nil {
		return
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	var rows strings.Builder
	for i := len(s.db.Audit) - 1; i >= 0 && i >= len(s.db.Audit)-300; i-- {
		a := s.db.Audit[i]
		rows.WriteString(fmt.Sprintf("<tr><td>%s</td><td>%s</td><td><code>%s</code></td><td>%s</td><td>%s</td></tr>",
			fmtTime(a.Time), esc(a.Actor), esc(a.Action), esc(a.Detail), esc(a.IP)))
	}
	page(w, "Nhật ký thao tác", `<div class="card"><h3>Nhật ký thao tác (300 mục gần nhất)</h3>
	<table><tr><th>Thời gian</th><th>Người/máy</th><th>Hành động</th><th>Chi tiết</th><th>IP</th></tr>`+rows.String()+`</table></div>`, true)
}

func (s *Server) webSettings(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil {
		return
	}
	s.mu.Lock()
	backupPath, setAt := s.db.BackupPath, s.db.Admin.SetAt
	s.mu.Unlock()
	msg := ""
	switch r.URL.Query().Get("msg") {
	case "pw-ok":
		msg = `<div class="ok">✅ Đã đổi mật khẩu quản trị.</div>`
	case "backup-ok":
		msg = `<div class="ok">✅ Đã sao lưu xong: <code>` + esc(r.URL.Query().Get("dest")) + `</code></div>`
	case "backup-err":
		msg = `<div class="err">❌ Sao lưu lỗi: ` + esc(r.URL.Query().Get("err")) + `</div>`
	}
	page(w, "Cài đặt & Sao lưu", msg+fmt.Sprintf(`<div class="card"><h3>Đổi mật khẩu quản trị</h3>
	<p><small>Mật khẩu đặt lần cuối: %s. Máy chủ chỉ lưu bản băm có muối (PBKDF2), không lưu mật khẩu rõ.</small></p>
	<form method="post" action="/settings/password">%s
	<input type="password" name="current" placeholder="Mật khẩu hiện tại" required>
	<input type="password" name="password" placeholder="Mật khẩu mới (≥8 ký tự)" required>
	<button>Đổi mật khẩu</button></form></div>
	<div class="card"><h3>Sao lưu dữ liệu</h3>
	<p><small>Thư mục đích có thể là ổ đĩa/thư mục chia sẻ mạng, ví dụ Windows: <code>\\MAYCHU\backup\quangdev</code> hoặc <code>D:\SaoLuu</code>; Linux/VPS: <code>/mnt/backup/quangdev</code> (đã mount sẵn). Mỗi lần sao lưu tạo thư mục <code>quangdev-call-backup-YYYYMMDD-HHMMSS</code> chứa db.json + toàn bộ MP3.</small></p>
	<form method="post" action="/settings/backup">%s
	<input name="backupPath" placeholder="Đường dẫn thư mục sao lưu" value="%s" style="width:420px">
	<button>Sao lưu ngay</button></form>
	<p><a class="btn ghost" href="/settings/backup.zip">⬇ Xuất sao lưu .zip (tải về máy này)</a></p></div>
	<div class="card"><h3>Thông tin máy chủ</h3><p>Phiên bản <b>v%s</b> · Thư mục dữ liệu <code>%s</code> · Giới hạn tải lên %d MB/file.<br>
	<small>Mặc định máy chủ chỉ nghe localhost. Chạy LAN/VPS + HTTPS: xem README đi kèm gói cài.</small></p></div>`,
		fmtTime(setAt), csrfField(sess), csrfField(sess), esc(backupPath), version, esc(s.dataDir), s.maxUpload>>20), true)
	_ = strconv.Itoa // giữ import nếu cần mở rộng
}

func (s *Server) webChangePassword(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil || !s.checkCSRF(w, r, sess) {
		return
	}
	s.mu.Lock()
	ok := checkPassword(r.FormValue("current"), s.db.Admin.Salt, s.db.Admin.Hash)
	s.mu.Unlock()
	if !ok || len(r.FormValue("password")) < 8 {
		http.Error(w, "Mật khẩu hiện tại sai hoặc mật khẩu mới dưới 8 ký tự. Quay lại trang Cài đặt.", 400)
		return
	}
	salt, hash := hashPassword(r.FormValue("password"))
	s.mu.Lock()
	s.db.Admin = Admin{Salt: salt, Hash: hash, SetAt: nowMs()}
	s.auditLocked("admin", "password_change", "Đổi mật khẩu quản trị", clientIP(r))
	_ = s.saveLocked()
	s.mu.Unlock()
	http.Redirect(w, r, "/settings?msg=pw-ok", http.StatusSeeOther)
}

func (s *Server) webBackup(w http.ResponseWriter, r *http.Request) {
	sess := s.requireAdmin(w, r)
	if sess == nil || !s.checkCSRF(w, r, sess) {
		return
	}
	dest := strings.TrimSpace(r.FormValue("backupPath"))
	if dest == "" {
		http.Redirect(w, r, "/settings?msg=backup-err&err=Chua+nhap+duong+dan+sao+luu", http.StatusSeeOther)
		return
	}
	s.mu.Lock()
	s.db.BackupPath = dest
	_ = s.saveLocked()
	s.mu.Unlock()
	out, count, err := s.backupTo(dest)
	s.mu.Lock()
	if err != nil {
		s.auditLocked("admin", "backup_fail", err.Error(), clientIP(r))
	} else {
		s.auditLocked("admin", "backup", fmt.Sprintf("Sao lưu %d file tới %s", count, out), clientIP(r))
	}
	_ = s.saveLocked()
	s.mu.Unlock()
	if err != nil {
		http.Redirect(w, r, "/settings?msg=backup-err&err="+strings.ReplaceAll(err.Error(), " ", "+"), http.StatusSeeOther)
		return
	}
	http.Redirect(w, r, "/settings?msg=backup-ok&dest="+strings.ReplaceAll(out, " ", "+"), http.StatusSeeOther)
}

func (s *Server) webBackupZip(w http.ResponseWriter, r *http.Request) {
	if s.requireAdmin(w, r) == nil {
		return
	}
	s.mu.Lock()
	s.auditLocked("admin", "backup_zip", "Xuất sao lưu zip", clientIP(r))
	_ = s.saveLocked()
	s.mu.Unlock()
	s.exportZip(w, r)
}
