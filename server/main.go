// QuangDev Call Server v0.6 — máy chủ quản lý tập trung cho QuangDev Call Manager.
// Chỉ dùng thư viện chuẩn Go: một file chạy Windows + Linux/VPS, không cần cài thêm.
// Dữ liệu: JSON (data/db.json) + file MP3 theo nhân viên/tháng (data/files/...).
// Không có mật khẩu/credential nào trong mã nguồn: quản trị đặt mật khẩu lần đầu chạy.
package main

import (
	"archive/zip"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/hex"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"sync"
	"time"
)

const version = "0.6.0"

// ---------- Dữ liệu ----------
type Admin struct {
	Salt  string `json:"salt,omitempty"`
	Hash  string `json:"hash,omitempty"`
	SetAt int64  `json:"setAt,omitempty"`
}
type Device struct {
	ID            string `json:"id"`
	EmployeeCode  string `json:"employeeCode"`
	EmployeeName  string `json:"employeeName"`
	Department    string `json:"department,omitempty"`
	DeviceName    string `json:"deviceName,omitempty"`
	Model         string `json:"model,omitempty"`
	AppVersion    string `json:"appVersion,omitempty"`
	PairHash      string `json:"pairHash,omitempty"` // hash mã kết nối, mã gốc chỉ hiện 1 lần
	PairExpiresAt int64  `json:"pairExpiresAt,omitempty"`
	TokenHash     string `json:"tokenHash,omitempty"` // hash token máy
	Enrolled      bool   `json:"enrolled"`
	Revoked       bool   `json:"revoked"`
	CreatedAt     int64  `json:"createdAt"`
	EnrolledAt    int64  `json:"enrolledAt,omitempty"`
	LastSeenAt    int64  `json:"lastSeenAt,omitempty"`
	StorageFree   int64  `json:"storageFreeBytes,omitempty"`
	StorageTotal  int64  `json:"storageTotalBytes,omitempty"`
	Battery       int    `json:"batteryPercent,omitempty"`
	LastIP        string `json:"lastIp,omitempty"`
}
type Record struct {
	ID             string `json:"id"`
	ClientRecordID string `json:"clientRecordId"`
	DeviceID       string `json:"deviceId"`
	EmployeeCode   string `json:"employeeCode"`
	EmployeeName   string `json:"employeeName"`
	App            string `json:"app"`
	Contact        string `json:"contact,omitempty"`
	Number         string `json:"number,omitempty"`
	Direction      string `json:"direction,omitempty"`
	StartedAt      int64  `json:"startedAt"` // epoch ms
	DurationSec    int64  `json:"durationSec"`
	Kind           string `json:"kind"` // audio|log
	FileRel        string `json:"fileRel,omitempty"`
	FileSize       int64  `json:"fileSize"`
	Note           string `json:"note,omitempty"`
	Tag            string `json:"tag,omitempty"`
	Important      bool   `json:"important,omitempty"`
	Transcript     string `json:"transcript,omitempty"`
	Summary        string `json:"summary,omitempty"`
	Encrypted      bool   `json:"encrypted,omitempty"` // file đã mã hoá AES-GCM phía app, lưu nguyên trạng
	EncAlg         string `json:"encAlg,omitempty"`
	UploadedAt     int64  `json:"uploadedAt"`
}
type Audit struct {
	Time   int64  `json:"time"`
	Actor  string `json:"actor"`
	Action string `json:"action"`
	Detail string `json:"detail,omitempty"`
	IP     string `json:"ip,omitempty"`
}
type DB struct {
	Admin      Admin     `json:"admin"`
	BackupPath string    `json:"backupPath,omitempty"`
	Devices    []*Device `json:"devices"`
	Records    []*Record `json:"records"`
	Audit      []*Audit  `json:"audit"`
}

