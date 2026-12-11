package main

import (
	"context"
	"encoding/json"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strings"
	"testing"
	"time"
)

func TestProfiles(t *testing.T) {
	input := `{"type":"vless","server":"127.0.0.1","server_port":80,"uuid":"11111111-2222-4333-8444-555555555555"}`
	p, e := parseProfile(input)
	if e != nil {
		t.Fatal(e)
	}
	b, e := config(p, 31283, "random-only")
	if e != nil {
		t.Fatal(e)
	}
	var generated object
	if e = json.Unmarshal(b, &generated); e != nil {
		t.Fatal(e)
	}
	in := generated["inbounds"].([]any)[0].(object)
	if in["listen"] != "127.0.0.1" || strings.Contains(string(b), `"direct"`) || !strings.Contains(string(b), "random-only") {
		t.Fatalf("unsafe routing config: %s", b)
	}
	for _, bad := range []string{
		`{"type":"direct","server":"127.0.0.1","server_port":80}`,
		`{"type":"ssh","server":"127.0.0.1","server_port":22,"user":"test","password":"test"}`,
		`{"type":"vless","server":"127.0.0.1","server_port":80,"uuid":"11111111-2222-4333-8444-555555555555","tls":{"insecure":true}}`,
		`{"type":"trojan","server":"127.0.0.1","server_port":1,"password":"x","private_key_path":"/tmp/key"}`,
	} {
		if _, e = parseProfile(bad); e == nil {
			t.Errorf("accepted disallowed profile")
		}
	}
}
func TestWrongArchiveRejected(t *testing.T) {
	dir := t.TempDir()
	a, ok := engineAsset("windows", "amd64")
	if !ok {
		t.Fatal("missing pin")
	}
	path := filepath.Join(dir, a.name)
	if e := os.WriteFile(path, []byte("not the official archive"), 0600); e != nil {
		t.Fatal(e)
	}
	if _, e := extractEngine(path, dir, a); e == nil || !strings.Contains(e.Error(), "SHA-256") {
		t.Fatalf("wrong archive handling: %v", e)
	}
}
func TestTransport(t *testing.T) {
	engine := os.Getenv("EMBER_TEST_ENGINE")
	if path := os.Getenv("EMBER_TEST_ARCHIVE"); path != "" {
		a, ok := engineAsset(testOS(), testArch())
		if !ok {
			t.Fatal("no archive pin for runner architecture")
		}
		var err error
		engine, err = extractEngine(path, t.TempDir(), a)
		if err != nil {
			t.Fatal(err)
		}
	}
	if engine == "" {
		t.Skip("set EMBER_TEST_ARCHIVE to the platform's pinned official archive (or EMBER_TEST_ENGINE to the local source test harness)")
	}
	engine, err := filepath.Abs(engine)
	if err != nil {
		t.Fatal(err)
	}
	target := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) { fmt.Fprint(w, "EmberRoute desktop loopback marker") }))
	defer target.Close()
	endpoint, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	port := endpoint.Addr().(*net.TCPAddr).Port
	_ = endpoint.Close()
	server := object{"log": object{"disabled": true}, "inbounds": []object{
		{"type": "shadowsocks", "listen": "127.0.0.1", "listen_port": port, "method": "aes-128-gcm", "password": "synthetic-fixture"},
	}, "outbounds": []object{{"type": "direct", "tag": "only-local"}}, "route": object{"rules": []object{{"ip_cidr": "127.0.0.1/32", "action": "route", "outbound": "only-local"}, {"action": "reject"}}}}
	work := t.TempDir()
	fp := filepath.Join(work, "fixture.json")
	raw, _ := json.Marshal(server)
	if err = os.WriteFile(fp, raw, 0600); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithTimeout(context.Background(), 25*time.Second)
	defer cancel()
	proc := exec.CommandContext(ctx, engine, "run", "-c", fp)
	proc.Dir = work
	if err = proc.Start(); err != nil {
		t.Fatal(err)
	}
	defer func() { _ = proc.Process.Kill(); _ = proc.Wait() }()
	address := fmt.Sprintf("127.0.0.1:%d", port)
	for i := 0; i < 80; i++ {
		c, e := net.DialTimeout("tcp", address, 50*time.Millisecond)
		if e == nil {
			_ = c.Close()
			break
		}
		if i == 79 {
			t.Fatal("fixture bind failed")
		}
		time.Sleep(50 * time.Millisecond)
	}
	p, _ := json.Marshal(object{"type": "shadowsocks", "server": "127.0.0.1", "server_port": port, "method": "aes-128-gcm", "password": "synthetic-fixture"})
	s := &supervisor{engine: engine}
	defer s.stop()
	result, err := s.start(string(p))
	if err != nil {
		t.Fatal(err)
	}
	pass := result["password"].(string)
	addr := result["address"].(string)
	if socksReady(addr, "wrong-secret") {
		t.Fatal("wrong password worked")
	}
	if !socksReady(addr, pass) {
		t.Fatal("generated password stopped working")
	}
	ur := &url.URL{Scheme: "socks5", Host: addr, User: url.UserPassword("ember", pass)}
	client := &http.Client{Timeout: 4 * time.Second, Transport: &http.Transport{Proxy: http.ProxyURL(ur)}}
	resp, err := client.Get(target.URL)
	if err != nil {
		t.Fatal(err)
	}
	b, err := io.ReadAll(resp.Body)
	_ = resp.Body.Close()
	if err != nil || string(b) != "EmberRoute desktop loopback marker" {
		t.Fatalf("unexpected result: %q, %v", b, err)
	}
	s.stop()
	if socksReady(addr, pass) {
		t.Fatal("proxy survived Stop")
	}
}

func testOS() string   { return runtime.GOOS }
func testArch() string { return runtime.GOARCH }
