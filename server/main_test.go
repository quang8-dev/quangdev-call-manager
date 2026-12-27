package main

import "testing"

func TestPasswordHash(t *testing.T) {
	salt, hash := hashPassword("mat-khau-thu-nghiem")
	if !checkPassword("mat-khau-thu-nghiem", salt, hash) {
		t.Fatal("mật khẩu đúng phải khớp")
	}
	if checkPassword("sai-mat-khau", salt, hash) {
		t.Fatal("mật khẩu sai không được khớp")
	}
}
func TestIsMP3(t *testing.T) {
	if !isMP3([]byte("ID3\x03\x00\x00\x00")) {
		t.Fatal("ID3 phải là MP3")
	}
	if !isMP3([]byte{0xFF, 0xFB, 0x90, 0x00}) {
		t.Fatal("khung MPEG phải là MP3")
	}
	if isMP3([]byte("hello world")) {
		t.Fatal("văn bản không phải MP3")
	}
}
func TestNormalizePairCode(t *testing.T) {
	if normalizePairCode(" ab12-cd34-ef56 ") != "AB12CD34EF56" {
		t.Fatal("chuẩn hoá mã kết nối sai")
	}
}