type Server struct {
	mu         sync.Mutex
	db         *DB
	dataDir    string
	maxUpload  int64
	sessions   map[string]*session
	loginFail  map[string]*failInfo
	enrollFail map[string]*failInfo
}
type session struct {
	expires time.Time
	csrf    string
}
type failInfo struct {
	count     int
	lockedTil time.Time
}

func nowMs() int64 { return time.Now().UnixMilli() }
func randHex(n int) string {
	b := make([]byte, n)
	if _, err := rand.Read(b); err != nil {
		panic(err)
	}
	return hex.EncodeToString(b)
}
func hashToken(s string) string {
	h := sha256.Sum256([]byte(s))
	return hex.EncodeToString(h[:])
}

// PBKDF2-HMAC-SHA256 tự cài (thư viện chuẩn) cho mật khẩu quản trị.
func pbkdf2(password, salt []byte, iter, keyLen int) []byte {
	hLen := 32
	numBlocks := (keyLen + hLen - 1) / hLen
	var dk []byte
	for block := 1; block <= numBlocks; block++ {
		mac := hmac.New(sha256.New, password)
		mac.Write(salt)
		mac.Write([]byte{byte(block >> 24), byte(block >> 16), byte(block >> 8), byte(block)})
		u := mac.Sum(nil)
		t := make([]byte, len(u))
		copy(t, u)
		for i := 1; i < iter; i++ {
			mac = hmac.New(sha256.New, password)
			mac.Write(u)
			u = mac.Sum(nil)
			for j := range t {
				t[j] ^= u[j]
			}
		}
		dk = append(dk, t...)
	}
	return dk[:keyLen]
}
func hashPassword(pw string) (salt, hash string) {
	salt = randHex(16)
	sb, _ := hex.DecodeString(salt)
	return salt, hex.EncodeToString(pbkdf2([]byte(pw), sb, 120000, 32))
}
func checkPassword(pw, salt, hash string) bool {
	sb, err := hex.DecodeString(salt)
	if err != nil {
		return false
	}
	got := hex.EncodeToString(pbkdf2([]byte(pw), sb, 120000, 32))
	return subtle.ConstantTimeCompare([]byte(got), []byte(hash)) == 1
}

var safeRe = regexp.MustCompile(`[^A-Za-z0-9._-]+`)

func safeName(s, fallback string) string {
	s = strings.Trim(safeRe.ReplaceAllString(strings.TrimSpace(s), "-"), "-.")
	if s == "" {
		return fallback
	}
	if len(s) > 60 {
		s = s[:60]
	}
	return s
}

// isMP3 kiểm tra header: thẻ ID3v2 hoặc khung MPEG audio (sync 0xFFE*).
func isMP3(head []byte) bool {
	if len(head) >= 3 && string(head[:3]) == "ID3" {
		return true
	}
	if len(head) >= 2 && head[0] == 0xFF && (head[1]&0xE0) == 0xE0 && (head[1]&0x18) != 0x08 && (head[1]&0x06) != 0 {
		return true
	}
	return false
}

func (s *Server) dbPath() string { return filepath.Join(s.dataDir, "db.json") }
func (s *Server) load() error {
	if err := os.MkdirAll(filepath.Join(s.dataDir, "files"), 0o700); err != nil {
		return err
	}
	b, err := os.ReadFile(s.dbPath())
	if os.IsNotExist(err) {
		s.db = &DB{Devices: []*Device{}, Records: []*Record{}, Audit: []*Audit{}}
		return s.saveLocked()
	}
	if err != nil {
		return err
	}
	s.db = &DB{}
	if err := json.Unmarshal(b, s.db); err != nil {
		return fmt.Errorf("db.json hỏng: %w", err)
	}
	if s.db.Devices == nil {
		s.db.Devices = []*Device{}
	}
	if s.db.Records == nil {
		s.db.Records = []*Record{}
	}
	if s.db.Audit == nil {
		s.db.Audit = []*Audit{}
	}
	return nil
}

