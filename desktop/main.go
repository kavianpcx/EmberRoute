package main

import (
	"context"
	"crypto/subtle"
	_ "embed"
	"encoding/base64"
	"encoding/json"
	"flag"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"os/exec"
	"os/signal"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"github.com/skip2/go-qrcode"
)

//go:embed index.html
var page string

type child struct {
	cmd                    *exec.Cmd
	dir, address, password string
	done                   chan struct{}
}
type supervisor struct {
	mu     sync.Mutex
	engine string
	active *child
}

func (s *supervisor) state() object {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.active == nil {
		return object{"state": "Disconnected"}
	}
	return object{"state": "Listening", "address": s.active.address, "username": "ember", "password": s.active.password}
}

func (s *supervisor) stop() {
	s.mu.Lock()
	c := s.active
	s.mu.Unlock()
	if c != nil {
		_ = c.cmd.Process.Kill()
		<-c.done
	}
}
func (s *supervisor) start(profile string) (object, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.active != nil {
		return nil, fmt.Errorf("stop the current proxy first")
	}
	p, err := parseProfile(profile)
	if err != nil {
		return nil, err
	}
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return nil, err
	}
	port := l.Addr().(*net.TCPAddr).Port
	_ = l.Close()
	secret := randomText(16)
	data, err := config(p, port, secret)
	if err != nil {
		return nil, err
	}
	dir, err := os.MkdirTemp("", "emberroute-profile-")
	if err != nil {
		return nil, err
	}
	file := filepath.Join(dir, "profile.json")
	if err = os.WriteFile(file, data, 0600); err != nil {
		os.RemoveAll(dir)
		return nil, err
	}
	guard, cancel := context.WithTimeout(context.Background(), 12*time.Second)
	defer cancel()
	chk := exec.CommandContext(guard, s.engine, "check", "-c", file)
	chk.Dir = dir
	if err := chk.Run(); err != nil {
		os.RemoveAll(dir)
		return nil, fmt.Errorf("the pinned engine rejected the profile")
	}
	cmd := exec.Command(s.engine, "run", "-c", file)
	cmd.Dir = dir
	if err := cmd.Start(); err != nil {
		os.RemoveAll(dir)
		return nil, fmt.Errorf("could not start the routing engine")
	}
	c := &child{cmd, dir, net.JoinHostPort("127.0.0.1", fmt.Sprint(port)), secret, make(chan struct{})}
	s.active = c
	go func() {
		_ = cmd.Wait()
		_ = os.RemoveAll(dir)
		s.mu.Lock()
		if s.active == c {
			s.active = nil
		}
		s.mu.Unlock()
		close(c.done)
	}()
	// Verify SOCKS authentication with our per-session random password. A
	// listener winning the port race cannot satisfy this check accidentally.
	for i := 0; i < 35; i++ {
		if socksReady(c.address, c.password) {
			return object{"state": "Listening", "address": c.address, "username": "ember", "password": secret}, nil
		}
		time.Sleep(80 * time.Millisecond)
	}
	_ = cmd.Process.Kill()
	return nil, fmt.Errorf("the engine did not establish the local proxy")
}
func socksReady(addr, pass string) bool {
	c, e := net.DialTimeout("tcp", addr, 120*time.Millisecond)
	if e != nil {
		return false
	}
	defer c.Close()
	_ = c.SetDeadline(time.Now().Add(150 * time.Millisecond))
	if _, e = c.Write([]byte{5, 1, 2}); e != nil {
		return false
	}
	var response [2]byte
	if _, e = io.ReadFull(c, response[:]); e != nil || response != [2]byte{5, 2} {
		return false
	}
	b := append([]byte{1, 5}, []byte("ember")...)
	b = append(b, byte(len(pass)))
	b = append(b, pass...)
	if _, e = c.Write(b); e != nil {
		return false
	}
	_, e = io.ReadFull(c, response[:])
	return e == nil && response == [2]byte{1, 0}
}
func serve(s *supervisor, lease io.Reader) error {
	l, err := net.Listen("tcp4", "127.0.0.1:0")
	if err != nil {
		return err
	}
	defer l.Close()
	host := l.Addr().String()
	origin := "http://" + host
	token := randomText(32)
	h := http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Content-Security-Policy", "default-src 'none'; script-src 'self'; style-src 'self'; img-src data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'")
		w.Header().Set("Referrer-Policy", "no-referrer")
		if r.Host != host {
			http.Error(w, "invalid host", 403)
			return
		}
		if r.Method == "GET" && r.URL.Path == "/" {
			w.Header().Set("Content-Type", "text/html; charset=utf-8")
			fmt.Fprint(w, page)
			return
		}
		if r.Method == "GET" && r.URL.Path == "/app.js" {
			w.Header().Set("Content-Type", "text/javascript; charset=utf-8")
			fmt.Fprint(w, script)
			return
		}
		if r.Method == "GET" && r.URL.Path == "/app.css" {
			w.Header().Set("Content-Type", "text/css; charset=utf-8")
			fmt.Fprint(w, style)
			return
		}
		if r.Method != "POST" || r.Header.Get("Origin") != origin || subtle.ConstantTimeCompare([]byte(r.Header.Get("Authorization")), []byte("Bearer "+token)) != 1 {
			http.Error(w, "unauthorized", 403)
			return
		}
		var out object
		switch r.URL.Path {
		case "/start":
			if lease != nil {
				out = object{"error": "Native preview cannot start network connections"}
				break
			}
			r.Body = http.MaxBytesReader(w, r.Body, 512<<10)
			buf, e := io.ReadAll(r.Body)
			if e != nil {
				http.Error(w, "invalid profile input", 400)
				return
			}
			out, e = s.start(string(buf))
			if e != nil {
				out = object{"error": e.Error()}
			}
		case "/import":
			r.Body = http.MaxBytesReader(w, r.Body, configLimit)
			buf, e := io.ReadAll(r.Body)
			if e != nil {
				out = object{"error": "configuration exceeds 512 KB"}
				break
			}
			profiles, e := parseCollection(string(buf))
			if e != nil {
				out = object{"error": e.Error()}
			} else {
				out = object{"profiles": profiles}
			}
		case "/qr":
			r.Body = http.MaxBytesReader(w, r.Body, 2048)
			buf, e := io.ReadAll(r.Body)
			if e != nil {
				out = object{"error": "configuration is too large for sharing by QR"}
				break
			}
			if _, e = parseUserProfile(string(buf)); e != nil {
				out = object{"error": "QR requires one valid profile"}
				break
			}
			png, e := qrcode.Encode(string(buf), qrcode.Medium, 360)
			if e != nil {
				out = object{"error": "configuration is too large for sharing by QR"}
			} else {
				out = object{"image": "data:image/png;base64," + base64.StdEncoding.EncodeToString(png)}
			}
		case "/state":
			if lease != nil {
				out = object{"mode": "unavailable", "state": "disconnected", "nativeShell": true}
			} else {
				out = s.state()
			}
		case "/stop":
			if lease != nil {
				out = object{"mode": "unavailable", "state": "disconnected", "nativeShell": true}
			} else {
				s.stop()
				out = object{"state": "Stopped"}
			}
		default:
			http.NotFound(w, r)
			return
		}
		w.Header().Set("Content-Type", "application/json")
		_ = json.NewEncoder(w).Encode(out)
	})
	server := &http.Server{Handler: h, ReadHeaderTimeout: 4 * time.Second, ReadTimeout: 8 * time.Second, WriteTimeout: 90 * time.Second, IdleTimeout: 15 * time.Second}
	sig, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	if lease != nil {
		go func() {
			// The native parent holds this stdin pipe open. Close or crash
			// cancels the private session and then the managed engine.
			_, _ = io.Copy(io.Discard, lease)
			stop()
		}()
	}
	go func() {
		<-sig.Done()
		s.stop()
		ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
		defer cancel()
		_ = server.Shutdown(ctx)
	}()
	fmt.Println("Open in your browser:", origin+"/#"+token)
	err = server.Serve(l)
	if err == http.ErrServerClosed {
		return nil
	}
	return err
}

