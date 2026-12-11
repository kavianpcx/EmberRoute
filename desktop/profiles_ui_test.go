package main

import (
	"encoding/base64"
	"encoding/json"
	"strings"
	"testing"

	"github.com/skip2/go-qrcode"
)

const sampleUUID = "00112233-4455-6677-8899-aabbccddeeff"
const sampleVLESS = "vless://" + sampleUUID + "@example.invalid:443?security=tls&type=ws&path=%2Fa#Example"

func TestShareImportAndCollections(t *testing.T) {
	ss := "ss://" + base64.RawURLEncoding.EncodeToString([]byte("aes-128-gcm:synthetic-secret")) + "@example.invalid:8388#SS"
	vmess := "vmess://" + base64.StdEncoding.EncodeToString([]byte(`{"add":"example.invalid","port":"443","id":"`+sampleUUID+`","tls":"tls","net":"tcp","ps":"Local test"}`))
	trojan := "trojan://fake-credential@example.invalid:443?security=tls#Test"
	payload := sampleVLESS + "\n" + ss + "\n" + vmess + "\n" + trojan + "\n" + sampleVLESS + "\n"
	profiles, err := parseCollection(base64.StdEncoding.EncodeToString([]byte(payload)))
	if err != nil || len(profiles) != 4 {
		t.Fatalf("import = %d, %v", len(profiles), err)
	}
	for i, kind := range []string{"vless", "shadowsocks", "vmess", "trojan"} {
		if profiles[i].Kind != kind || profiles[i].Link == "" {
			t.Fatalf("mismatch at %d", i)
		}
		if _, err := parseProfile(profiles[i].Config); err != nil {
			t.Fatalf("invalid normalized config: %v", err)
		}
	}
	if profiles[0].Name != "Example" || !strings.Contains(profiles[0].Config, `"path": "/a"`) {
		t.Fatal("missing title or transport")
	}
	jsonGroup, _ := json.Marshal([]json.RawMessage{json.RawMessage(profiles[0].Config), json.RawMessage(profiles[1].Config)})
	if profiles, err := parseCollection(string(jsonGroup)); err != nil || len(profiles) != 2 {
		t.Fatal("JSON collection failed")
	}
	png, err := qrcode.Encode(profiles[0].Link, qrcode.Medium, 360)
	if err != nil || !strings.HasPrefix(string(png), "\x89PNG\r\n\x1a\n") {
		t.Fatal("failed to generate QR locally")
	}
}

func TestImportRejectsNetworkAndUnmanagedInputs(t *testing.T) {
	for _, bad := range []string{
		"https://example.invalid/subscription",
		"vless://" + sampleUUID + "@example.invalid:443?security=reality",
		"vless://" + sampleUUID + "@example.invalid:443?type=grpc",
		"vless://" + sampleUUID + "@example.invalid:443?security=tls&security=none",
		"trojan://test@example.invalid:443?security=none",
		`{"type":"trojan","server":"example.invalid","server_port":443,"password":"test","tls":{"insecure":true}}`,
		`{"type":"ssh","server":"example.invalid","server_port":22,"user":"test","password":"test"}`,
		strings.Repeat("x", configLimit+1),
	} {
		if _, err := parseCollection(bad); err == nil {
			t.Errorf("accepted unmanaged input")
		}
	}
}