// saveLocked: gọi khi đang giữ s.mu (hoặc lúc khởi động). Ghi nguyên tử qua file tạm.
func (s *Server) saveLocked() error {
	b, err := json.Marshal(s.db)
	if err != nil {
		return err
	}
	tmp := s.dbPath() + ".tmp"
	f, err := os.OpenFile(tmp, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	if _, err := f.Write(b); err != nil {
		f.Close()
		return err
	}
	if err := f.Sync(); err != nil {
		f.Close()
		return err
	}
	if err := f.Close(); err != nil {
		return err
	}
	return os.Rename(tmp, s.dbPath())
}
func (s *Server) auditLocked(actor, action, detail, ip string) {
	s.db.Audit = append(s.db.Audit, &Audit{Time: nowMs(), Actor: actor, Action: action, Detail: detail, IP: ip})
	if len(s.db.Audit) > 5000 {
		s.db.Audit = s.db.Audit[len(s.db.Audit)-5000:]
	}
}
func clientIP(r *http.Request) string {
	// Mặc định KHÔNG tin X-Forwarded-For (kẻ tấn công tự đặt được để né khoá
	// đăng nhập). Chỉ tin khi quản trị đặt TRUST_PROXY=1 sau reverse proxy tin cậy.
	if os.Getenv("TRUST_PROXY") == "1" {
		if x := r.Header.Get("X-Forwarded-For"); x != "" {
			return strings.TrimSpace(strings.Split(x, ",")[0])
		}
	}
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}
func writeJSON(w http.ResponseWriter, code int, v any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(code)
	_ = json.NewEncoder(w).Encode(v)
}
func apiErr(w http.ResponseWriter, code int, msg string) {
	writeJSON(w, code, map[string]any{"ok": false, "error": msg})
}

// ---------- Xác thực máy ----------
func (s *Server) deviceFromRequest(r *http.Request) *Device {
	auth := r.Header.Get("Authorization")
	if !strings.HasPrefix(auth, "Bearer ") {
		return nil
	}
	h := hashToken(strings.TrimSpace(strings.TrimPrefix(auth, "Bearer ")))
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, d := range s.db.Devices {
		if d.TokenHash != "" && subtle.ConstantTimeCompare([]byte(d.TokenHash), []byte(h)) == 1 {
			if d.Revoked {
				return nil
			}
			cp := *d // bản copy: tránh race với heartbeat/revoke ghi đồng thời
			return &cp
		}
	}
	return nil
}
func (s *Server) touchDevice(d *Device, r *http.Request) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, real := range s.db.Devices {
		if real.ID == d.ID && !real.Revoked {
			real.LastSeenAt = nowMs()
			real.LastIP = clientIP(r)
		}
	}
	// Không ghi lại toàn bộ DB cho mỗi lần chạm: LastSeenAt lưu kèm lần ghi kế tiếp.
}

// ---------- API cho app Android ----------
func (s *Server) apiHealth(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, map[string]any{"ok": true, "service": "QuangDevCallServer", "version": version, "serverTime": nowMs()})
}

type enrollReq struct {
	PairCode   string `json:"pairCode"`
	DeviceName string `json:"deviceName"`
	Model      string `json:"model"`
	AppVersion string `json:"appVersion"`
}

func normalizePairCode(c string) string {
	c = strings.ToUpper(strings.TrimSpace(c))
	c = strings.ReplaceAll(c, "-", "")
	c = strings.ReplaceAll(c, " ", "")
	return c
}