func main() {
	a, ok := engineAsset(runtime.GOOS, runtime.GOARCH)
	archive := flag.String("engine-archive", "", "path to official "+a.name)
	nativeShell := flag.Bool("native-shell", false, "end this session when the native window closes stdin")
	flag.Parse()
	if *nativeShell {
		// Native shell remains intentionally profile-only until its privileged
		// broker has been integrated and independently verified.
		if err := serve(&supervisor{}, os.Stdin); err != nil {
			fmt.Fprintln(os.Stderr, "EMBER_BOOT_LISTEN")
			os.Exit(1)
		}
		return
	}
	if !ok || strings.TrimSpace(*archive) == "" {
		fmt.Fprintln(os.Stderr, "Use -engine-archive", a.name, "downloaded from https://github.com/SagerNet/sing-box/releases/tag/v"+version)
		os.Exit(2)
	}
	if err := run(a, *archive); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
func run(a asset, path string) error {
	dir, err := os.MkdirTemp("", "emberroute-engine-")
	if err != nil {
		return err
	}
	defer os.RemoveAll(dir)
	bin, err := extractEngine(path, dir, a)
	if err != nil {
		return err
	}
	s := &supervisor{engine: bin}
	defer s.stop()
	return serve(s, nil)
}

//go:embed app.js
var script string

//go:embed app.css
var style string