func (s *Server) apiEnroll(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		apiErr(w, 405, "Chỉ dùng POST")
		return
	}
	var req enrollReq
	if err := json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&req); err != nil {
		apiErr(w, 400, "JSON không hợp lệ")
		return
	}
	ip := clientIP(r)
	s.mu.Lock()
	if fi := s.enrollFail[ip]; fi != nil && time.Now().Before(fi.lockedTil) {
		s.mu.Unlock()
		apiErr(w, 429, "Thử mã kết nối sai quá nhiều lần. Thử lại sau ít phút.")
		return
	}
	s.mu.Unlock()
	code := normalizePairCode(req.PairCode)
	if len(code) < 8 {
		apiErr(w, 400, "Thiếu mã kết nối")
		return
	}
	h := hashToken(code)
	s.mu.Lock()
	defer s.mu.Unlock()
	var dev *Device
	for _, d := range s.db.Devices {
		if d.PairHash != "" && subtle.ConstantTimeCompare([]byte(d.PairHash), []byte(h)) == 1 {
			dev = d
			break
		}
	}
	if dev == nil || dev.Revoked || dev.PairExpiresAt < nowMs() {
		// Giới hạn dò mã theo IP; không ghi DB cho từng lần sai (tránh DoS đĩa).
		if s.enrollFail == nil {
			s.enrollFail = map[string]*failInfo{}
		}
		if s.enrollFail[ip] == nil {
			s.enrollFail[ip] = &failInfo{}
		}
		s.enrollFail[ip].count++
		if s.enrollFail[ip].count >= 10 {
			s.enrollFail[ip].lockedTil = time.Now().Add(15 * time.Minute)
			s.enrollFail[ip].count = 0
		}
		apiErr(w, 401, "Mã kết nối sai, đã dùng hoặc đã hết hạn. Nhờ quản trị tạo mã mới.")
		return
	}
	delete(s.enrollFail, ip)
	token := randHex(32)
	dev.TokenHash = hashToken(token)
	dev.PairHash = "" // mã dùng một lần
	dev.Enrolled = true
	dev.EnrolledAt = nowMs()
	dev.LastSeenAt = nowMs()
	dev.LastIP = clientIP(r)
	if req.DeviceName != "" {
		dev.DeviceName = req.DeviceName
	}
	if req.Model != "" {
		dev.Model = req.Model
	}
	if req.AppVersion != "" {
		dev.AppVersion = req.AppVersion
	}
	s.auditLocked(dev.EmployeeCode, "enroll", "Máy đăng ký: "+dev.EmployeeName+" ("+dev.Model+")", clientIP(r))
	if err := s.saveLocked(); err != nil {
		apiErr(w, 500, "Lỗi lưu dữ liệu máy chủ")
		return
	}
	writeJSON(w, 200, map[string]any{
		"ok": true, "deviceId": dev.ID, "token": token,
		"employeeCode": dev.EmployeeCode, "employeeName": dev.EmployeeName, "department": dev.Department,
		"serverTime": nowMs(), "version": version,
	})
}

type heartbeatReq struct {
	AppVersion   string `json:"appVersion"`
	Model        string `json:"model"`
	DeviceName   string `json:"deviceName"`
	StorageFree  int64  `json:"storageFreeBytes"`
	StorageTotal int64  `json:"storageTotalBytes"`
	Battery      int    `json:"batteryPercent"`
}

func (s *Server) apiHeartbeat(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		apiErr(w, 405, "Chỉ dùng POST")
		return
	}
	dev := s.deviceFromRequest(r)
	if dev == nil {
		apiErr(w, 401, "Token máy không hợp lệ hoặc đã bị thu hồi")
		return
	}
	var req heartbeatReq
	_ = json.NewDecoder(io.LimitReader(r.Body, 64<<10)).Decode(&req)
	s.mu.Lock()
	for _, real := range s.db.Devices {
		if real.ID == dev.ID && !real.Revoked {
			real.LastSeenAt = nowMs()
			real.LastIP = clientIP(r)
			if req.AppVersion != "" {
				real.AppVersion = req.AppVersion
			}
			if req.Model != "" {
				real.Model = req.Model
			}
			if req.DeviceName != "" {
				real.DeviceName = req.DeviceName
			}
			if req.StorageTotal > 0 {
				real.StorageFree, real.StorageTotal = req.StorageFree, req.StorageTotal
			}
			if req.Battery > 0 {
				real.Battery = req.Battery
			}
		}
	}
	s.mu.Unlock()
	writeJSON(w, 200, map[string]any{"ok": true, "serverTime": nowMs(), "deviceId": dev.ID, "revoked": false})
}

func (s *Server) apiMe(w http.ResponseWriter, r *http.Request) {
	dev := s.deviceFromRequest(r)
	if dev == nil {
		apiErr(w, 401, "Token máy không hợp lệ hoặc đã bị thu hồi")
		return
	}
	s.touchDevice(dev, r)
	writeJSON(w, 200, map[string]any{"ok": true, "deviceId": dev.ID, "employeeCode": dev.EmployeeCode,
		"employeeName": dev.EmployeeName, "department": dev.Department, "serverTime": nowMs()})
}

type recordMeta struct {
	ClientRecordID string `json:"clientRecordId"`
	App            string `json:"app"`
	Contact        string `json:"contact"`
	Number         string `json:"number"`
	Direction      string `json:"direction"`
	StartedAt      int64  `json:"startedAt"`
	DurationSec    int64  `json:"durationSec"`
	Kind           string `json:"kind"`
	Note           string `json:"note"`
	Tag            string `json:"tag"`
	Important      bool   `json:"important"`
	Transcript     string `json:"transcript"`
	Summary        string `json:"summary"`
	Encrypted      bool   `json:"encrypted"`
	EncAlg         string `json:"encAlg"` // ví dụ "AES-GCM"
}

// POST /api/v1/records — multipart/form-data: metadata (JSON) + file (MP3, tuỳ chọn nếu kind=log)
func (s *Server) apiUploadRecord(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		apiErr(w, 405, "Chỉ dùng POST")
		return
	}
	dev := s.deviceFromRequest(r)
	if dev == nil {
		apiErr(w, 401, "Token máy không hợp lệ hoặc đã bị thu hồi")
		return
	}
	r.Body = http.MaxBytesReader(w, r.Body, s.maxUpload+(1<<20))
	if err := r.ParseMultipartForm(8 << 20); err != nil {
		apiErr(w, 413, "File quá lớn hoặc form không hợp lệ (giới hạn "+strconv.FormatInt(s.maxUpload>>20, 10)+" MB)")
		return
	}
	defer func() {
		if r.MultipartForm != nil {
			r.MultipartForm.RemoveAll() // xoá file tạm multipart, tránh đầy đĩa
		}
	}()
	metaRaw := r.FormValue("metadata")
	if len(metaRaw) > 256<<10 {
		apiErr(w, 413, "metadata quá lớn")
		return
	}
	var meta recordMeta
	if err := json.Unmarshal([]byte(metaRaw), &meta); err != nil {
		apiErr(w, 400, "Thiếu/sai trường metadata (JSON)")
		return
	}
	if meta.ClientRecordID == "" {
		apiErr(w, 400, "metadata.clientRecordId là bắt buộc (để chống tải trùng)")
		return
	}
	if meta.App == "" {
		meta.App = "Điện thoại"
	}
	if meta.Kind == "" {
		meta.Kind = "audio"
	}
	if meta.Kind != "audio" && meta.Kind != "log" {
		apiErr(w, 400, "metadata.kind chỉ nhận audio hoặc log")
		return
	}
	if len(meta.ClientRecordID) > 128 || len(meta.Contact) > 200 || len(meta.Number) > 64 ||
		len(meta.Transcript) > 200000 || len(meta.Summary) > 20000 || len(meta.Note) > 5000 {
		apiErr(w, 413, "Trường metadata vượt giới hạn độ dài")
		return
	}
	if meta.DurationSec < 0 {
		meta.DurationSec = 0
	}
	if meta.DurationSec > 86400 {
		meta.DurationSec = 86400
	}
	if meta.StartedAt <= 0 || meta.StartedAt > nowMs()+86400000 || meta.StartedAt < nowMs()-10*365*86400000 {
		meta.StartedAt = nowMs()
	}
	if meta.Encrypted && meta.EncAlg != "" && meta.EncAlg != "AES-GCM" {
		apiErr(w, 400, "encAlg không hỗ trợ")
		return
	}
	// Chống trùng: cùng máy + clientRecordId đã có -> trả bản cũ.
	s.mu.Lock()
	for _, rec := range s.db.Records {
		if rec.DeviceID == dev.ID && rec.ClientRecordID == meta.ClientRecordID {
			s.mu.Unlock()
			writeJSON(w, 200, map[string]any{"ok": true, "duplicate": true, "recordId": rec.ID, "uploadedAt": rec.UploadedAt})
			return
		}
	}
	s.mu.Unlock()

	rec := &Record{
		ID: randHex(8), ClientRecordID: meta.ClientRecordID, DeviceID: dev.ID,
		EmployeeCode: dev.EmployeeCode, EmployeeName: dev.EmployeeName,
		App: meta.App, Contact: meta.Contact, Number: meta.Number, Direction: meta.Direction,
		StartedAt: meta.StartedAt, DurationSec: meta.DurationSec, Kind: meta.Kind,
		Note: meta.Note, Tag: meta.Tag, Important: meta.Important,
		Transcript: meta.Transcript, Summary: meta.Summary,
		Encrypted: meta.Encrypted, EncAlg: meta.EncAlg, UploadedAt: nowMs(),
	}
	file, _, err := r.FormFile("file")
	if err == nil {
		defer file.Close()
		head := make([]byte, 512)
		n, _ := io.ReadFull(file, head)
		head = head[:n]
		if meta.Encrypted {
			if meta.EncAlg == "" {
				rec.EncAlg = "AES-GCM"
			}
			if n < 28 {
				apiErr(w, 400, "File mã hoá quá ngắn (cần nonce + dữ liệu + thẻ GCM)")
				return
			}
		} else if !isMP3(head) {
			apiErr(w, 415, "File không phải MP3 (header không hợp lệ). Nếu đã mã hoá, đặt metadata.encrypted=true")
			return
		}
		month := time.UnixMilli(meta.StartedAt).Format("2006-01")
		ext := ".mp3"
		if meta.Encrypted {
			ext = ".mp3.enc"
		}
		rel := filepath.Join(safeName(dev.EmployeeCode, "nhan-vien"), month, rec.ID+ext)
		abs := filepath.Join(s.dataDir, "files", rel)
		if err := os.MkdirAll(filepath.Dir(abs), 0o700); err != nil {
			apiErr(w, 500, "Không tạo được thư mục lưu")
			return
		}
		out, err := os.OpenFile(abs+".part", os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
		if err != nil {
			apiErr(w, 500, "Không ghi được file")
			return
		}
		written, err := out.Write(head)
		var copied int64
		if err == nil {
			copied, err = io.Copy(out, io.LimitReader(file, s.maxUpload))
		}
		out.Close()
		total := int64(written) + copied
		if err != nil || total > s.maxUpload {
			os.Remove(abs + ".part")
			apiErr(w, 413, "File vượt giới hạn dung lượng")
			return
		}
		if err := os.Rename(abs+".part", abs); err != nil {
			apiErr(w, 500, "Không hoàn tất lưu file")
			return
		}
		rec.FileRel = filepath.ToSlash(rel)
		rec.FileSize = total
	} else if meta.Kind != "log" {
		apiErr(w, 400, "Thiếu trường file (MP3). Chỉ kind=log mới được gửi không file")
		return
	}
	s.mu.Lock()
	// Kiểm tra lại dưới khoá: chống trùng khi hai request đồng thời và
	// máy bị thu hồi trong lúc đang tải file.
	revoked := true
	for _, real := range s.db.Devices {
		if real.ID == dev.ID && !real.Revoked {
			revoked = false
			real.LastSeenAt = nowMs()
		}
	}
	dup := false
	for _, existing := range s.db.Records {
		if existing.DeviceID == dev.ID && existing.ClientRecordID == meta.ClientRecordID {
			dup = true
			break
		}
	}
	if revoked || dup {
		s.mu.Unlock()
		if rec.FileRel != "" {
			os.Remove(filepath.Join(s.dataDir, "files", filepath.FromSlash(rec.FileRel)))
		}
		if dup {
			writeJSON(w, 200, map[string]any{"ok": true, "duplicate": true})
		} else {
			apiErr(w, 401, "Máy đã bị thu hồi")
		}
		return
	}
	s.db.Records = append(s.db.Records, rec)
	s.auditLocked(dev.EmployeeCode, "upload", fmt.Sprintf("%s · %d giây · %d byte%s", rec.App, rec.DurationSec, rec.FileSize, map[bool]string{true: " · mã hoá", false: ""}[rec.Encrypted]), clientIP(r))
	err = s.saveLocked()
	if err != nil {
		s.db.Records = s.db.Records[:len(s.db.Records)-1] // rollback RAM
	}
	s.mu.Unlock()
	if err != nil {
		if rec.FileRel != "" {
			os.Remove(filepath.Join(s.dataDir, "files", filepath.FromSlash(rec.FileRel)))
		}
		apiErr(w, 500, "Lỗi lưu dữ liệu máy chủ")
		return
	}
	writeJSON(w, 201, map[string]any{"ok": true, "recordId": rec.ID, "uploadedAt": rec.UploadedAt, "fileSize": rec.FileSize, "encrypted": rec.Encrypted})
}

// GET /api/v1/sync?since=<epochMs> — trạng thái đồng bộ của chính máy này.
func (s *Server) apiSync(w http.ResponseWriter, r *http.Request) {
	dev := s.deviceFromRequest(r)
	if dev == nil {
		apiErr(w, 401, "Token máy không hợp lệ hoặc đã bị thu hồi")
		return
	}
	since, _ := strconv.ParseInt(r.URL.Query().Get("since"), 10, 64)
	s.touchDevice(dev, r)
	s.mu.Lock()
	defer s.mu.Unlock()
	type item struct {
		ClientRecordID string `json:"clientRecordId"`
		RecordID       string `json:"recordId"`
		UploadedAt     int64  `json:"uploadedAt"`
		FileSize       int64  `json:"fileSize"`
		Encrypted      bool   `json:"encrypted"`
	}
	items := []item{}
	for _, rec := range s.db.Records {
		if rec.DeviceID == dev.ID && rec.UploadedAt >= since {
			items = append(items, item{rec.ClientRecordID, rec.ID, rec.UploadedAt, rec.FileSize, rec.Encrypted})
		}
	}
	sort.Slice(items, func(i, j int) bool { return items[i].UploadedAt < items[j].UploadedAt })
	if len(items) > 1000 {
		items = items[len(items)-1000:]
	}
	writeJSON(w, 200, map[string]any{"ok": true, "serverTime": nowMs(), "records": items})
}

// ---------- Sao lưu ----------
func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	if err := os.MkdirAll(filepath.Dir(dst), 0o700); err != nil {
		return err
	}
	out, err := os.OpenFile(dst, os.O_CREATE|os.O_WRONLY|os.O_TRUNC, 0o600)
	if err != nil {
		return err
	}
	_, err = io.Copy(out, in)
	cerr := out.Close()
	if err != nil {
		return err
	}
	return cerr
}

// backupTo sao chép db.json + files/ sang thư mục đích (đường dẫn thường hoặc UNC \\may\chia-se).
func (s *Server) backupTo(destRoot string) (string, int, error) {
	absData, _ := filepath.Abs(s.dataDir)
	absDest, _ := filepath.Abs(destRoot)
	if absDest == absData || strings.HasPrefix(absDest, absData+string(os.PathSeparator)) {
		return "", 0, fmt.Errorf("thư mục sao lưu không được nằm trong thư mục dữ liệu")
	}
	stamp := time.Now().Format("20060102-150405") + "-" + randHex(3)
	dest := filepath.Join(destRoot, "quangdev-call-backup-"+stamp)
	count := 0
	err := filepath.Walk(s.dataDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || info.Mode()&os.ModeSymlink != 0 ||
			strings.HasSuffix(path, ".part") || strings.HasSuffix(path, ".tmp") {
			return err
		}
		rel, _ := filepath.Rel(s.dataDir, path)
		if err := copyFile(path, filepath.Join(dest, rel)); err != nil {
			return err
		}
		count++
		return nil
	})
	return dest, count, err
}

func (s *Server) exportZip(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "application/zip")
	w.Header().Set("Content-Disposition", "attachment; filename=quangdev-call-backup-"+time.Now().Format("20060102-150405")+".zip")
	zw := zip.NewWriter(w)
	defer zw.Close()
	_ = filepath.Walk(s.dataDir, func(path string, info os.FileInfo, err error) error {
		if err != nil || info.IsDir() || info.Mode()&os.ModeSymlink != 0 ||
			strings.HasSuffix(path, ".part") || strings.HasSuffix(path, ".tmp") {
			return nil
		}
		rel, _ := filepath.Rel(s.dataDir, path)
		fw, err := zw.Create(filepath.ToSlash(rel))
		if err != nil {
			return nil
		}
		f, err := os.Open(path)
		if err != nil {
			return nil
		}
		_, _ = io.Copy(fw, f)
		f.Close()
		return nil
	})
}

func main() {
	addr := flag.String("addr", "127.0.0.1:8765", "Địa chỉ nghe (mặc định chỉ localhost; LAN dùng 0.0.0.0:8765, xem README)")
	data := flag.String("data", "data", "Thư mục dữ liệu (db.json + files/)")
	maxMB := flag.Int64("max-upload-mb", 200, "Giới hạn dung lượng một file tải lên (MB)")
	flag.Parse()
	if *maxMB < 1 || *maxMB > 2048 {
		log.Fatal("-max-upload-mb phải trong khoảng 1..2048")
	}
	s := &Server{dataDir: *data, maxUpload: *maxMB << 20, sessions: map[string]*session{},
		loginFail: map[string]*failInfo{}, enrollFail: map[string]*failInfo{}}
	if err := s.load(); err != nil {
		log.Fatal(err)
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/v1/health", s.apiHealth)
	mux.HandleFunc("/api/v1/enroll", s.apiEnroll)
	mux.HandleFunc("/api/v1/heartbeat", s.apiHeartbeat)
	mux.HandleFunc("/api/v1/me", s.apiMe)
	mux.HandleFunc("/api/v1/records", s.apiUploadRecord)
	mux.HandleFunc("/api/v1/sync", s.apiSync)
	s.registerWeb(mux)
	srv := &http.Server{Addr: *addr, Handler: securityHeaders(mux),
		ReadHeaderTimeout: 15 * time.Second, IdleTimeout: 120 * time.Second,
		MaxHeaderBytes: 64 << 10}
	log.Printf("QuangDev Call Server v%s nghe tại http://%s (dữ liệu: %s)", version, *addr, *data)
	if strings.HasPrefix(*addr, "127.0.0.1") || strings.HasPrefix(*addr, "localhost") {
		log.Printf("Đang chỉ nghe localhost. Muốn máy nhân viên kết nối qua LAN/VPS: xem README (mục Triển khai + HTTPS).")
	}
	log.Fatal(srv.ListenAndServe())
}

func securityHeaders(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("X-Frame-Options", "DENY")
		w.Header().Set("Referrer-Policy", "no-referrer")
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; style-src 'unsafe-inline'; media-src 'self'")
		next.ServeHTTP(w, r)
	})
}
